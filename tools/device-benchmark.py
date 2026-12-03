#!/usr/bin/env python3
"""Collect ADB benchmark evidence from an explicitly selected Android device."""

import argparse
import json
import math
import re
import statistics
import subprocess
import time
from datetime import datetime, timezone


class Device:
    def __init__(self, adb, serial):
        self.command = [adb, "-s", serial, "shell"]

    def shell(self, *args, check=True):
        return subprocess.run(
            [*self.command, *args], capture_output=True, encoding="utf-8",
            errors="replace", timeout=30, check=check,
        )

    def property(self, key):
        return self.shell("getprop", key).stdout.strip()

    def identity(self):
        return {
            "model": self.property("ro.product.model"),
            "android_sdk": int(self.property("ro.build.version.sdk")),
            "build": self.property("ro.build.fingerprint"),
        }

    def battery(self):
        values = {}
        for line in self.shell("dumpsys", "battery").stdout.splitlines():
            key, delimiter, value = line.partition(":")
            if delimiter:
                values[key.strip()] = value.strip()
        powered = [key for key in (
            "AC powered", "USB powered", "Wireless powered", "Dock powered",
        ) if values.get(key) == "true"]

        def number(key):
            value = values.get(key, "")
            return int(value) if re.fullmatch(r"-?\d+", value) else None

        return {
            "powered_by": powered,
            "status": number("status"),
            "level_percent": number("level"),
            "charge_uah": number("Charge counter"),
            "voltage_mv": number("voltage"),
            "temperature_tenths_c": number("temperature"),
        }


def probe(device):
    sources = device.shell("perfetto", "--query", check=False).stdout
    return {
        "battery": device.battery(),
        "perfetto_sources": [
            name for name in ("android.power", "android.surfaceflinger.frametimeline", "linux.ftrace")
            if re.search(rf"(?m)^\s*{re.escape(name)}\s", sources)
        ],
    }


def validate_discharge(sample):
    if sample["powered_by"] or sample["status"] != 3:
        raise ValueError("Battery must report discharging with external power disconnected")
    if not sample["charge_uah"] or sample["charge_uah"] <= 0:
        raise ValueError("Battery charge counter is unavailable")


def power_window(device, duration):
    before = device.battery()
    validate_discharge(before)
    start = time.monotonic()
    time.sleep(duration)
    after = device.battery()
    elapsed_hours = (time.monotonic() - start) / 3600
    validate_discharge(after)
    charge_uah = before["charge_uah"] - after["charge_uah"]
    if charge_uah <= 0:
        raise ValueError("No positive discharge was resolved by the battery counter")
    result = {
        "start": before, "end": after, "seconds": elapsed_hours * 3600,
        "discharge_uah": charge_uah, "average_current_ma": charge_uah / 1000 / elapsed_hours,
    }
    voltages = (before["voltage_mv"], after["voltage_mv"])
    if all(value is not None and value > 0 for value in voltages):
        result["estimated_energy_mwh_from_endpoint_voltage"] = charge_uah * statistics.mean(voltages) / 1_000_000
    return result


def cold_launches(device, component, repeats):
    if not re.fullmatch(r"[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+", component):
        raise ValueError("Specify an explicit package/activity component")
    package = component.split("/", 1)[0]
    trials = []
    for _ in range(repeats):
        fail = None
        total_ms = None
        try:
            device.shell("am", "force-stop", package)
            if device.shell("pidof", package, check=False).stdout.strip():
                fail = "process_still_running"
            else:
                result = device.shell("am", "start", "-W", "-n", component, check=False)
                total = re.search(r"(?m)^TotalTime:\s*(\d+)", result.stdout)
                if result.returncode == 0 and "Status: ok" in result.stdout and "LaunchState: COLD" in result.stdout and total:
                    total_ms = int(total.group(1))
                else:
                    fail = "cold_launch_unconfirmed"
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            fail = "adb_failed_or_timed_out"
        trials.append({"total_time_ms": total_ms, "failure": fail})
    successful = sorted(trial["total_time_ms"] for trial in trials if trial["failure"] is None)
    return {
        "component": component, "trials": trials,
        "failure_rate": 1 - len(successful) / len(trials),
        "p50_total_time_ms": statistics.median(successful) if successful else None,
        "p95_total_time_ms": successful[math.ceil(0.95 * len(successful)) - 1] if successful else None,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    modes = parser.add_subparsers(dest="mode", required=True)
    modes.add_parser("probe")
    power = modes.add_parser("power")
    power.add_argument("--seconds", type=int, required=True)
    launch = modes.add_parser("cold-launch", help="Force-stop and start a test app for each trial")
    launch.add_argument("--component", required=True)
    launch.add_argument("--repeats", type=int, default=30)
    args = parser.parse_args()
    device = Device(args.adb, args.serial)
    try:
        metadata = {"started_at_utc": datetime.now(timezone.utc).isoformat(), "device": device.identity()}
        if args.mode == "probe":
            data = probe(device)
        elif args.mode == "power":
            if args.seconds <= 0:
                raise ValueError("--seconds must be positive")
            data = power_window(device, args.seconds)
        else:
            if args.repeats <= 0:
                raise ValueError("--repeats must be positive")
            data = cold_launches(device, args.component, args.repeats)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")
    print(json.dumps({**metadata, "mode": args.mode, **data}, indent=2))


if __name__ == "__main__":
    main()
