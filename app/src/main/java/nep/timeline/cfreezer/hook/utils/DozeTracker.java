package nep.timeline.cfreezer.hook.utils;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.SystemMonitorSnapshot;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator;
import nep.timeline.cfreezer.shared.util.DozeStatsSnapshot;
import nep.timeline.cfreezer.shared.util.OuterInstance;

/**
 * Measures Doze inside system_server and publishes it for the manager UI.
 *
 * <p>Why here and not in the UI: the manager process is stopped when the screen goes off, which is
 * exactly when the device really dozes. A UI-side sampler can therefore only ever observe the
 * minutes the user spends looking at the card -- and, with the module's own {@code force-idle} in
 * effect, those minutes look like Doze. That is how "打盹时长" came to grow while the phone was in
 * use. system_server is alive across the whole session, so it can observe both the real screen-off
 * sessions and the forced ones, and keep them apart.
 *
 * <p>The tracker samples every couple of seconds. It is not purely event driven because the OEM's
 * {@code DeviceIdleController} method shapes vary between ROMs and a wrong hook silently yields no
 * data at all. Sampling is made accurate by attributing each interval to the state that was in
 * effect when it began: a tick that arrives after the device suspended for an hour credits that hour
 * to the parked state, so a lost wakeup costs nothing.
 *
 * <p>The result is written to {@link DozeStatsSnapshot#SETTINGS_KEY}; the UI only renders it.
 */
public final class DozeTracker {
    private static final long TICK_MS = 2000L;
    private static final long PERSIST_INTERVAL_MS = 10_000L;
    private static final int MAX_APP_ROWS = 64;
    private static final String SESSION_ID = UUID.randomUUID().toString();

    private static final DozeIntervalAccumulator accumulator = new DozeIntervalAccumulator();
    private static final long ATTACH_RETRY_MS = 30_000L;
    private static final String DEVICEIDLE_SERVICE = "deviceidle";
    private static volatile boolean started;
    private static volatile boolean attachFailureLogged;
    private static volatile boolean attachedLogged;
    private static ClassLoader hookClassLoader;
    private static long lastAttachAttempt = -1L;
    private static long lastPersistAt = -1L;
    private static String lastWritten = "";

    private DozeTracker() {
    }

    /** Starts sampling. Idempotent; safe to call from the deferred hook stage. */
    public static synchronized void start(ClassLoader classLoader) {
        if (started) {
            return;
        }
        started = true;
        hookClassLoader = classLoader;
        attachController(classLoader);
        Handlers.doze.postDelayed(tick, TICK_MS);
    }

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                sampleOnce();
            } catch (Throwable throwable) {
                Log.w("Doze 采样失败: " + throwable.getClass().getSimpleName());
            } finally {
                Handlers.doze.postDelayed(this, TICK_MS);
            }
        }
    };

    private static void attachController(ClassLoader classLoader) {
        lastAttachAttempt = SystemClock.elapsedRealtime();
        try {
            Object binder = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.os.ServiceManager", classLoader),
                    "getService", DEVICEIDLE_SERVICE);
            if (binder == null) {
                logAttachFailure("DeviceIdle 服务尚未发布");
                return;
            }
            Object controller = OuterInstance.of(binder);
            if (controller == null) {
                logAttachFailure("Binder 没有外部实例");
                return;
            }
            // Only accept an object that actually carries the state fields; reading them later is
            // what the whole tracker depends on, and a wrong candidate would silently degrade to
            // the public flag for the rest of the session.
            Class<?> type = controller.getClass();
            if (OuterInstance.declaredField(type, "mState") == null
                    || OuterInstance.declaredField(type, "mLightState") == null) {
                logAttachFailure("控制器缺少状态字段");
                return;
            }
            DozeController.attachController(controller);
            if (!attachedLogged) {
                attachedLogged = true;
                Log.i("Doze 统计：已挂接 " + type.getName());
            }
            // The force cannot be applied before the controller is attached (and exec cannot do it
            // either), so re-arm it now instead of waiting for the next screen event.
            DozeController.onScreenStateChanged();
        } catch (Throwable throwable) {
            logAttachFailure(throwable.getClass().getSimpleName());
        }
    }

    /**
     * Logs the first attach failure only. The attach is retried every {@link #ATTACH_RETRY_MS}, and
     * repeating the reason on each retry filled the journal with one identical line every 30 seconds.
     */
    private static void logAttachFailure(String reason) {
        if (attachFailureLogged) {
            return;
        }
        attachFailureLogged = true;
        Log.w("Doze 统计：挂接控制器失败（" + reason + "），改用系统公开状态");
    }

    /**
     * Samples immediately instead of waiting for the next tick.
     *
     * <p>Screen and charger broadcasts call this: without it, the first observation after the screen
     * turns on can arrive one tick late and credit those seconds to the previous (screen-off) state,
     * which shows up as "natural Doze" growing after the phone is already in use. The periodic tick
     * remains the source of truth for durations; this only tightens the boundaries.
     */
    public static void sampleNow() {
        if (!started) {
            return;
        }
        Handlers.doze.post(DozeTracker::sampleOnce);
    }

    private static void sampleOnce() {
        Context context = ActivityManagerService.getContext();
        if (context == null) {
            return;
        }
        // DeviceIdleController may not exist yet on a very early boot; retry occasionally instead of
        // degrading to the public flag for the whole session.
        if (!DozeController.hasController() && hookClassLoader != null
                && SystemClock.elapsedRealtime() - lastAttachAttempt > ATTACH_RETRY_MS) {
            attachController(hookClassLoader);
        }
        DozeController.DeviceIdleState state = DozeController.readState(context);
        DozeIntervalAccumulator.Kind previous = accumulator.kind();
        accumulator.update(SystemClock.elapsedRealtime(), state.kind(),
                SystemMonitorSnapshot.fullyFrozenKeys());
        // A state change must reach the UI immediately; the periodic write covers duration growth.
        persistIfNeeded(context, state.kind() != previous);
    }

    private static void persistIfNeeded(Context context, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && lastPersistAt >= 0L && now - lastPersistAt < PERSIST_INTERVAL_MS) {
            return;
        }
        String encoded = snapshot().encode();
        if (encoded.equals(lastWritten)) {
            return;
        }
        try {
            Settings.Global.putString(
                    context.getContentResolver(), DozeStatsSnapshot.SETTINGS_KEY, encoded);
            lastWritten = encoded;
            lastPersistAt = now;
        } catch (Throwable throwable) {
            Log.w("Doze 统计写入失败: " + throwable.getClass().getSimpleName());
        }
    }

    private static DozeStatsSnapshot snapshot() {
        Map<String, Long> apps = new LinkedHashMap<>();
        for (Map.Entry<String, Long> row : accumulator.rankedApps()) {
            if (apps.size() >= MAX_APP_ROWS) {
                break;
            }
            apps.put(row.getKey(), row.getValue());
        }
        return new DozeStatsSnapshot(
                SESSION_ID,
                accumulator.naturalDeepMs(),
                accumulator.forcedDeepMs(),
                accumulator.lightMs(),
                accumulator.naturalEntries(),
                accumulator.forcedEntries(),
                accumulator.lastEventMs(),
                accumulator.stateCode(),
                accumulator.lastEvent(),
                apps);
    }
}
