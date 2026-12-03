package nep.timeline.cfreezer.hook.utils;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.SystemMonitorSnapshot;
import nep.timeline.cfreezer.shared.util.DecisionTimeline;
import nep.timeline.cfreezer.shared.util.FreezeAppStats;
import nep.timeline.cfreezer.shared.util.FreezeDurationStats;
import nep.timeline.cfreezer.shared.util.MonitorReasonSnapshot;
import nep.timeline.cfreezer.shared.util.MonitorProcessSnapshot;

public final class CoreMonitorNotifier {
    private static final long MIN_SNAPSHOT_PERSIST_INTERVAL_MS = 10_000L;
    private static final long SNAPSHOT_RETRY_DELAY_MS = 5_000L;
    /** Returned by {@link #persistDelayMs} when a queued flush is still correct and must be left alone. */
    static final long PERSIST_ALREADY_SCHEDULED = -1L;
    private static volatile long lastSnapshotPersistAt;
    private static volatile Clock clock = SystemClock::elapsedRealtime;
    private static final Map<String, String> activeReasons = new ConcurrentHashMap<>();
    private static Handler handler;
    private static volatile boolean snapshotPersistScheduled;
    private static volatile boolean snapshotRetryScheduled;
    private static volatile boolean systemReady;
    private static int retryAttempts;
    private static final int MAX_PROVIDER_RETRIES = 8;
    private static volatile boolean reconciliationScheduled;
    private static volatile String lastProcessSnapshot = "";
    private static volatile String lastReasonSnapshot = "";

    private CoreMonitorNotifier() {
    }

    public static void onSystemReady() {
        if (systemReady)
            return;
        systemReady = true;
        requestSnapshotPersist();
        scheduleReconciliation();
    }

    public static void notifyChanged(String reason) {
        requestSnapshotPersist();
    }

    public static void notifyAppStateChanged(AppRecord appRecord, String event) {
        if (appRecord != null && ("thaw".equals(event) || "recovery_thaw".equals(event)
                || "framework_thaw_verified".equals(event) || "manual_thaw".equals(event)))
            BroadcastTrace.thawed(appRecord.getUid());
        if (appRecord == null) {
            notifyChanged(event);
            return;
        }

        publishAppReason(appRecord, CFreezerService.monitorReasonCode(appRecord));
    }

    public static void publishAppReason(AppRecord appRecord, String activeReason) {
        String key = MonitorReasonSnapshot.key(appRecord.getPackageName(), appRecord.getUserId());
        if (activeReason == null) {
            activeReasons.remove(key);
        } else {
            activeReasons.put(key, activeReason);
        }
        SystemMonitorSnapshot.onApplicationChanged(appRecord);
        requestSnapshotPersist();
        scheduleReconciliation();
    }

    public static void notifyApplicationSwitch(AppRecord appRecord, boolean visible) {
        requestSnapshotPersist();
    }

    /**
     * The monitor's UI polls the Binder snapshot only while visible. Starting the UI process for
     * every foreground switch keeps it alive and creates avoidable CPU and wakeup pressure.
     */
    public static void notifyApplicationSwitch() {
        requestSnapshotPersist();
    }

    public static void clearDynamicReasons() {
        activeReasons.clear();
        requestSnapshotPersist();
    }

    /**
     * The monitor now polls only while visible. Persist dynamic exemption state for that snapshot,
     * but do not broadcast every core transition into the UI process.
     */
    private static void requestSnapshotPersist() {
        if (!systemReady)
            return;
        long delay;
        boolean replacePending;
        synchronized (CoreMonitorNotifier.class) {
            long elapsed = clock.now() - lastSnapshotPersistAt;
            // A transient reason has to be published before the rate limit elapses, and its removal
            // matters as much as its arrival: the tag must stop claiming an exemption that has gone.
            boolean transientReasonChange =
                    transientReasonInvolvementChanged(encodeReasons(), lastReasonSnapshot);
            delay = persistDelayMs(elapsed, transientReasonChange, snapshotPersistScheduled);
            if (delay == PERSIST_ALREADY_SCHEDULED) {
                // A flush is queued and no transient reason is involved, so it is still correct;
                // re-posting would only push the write further out.
                return;
            }
            // A queued flush is too late for a transient reason: replace it. Work on the handler is
            // kept out of this block.
            replacePending = snapshotPersistScheduled;
            snapshotPersistScheduled = true;
        }
        if (replacePending) {
            getMonitorHandler().removeCallbacks(PENDING_PERSIST);
        }
        getMonitorHandler().postDelayed(PENDING_PERSIST, delay);
    }

