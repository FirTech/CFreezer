package nep.timeline.cfreezer.hook.utils;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.List;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

/**
 * The platform's own answer to "is this process on screen right now", and the reason it is read
 * from the framework rather than from {@code /proc/<pid>/oom_score_adj}.
 *
 * <p>The {@code /proc} value is what keep-alive tools rewrite: pinning an application to adj 0
 * makes LMKD leave it alone. Reading that value as "on screen" -- which the first version of this
 * class did -- meant such an application was never frozen, and a freeze that had just been applied
 * was rolled back immediately. The framework's ProcessRecord keeps the adj it computed itself and
 * those tools do not touch it, so a genuinely top application and a pinned background one remain
 * distinguishable.
 */
public final class ForegroundPriority {
    /** {@code ProcessList.FOREGROUND_APP_ADJ}: the process holds the top-application slot. */
    private static final int TOP_APP_ADJ = 0;
    private static final String[] STATE_FIELDS = {"mState", "state"};
    private static final String[] ADJ_FIELDS = {"mCurAdj", "curAdj", "mSetAdj"};

    public enum Priority { TOP, BACKGROUND, UNKNOWN }

    private ForegroundPriority() {
    }

    /**
     * Priority from the framework's own OOM computation. {@link Priority#UNKNOWN} means the field
     * layout could not be read on this build; the caller decides whether to fall back to /proc.
     */
    public static Priority priorityOf(List<ProcessRecord> processes) {
        boolean readAny = false;
        boolean anyTop = false;
        if (processes != null) {
            for (ProcessRecord process : processes) {
                if (process == null || process.isDeathProcess()) {
                    continue;
                }
                Integer adj = computedAdj(process);
                if (adj == null) {
                    continue;
                }
                readAny = true;
                if (adj == TOP_APP_ADJ) {
                    anyTop = true;
                }
            }
        }
        return decide(anyTop, readAny);
    }

    /** The decision in {@link #priorityOf}, without the reflection, pinned by a unit test. */
    static Priority decide(boolean anyTop, boolean readAny) {
        if (anyTop) {
            return Priority.TOP;
        }
        return readAny ? Priority.BACKGROUND : Priority.UNKNOWN;
    }

    /**
     * True when /proc says top while the framework says background: another tool pinned the
     * application's adj. Freezing is a pause, not a kill, so the pin does not stop the freeze; the
     * callers only use this to leave a diagnosable line instead of silently honouring it.
     */
    public static boolean hasExternalKeepAlivePin(List<ProcessRecord> processes) {
        if (processes == null) {
            return false;
        }
        for (ProcessRecord process : processes) {
            if (process == null || process.isDeathProcess()) {
                continue;
            }
            Integer computed = computedAdj(process);
            if (computed == null || computed == TOP_APP_ADJ) {
                continue;
            }
            if (readProcAdj(process.getPid()) == TOP_APP_ADJ) {
                return true;
            }
        }
        return false;
    }

    /** The /proc fallback, used only while the launch window is open. */
    public static boolean procSaysTop(List<ProcessRecord> processes) {
        if (processes == null) {
            return false;
        }
        for (ProcessRecord process : processes) {
            if (process == null || process.isDeathProcess()) {
                continue;
            }
            if (readProcAdj(process.getPid()) == TOP_APP_ADJ) {
                return true;
            }
        }
        return false;
    }

    private static Integer computedAdj(ProcessRecord process) {
        Object systemRecord = process.getSystemInstance();
        if (systemRecord == null) {
            return null;
        }
        Object state = objectField(systemRecord, STATE_FIELDS);
        if (state == null) {
            return null;
        }
        for (String name : ADJ_FIELDS) {
            try {
                return XposedHelpers.getIntField(state, name);
            } catch (Throwable ignored) {
                // Try the next known layout.
            }
        }
        return null;
    }

    private static Object objectField(Object target, String[] names) {
        for (String name : names) {
            try {
                Object value = XposedHelpers.getObjectField(target, name);
                if (value != null) {
                    return value;
                }
            } catch (Throwable ignored) {
                // Try the next known layout.
            }
        }
        return null;
    }

    private static int readProcAdj(int pid) {
        if (pid <= 0) {
            return -1;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/oom_score_adj"))) {
            String line = reader.readLine();
            return line == null ? -1 : Integer.parseInt(line.trim());
        } catch (Throwable ignored) {
            return -1;
        }
    }
}
