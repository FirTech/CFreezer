package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/** Reads a single, on-demand process snapshot. It never schedules polling work. */
public final class ProcessDetailReader {
    private static final String UNAVAILABLE = "不可用";

    private ProcessDetailReader() {
    }

    public static Snapshot load(Context context, PackageInfo app) {
        ApplicationInfo info = app.applicationInfo;
        if (info == null || info.uid <= 0 || app.packageName == null || app.packageName.isEmpty()) {
            return new Snapshot(Collections.emptyList(), false);
        }
        boolean packageScoped = !hasExclusiveUid(context, app);
        String primaryCommand = "android".equals(app.packageName) ? "system_server" : info.processName;
        if (primaryCommand == null || primaryCommand.isEmpty()
                || (packageScoped && !primaryCommand.startsWith(app.packageName + ":")
                    && !"android".equals(app.packageName))) {
            primaryCommand = app.packageName;
        }
        RootCommandExecutor.Result result =
                RootCommandExecutor.runQuiet(buildSnapshotCommand(info.uid, app.packageName, packageScoped));
        List<Detail> resolved = new ArrayList<>(parseSnapshotLines(result.getOut()).values());
        String preferred = primaryCommand;
        resolved.sort(java.util.Comparator.comparing((Detail detail) -> !isPrimaryProcess(detail, preferred))
                .thenComparingInt(Detail::getPid));
        return new Snapshot(resolved, result.isSuccess());
    }