    /**
     * Whether the involvement of a transient reason - one that can appear and disappear faster than the
     * snapshot is written - differs between the pending snapshot and the last written one. Presence
     * alone is not enough to act on: while such a reason lingers, every application switch still posts
     * here, and treating each of those as urgent would defeat the rate limit for reasons that do not
     * need to bypass it.
     */
    static boolean transientReasonInvolvementChanged(String pending, String lastWritten) {
        return MonitorReasonSnapshot.containsTransientReason(pending)
                != MonitorReasonSnapshot.containsTransientReason(lastWritten);
    }

    public static void notifyNetworkInactive(AppRecord appRecord) {
        if (appRecord == null || appRecord.getAppState().isNetworkActive()) {
            return;
        }
        String key = MonitorReasonSnapshot.key(appRecord.getPackageName(), appRecord.getUserId());
        if (activeReasons.remove(key, "NETWORK")) {
            requestSnapshotPersist();
        }
    }

    public static Map<String, String> activeReasonsSnapshot() {
        return new java.util.LinkedHashMap<>(activeReasons);
    }

    private static String encodeReasons() {
        return MonitorReasonSnapshot.encode(activeReasons);
    }

    private static final Runnable PENDING_PERSIST = () -> {
        synchronized (CoreMonitorNotifier.class) {
            snapshotPersistScheduled = false;
            lastSnapshotPersistAt = clock.now();
        }
        persistSnapshot();
    };

    /**
     * How long to wait before writing the snapshot. Only the rate limit is interesting here, so the
     * decision is a pure function of the elapsed time and whether a reason whose lifetime can be
     * shorter than that limit is involved; the involved vocabulary lives with the reason codes
     * themselves, in {@code MonitorReasonSnapshot}.
     *
     * @param elapsedMs             milliseconds since the last write
     * @param transientReasonChange whether a reason that can outlive the limit arrived or departed
     * @param flushPending          whether a flush is already queued
     * @return delay in milliseconds, or {@link #PERSIST_ALREADY_SCHEDULED} to keep the queued flush
     */
    static long persistDelayMs(long elapsedMs, boolean transientReasonChange, boolean flushPending) {
        if (transientReasonChange) {
            return 0L;
        }
        if (flushPending) {
            return PERSIST_ALREADY_SCHEDULED;
        }
        return Math.max(0L, MIN_SNAPSHOT_PERSIST_INTERVAL_MS - elapsedMs);
    }

    private static void persistSnapshot() {
        Context context;
        try {
            context = ActivityManagerService.getContext();
        } catch (Throwable throwable) {
            return;
        }
        if (context == null) {
            return;
        }
        try {
            String reasonSnapshot = MonitorReasonSnapshot.encode(activeReasons);
            if (!reasonSnapshot.equals(lastReasonSnapshot)) {
                Settings.Global.putString(
                        context.getContentResolver(),
                        MonitorReasonSnapshot.SETTINGS_KEY,
                        reasonSnapshot
                );
                lastReasonSnapshot = reasonSnapshot;
            }
            persistProcessSnapshot(context, false);
            persistObservabilitySnapshots(context);
        } catch (Throwable throwable) {
            if (isSettingsProviderNotReady(throwable)) {
                scheduleSnapshotRetry();
                return;
            }
            Log.w("Monitor state snapshot write failed: " + throwable.getMessage());
        }
    }

