package nep.timeline.cfreezer.shared.local;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;

final class LocalProcessTools {
    private static final long PROCESS_CACHE_TTL_MS = 30000;
    // The monitor polls only while its list is idle and visible. Keep this shorter than its cadence
    // so every permitted refresh receives a new process snapshot.
    private static final long MONITOR_PROCESS_CACHE_TTL_MS = 750;
    private static final int MIN_USEFUL_NON_ROOT_PROCESS_COUNT = 5;
    private static final Object PROCESS_CACHE_LOCK = new Object();
    private static List<ProcessInfo> processCache;
    private static long processCacheAt;

    private LocalProcessTools() {
    }

    static List<ProcessInfo> listProcessesByUid(int uid) {
        List<ProcessInfo> result = new ArrayList<>();
        for (ProcessInfo process : listProcesses()) {
            if (process.uid == uid) {
                result.add(process);
            }
        }
        return result;
    }

    static List<ProcessInfo> listProcesses() {
        return listProcessesCached(PROCESS_CACHE_TTL_MS);
    }

    static List<ProcessInfo> listProcessesForMonitor() {
        return listProcessesCached(MONITOR_PROCESS_CACHE_TTL_MS);
    }

    private static List<ProcessInfo> listProcessesCached(long cacheTtlMs) {
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (PROCESS_CACHE_LOCK) {
            if (processCache != null && now - processCacheAt < cacheTtlMs) {
                return new ArrayList<>(processCache);
            }
            // A root snapshot is expensive. Build it under the same lock so concurrent monitor
            // reads join the in-flight refresh instead of launching duplicate shell scans.
            List<ProcessInfo> result = loadProcesses();
            processCache = result;
            processCacheAt = android.os.SystemClock.elapsedRealtime();
            return new ArrayList<>(result);
        }
    }

    static List<ProcessInfo> listProcessesFresh() {
        invalidateProcessCache();
        return listProcesses();
    }

    private static List<ProcessInfo> loadProcesses() {
        List<ProcessInfo> result = listProcessesWithoutRoot();
        boolean rootAvailable = RootCommandExecutor.isRootAvailable();
        List<ProcessInfo> rootResult = rootAvailable || result.size() < MIN_USEFUL_NON_ROOT_PROCESS_COUNT
                ? listProcessesWithRoot()
                : new ArrayList<>();
        return selectProcessSnapshot(result, rootResult, rootAvailable);
    }

    static List<ProcessInfo> selectProcessSnapshot(List<ProcessInfo> nonRootResult, List<ProcessInfo> rootResult, boolean rootAvailable) {
        if (rootAvailable && rootResult != null && !rootResult.isEmpty()) {
            return rootResult;
        }
        if (nonRootResult != null && nonRootResult.size() >= MIN_USEFUL_NON_ROOT_PROCESS_COUNT) {
            return nonRootResult;
        }
        if (rootResult != null && !rootResult.isEmpty()) {
            return rootResult;
        }
        return nonRootResult == null ? new ArrayList<>() : nonRootResult;
    }

    private static List<ProcessInfo> listProcessesWithoutRoot() {
        List<ProcessInfo> result = new ArrayList<>();
        File proc = new File("/proc");
        File[] files = proc.listFiles();
        if (files == null) {
            return result;
        }
        for (File file : files) {
            int pid = parseInt(file.getName(), -1);
            if (pid <= 0) {
                continue;
            }
            ProcessInfo info = readProcessInfo(pid);
            if (info != null) {
                result.add(info);
            }
        }
        return result;
    }

