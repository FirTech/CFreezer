package nep.timeline.cfreezer.hook.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * Identity of a process instance, not of a pid.
 *
 * <p>A pid is recycled the moment its process dies, so a frozen record that only remembers the pid
 * can freeze an unrelated process or keep counting a dead one. {@code /proc/<pid>/stat} field 22
 * ({@code starttime}, in clock ticks since boot) is unique per instance and is the cheapest way to
 * tell "the same process" from "a new process that happens to own this pid".
 */
public final class ProcessIdentity {
    /** Returned when the instance cannot be read; {@code 0} is a real value. */
    public static final long UNKNOWN = -1L;

    private ProcessIdentity() {
    }

    /** Whether the pid currently belongs to a running process at all. */
    public static boolean isAlive(int pid) {
        return pid > 0 && new File("/proc/" + pid).exists();
    }

    /**
     * Field 22 of {@code /proc/<pid>/stat}, or {@code -1} when the pid is gone or unreadable.
     *
     * <p>Zero is a valid starttime (a process started in the first clock tick of the boot), so it
     * cannot double as the "unknown" marker.
     */
    public static long startTime(int pid) {
        if (pid <= 0) {
            return UNKNOWN;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/stat"))) {
            String stat = reader.readLine();
            if (stat == null) {
                return UNKNOWN;
            }
            // The command name is parenthesised and may contain spaces; the numeric fields start
            // after the last ')'. Field 3 is the first one there, so starttime (22) is index 19.
            int close = stat.lastIndexOf(')');
            if (close < 0 || close + 2 >= stat.length()) {
                return UNKNOWN;
            }
            String[] rest = stat.substring(close + 2).split(" ");
            if (rest.length <= 19) {
                return UNKNOWN;
            }
            return Long.parseLong(rest[19]);
        } catch (Throwable ignored) {
            return UNKNOWN;
        }
    }

    /**
     * True when the pid still describes the recorded instance.
     *
     * @param knownStartTime the value recorded earlier, or UNKNOWN when it was never captured
     */
    public static boolean matches(int pid, long knownStartTime) {
        return sameInstance(knownStartTime, startTime(pid));
    }

    static boolean sameInstance(long recorded, long observed) {
        return recorded >= 0 && recorded == observed;
    }
}