    private static void persistProcessSnapshot(Context context, boolean reconcile) {
        String snapshot = reconcile
                ? SystemMonitorSnapshot.reconcileAndEncodeStates()
                : SystemMonitorSnapshot.encodedCurrentStates();
        if (snapshot.equals(lastProcessSnapshot)) {
            return;
        }
        try {
            Settings.Global.putString(context.getContentResolver(), MonitorProcessSnapshot.SETTINGS_KEY, snapshot);
            lastProcessSnapshot = snapshot;
        } catch (Throwable throwable) {
            if (isSettingsProviderNotReady(throwable)) {
                scheduleSnapshotRetry();
                return;
            }
            Log.w("Monitor process snapshot write failed: " + throwable.getMessage());
        }
    }

    private static void persistObservabilitySnapshots(Context context) {
        writeSnapshotIfChanged(
                context, nep.timeline.cfreezer.shared.util.DashboardSnapshot.SETTINGS_KEY, FreezeObservability::pollDashboardChange);
        writeSnapshotIfChanged(
                context, DecisionTimeline.SETTINGS_KEY, FreezeObservability::pollTimelineChange);
        writeSnapshotIfChanged(
                context, FreezeDurationStats.SETTINGS_KEY, FreezeObservability::pollDurationChange);
        writeSnapshotIfChanged(
                context, FreezeAppStats.SETTINGS_KEY, FreezeObservability::pollAppStatsChange);
    }

    private static void writeSnapshotIfChanged(Context context, String key, java.util.function.Supplier<String> poller) {
        try {
            String changed = poller.get();
            if (changed == null) {
                return;
            }
            FreezeObservability.writeSnapshotIfChanged(key, changed,
                    (snapshotKey, value) -> Settings.Global.putString(context.getContentResolver(), snapshotKey, value));
        } catch (Throwable throwable) {
            if (isSettingsProviderNotReady(throwable)) {
                scheduleSnapshotRetry();
                return;
            }
            Log.w("Observability snapshot write failed: " + key + " " + throwable.getMessage());
        }
    }

    /**
     * Process hooks are the common path. A single delayed reconciliation repairs a missed hook
     * after activity settles, without leaving a permanent system_server polling loop behind.
     */
    private static synchronized void scheduleReconciliation() {
        if (!systemReady || reconciliationScheduled) {
            return;
        }
        reconciliationScheduled = true;
        getMonitorHandler().postDelayed(() -> {
            try {
                Context context = ActivityManagerService.getContext();
                if (context != null) {
                    persistProcessSnapshot(context, true);
                }
            } finally {
                synchronized (CoreMonitorNotifier.class) {
                    reconciliationScheduled = false;
                }
            }
        }, 10_000L);
    }


    private static boolean isSettingsProviderNotReady(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message != null && message.contains("before system providers are installed");
    }

    private static synchronized void scheduleSnapshotRetry() {
        if (!systemReady || snapshotRetryScheduled || retryAttempts >= MAX_PROVIDER_RETRIES)
            return;
        retryAttempts++;
        snapshotRetryScheduled = true;
        getMonitorHandler().postDelayed(() -> {
            snapshotRetryScheduled = false;
            persistSnapshot();
        }, SNAPSHOT_RETRY_DELAY_MS);
    }

    private static synchronized Handler getMonitorHandler() {
        if (handler == null) {
            HandlerThread thread = new HandlerThread("Freezer-MonitorNotify");
            thread.start();
            handler = new Handler(thread.getLooper());
        }
        return handler;
    }

    static void setClockForTests(Clock testClock) {
        clock = testClock;
    }

    static void resetForTests() {
        lastSnapshotPersistAt = 0L;
        activeReasons.clear();
        snapshotPersistScheduled = false;
        snapshotRetryScheduled = false;
        systemReady = false;
        retryAttempts = 0;
        reconciliationScheduled = false;
        lastProcessSnapshot = "";
        lastReasonSnapshot = "";
        clock = SystemClock::elapsedRealtime;
    }

    interface Clock {
        long now();
    }

}
