package nep.timeline.cfreezer.shared.local;

import android.util.Log;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public final class OperationLogger {
    private static final String TAG = "FreezerOperation";
    private static final String CURRENT_LOG = GlobalVars.CONFIG_DIR + "/log/current.log";
    /**
     * The journal timestamps every line so the log page can show when an operation happened. The
     * core writes this format itself; manager-side operations (settings changes, manual freezes)
     * used to be written without one, which made their lines in the page undateable.
     */
    private static final DateTimeFormatter FILE_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
    private static final Object FILE_LOG_LOCK = new Object();
    private static final int MAX_BUFFERED_LINES = 12;
    private static final long FILE_FLUSH_DELAY_MS = 1500L;
    private static final long DUPLICATE_LOG_WINDOW_MS = 10_000L;
    private static final int MAX_RECENT_MESSAGES = 64;
    private static final ScheduledExecutorService FILE_LOG_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "Freezer-OperationLog");
        thread.setDaemon(true);
        return thread;
    });
    private static final List<String> pendingFileLogs = new ArrayList<>();
    private static final Map<String, Long> recentMessages = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_RECENT_MESSAGES;
        }
    };
    private static ScheduledFuture<?> scheduledFlush;
    private static volatile Sink testSink;

    private OperationLogger() {
    }

    interface Sink {
        void log(String level, String message);
    }

    static void setSinkForTests(Sink sink) {
        testSink = sink;
        flushPendingFileLogs();
    }

    static String format(String level, String action, String target, String detail) {
        return CFreezerLogFormatter.formatOperation(level, action, target, detail);
    }

    public static void info(String action, String target, String detail) {
        write("INFO", format("INFO", action, target, detail));
    }

    public static void warn(String action, String target, String detail) {
        write("WARN", format("WARN", action, target, detail));
    }

    public static void error(String action, String target, String detail) {
        write("ERROR", format("ERROR", action, target, detail));
    }

    private static void write(String level, String message) {
        if (message == null || message.isEmpty()) {
            return;
        }
        Sink sink = testSink;
        if (sink != null) {
            sink.log(level, message);
            return;
        }
        if (isLogDisabled() || isDuplicate(message)) {
            return;
        }

        switch (level) {
            case "ERROR" -> Log.e(TAG, message);
            case "WARN" -> Log.w(TAG, message);
            default -> Log.i(TAG, message);
        }
        // One sink per mode, and the Xposed write is a cross-process call: run it on the log
        // executor instead of the caller (UI event / binder threads).
        if (shouldWriteToXposed()) {
            FILE_LOG_EXECUTOR.execute(() -> writeToXposed(message));
            return;
        }
        if (shouldWriteToFile()) {
            writeToCurrentLog(message);
        }
    }

    /** Framework sink only in framework mode; the module journal covers file mode. */
    static boolean shouldWriteToXposed() {
        return GlobalVars.globalSettings != null && GlobalVars.globalSettings.logPrintMode == 0;
    }

    private static boolean writeToXposed(String message) {
        try {
            Class<?> xposedBridge = Class.forName("de.robv.android.xposed.XposedBridge");
            Method logMethod = xposedBridge.getMethod("log", String.class);
            logMethod.invoke(null, message);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Single-sink semantics: the module journal is the file mode target, nothing else. */
    static boolean shouldWriteToFile() {
        return GlobalVars.globalSettings == null || GlobalVars.globalSettings.logPrintMode == 1;
    }

    private static boolean isLogDisabled() {
        return GlobalVars.globalSettings != null && GlobalVars.globalSettings.logPrintMode == 2;
    }

    private static boolean isDuplicate(String message) {
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (recentMessages) {
            Long last = recentMessages.get(message);
            recentMessages.put(message, now);
            return last != null && now - last < DUPLICATE_LOG_WINDOW_MS;
        }
    }

    private static void writeToCurrentLog(String message) {
        if (message == null || message.isEmpty()) {
            return;
        }
        boolean flushNow;
        synchronized (FILE_LOG_LOCK) {
            pendingFileLogs.add(stamp(System.currentTimeMillis()) + " " + normalize(message));
            flushNow = pendingFileLogs.size() >= MAX_BUFFERED_LINES;
            if (!flushNow && (scheduledFlush == null || scheduledFlush.isDone())) {
                scheduledFlush = FILE_LOG_EXECUTOR.schedule(OperationLogger::flushPendingFileLogs, FILE_FLUSH_DELAY_MS, TimeUnit.MILLISECONDS);
            }
        }
        if (flushNow) {
            flushPendingFileLogs();
        }
    }

    /**
     * Formats the journal's leading timestamp. Taken when the line is queued, not when the batch is
     * flushed: the flush can trail the event by up to {@link #FILE_FLUSH_DELAY_MS}, and a line whose
     * time is the write time would misdate the operation.
     */
    static String stamp(long epochMillis) {
        return FILE_TIMESTAMP.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()));
    }

    static String buildAppendCurrentLogCommand(String message) {
        String normalized = normalize(message);
        return buildAppendCurrentLogCommand(java.util.Collections.singletonList(normalized));
    }

    static String buildAppendCurrentLogCommand(List<String> messages) {
        StringBuilder command = new StringBuilder();
        command.append("mkdir -p ").append(LocalFileBinder.quote(GlobalVars.CONFIG_DIR + "/log"));
        command.append(" && { ");
        for (String message : messages) {
            command.append("printf '%s\\n' ").append(LocalFileBinder.quote(normalize(message))).append("; ");
        }
        command.append("} >> ").append(LocalFileBinder.quote(CURRENT_LOG));
        return command.toString();
    }

    static void writeToCurrentLogForTests(String message) {
        writeToCurrentLog(message);
    }

    static void flushForTests() {
        flushPendingFileLogs();
    }

    private static void flushPendingFileLogs() {
        List<String> batch;
        synchronized (FILE_LOG_LOCK) {
            if (scheduledFlush != null) {
                scheduledFlush.cancel(false);
                scheduledFlush = null;
            }
            if (pendingFileLogs.isEmpty()) {
                return;
            }
            batch = new ArrayList<>(pendingFileLogs);
            pendingFileLogs.clear();
        }
        RootCommandExecutor.runQuiet(buildAppendCurrentLogCommand(batch));
    }

    private static String normalize(String message) {
        return message == null ? "" : message.replace('\r', ' ').replace('\n', ' ');
    }
}
