package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

import nep.timeline.cfreezer.shared.binders.DataInterface;
import nep.timeline.cfreezer.BuildConfig;
import nep.timeline.cfreezer.GlobalVars;

public class LocalDataBinder extends DataInterface.Stub {
    private final Context context;

    public LocalDataBinder(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public String get(String name) throws RemoteException {
        if (name == null) {
            return "";
        }
        if (name.startsWith("VERIFICATION->")) {
            return "false";
        }
        switch (name) {
            case "Refresh_Config":
                try {
                    nep.timeline.cfreezer.hook.configs.ConfigManager.readConfig();
                    return "DONE";
                } catch (Throwable failure) {
                    android.util.Log.w("CFreezerConfig", "配置刷新失败", failure);
                    return "FAILED";
                }
            case "Version":
                return BuildConfig.VERSION_NAME;
            case "Hook_Type":
                return "Cirno Xposed Core";
            case "Xposed_API_Version_Code":
                if (nep.timeline.cfreezer.hook.GlobalVars.XposedVersion > 0) {
                    return Integer.toString(nep.timeline.cfreezer.hook.GlobalVars.XposedVersion);
                }
                String markerVersion = parseXposedMarkerValue(readXposedActiveMarker(), "version");
                return markerVersion.isEmpty() ? "Unknown" : markerVersion;
            case "Tombstone_Xposed_Status":
                return isXposedActive() ? "Active" : "Not active";
            case "Tombstone_Root_Status":
                // Own tokens rather than Available/Unavailable: "root 可用" reads like a capability
                // while the row means "the root grant is present", which is what 已授权 says.
                return RootCommandExecutor.isRootAvailable() ? "Authorized" : "Unauthorized";
            case "Tombstone_Config_Status":
                return shellSuccess("test -d " + LocalFileBinder.quote(GlobalVars.CONFIG_DIR))
                        ? "Ready: " + GlobalVars.CONFIG_DIR
                        : "Missing: " + GlobalVars.CONFIG_DIR;
            case "Tombstone_ReKernel_Status":
                // Both shapes count as present: the original module publishes /proc/rekernel, and
                // ReKernel-X only registers a generic-netlink family (which the shell cannot see).
                // The page prefers the core's capability snapshot for this row; this is the fallback.
                return shellSuccess("test -d /proc/rekernel || test -d /sys/module/rekernel_x")
                        ? "Available"
                        : "Unavailable";
            case "Tombstone_Cgroup_Freeze_Status":
                return hasLocalCgroupFreezeFile(android.os.Process.myUid(), android.os.Process.myPid())
                        || shellSuccess(buildCgroupFreezeProbeCommand(android.os.Process.myUid()))
                        ? "Available"
                        : "Unavailable";
            case "Tombstone_Last_Error":
                return readLastCoreError();
            case "Re_Kernel_Status":
            case "Nk_Binder_Status":
                return "IDLE";
            case "WARNING_COUNT":
                return Integer.toString(countLogLevelLines(false, false));
            case "ERROR_COUNT":
                return Integer.toString(countLogLevelLines(true, true));
            case "Package_Name":
                return context.getPackageName();
            default:
                return "";
        }
    }

    private static boolean shellSuccess(String command) {
        try {
            return RootCommandExecutor.runQuiet(command).isSuccess();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isXposedActive() {
        return CoreActivation.isActive(context);
    }

    private static String readXposedActiveMarker() {
        return CoreActivation.readXposedActiveMarker();
    }

    static String parseXposedMarkerValue(String marker, String key) {
        return CoreActivation.parseXposedMarkerValue(marker, key);
    }

    /**
     * Returns the level field of a timestamped core log line, or null when the line has none.
     *
     * <p>Core lines look like {@code 2026-10-11 20:19:10 警告 -> ...}; the level is the token
     * between the timestamp and the first " -> ". Only that token decides the severity. Matching
     * on message content misfires: a WARN line whose message contains
     * "UnsupportedOperationException" must not be counted as an error.
     *
     * <p>Manager-side operations carry a timestamp but not a level token
     * ({@code 2026-10-22 14:05:33 CFreezer -> 系统 -> ...}), so the token before the arrow is
     * "Freezer" and the line is counted as neither warning nor error. Their severity is the
     * manager's own concern; the journal only keeps them for display.
     */
    static String logLevelToken(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.length() < 20) {
            return null;
        }
        if (!Character.isDigit(trimmed.charAt(0)) || trimmed.charAt(4) != '-' || trimmed.charAt(10) != ' ') {
            return null;
        }
        int arrow = trimmed.indexOf(" -> ");
        if (arrow < 0) {
            return null;
        }
        String afterTimestamp = trimmed.substring(20, arrow).trim();
        if (afterTimestamp.isEmpty() || afterTimestamp.indexOf(' ') >= 0) {
            return null;
        }
        return afterTimestamp;
    }

    static boolean isErrorLevelLine(String line) {
        String level = logLevelToken(line);
        return level != null && isErrorLevel(level);
    }

    static boolean isWarningLevelLine(String line) {
        String level = logLevelToken(line);
        return level != null && isWarningLevel(level);
    }

    static boolean isErrorLevel(String level) {
        return "错误".equals(level) || "ERROR".equalsIgnoreCase(level) || "エラー".equals(level);
    }

    static boolean isWarningLevel(String level) {
        return "警告".equals(level) || "WARN".equalsIgnoreCase(level) || "WARNING".equalsIgnoreCase(level);
    }

    static String buildCgroupFreezeProbeCommand(int uid) {
        return "test -f /sys/fs/cgroup/apps/cgroup.freeze "
                + "|| test -f /sys/fs/cgroup/apps/uid_" + uid + "/cgroup.freeze "
                + "|| test -f /sys/fs/cgroup/system/cgroup.freeze "
                + "|| test -f /sys/fs/cgroup/system/uid_" + uid + "/cgroup.freeze "
                + "|| test -f /sys/fs/cgroup/cgroup.freeze "
                + "|| test -f /sys/fs/cgroup/uid_" + uid + "/cgroup.freeze "
                + "|| ls /sys/fs/cgroup/apps/uid_" + uid + "/pid_*/cgroup.freeze >/dev/null 2>&1 "
                + "|| ls /sys/fs/cgroup/system/uid_" + uid + "/pid_*/cgroup.freeze >/dev/null 2>&1 "
                + "|| ls /sys/fs/cgroup/uid_" + uid + "/pid_*/cgroup.freeze >/dev/null 2>&1 "
                + "|| find /sys/fs/cgroup/apps/uid_" + uid + " /sys/fs/cgroup/system/uid_" + uid + " /sys/fs/cgroup/uid_" + uid + " "
                + "-maxdepth 2 -name cgroup.freeze -type f -print -quit 2>/dev/null | grep -q . "
                + "|| test -d /sys/fs/cgroup/freezer || test -d /dev/freezer || test -d /acct";
    }

    static List<String> buildCgroupFreezeProbePaths(int uid, int pid) {
        List<String> paths = new ArrayList<>();
        for (String root : new String[]{"/sys/fs/cgroup/apps", "/sys/fs/cgroup/system", "/sys/fs/cgroup"}) {
            paths.add(root + "/cgroup.freeze");
            paths.add(root + "/uid_" + uid + "/cgroup.freeze");
            paths.add(root + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze");
        }
        return paths;
    }

    private static boolean hasLocalCgroupFreezeFile(int uid, int pid) {
        // An unprivileged UI probe only produces SELinux denials. The root-backed
        // command below is the authoritative check for the same paths.
        return false;
    }

    private static String readLastCoreError() {
        try {
            List<String> lines = RootCommandExecutor.runQuiet("tail -n 120 " + LocalFileBinder.quote(GlobalVars.CONFIG_DIR + "/log/current.log") + " 2>/dev/null")
                    .getOut();
            for (int i = lines.size() - 1; i >= 0; i--) {
                String line = lines.get(i);
                if (isOptionalEnvironmentLine(line)) {
                    continue;
                }
                if (isErrorLevelLine(line)) {
                    return line;
                }
            }
            return "None";
        } catch (Throwable ignored) {
            return "Unavailable";
        }
    }

    private static int countLogLevelLines(boolean errors, boolean excludeOptionalEnvironment) {
        try {
            List<String> lines = RootCommandExecutor.runQuiet("tail -n 500 " + LocalFileBinder.quote(GlobalVars.CONFIG_DIR + "/log/current.log") + " 2>/dev/null")
                    .getOut();
            int count = 0;
            for (String line : lines) {
                if (excludeOptionalEnvironment && isOptionalEnvironmentLine(line)) {
                    continue;
                }
                if (errors ? isErrorLevelLine(line) : isWarningLevelLine(line)) {
                    count++;
                }
            }
            return count;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean isOptionalEnvironmentLine(String line) {
        String lower = line.toLowerCase();
        return lower.contains("rekernel") || lower.contains("nkbinder") || line.contains("/proc/rekernel");
    }
}
