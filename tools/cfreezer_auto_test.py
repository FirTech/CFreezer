#!/usr/bin/env python3
"""Run bounded CFreezer device regressions and report the observed freeze state."""

import argparse
import json
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path

APP = "nep.timeline.cfreezer"
TARGET = "dev.tombstone.balanceqa"
HOST = "dev.tombstone.balanceqahost"
STANDBY = "dev.tombstone.standbyqa"
ACTION = "android.intent.action."
STAMP = r"\d{4}-\d\d-\d\d \d\d:\d\d:\d\d"
PACKAGE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+")
WAKE = re.compile(r"\bwakeId=(\d+/\d+)\b")
ACTUAL = re.compile(r"ticketStage=actual\b.*\bresult=executor_kernel_confirmed\b"
                    r"|nativeBefore=frozen\b.*\bnativeAfter=(?:unfrozen|thawed)\b")
BLOCKED = re.compile(r"处理=(?:跳过|暂缓|拦截)|策略=拦截")
MAX_GAP = .65

WATCH = r"""
for i in $(seq 1 750); do
    read -r tick _ < /proc/uptime
    printf '%s' "$tick"
    for target do
        pid=${target#*:}
        state=?
        if [ -r "/proc/$pid/cgroup" ]; then
            while IFS=: read -r id controller group; do
                case "$id:$controller" in
                    0:)
                        f="/sys/fs/cgroup$group/cgroup.events"
                        if [ -r "$f" ]; then
                            while read -r key value; do
                                [ "$key" = frozen ] && state=$value
                            done < "$f"
                            [ "$state" != '?' ] && break
                        fi ;;
                    *:freezer)
                        for root in /dev/freezer /sys/fs/cgroup/freezer; do
                            if [ -r "$root$group/freezer.state" ]; then
                                read -r value < "$root$group/freezer.state"
                                case "$value" in
                                    FROZEN) state=1 ;;
                                    THAWED) state=0 ;;
                                esac
                                break
                            fi
                        done ;;
                esac
            done < "/proc/$pid/cgroup" 2>/dev/null
        fi
        printf ' %s' "$state"
    done
    printf '\n'
    sleep .12
done
"""


def read_text(path):
    return path.read_text(encoding="utf-8-sig", errors="replace") if path.exists() else ""


def samples(path):
    lines = read_text(path).splitlines()
    columns = lines[0].split()[1:] if lines else []
    rows = []
    for line in lines[1:]:
        parts = line.split()
        if len(parts) == len(columns) + 1 and re.fullmatch(r"\d+(?:\.\d+)?", parts[0]):
            rows.append((float(parts[0]), dict(zip(columns, parts[1:]))))
    return rows


def local_zone(clock):
    return timezone(timedelta(minutes=clock["zone_minutes"]))


def from_wall(stamp, clock):
    date = datetime.fromisoformat(stamp).replace(tzinfo=local_zone(clock))
    return date.timestamp() - clock["wall"] + clock["boot"]


def broadcast_times(text, action, clock):
    pattern = re.compile(r"[^ \n]+ " + re.escape(action) + r"(?:/u-?\d+)?\} to user ")
    for block in re.split(r"(?m)^\s*BroadcastRecord\{", text)[1:]:
        if pattern.match(block):
            stamp = re.search(r"enqueueClockTime=(" + STAMP + r"(?:\.\d+)?)", block)
            if stamp:
                yield from_wall(stamp[1], clock)


def journal_window(raw, case):
    clock = case["start"]
    for line in raw.splitlines():
        if not re.match(STAMP, line):
            continue
        wall = from_wall(line[:19], clock)
        elapsed = re.search(r"(?:\bstartElapsedMs=|派发=)(\d+)", line)
        # Check both clocks. An older boot can reuse the same elapsed timestamp.
        end = case["end"]["boot"]
        if wall + 1 <= clock["boot"] or wall > end:
            continue
        if elapsed:
            if clock["boot"] <= int(elapsed[1]) / 1000 <= end:
                yield line, True
        else:
            # A whole-second entry in the first or last partial second could be
            # the preceding setup or subsequent teardown. Preserve it as context.
            yield line, clock["boot"] <= wall and wall + 1 <= end


