package nep.timeline.cfreezer.hook.services;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;

/**
 * Keeps the long connection of a "network wake" application alive.
 *
 * <p>Packet-driven waking only works while the application still holds a live connection. Freeze an
 * instant messenger long enough and the server times the connection out: the peer's side closes it,
 * the frozen side never reads the FIN, and from then on no packet exists to report — the app can
 * never be woken again. Measured on this device: after ~9 minutes without a wake the WeChat sockets
 * were all CLOSE_WAIT with zero established connections, and a message sent from another phone
 * produced no kernel event at all.
 *
 * <p>So every {@link #BASE_IDLE_MS} of silence a frozen network application is woken: it sends its
 * heartbeat, reaps dead connections and reconnects if needed. The window grows when a wake produced
 * no traffic at all, because that is a dead connection rather than an idle one and reconnecting
 * takes longer than a heartbeat. The cadence itself is fixed: an earlier version widened the
 * interval for quiet applications, which delayed exactly the recovery a dead connection needs.
 */
public final class NetworkKeepAlive {
    static final long SWEEP_INTERVAL_MS = 60_000L;
    /**
     * Silence after which the server is likely to drop the connection.
     *
     * <p>Measured on this device: a frozen WeChat lost every socket after roughly nine minutes with
     * no wake at all. Three minutes keeps the heartbeat well inside that, and the cost is the hold
     * window only.
     */
    static final long BASE_IDLE_MS = 180_000L;
    /**
     * Long enough to send one heartbeat and reap a queued FIN.
     *
     * <p>This wake exists to keep the connection from being timed out, not to let the application
     * finish a sync: ten seconds of every few minutes added up to hours of runtime per day for no
     * benefit. A longer window is only needed when something actually arrives, and a packet wake
     * covers that case.
     */
    static final long HOLD_MS = 4_000L;
    /**
     * Hold used when the previous wake produced no traffic at all.
     *
     * <p>A healthy frozen application answers the heartbeat inside {@link #HOLD_MS}, so silence in
     * that window means the connection is dead rather than idle. Reconnecting (DNS, TCP, TLS,
     * session login) does not fit in four seconds; without a longer window every wake failed and
     * the application stayed unreachable until the user opened it.
     */
    static final long RECOVERY_HOLD_MS = 15_000L;
    /** Consecutive silent wakes after which the application gets a full reconnect window. */
    static final int DEEP_RECOVERY_AFTER_SILENT_CYCLES = 2;
    static final long DEEP_RECOVERY_HOLD_MS = 45_000L;
    /** The reason a keepalive wake carries; the freeze path treats it as machinery, not activity. */
    public static final String SOURCE = "网络保活";

    public static boolean isKeepAlive(String reason) {
        return SOURCE.equals(reason);
    }

    private static volatile boolean started;
    /** Packet count at the last wake, so silence is measured from real packets only. */
    private static final java.util.Map<String, Long> packetsAtWake = new java.util.concurrent.ConcurrentHashMap<>();
    /** Consecutive wakes with no traffic at all, i.e. a dead connection rather than an idle one. */
    private static final java.util.Map<String, Integer> silentCycles = new java.util.concurrent.ConcurrentHashMap<>();

    private NetworkKeepAlive() {
    }

    public static void start() {
        if (started) {
            return;
        }
        started = true;
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "NetworkKeepAlive");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(
                NetworkKeepAlive::sweepSafely, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private static void sweepSafely() {
        try {
            sweep();
        } catch (Throwable ignored) {
            // The next tick retries; a sweep must never kill its own scheduler.
        }
    }

    static int sweep() {
        if (!GlobalConfigs.shouldHandleNetworkUnfreeze()) {
            return 0;
        }
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (settings == null || settings.netReceiveApps == null || settings.netReceiveApps.isEmpty()) {
            return 0;
        }
        for (String key : settings.netReceiveApps) {
            // Network permission covers real packets. Preserve the established WeChat
            // reconnection fallback until it has an independent opt-in and device coverage.
            if (key == null || !key.startsWith(BroadcastUnfreezePolicy.WECHAT_PACKAGE + "#")) continue;
            AppRecord appRecord = resolve(key);
            if (appRecord == null) {
                continue;
            }
            long packets = NetworkEventUnfreeze.packetEvents(appRecord);
            Long packetsAtPreviousWake = packetsAtWake.remove(key);
            if (packetsAtPreviousWake != null) {
                boolean hadTraffic = packets > packetsAtPreviousWake;
                silentCycles.put(key, hadTraffic ? 0 : silentCycles.getOrDefault(key, 0) + 1);
            }
            if (!shouldWake(CFreezerService.isFrozenNow(appRecord), NetworkEventUnfreeze.idleMs(appRecord), BASE_IDLE_MS)) {
                continue;
            }
            packetsAtWake.put(key, packets);
            NetworkEventUnfreeze.markActivity(appRecord);
            CFreezerHandler.sendTemporaryUnfreezeMessage(
                    appRecord, SOURCE, wakeHoldMs(silentCycles.getOrDefault(key, 0)));
            Log.i("网络保活 -> " + appRecord.getPackageNameWithUser() + " 长连接重连保护");
            return 1;
        }
        return 0;
    }

    /** A frozen application that has been silent long enough for its connection to be at risk. */
    static boolean shouldWake(boolean frozen, long idleMs, long thresholdMs) {
        return frozen && idleMs >= thresholdMs;
    }

    /**
     * How long the next wake keeps the application running.
     *
     * <p>The base window only covers a heartbeat. After a wake that produced no packet at all the
     * connection is presumed dead and the window grows so the application can actually reconnect;
     * two silent wakes in a row get the full window. Any traffic resets it.
     */
    static long wakeHoldMs(int silentCycles) {
        if (silentCycles >= DEEP_RECOVERY_AFTER_SILENT_CYCLES) {
            return DEEP_RECOVERY_HOLD_MS;
        }
        return silentCycles >= 1 ? RECOVERY_HOLD_MS : HOLD_MS;
    }

    /** Turns a {@code package#userId} settings key into the live record. */
    static AppRecord resolve(String key) {
        if (key == null) {
            return null;
        }
        int separator = key.lastIndexOf('#');
        if (separator <= 0 || separator == key.length() - 1) {
            return null;
        }
        try {
            return AppService.get(
                    key.substring(0, separator),
                    Integer.parseInt(key.substring(separator + 1).trim()));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
