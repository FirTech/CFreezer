package nep.timeline.cfreezer.hook.services;

import android.net.TrafficStats;
import android.os.SystemClock;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.AppState;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.NetworkSpeedPolicy;

/** Samples UID traffic on the freeze queue, while a background app can still transfer data. */
public final class NetworkSpeedMonitor {
    // TrafficStats can return cached counters. Leave enough time for a fresh reading.
    static final long SAMPLE_WINDOW_MS = 2_000L;
    public static final long ACTIVE_RECHECK_MS = 5_000L;
    private static final long MAX_SAMPLE_AGE_MS = 2 * ACTIVE_RECHECK_MS;

    private NetworkSpeedMonitor() {
    }

    /**
     * Returns how long the freeze attempt must wait for its first complete sample. Once a rate
     * is available, the freeze decision uses AppState.isNetworkActive() like other exemptions.
     */
    public static long refreshBeforeFreeze(AppRecord appRecord) {
        var settings = GlobalVars.globalSettings;
        if (settings == null || settings.networkSpeedThreshold <= 0
                || !AppConfigs.isNetworkSpeedAllowed(appRecord.getPackageName(), appRecord.getUserId())) {
            clear(appRecord);
            return 0L;
        }

        AppState state = appRecord.getAppState();
        AppState.NetworkSample previous = state.getNetworkSample();
        long now = SystemClock.elapsedRealtime();
        long elapsed = previous == null ? 0L : now - previous.atMs();
        if (previous != null && elapsed < SAMPLE_WINDOW_MS) {
            // A follow-up attempt after pre-freeze trim can reuse the result just measured.
            return previous.measured() || previous.hold().isActive(now) || !previous.countersAvailable()
                    ? 0L : SAMPLE_WINDOW_MS - elapsed;
        }

        long rx;
        long tx;
        try {
            rx = TrafficStats.getUidRxBytes(appRecord.getUid());
            tx = TrafficStats.getUidTxBytes(appRecord.getUid());
        } catch (RuntimeException | LinkageError exception) {
            if (previous != null) {
                Log.w("NetworkSpeedMonitor: read failed for " + appRecord.getPackageNameWithUser(), exception);
            }
            rx = -1L;
            tx = -1L;
        }

        boolean measured = previous != null && previous.countersAvailable() && elapsed <= MAX_SAMPLE_AGE_MS
                && rx >= previous.rxBytes() && tx >= previous.txBytes();
        var priorHold = previous == null ? NetworkSpeedPolicy.TransferHold.NONE : previous.hold();
        var hold = priorHold.sample(now, measured,
                measured ? NetworkSpeedPolicy.bytesPerSecond(previous.rxBytes(), rx, elapsed) : 0,
                measured ? NetworkSpeedPolicy.bytesPerSecond(previous.txBytes(), tx, elapsed) : 0,
                settings.networkSpeedThreshold);
        state.updateNetworkSample(previous, new AppState.NetworkSample(rx, tx, now, measured, hold));
        if (priorHold.untilMs() != 0 && !state.isNetworkActive()) {
            CoreMonitorNotifier.notifyNetworkInactive(appRecord);
        }
        // Unsupported counters stay unsupported until another normal freeze check. An active
        // hold is rechecked by the existing network exemption timer.
        return measured || hold.isActive(now) || rx < 0 || tx < 0 ? 0L : SAMPLE_WINDOW_MS;
    }

    public static void clear(AppRecord appRecord) {
        if (appRecord.getAppState().clearNetworkSample()) {
            CoreMonitorNotifier.notifyNetworkInactive(appRecord);
        }
    }
}