def evaluate(case, package, pids, rows, raw, broadcasts, logcat):
    begin, end = case["start"], case["end"]["boot"]
    start = begin["boot"]
    action = case["token"]
    enqueued = [round(tick - start, 3) for tick in broadcast_times(broadcasts, action, begin)
                if start - .08 <= tick <= end]
    callback = []
    if case.get("marker"):
        for line in logcat.splitlines():
            wall = re.match(r"\s*(\d{10}\.\d+)", line)
            if wall and start - .08 <= float(wall[1]) - begin["wall"] + start <= end:
                if case["marker"] in line:
                    callback.append(line)
    uid = pids[0].split(":")[0] if pids else ""
    identity = re.compile(r"(?<![\w.])" + re.escape(package) + r"(?![\w.])"
                          r"|\b(?:targetUid|uid|wakeId)=" + re.escape(uid) + r"\b")
    related = [(line, exact) for line, exact in journal_window(raw, case) if identity.search(line)]
    log_token = case.get("log_token", action)
    matched = [line for line, exact in related if log_token in line and (exact or enqueued or callback)]
    wake_ids = {m[1] for line in matched for m in WAKE.finditer(line)}
    actual = [line for line, exact in related if exact and ACTUAL.search(line)]
    boundary_actual = [line for line, exact in related if not exact and ACTUAL.search(line)]
    traces = [line for line, _ in related if log_token in line or ACTUAL.search(line)
              or "广播派发 ->" in line or "解冻请求 ->" in line
              or any(m[1] in wake_ids for m in WAKE.finditer(line))]
    before = [(tick, values) for tick, values in rows if start - MAX_GAP <= tick < start]
    observed = [(tick, values) for tick, values in rows if start <= tick <= end]
    baseline = bool(pids and before and all(before[-1][1].get(pid) == "1" for pid in pids))
    thaw = next((tick for tick, values in observed if any(values.get(pid) == "0" for pid in pids)), None)
    timeline = before[-1:] + observed
    coverage = (len(observed) >= 3 and observed[-1][0] >= end - MAX_GAP
                and all(b[0] - a[0] <= MAX_GAP for a, b in zip(timeline, timeline[1:]))
                and all(values.get(pid) in ("0", "1") for _, values in observed for pid in pids)
                and case.get("end_targets", {}).get(package, pids) == pids)
    if case.get("error"):
        status, reason = "待验证", "事件触发未完成"
    elif not baseline:
        status, reason = "待验证", "用例开始前缺少冻结基线"
    elif case["expect"] == "frozen" and (thaw is not None or actual):
        status, reason = "失败", "观察窗内实际解冻"
    elif not coverage or not (enqueued or callback or matched):
        status, reason = "待验证", "事件证据不足、采样中断或进程集合变化"
    elif case["expect"] == "frozen" and boundary_actual:
        status, reason = "待验证", "时间窗边界有秒级解冻日志，无法确认归属"
    elif case["expect"] == "frozen" and any(BLOCKED.search(line) for line in matched):
        status, reason = "通过", "命中目标拦截且采样保持冻结"
    elif case["expect"] == "running" and callback and thaw is not None:
        status, reason = "通过", "确认解冻且业务有回执"
    elif case["expect"] == "running" and callback and thaw is None:
        status, reason = "失败", "业务有回执但未观察到目标解冻"
    else:
        status, reason = "待验证", "缺目标拦截判定或业务回执"
    return {"status": status, "reason": reason, "samples": len(observed),
            "first_thaw_seconds": None if thaw is None else round(thaw - start, 3),
            "framework_enqueue_seconds": enqueued, "callback": callback,
            "wake_ids": sorted({m[1] for line in traces for m in WAKE.finditer(line)}),
            "actual_log": actual, "boundary_actual_log": boundary_actual, "raw_trace": traces}


