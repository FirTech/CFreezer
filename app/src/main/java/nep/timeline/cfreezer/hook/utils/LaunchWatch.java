package nep.timeline.cfreezer.hook.utils;

import android.os.SystemClock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;

/**
 * Records launches that never reach {@code ACTIVITY_RESUMED}.
 *
 * <p>An application that shows a white screen and never becomes usable leaves almost nothing
 * behind: its process may already be gone, and the user cannot open a terminal on a device stuck
 * behind that transition. The two events that bracket the failure are cheap and synchronous, so
 * the module remembers the launch and writes one line when the resume never arrives.
 */
public final class LaunchWatch {
    /** Long enough that a slow-but-real cold start is not reported. */
    private static final long PENDING_WARN_MS = 8_000L;

    private static final Map<String, Long> PENDING = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST_WARN = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean scheduled = new java.util.concurrent.atomic.AtomicBoolean();

    private LaunchWatch() {
    }

    public static void markLaunch(String packageName, int userId) {
        if (packageName == null) {
            return;
        }
        PENDING.put(key(packageName, userId), SystemClock.elapsedRealtime());
        schedule(PENDING_WARN_MS);
    }

    public static void markResumed(String packageName, int userId) {
        if (packageName == null) {
            return;
        }
        PENDING.remove(key(packageName, userId));
    }

    private static String key(String packageName, int userId) {
        return packageName + "#" + userId;
    }

    private static void schedule(long delay) {
        if (scheduled.compareAndSet(false, true) && !Handlers.config.postDelayed(LaunchWatch::sweep, delay))
            scheduled.set(false);
    }

    private static void sweep() {
        try {
            long now = SystemClock.elapsedRealtime();
            for (Map.Entry<String, Long> entry : PENDING.entrySet()) {
                long waited = now - entry.getValue();
                if (waited < PENDING_WARN_MS) {
                    continue;
                }
                if (!PENDING.remove(entry.getKey(), entry.getValue())) continue;
                Long lastWarn = LAST_WARN.get(entry.getKey());
                if (lastWarn != null && now - lastWarn < 60_000L) {
                    continue;
                }
                LAST_WARN.put(entry.getKey(), now);
                // One line per pending launch, then forget it: a second report for the same attempt
                // would only repeat itself.
                Log.w("启动未完成 -> " + entry.getKey() + " 等待=" + (waited / 1000L)
                        + "s 未见 resumed" + frozenState(entry.getKey()));
            }
        } catch (Throwable ignored) {
            // Diagnostics must never break the sweep.
        } finally {
            scheduled.set(false);
            long now = SystemClock.elapsedRealtime();
            long earliest = Long.MAX_VALUE;
            for (long started : PENDING.values()) earliest = Math.min(earliest, started);
            if (earliest != Long.MAX_VALUE) schedule(Math.max(0L, earliest + PENDING_WARN_MS - now));
        }
    }

    private static String frozenState(String key) {
        int separator = key.lastIndexOf('#');
        AppRecord app = AppService.getCached(key.substring(0, separator),
                Integer.parseInt(key.substring(separator + 1)));
        if (app == null)
            return " 应用记录=无";
        return " uid=" + app.getUid() + " 进程数=" + app.getProcessRecords().size()
                + " 账本冻结=" + app.isFrozen() + " UID组冻结=" + FrozenRW.isUidScopeFrozen(app.getUid())
                + " 解冻排队=" + CFreezerHandler.isLaunchRecoveryPending(app);
    }
}
