package nep.timeline.cfreezer.hook.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps stale delayed-freeze work away from an application while it is launching. */
public final class LaunchFreezeGuard {
    private static final Map<String, Long> DEADLINES = new ConcurrentHashMap<>();

    private LaunchFreezeGuard() {
    }

    public static void protect(String key, long nowMs, long durationMs) {
        if (key == null || key.isEmpty()) {
            return;
        }
        DEADLINES.put(key, nowMs + Math.max(0L, durationMs));
    }

    /**
     * The key an application is protected under. Kept here so the launch hook can protect an
     * application it has no record for yet: the first launch after an install has no cached
     * AppRecord, and that is exactly the start that must not be frozen mid-way.
     */
    public static String keyFor(String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        return userId == 0 ? packageName : packageName + ":" + userId;
    }

    public static boolean isProtected(String key, long nowMs) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        Long deadline = DEADLINES.get(key);
        if (deadline == null) {
            return false;
        }
        if (nowMs < deadline) {
            return true;
        }
        DEADLINES.remove(key, deadline);
        return false;
    }

    public static long remainingMs(String key, long nowMs) {
        if (key == null || key.isEmpty()) {
            return 0L;
        }
        Long deadline = DEADLINES.get(key);
        if (deadline == null) {
            return 0L;
        }
        long remaining = deadline - nowMs;
        if (remaining > 0L) {
            return remaining;
        }
        DEADLINES.remove(key, deadline);
        return 0L;
    }

    public static void clear(String key) {
        if (key != null) {
            DEADLINES.remove(key);
        }
    }
}
