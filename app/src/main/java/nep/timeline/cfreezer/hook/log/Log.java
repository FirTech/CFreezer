package nep.timeline.cfreezer.hook.log;

import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.XposedBridge;
import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.hook.utils.RWUtils;

public class Log {
    private final static SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.JAPAN);
    private final static File currentLog = new File(GlobalVars.LOG_DIR, "current.log");
    private final static CoreLogDeduplicator DEDUPLICATOR = new CoreLogDeduplicator(2_000L, 256);
    private static final long ROUTINE_STATE_LOG_DEDUP_MS = 30_000L;

    static {
        try {
            i("设备 Android SDK: " + Build.VERSION.SDK_INT);
        } catch (Throwable ignored) {
        }
    }

    public static void d(String msg) {
        execute(LogLanguage.DEBUG, msg);
    }

    public static void d(String msg, Throwable throwable) {
        d(msg + " 失败: " + throwable.getMessage());
    }

    public static void i(String msg) {
        execute(LogLanguage.INFO, msg);
    }

    public static void w(String msg) {
        execute(LogLanguage.WARN, msg);
    }

    public static void w(String msg, Throwable throwable) {
        w(msg + " 失败: " + throwable.getMessage());
    }

    public static void e(String msg) {
        execute(LogLanguage.ERROR, msg);
    }

    public static void e(String msg, Throwable throwable) {
        e(msg + " 失败: " + throwable.getMessage());
    }

    public static void execute(int level, String msg) {
        GlobalSettings settings = GlobalVars.globalSettings;
        int languageMode = settings == null ? 1 : settings.logLanguageMode;
        execute(LogLanguage.level(languageMode, level), msg);
    }

    public static void execute(String level, String msg) {
        if (!shouldWrite(level))
            return;

        String dedupeKey = dedupeKey(msg);
        if (!DEDUPLICATOR.shouldLog(dedupeKey, android.os.SystemClock.elapsedRealtime(), dedupeWindowMs(msg)))
            return;

        // One sink per mode, both off the caller thread. The Xposed write is a cross-process
        // call and these callers sit on system_server hot paths (activity switches, binder
        // events), so it must never run inline. Formatting also moves onto the single log
        // thread, which keeps the shared SimpleDateFormat single-threaded.
        long timestamp = System.currentTimeMillis();
        if (shouldWriteToXposed()) {
            Handlers.log.post(() -> xposedLog(CFreezerLogFormatter.formatXposedLine(
                    simpleDateFormat.format(new Date(timestamp)), level, msg)));
            return;
        }
        if (shouldWriteToFile()) {
            Handlers.log.post(() -> fileLog(simpleDateFormat.format(new Date(timestamp))
                    + " " + level.toUpperCase(Locale.ROOT) + " -> " + msg));
        }
    }

    /**
     * Set when this process has no XposedBridge on its classpath.
     *
     * <p>The manager application is a normal app: LSPosed never injects XposedBridge into it. With
     * "framework" selected in the log settings it still tried to write there and died with
     * {@code NoClassDefFoundError: de.robv.android.xposed.XposedBridge} on the log thread, which
     * surfaced as the "internal error" banner on the home page. Fall back to the journal instead.
     */
    private static volatile boolean xposedSinkUnavailable = false;

    public static void xposedLog(String msg) {
        if (xposedSinkUnavailable) {
            return;
        }
        try {
            XposedBridge.log(msg);
        } catch (Throwable throwable) {
            xposedSinkUnavailable = true;
            try {
                RWUtils.writeStringToFile(currentLog, msg, true);
            } catch (IOException ignored) {
            }
        }
    }

    public static boolean shouldWrite(String level) {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings != null && settings.logPrintMode == 2)
            return false;
        return !isDebugLevel(level) || (settings != null && settings.logLevelMode == 1);
    }

    private static boolean isDebugLevel(String level) {
        return "DEBUG".equals(level) || "调试".equals(level) || "デバッグ".equals(level);
    }

    /**
     * Freeze/thaw results are lifecycle events and must remain individually visible.  The
     * repeated lines are instead state reports emitted on every retry while an app remains
     * protected, exempt, or inside the boot guard.
     */
    private static long dedupeWindowMs(String msg) {
        if (msg == null) {
            return 2_000L;
        }
        return msg.contains("豁免冻结")
                || msg.contains("延迟冻结")
                || msg.contains("启动保护")
                || msg.contains("外部解冻校正")
                ? ROUTINE_STATE_LOG_DEDUP_MS
                : 2_000L;
    }

    private static String dedupeKey(String msg) {
        if (msg == null) {
            return "";
        }
        if (dedupeWindowMs(msg) == ROUTINE_STATE_LOG_DEDUP_MS) {
            return msg
                    .replaceAll("保持=\\d+ms", "保持=<interval>")
                    .replaceAll("\\d+ms", "<interval>");
        }
        return msg;
    }

    public static boolean shouldWriteToXposed() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.logPrintMode == 0 && !xposedSinkUnavailable;
    }

    /**
     * Whether the module journal (current.log) is the selected sink. Single-sink semantics:
     * framework mode writes to LSPosed only, file mode writes to the journal only, close mode
     * writes nothing. The UI log page reads the journal, so file mode remains fully readable.
     */
    public static boolean shouldWriteToFile() {
        GlobalSettings settings = GlobalVars.globalSettings;
        // Framework mode falls back to the journal in processes without XposedBridge (the manager).
        return settings == null || settings.logPrintMode == 1 || xposedSinkUnavailable;
    }

    public static void fileLog(String msg) {
        try {
            RWUtils.writeStringToFile(currentLog, msg, true);
        } catch (IOException e) {
            if (!xposedSinkUnavailable) {
                xposedLog("Log write failed: " + e.getMessage() + " msg: " + msg);
            }
        }
    }
}