    private static boolean hasExclusiveUid(Context context, PackageInfo app) {
        if (app.applicationInfo.uid < Process.FIRST_APPLICATION_UID || app.sharedUserId != null)
            return false;
        try {
            String[] packages = context.getPackageManager().getPackagesForUid(app.applicationInfo.uid);
            return packages != null && packages.length == 1 && app.packageName.equals(packages[0]);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean isPrimaryProcess(Detail detail, String primaryCommand) {
        String commandLine = detail.commandLine;
        return primaryCommand.equals(commandLine) || commandLine.startsWith(primaryCommand + " ");
    }

    /** Ends only the selected process. Guard init and this application's own process. */
    public static boolean killProcess(int pid) {
        return killProcess(pid, -1);
    }

    /**
     * Ends one process.
     *
     * <p>Refuses system / shared uids: killing a framework process can take down services the whole
     * device depends on, and the overlay has no business offering that. Every attempt is journalled,
     * so "I killed it and nothing happened" can be answered from the log instead of by guessing.
     */
    public static boolean killProcess(int pid, int uid) {
        if (uid > 0 && uid < android.os.Process.FIRST_APPLICATION_UID) {
            // The outcome goes in the action word, not in a result= field: the human formatter strips
            // result=/error= on purpose, so a refusal written that way never reaches the journal.
            OperationLogger.info("结束进程被拒绝", "uid=" + uid, "pid=" + pid + " 原因=系统共享UID");
            return false;
        }
        if (pid <= 1 || pid == android.os.Process.myPid()) {
            return false;
        }
        RootCommandExecutor.Result result = RootCommandExecutor.run(
                "结束进程",
                "pid=" + pid,
                "kill -KILL " + pid + " 2>/dev/null"
        );
        boolean success = result.isSuccess();
        if (success) {
            LocalProcessTools.invalidateProcessCache();
        }
        OperationLogger.info(success ? "结束进程成功" : "结束进程失败", "uid=" + uid, "pid=" + pid);
        return success;
    }

    static String buildSnapshotCommand(int uid, String packageName, boolean packageScoped) {
        String packageFilter = packageScoped
                ? " && ($5 == pkg || index($5, pkg \":\") == 1 || (pkg == \"android\" && $5 == \"system_server\"))"
                : "";
        // Scope the process table before reading /proc. Core packages can share a UID with dozens
        // of others. On retail builds ps NAME is available and retains package:process suffixes.
        return "uptime=$(cut -d ' ' -f1 /proc/uptime 2>/dev/null); hz=$(getconf CLK_TCK 2>/dev/null || echo 100); "
                + "printf '@@META\\t%s\\t%s\\n' \"$uptime\" \"$hz\"; "
                + "ps -A -o PID,UID,RSS,STAT,NAME 2>/dev/null | awk -v uid=" + uid + " -v pkg="
                + shellQuote(packageName)
                + " '$1 ~ /^[0-9]+$/ && $2 == uid" + packageFilter + " { print $1, $3, $4, $5 }' | "
                + "while read -r pid listedRss psState processName; do "
                + "proc=/proc/$pid; [ -r \"$proc/status\" ] || continue; "
                + "status=$(awk -v uid=" + uid + " -v listedRss=\"$listedRss\" '"
                + "$1 == \"Uid:\" { valid=($2 == uid) } "
                + "$1 == \"PPid:\" { ppid=$2 } $1 == \"State:\" { state=$2 } "
                + "$1 == \"Threads:\" { threads=$2 } $1 == \"VmRSS:\" { rss=$2 } "
                + "$1 == \"VmSwap:\" { swap=$2 } "
                + "END { if (valid) printf \"%s\\t%s\\t%s\\t%s\\t%s\", ppid,state,threads,"
                + "(rss == \"\" ? listedRss : rss),swap }' \"$proc/status\" 2>/dev/null); "
                + "[ -n \"$status\" ] || continue; "
                + "ticks=$(awk '{sub(/^.*\\) /, \"\"); print $20}' \"$proc/stat\" 2>/dev/null); "
                + "oom=; { read -r oom < \"$proc/oom_score_adj\"; } 2>/dev/null; "
                + "cmd=$({ tr '\\000\\t\\n' '   ' < \"$proc/cmdline\"; } 2>/dev/null); "
                + (packageScoped ? "[ -z \"$cmd\" ] || [ \"${cmd%% *}\" = \"$processName\" ] || continue; " : "")
                + "[ -n \"$cmd\" ] || cmd=$processName; "
                + "cg=$({ tr '\\n\\t' '; ' < \"$proc/cgroup\"; } 2>/dev/null); "
                + "freeze=; first=; frozen=0; case \"$psState\" in T*|t*) frozen=1;; esac; "
                + "for root in /sys/fs/cgroup/apps /sys/fs/cgroup/system /sys/fs/cgroup; do "
                + "for file in \"$root/uid_" + uid + "/pid_$pid/cgroup.freeze\" \"$root/uid_" + uid + "/cgroup.freeze\"; do "
                + "[ -r \"$file\" ] || continue; "
                + "[ -z \"$first\" ] && first=\"$file\"; "
                + "state=; { read -r state < \"$file\"; } 2>/dev/null; "
                + "if [ \"$state\" = \"1\" ]; then freeze=\"$file\"; frozen=1; break 2; fi; done; done; "
                + "[ -z \"$freeze\" ] && freeze=\"$first\"; "
                + "printf '@@PROC\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\n' "
                + "\"$pid\" \"$status\" \"$oom\" \"$cmd\" \"$cg\" \"$freeze\" \"$ticks\" \"$frozen\"; "
                + "done";
    }

    static Map<Integer, Detail> parseSnapshotLines(List<String> lines) {
        Map<Integer, Detail> details = new LinkedHashMap<>();
        if (lines == null) return details;
        long uptimeSeconds = 0L;
        long hz = 100L;
        for (String line : lines) {
            if (line == null) continue;
            if (line.startsWith("@@META\t")) {
                String[] meta = line.split("\\t", -1);
                if (meta.length == 3) {
                    uptimeSeconds = parseLong(meta[1]);
                    long parsedHz = parseLong(meta[2]);
                    if (parsedHz > 0) hz = parsedHz;
                }
                continue;
            }
            if (!line.startsWith("@@PROC\t")) continue;
            String[] parts = line.split("\\t", -1);
            if (parts.length != 13) continue;
            int pid = parseInt(parts[1]);
            if (pid <= 0) continue;
            details.put(pid, new Detail(
                    pid,
                    value(parts[2]),
                    value(parts[3]),
                    value(parts[4]),
                    value(parts[5]),
                    value(parts[6]),
                    value(parts[7]),
                    value(parts[8]),
                    value(parts[9]),
                    value(parts[10]),
                    formatRuntime(uptimeSeconds, parseLong(parts[11]), hz),
                    "1".equals(parts[12])
            ));
        }
        return details;
    }

    public static boolean isBrowsablePath(String path) {
        if (path == null || !path.startsWith("/") || path.contains("..") || path.indexOf('\u0000') >= 0) return false;
        return path.equals("/proc") || path.startsWith("/proc/")
                || path.equals("/sys") || path.startsWith("/sys/")
                || path.equals("/dev") || path.startsWith("/dev/");
    }

    public static Directory readDirectory(String requestedPath) {
        String path = directoryPath(requestedPath);
        if (!isBrowsablePath(path)) return new Directory(path, Collections.emptyList(), false);
        RootCommandExecutor.Result result = RootCommandExecutor.runQuiet("ls -1Ap -- " + shellQuote(path) + " 2>/dev/null");
        List<PathEntry> entries = new ArrayList<>();
        for (String line : result.getOut()) {
            if (line == null || line.isEmpty() || line.contains("/../")) continue;
            boolean directory = line.endsWith("/");
            String name = directory ? line.substring(0, line.length() - 1) : line;
            if (name.equals(".") || name.equals("..") || name.contains("/")) continue;
            entries.add(new PathEntry(name, path + (path.endsWith("/") ? "" : "/") + name, directory));
        }
        return new Directory(path, entries, result.isSuccess());
    }

    public static String parentPath(String path) {
        String directory = directoryPath(path);
        int lastSlash = directory.lastIndexOf('/');
        return lastSlash <= 0 ? directory : directory.substring(0, lastSlash);
    }

    private static String directoryPath(String path) {
        if (path == null || path.isEmpty()) return "/proc";
        if (path.endsWith("/")) return path.substring(0, path.length() - 1);
        int lastSlash = path.lastIndexOf('/');
        return lastSlash <= 0 ? path : path.substring(0, lastSlash);
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\\"'\\\"'") + "'";
    }

    private static String value(String value) {
        return value == null || value.isEmpty() ? UNAVAILABLE : value;
    }

    private static int parseInt(String value) {
        try { return Integer.parseInt(value); } catch (Throwable ignored) { return -1; }
    }

    private static long parseLong(String value) {
        try { return (long) Double.parseDouble(value); } catch (Throwable ignored) { return 0L; }
    }

    private static String formatRuntime(long uptimeSeconds, long startTicks, long hz) {
        if (uptimeSeconds <= 0L || startTicks <= 0L || hz <= 0L) return UNAVAILABLE;
        long seconds = Math.max(0L, uptimeSeconds - startTicks / hz);
        return (seconds / 3600L) + "h " + (seconds % 3600L / 60L) + "m";
    }

    public static final class Snapshot {
        private final List<Detail> processes;
        private final boolean rootAvailable;

        Snapshot(List<Detail> processes, boolean rootAvailable) {
            this.processes = Collections.unmodifiableList(new ArrayList<>(processes));
            this.rootAvailable = rootAvailable;
        }

        public List<Detail> getProcesses() { return processes; }
        public Detail getMainProcess() { return processes.isEmpty() ? null : processes.get(0); }
        public boolean isRootAvailable() { return rootAvailable; }
    }

    public static final class Detail {
        private final int pid;
        private final String ppid, state, threads, rssKb, swapKb, oomAdj, commandLine, cgroup, freezePath, runtime;
        private final boolean frozen;

        Detail(int pid, String ppid, String state, String threads, String rssKb, String swapKb, String oomAdj, String commandLine, String cgroup, String freezePath, String runtime, boolean frozen) {
            this.pid = pid; this.ppid = ppid; this.state = state; this.threads = threads; this.rssKb = rssKb; this.swapKb = swapKb;
            this.oomAdj = oomAdj; this.commandLine = commandLine; this.cgroup = cgroup; this.freezePath = freezePath; this.runtime = runtime; this.frozen = frozen;
        }

        public int getPid() { return pid; } public String getPpid() { return ppid; } public String getState() { return state; }
        public String getThreads() { return threads; } public String getRssKb() { return rssKb; } public String getSwapKb() { return swapKb; }
        public String getOomAdj() { return oomAdj; } public String getCommandLine() { return commandLine; } public String getCgroup() { return cgroup; }
        public String getFreezePath() { return freezePath; } public String getRuntime() { return runtime; } public boolean isFrozen() { return frozen; }
    }

    public static final class Directory {
        private final String path; private final List<PathEntry> entries; private final boolean available;
        Directory(String path, List<PathEntry> entries, boolean available) { this.path = path; this.entries = Collections.unmodifiableList(new ArrayList<>(entries)); this.available = available; }
        public String getPath() { return path; } public List<PathEntry> getEntries() { return entries; } public boolean isAvailable() { return available; }
    }

    public static final class PathEntry {
        private final String name, path; private final boolean directory;
        PathEntry(String name, String path, boolean directory) { this.name = name; this.path = path; this.directory = directory; }
        public String getName() { return name; } public String getPath() { return path; } public boolean isDirectory() { return directory; }
    }
}
