package nep.timeline.cfreezer.hook.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.log.Log;

/**
 * Timing guard for the few hooks that run on a system-server critical path.
 *
 * <p>A hook that blocks cannot crash anything -- which is exactly why a stall there is invisible:
 * the application shows a white screen and no freezer record exists to explain it. These hooks run
 * while AMS holds its own locks, so anything that can wait (a PackageManager call, a procfs read
 * under memory pressure) must be visible before it is blamed on something else.
 */
public final class HookLatencyWatchdog {
    /** Long enough to be a real stall, short enough that a normal hook never trips it. */
    private static final long SLOW_MS = 120L;
    private static final long LOG_INTERVAL_MS = 60_000L;
    private static final Map<String, Long> LAST_LOG = new ConcurrentHashMap<>();

    private HookLatencyWatchdog() {
    }

    public static long begin() {
        return android.os.SystemClock.elapsedRealtime();
    }

    public static void end(String name, long startedAt) {
        long cost = android.os.SystemClock.elapsedRealtime() - startedAt;
        if (cost < SLOW_MS) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        Long last = LAST_LOG.get(name);
        if (last != null && now - last < LOG_INTERVAL_MS) {
            return;
        }
        LAST_LOG.put(name, now);
        try {
            Log.w("慢钩子 -> " + name + " cost=" + cost + "ms");
        } catch (Throwable ignored) {
            // Called from a hook's finally block: it must never be the thing that throws.
        }
    }
}