    private static List<ProcessInfo> listProcessesWithRoot() {
        List<ProcessInfo> result = new ArrayList<>();
        List<String> out = RootCommandExecutor.runQuiet(buildProcessScanCommand()).getOut();
        for (String line : out) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 2) {
                continue;
            }
            int pid = parseInt(parts[0], -1);
            int uid = parseInt(parts[1], -1);
            long rss = parts.length > 2 ? parseLong(parts[2], 0) : 0;
            int frozenState = parts.length > 3 ? parseInt(parts[3], -1) : -1;
            if (pid > 0 && uid > 0) {
                result.add(new ProcessInfo(pid, uid, rss, frozenState));
            }
        }
        return result;
    }

    static String buildProcessScanCommand() {
        return "{ ps -A -o PID,UID,RSS,STAT 2>/dev/null; "
                + "printf '__FREEZER_CGROUP__\\n'; "
                + "for root in /sys/fs/cgroup/apps /sys/fs/cgroup/system /sys/fs/cgroup; do "
                + "for file in \"$root\"/uid_*/cgroup.freeze \"$root\"/uid_*/pid_*/cgroup.freeze; do "
                + "[ -r \"$file\" ] || continue; state=; read state < \"$file\"; "
                + "[ \"$state\" = \"1\" ] && printf '%s 1\\n' \"$file\"; "
                + "done; done; "
                + "} | awk '"
                + "$0 == \"__FREEZER_CGROUP__\" { section=1; next } "
                + "section == 0 { if (NR > 1 && $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/) { "
                + "order[++count]=$1; processUid[$1]=$2; processRss[$1]=$3; processStat[$1]=$4 } next } "
                + "section == 1 && $2 == \"1\" { pathCount=split($1, path, \"/\"); uid=\"\"; pid=\"\"; "
                + "for (i=1; i<=pathCount; i++) { if (path[i] ~ /^uid_[0-9]+$/) { uid=path[i]; sub(/^uid_/, \"\", uid) } "
                + "else if (path[i] ~ /^pid_[0-9]+$/) { pid=path[i]; sub(/^pid_/, \"\", pid) } } "
                + "if (pid != \"\") pidFrozen[pid]=1; else if (uid != \"\") uidFrozen[uid]=1; next } "
                + "END { for (rowIndex=1; rowIndex<=count; rowIndex++) { pid=order[rowIndex]; "
                + "if (pidFrozen[pid] || uidFrozen[processUid[pid]] || processStat[pid] ~ /^[Tt]/) state=1; else state=0; "
                + "print pid \" \" processUid[pid] \" \" processRss[pid] \" \" state } }'";
    }

    static boolean setFrozen(int uid, int pid, boolean frozen) {
        GlobalSettings settings = GlobalVars.globalSettings;
        int freezeMethod = settings == null
                ? AdvancedRuntimePolicy.FREEZE_METHOD_AUTO
                : AdvancedRuntimePolicy.normalizeFreezeMethod(settings.freezeMethod);
        int preferV2Mode = settings == null
                ? 0
                : AdvancedRuntimePolicy.normalizePreferV2Mode(settings.preferV2Mode);
        return setFrozen(uid, pid, frozen, freezeMethod, preferV2Mode);
    }

    static boolean setFrozen(int uid, int pid, boolean frozen, int freezeMethod, int preferV2Mode) {
        String detail = buildFreezeDetail(uid, pid, frozen, freezeMethod, preferV2Mode);
        return execFreezeCommand(buildSetFrozenCommand(uid, pid, frozen, freezeMethod, preferV2Mode), frozen ? "冻结" : "解冻", detail);
    }

    static boolean setFrozenQuiet(int uid, int pid, boolean frozen) {
        GlobalSettings settings = GlobalVars.globalSettings;
        int freezeMethod = settings == null
                ? AdvancedRuntimePolicy.FREEZE_METHOD_AUTO
                : AdvancedRuntimePolicy.normalizeFreezeMethod(settings.freezeMethod);
        int preferV2Mode = settings == null
                ? 0
                : AdvancedRuntimePolicy.normalizePreferV2Mode(settings.preferV2Mode);
        boolean success = RootCommandExecutor.runQuiet(buildSetFrozenCommand(uid, pid, frozen, freezeMethod, preferV2Mode)).isSuccess();
        if (success) {
            invalidateProcessCache();
        }
        return success;
    }

    static String buildFreezeDetail(int uid, int pid, boolean frozen, int freezeMethod, int preferV2Mode) {
        String detail = "uid=" + uid
                + " pid=" + pid
                + " method=" + freezeMethodName(freezeMethod)
                + " preferV2=" + preferV2ModeName(preferV2Mode);
        if (frozen && isSystemSharedUid(uid)) {
            detail += " systemSharedUid=true protection=pid";
        }
        return detail;
    }

    static String buildSetFrozenCommand(int uid, int pid, boolean frozen, int freezeMethod, int preferV2Mode) {
        if (!frozen) {
            return buildThawAllCommand(uid, pid, preferV2Mode);
        }
        if (isSystemSharedUid(uid)) {
            return switch (AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod)) {
                case AdvancedRuntimePolicy.FREEZE_METHOD_AUTO,
                        AdvancedRuntimePolicy.FREEZE_METHOD_V2 -> buildV2ProcessOnlyCommand(uid, pid, true, true);
                default -> "false";
            };
        }
        return switch (AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod)) {
            case AdvancedRuntimePolicy.FREEZE_METHOD_V2 -> buildV2Command(uid, pid, true, preferV2Mode, true);
            case AdvancedRuntimePolicy.FREEZE_METHOD_V1 -> buildV1Command(uid, true, true);
            case AdvancedRuntimePolicy.FREEZE_METHOD_SIGSTOP -> buildSignalCommand(pid, "STOP");
            default -> buildAutoFreezeCommand(uid, pid, preferV2Mode);
        };
    }

    static boolean isSystemSharedUid(int uid) {
        return uid > 0 && uid < android.os.Process.FIRST_APPLICATION_UID;
    }

    static boolean supportsSystemApplicationFreezeMethod(int freezeMethod) {
        int normalized = AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod);
        return normalized == AdvancedRuntimePolicy.FREEZE_METHOD_AUTO
                || normalized == AdvancedRuntimePolicy.FREEZE_METHOD_V2;
    }

    private static String buildAutoFreezeCommand(int uid, int pid, int preferV2Mode) {
        return "ok=1; "
                + buildV2Body(uid, pid, true, preferV2Mode, true)
                + buildV1Body(uid, true, true)
                + "if [ \"$ok\" -ne 0 ]; then kill -STOP " + pid + " 2>/dev/null && ok=0; fi; "
                + "[ \"$ok\" -eq 0 ]";
    }

    private static String buildThawAllCommand(int uid, int pid, int preferV2Mode) {
        return "ok=1; "
                + buildV2Body(uid, pid, false, preferV2Mode, false)
                + buildV1Body(uid, false, false)
                + "kill -CONT " + pid + " 2>/dev/null && ok=0; "
                + "[ \"$ok\" -eq 0 ]";
    }

    private static String buildV2Command(int uid, int pid, boolean frozen, int preferV2Mode, boolean stopAfterSuccess) {
        return "ok=1; " + buildV2Body(uid, pid, frozen, preferV2Mode, stopAfterSuccess) + "[ \"$ok\" -eq 0 ]";
    }

    private static String buildV2ProcessOnlyCommand(int uid, int pid, boolean frozen, boolean stopAfterSuccess) {
        return "ok=1; " + buildV2ProcessOnlyBody(uid, pid, frozen, stopAfterSuccess) + "[ \"$ok\" -eq 0 ]";
    }

    private static String buildV2Body(int uid, int pid, boolean frozen, int preferV2Mode, boolean stopAfterSuccess) {
        StringBuilder command = new StringBuilder();
        for (String root : new String[]{"/sys/fs/cgroup/apps", "/sys/fs/cgroup/system", "/sys/fs/cgroup"}) {
            String processPath = root + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze";
            String uidPath = root + "/uid_" + uid + "/cgroup.freeze";
            if (preferV2Mode == 1) {
                appendWriteBody(command, uidPath, frozen ? "1" : "0", stopAfterSuccess);
                appendWriteBody(command, processPath, frozen ? "1" : "0", stopAfterSuccess);
            } else {
                appendWriteBody(command, processPath, frozen ? "1" : "0", stopAfterSuccess);
                appendWriteBody(command, uidPath, frozen ? "1" : "0", stopAfterSuccess);
            }
        }
        return command.toString();
    }

    private static String buildV2ProcessOnlyBody(int uid, int pid, boolean frozen, boolean stopAfterSuccess) {
        StringBuilder command = new StringBuilder();
        for (String root : new String[]{"/sys/fs/cgroup/apps", "/sys/fs/cgroup/system", "/sys/fs/cgroup"}) {
            String processPath = root + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze";
            appendWriteBody(command, processPath, frozen ? "1" : "0", stopAfterSuccess);
        }
        return command.toString();
    }

    private static String buildV1Command(int uid, boolean frozen, boolean stopAfterSuccess) {
        return "ok=1; " + buildV1Body(uid, frozen, stopAfterSuccess) + "[ \"$ok\" -eq 0 ]";
    }

    private static String buildV1Body(int uid, boolean frozen, boolean stopAfterSuccess) {
        StringBuilder command = new StringBuilder();
        String value = frozen ? "FROZEN" : "THAWED";
        appendWriteBody(command, "/sys/fs/cgroup/freezer/uid_" + uid + "/freezer.state", value, stopAfterSuccess);
        appendWriteBody(command, "/dev/freezer/uid_" + uid + "/freezer.state", value, stopAfterSuccess);
        appendWriteBody(command, "/acct/uid_" + uid + "/freezer.state", value, stopAfterSuccess);
        return command.toString();
    }

    private static String buildSignalCommand(int pid, String signal) {
        return "kill -" + signal + " " + pid;
    }

    private static void appendWriteBody(StringBuilder command, String path, String value, boolean stopAfterSuccess) {
        command.append("if ");
        if (stopAfterSuccess) {
            command.append("[ \"$ok\" -ne 0 ] && ");
        }
        command.append("[ -e ").append(LocalFileBinder.quote(path)).append(" ]; then echo ")
                .append(value).append(" > ").append(LocalFileBinder.quote(path))
                .append(" && ok=0; fi; ");
    }

    private static String freezeMethodName(int freezeMethod) {
        return switch (AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod)) {
            case AdvancedRuntimePolicy.FREEZE_METHOD_V2 -> "V2";
            case AdvancedRuntimePolicy.FREEZE_METHOD_V1 -> "V1";
            case AdvancedRuntimePolicy.FREEZE_METHOD_SIGSTOP -> "SIGSTOP";
            case AdvancedRuntimePolicy.FREEZE_METHOD_SIGTSTP -> "SIGTSTP";
            case AdvancedRuntimePolicy.FREEZE_METHOD_API -> "AUTO";
            default -> "AUTO";
        };
    }

    private static String preferV2ModeName(int preferV2Mode) {
        return AdvancedRuntimePolicy.normalizePreferV2Mode(preferV2Mode) == 1 ? "UID" : "PID";
    }

    private static boolean execFreezeCommand(String command, String action, String detail) {
        boolean success = RootCommandExecutor.runSuccess(action, detail, command);
        if (success) {
            invalidateProcessCache();
        }
        return success;
    }

    static int memoryUsedPercent() {
        List<String> out = RootCommandExecutor.runQuiet("awk '/MemTotal:/{total=$2}/MemAvailable:/{available=$2}END{if(total>0)printf \"%d\", ((total-available)*100)/total; else print 0}' /proc/meminfo 2>/dev/null").getOut();
        if (out.isEmpty()) {
            return 0;
        }
        return parseInt(out.get(0).trim(), 0);
    }

    static boolean isFrozen(ProcessInfo process) {
        if (process.frozenState >= 0) {
            return process.frozenState == 1;
        }
        return isFrozen(process.uid, process.pid);
    }

    static boolean isFrozen(int uid, int pid) {
        // Files first: /sys/fs/cgroup is world-readable, and a root round trip can time out under
        // load -- whose failure fell back to the /proc state check, which cannot see a cgroup
        // freeze at all (the task stays 'S'). That is how a genuinely frozen application showed
        // "等待冻结" in the list.
        int direct = directFrozenState(uid, pid);
        if (direct >= 0) {
            return direct == 1;
        }
        List<String> out = RootCommandExecutor.runQuiet(buildFrozenStateCommand(uid, pid)).getOut();
        if (!out.isEmpty()) {
            return "1".equals(out.get(0).trim());
        }
        List<String> state = RootCommandExecutor.runQuiet("awk '/^State:/{print $2; exit}' /proc/" + pid + "/status 2>/dev/null").getOut();
        return !state.isEmpty() && ("T".equals(state.get(0).trim()) || "t".equals(state.get(0).trim()));
    }

    /** 1 frozen, 0 not, -1 unreadable; reads the cgroup nodes without a root shell. */
    static int directFrozenState(int uid, int pid) {
        boolean seen = false;
        for (String root : new String[]{"/sys/fs/cgroup/apps", "/sys/fs/cgroup/system", "/sys/fs/cgroup"}) {
            String uidDir = root + "/uid_" + uid;
            String events = readText(uidDir + "/cgroup.events");
            String knob = readText(uidDir + "/cgroup.freeze");
            if (events != null) {
                seen = true;
                if (events.contains("frozen 1")) return 1;
            }
            if (knob != null) {
                seen = true;
                if ("1".equals(knob.trim())) return 1;
            }
            String pidKnob = readText(uidDir + "/pid_" + pid + "/cgroup.freeze");
            if (pidKnob != null) {
                seen = true;
                if ("1".equals(pidKnob.trim())) return 1;
            }
        }
        return seen ? 0 : -1;
    }

    private static String readText(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String buildFrozenStateCommand(int uid, int pid) {
        StringBuilder command = new StringBuilder();
        command.append("seen=0; ");
        command.append("for root in /sys/fs/cgroup/apps /sys/fs/cgroup/system /sys/fs/cgroup; do ");
        command.append("uid_path=\"$root/uid_").append(uid).append("/cgroup.freeze\"; ");
        command.append("pid_path=\"$root/uid_").append(uid).append("/pid_").append(pid).append("/cgroup.freeze\"; ");
        command.append("uid_state=; pid_state=; ");
        command.append("if [ -r \"$uid_path\" ]; then read uid_state < \"$uid_path\"; seen=1; fi; ");
        command.append("if [ -r \"$pid_path\" ]; then read pid_state < \"$pid_path\"; seen=1; fi; ");
        command.append("if [ \"$pid_state\" = \"1\" ] || [ \"$uid_state\" = \"1\" ]; then echo 1; exit 0; fi; ");
        command.append("done; if [ \"$seen\" = \"1\" ]; then echo 0; fi");
        return command.toString();
    }

    static int mergeFrozenState(String uidState, String pidState, boolean seen) {
        if ("1".equals(pidState) || "1".equals(uidState)) {
            return 1;
        }
        return seen ? 0 : -1;
    }

    static void invalidateProcessCache() {
        synchronized (PROCESS_CACHE_LOCK) {
            processCache = null;
            processCacheAt = 0;
        }
    }


    private static ProcessInfo readProcessInfo(int pid) {
        File status = new File("/proc/" + pid + "/status");
        try {
            List<String> lines = java.nio.file.Files.readAllLines(status.toPath());
            int uid = -1;
            long rss = 0;
            String procState = "";
            for (String line : lines) {
                if (line.startsWith("Uid:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length > 1) {
                        uid = parseInt(parts[1], -1);
                    }
                } else if (line.startsWith("VmRSS:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length > 1) {
                        rss = parseLong(parts[1], 0);
                    }
                } else if (line.startsWith("State:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length > 1) {
                        procState = parts[1];
                    }
                }
            }
            if (uid <= 0) {
                return null;
            }
            int frozenState = "T".equals(procState) || "t".equals(procState) ? 1 : 0;
            return new ProcessInfo(pid, uid, rss, frozenState);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    static final class ProcessInfo {
        final int pid;
        final int uid;
        final long rssKb;
        final int frozenState;

        ProcessInfo(int pid, int uid, long rssKb, int frozenState) {
            this.pid = pid;
            this.uid = uid;
            this.rssKb = rssKb;
            this.frozenState = frozenState;
        }
    }
}