def report(out, raw_path=None):
    run = json.loads(read_text(out / "run.json"))
    raw = read_text(raw_path or out / "raw.txt")
    broadcasts = read_text(out / "broadcasts.txt")
    logcat = read_text(out / "logcat.txt")
    lines = ["# CFreezer 回归报告", "", run["device"], "",
             f"耗时 {run.get('seconds', '未记录')} 秒。原始日志{'已读取' if raw else '待补充'}。",
             "", "| 用例 | 证据来源 | 目标 / UID:PID | 结果 | 内核采样 | 首次解冻 | wakeId |",
             "| --- | --- | --- | --- | --- | --- | --- |"]
    results = []
    for case in run["cases"]:
        rows = samples(out / case["kernel"])
        for package, pids in case["targets"].items():
            result = evaluate(case, package, pids, rows, raw, broadcasts, logcat)
            result.update(case=case["name"], package=package, pids=pids, source=case["source"])
            results.append(result)
            thaw = result["first_thaw_seconds"]
            thaw_text = f"+{thaw:.3f} 秒" if thaw is not None else "—"
            lines.append(f"| {case['name']} | {case['source']} | {package} / {', '.join(pids) or '—'} | "
                         f"{result['status']} · {result['reason']} | {result['samples']} | "
                         f"{thaw_text} | {', '.join(result['wake_ids']) or '—'} |")
    notes = run.get("notes", [])
    if notes:
        lines.extend(["", "## 跳过或中断", "", *(f"- {note}" for note in notes)])
    lines.extend(["", "观察窗内的解冻需要结合原始触发字段归因。逐项日志和回执见 evidence.json。",
                  "采样间隔内的短暂解冻由原始实际解冻回执补充。模拟用例和真实硬件事件各有独立证据。"])
    (out / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    (out / "evidence.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(out / "report.md")
    if any(result["status"] == "失败" for result in results):
        return 1
    return 2 if notes or not results or any(result["status"] == "待验证" for result in results) else 0

class Device:
    def __init__(self, adb, serial):
        self.adb = [adb, "-s", serial]

    def call(self, *args, check=True, timeout=25):
        result = subprocess.run([*self.adb, *args], capture_output=True,
                                encoding="utf-8", errors="replace", timeout=timeout)
        if check and result.returncode:
            raise RuntimeError(f"{shlex.join(args[:3])} · {result.stderr.strip() or result.stdout.strip()}")
        return result.stdout

    def shell(self, *args, **kwargs):
        return self.call("shell", shlex.join(args), **kwargs)

    def clock(self, marker=None):
        prefix = "" if marker is None else shlex.join(["log", "-t", "CFreezerTest", marker]) + "; "
        wall, uptime, offset = self.call("shell", prefix + "date +%s%3N; cat /proc/uptime; date +%z").splitlines()
        if not re.fullmatch(r"\d{13}", wall) or not re.fullmatch(r"[+-]\d{4}", offset):
            raise RuntimeError("设备时间格式不可用")
        sign = 1 if offset[0] == "+" else -1
        return {"wall": int(wall) / 1000, "boot": float(uptime.split()[0]),
                "zone_minutes": sign * (int(offset[1:3]) * 60 + int(offset[3:]))}

    def processes(self, packages):
        result = {package: [] for package in packages}
        for line in self.shell("ps", "-A", "-o", "PID,UID,NAME").splitlines()[1:]:
            parts = line.split(maxsplit=2)
            if len(parts) != 3:
                continue
            pid, uid, process = parts
            package = process.split(":", 1)[0]
            if package in result and pid.isdigit() and uid.isdigit() and int(uid) < 100000:
                result[package].append(f"{uid}:{pid}")
        return {package: sorted(pids) for package, pids in result.items()}

    def front(self, component):
        result = self.shell("am", "start", "-W", "-n", component)
        if "Status: ok" not in result:
            raise RuntimeError(result.strip())

    def home(self):
        self.shell("input", "keyevent", "HOME")

    def require(self, *packages):
        missing = [package for package in packages
                   if not self.shell("pm", "path", package, check=False).startswith("package:")]
        if missing:
            raise RuntimeError("缺少测试应用 " + ", ".join(missing))

    def on_power(self):
        battery = self.shell("dumpsys", "battery")
        if re.search(r"(?im)^\s*(?:UPDATES STOPPED|UpdatesStopped:\s*true)\b", battery):
            raise RuntimeError("已有电池模拟状态，跳过涉及电池状态的用例")
        states = re.findall(r"(?im)^\s*(?:AC|USB|Wireless|Dock) powered:\s*(true|false)\s*$", battery)
        if not states:
            raise RuntimeError("无法确认当前电源状态")
        return "true" in [value.lower() for value in states]

    def ui(self):
        output = self.call("shell",
            "f=$(mktemp /data/local/tmp/cf-qa-ui.XXXXXX) || exit 1; "
            "trap 'rm -f \"$f\"' EXIT; uiautomator dump \"$f\" >/dev/null && cat \"$f\"",
            timeout=12)
        start, end = output.find("<hierarchy"), output.rfind("</hierarchy>")
        if start < 0 or end < 0:
            raise RuntimeError("未读取到可操作界面，请检查锁屏")
        return ET.fromstring(output[start:end + len("</hierarchy>")])

    def tap_text(self, label, ui=None):
        for node in (self.ui() if ui is None else ui).iter("node"):
            if node.get("text") == label:
                left, top, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                if right > left and bottom > top:
                    self.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
                    return True
        return False

    @contextmanager
    def watch(self, path, pids):
        with path.open("w", encoding="utf-8") as stream:
            stream.write("uptime " + " ".join(pids) + "\n")
            stream.flush()
            cmd = shlex.join(["sh", "-c", WATCH, "cfreezer-qa", *pids])
            with subprocess.Popen([*self.adb, "shell", cmd], stdout=stream,
                                  stderr=subprocess.DEVNULL) as watcher:
                try:
                    yield
                finally:
                    watcher.terminate()
                    watcher.wait(timeout=5)


class Regression:
    def __init__(self, device, out):
        self.device = device
        self.out = out
        self.clock = device.clock()
        model = device.shell("getprop", "ro.product.model").strip()
        version = re.search(r"\bversionName=(.+)", device.shell("dumpsys", "package", APP))
        self.data = {"device": f"{model} / {version[1] if version else '未读到 CFreezer 版本'}",
                     "cases": [], "notes": []}

    def cases(self, packages, definitions):
        device = self.device
        targets = device.processes(packages)
        pids = list(dict.fromkeys(pid for group in targets.values() for pid in group))
        if not pids:
            raise RuntimeError("没有正在运行的测试目标")
        file = f"kernel-{len(self.data['cases']) + 1:02d}.txt"
        with device.watch(self.out / file, pids):
            limit = time.monotonic() + 12
            while time.monotonic() < limit:
                rows = samples(self.out / file)
                if len(rows) > 2 and all(rows[-1][1].get(pid) == "1" for pid in pids):
                    break
                time.sleep(.2)
            else:
                raise RuntimeError("未达到冻结基线，检查豁免、冻结延迟或 cgroup 读取权限")
            for name, source, token, expect, action, marker, duration in definitions:
                start = device.clock(f"BEGIN {name}")
                case = {"name": name, "source": source, "token": token, "expect": expect,
                        "targets": targets, "start": start, "kernel": file, "marker": marker}
                if name == "QA_PEER_PROVIDER":
                    case["log_token"] = "来源=Provider"
                elif name == "QA_PEER_BIND":
                    case["log_token"] = "来源=服务绑定"
                began = time.monotonic()
                try:
                    action()
                except (RuntimeError, subprocess.TimeoutExpired, ET.ParseError) as error:
                    case["error"] = str(error)
                    raise
                finally:
                    time.sleep(max(0, duration - (time.monotonic() - began)))
                    case["end"] = device.clock(f"END {name}")
                    case["end_targets"] = device.processes(packages)
                    self.data["cases"].append(case)
                    # Keep subsequent setup outside the raw log's last partial second.
                    time.sleep(1)

    def power(self, packages):
        device = self.device
        if not device.on_power():
            raise RuntimeError("电源模拟需要设备当前接通电源")
        modified = False

        def unplug():
            nonlocal modified
            modified = True
            device.shell("dumpsys", "battery", "unplug")

        def reset():
            nonlocal modified
            device.shell("dumpsys", "battery", "reset")
            modified = False

        try:
            self.cases(packages, [
                ("B11_POWER_DISCONNECTED", "系统电池模拟", ACTION + "ACTION_POWER_DISCONNECTED",
                 "frozen", unplug, None, 3.5),
                ("B10_POWER_CONNECTED", "系统电池模拟", ACTION + "ACTION_POWER_CONNECTED",
                 "frozen", reset, None, 3.5),
            ])
        finally:
            if modified:
                reset()

    def display(self, packages):
        device = self.device
        if not re.search(r"\bmWakefulness=Awake\b", device.shell("dumpsys", "power")):
            raise RuntimeError("亮灭屏用例要求从亮屏开始")
        try:
            self.cases(packages, [
                ("B05_SCREEN_OFF", "系统按键", ACTION + "SCREEN_OFF", "frozen",
                 lambda: device.shell("input", "keyevent", "223"), None, 3.5),
                ("B04_SCREEN_ON", "系统按键", ACTION + "SCREEN_ON", "frozen",
                 lambda: device.shell("input", "keyevent", "224"), None, 3.5),
            ])
        finally:
            device.shell("input", "keyevent", "224")

    def peer(self, foreground=False):
        device = self.device
        device.require(TARGET, HOST)
        device.front(TARGET + "/.Probe")
        device.home()
        try:
            if foreground:
                device.front(HOST + "/.Host")
                self.cases([TARGET], [
                    ("QA_FOREGROUND_PROVIDER", "QA 前台点击", "GET_PROVIDER", "running",
                     self.click_provider, "PEER provider result=ready", 5),
                ])
            else:
                self.cases([TARGET], [
                    ("QA_PEER_BROADCAST", "QA 普通 UID", "qa.peer.background", "frozen",
                     lambda: self.peer_intent("broadcast"), None, 3.5),
                    ("QA_PEER_PROVIDER", "QA 普通 UID", "GET_PROVIDER", "frozen",
                     lambda: self.peer_intent("provider"), "PEER provider", 3.5),
                    ("QA_PEER_BIND", "QA 普通 UID", "BIND_SERVICE", "frozen",
                     lambda: self.peer_intent("bind"), "PEER bind", 3.5),
                ])
        finally:
            device.home()

    def click_provider(self):
        if not self.device.tap_text("QA foreground provider"):
            raise RuntimeError("QA 前台 Provider 按钮不可用")

    def peer_intent(self, action):
        self.device.shell("am", "broadcast", "-n", HOST + "/.Host$Peer", "--es", "case", action)

    def job(self):
        device = self.device
        device.require(STANDBY)
        on_power = device.on_power()
        if not re.search(r"\bmWakefulness=Awake\b", device.shell("dumpsys", "power")):
            raise RuntimeError("周期 Job 用例要求从已解锁的亮屏开始")
        device.front(STANDBY + "/.Probe")
        device.home()

        def enter_standby():
            if on_power:
                device.shell("dumpsys", "battery", "unplug")
            device.shell("input", "keyevent", "223")

        try:
            self.cases([STANDBY], [
                ("X33_PERIODIC_JOB", "QA 自然调度", "jobId=267", "frozen",
                 enter_standby, "JOB start id=267", 47),
            ])
        finally:
            try:
                device.shell("am", "force-stop", STANDBY)
                device.shell("input", "keyevent", "224")
            finally:
                if on_power:
                    device.shell("dumpsys", "battery", "reset")

    def collect(self):
        device = self.device
        (self.out / "broadcasts.txt").write_text(device.shell("dumpsys", "activity", "broadcasts"),
                                                encoding="utf-8")
        begin = datetime.fromtimestamp(self.clock["wall"], local_zone(self.clock)).strftime("%m-%d %H:%M:%S.000")
        cmd = ["logcat", "-d", "-v", "epoch", "-T", begin, "-b", "main", "-b", "events",
               "CFreezerTest:I", "BalanceQA:I", "StandbyQA:I", "battery_status:I", "*:S"]
        (self.out / "logcat.txt").write_text(device.shell(*cmd), encoding="utf-8")

    def exports(self):
        paths = self.device.call("shell",
            "for f in /sdcard/CFreezer*.txt /sdcard/Download/CFreezer*.txt "
            "/sdcard/CFreezer*.log /sdcard/Download/CFreezer*.log; do "
            '[ ! -f "$f" ] || printf "%s\\n" "$f"; done')
        return set(paths.splitlines())

    def export_raw(self):
        device = self.device
        device.front(APP + "/.MainActivity")
        before = self.exports()
        try:
            ui = device.ui()
            if not device.tap_text("导出", ui):
                device.tap_text("主页", ui) or device.tap_text("首页", ui)
                for _ in range(5):
                    ui = device.ui()
                    if device.tap_text("查看日志", ui):
                        break
                    _, _, right, bottom = map(int, re.findall(r"\d+", next(ui.iter("node")).attrib["bounds"]))
                    device.shell("input", "swipe", str(right // 2), str(bottom * 3 // 4),
                                 str(right // 2), str(bottom // 3), "350")
                if not device.tap_text("导出"):
                    raise RuntimeError("找不到日志导出入口")
            ui = device.ui()
            if device.tap_text("全部文件", ui):
                ui = device.ui()
            if not device.tap_text("保存", ui):
                raise RuntimeError("文件选择器未看到保存按钮")
            for _ in range(8):
                created = self.exports() - before
                if len(created) == 1:
                    path = created.pop()
                    device.call("pull", path, str(self.out / "raw.txt"))
                    return
                time.sleep(.4)
            raise RuntimeError("未找到新文件，可手动导出后使用 report --raw-log")
        finally:
            device.home()


def live(args):
    started = time.monotonic()
    args.out.mkdir(parents=True)
    regression = Regression(Device(args.adb, args.serial), args.out)
    suites = {"power": lambda: regression.power(args.package),
              "display": lambda: regression.display(args.package),
              "peer": regression.peer,
              "foreground": lambda: regression.peer(foreground=True),
              "job": regression.job}
    try:
        for suite in dict.fromkeys(args.suite):
            try:
                suites[suite]()
            except (RuntimeError, subprocess.TimeoutExpired, ET.ParseError) as error:
                regression.data["notes"].append(f"{suite} · {error}")
        try:
            regression.collect()
            if args.export_raw:
                regression.export_raw()
        except (RuntimeError, subprocess.TimeoutExpired, ET.ParseError, KeyError, ValueError) as error:
            regression.data["notes"].append(f"日志采集 · {error}")
    finally:
        regression.data["seconds"] = round(time.monotonic() - started, 1)
        (args.out / "run.json").write_text(json.dumps(regression.data, ensure_ascii=False, indent=2),
                                           encoding="utf-8")
    return report(args.out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("run", help="Run each selected suite once on an explicitly selected device")
    run.add_argument("--adb", default="adb")
    run.add_argument("--serial", required=True)
    run.add_argument("--out", type=Path, required=True, help="new evidence directory")
    run.add_argument("--suite", action="append", required=True, choices=("power", "display", "peer", "foreground", "job"))
    run.add_argument("--package", action="append", default=[], help="already frozen owner-user app for power/display")
    run.add_argument("--export-raw", action="store_true", help="open CFreezer and export the journal after sampling")
    replay = commands.add_parser("report", help="Re-evaluate a captured run, optionally with a CFreezer export")
    replay.add_argument("--out", type=Path, required=True)
    replay.add_argument("--raw-log", type=Path)
    args = parser.parse_args()
    if args.command == "run":
        if any(suite in ("power", "display") for suite in args.suite) and not args.package:
            parser.error("power/display require at least one --package")
        if any(not PACKAGE.fullmatch(package) for package in args.package):
            parser.error("invalid app package")
        return live(args)
    if args.raw_log and not args.raw_log.is_file():
        parser.error("--raw-log does not exist")
    return report(args.out, args.raw_log)


if __name__ == "__main__":
    raise SystemExit(main())
