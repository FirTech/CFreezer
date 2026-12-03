package nep.timeline.cfreezer.hook.services;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;

/** Receives only kernel/OEM packet events. It never scans sockets or polls network counters. */
public final class NetworkEventUnfreeze {
    /**
     * First hold after a packet wake, and the step used by each extension.
     *
     * <p>Three seconds was shorter than the round trip it was supposed to cover (wake → request →
     * response arrives after the refreeze), which produced a self-sustaining three-second loop.
     * Ten seconds covered it but kept the application awake for seconds after it had finished: a
     * measured wake showed all of its CPU work done in the first six seconds and seven idle seconds
     * after that. Six seconds still covers the observed round trip, and any packet that arrives
     * while awake extends the deadline by another six (capped by {@link #MAX_WAKE_MS}).
     */
    public static final long TEMP_UNFREEZE_INTERVAL_MS = 6_000L;
    /** The reason string used for packet wakes; CFreezerService keys its wake handling off it. */
    public static final String SOURCE = "ReKernel \u7f51\u7edc\u5305";

    /**
     * Every backend that can report a packet wake. All of them are the same thing to the freeze
     * path: machinery that keeps a frozen connection alive, not user-visible activity. Only the
     * ReKernel string used to match, so switching to Hans made every packet wake look like a real
     * thaw in the journal and in the counters.
     */
    private static final String[] PACKET_SOURCES = {
            SOURCE,
            "Hans \u7f51\u7edc\u5305",
            "Millet \u7f51\u7edc\u5305",
            "vivo \u7f51\u7edc\u5305",
    };

    /**
     * How long one packet wake may keep pushing its own refreeze deadline out.
     *
     * <p>A fixed 3-second hold froze the application in the middle of its sync: the journal showed
     * wake 3 s → freeze → next packet → wake, over and over. Keeping it awake while packets keep
     * arriving, up to this cap, turns a burst into one wake instead of one per packet.
     */
    private static final long MAX_WAKE_MS = 45_000L;
    /** Extension granularity: one per packet would flood the freeze queue. */
    private static final long MIN_EXTENSION_GAP_MS = 1_000L;

    private static final long SKIP_LOG_INTERVAL_MS = 60_000L;
    private static final Map<Integer, Long> lastSkipLog = new HashMap<>();
    private static final Map<String, Long> wakeStartedAt = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastExtensionAt = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> lastEventAt = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastActivityAt = new ConcurrentHashMap<>();
    /**
     * Packets seen per application.
     *
     * <p>Kept separately from {@code lastActivityAt} because that clock is also advanced when an
     * application is frozen, so a timestamp alone cannot tell "the heartbeat was answered" from
     * "the module just froze it again". The keepalive uses this counter to know whether a wake
     * produced any traffic at all.
     */
    private static final Map<String, Long> packetEvents = new ConcurrentHashMap<>();

    private NetworkEventUnfreeze() {
    }

    /** True for the reason this class passes when a packet wakes an application. */
    public static boolean isNetworkWake(String reason) {
        if (reason == null) {
            return false;
        }
        for (String source : PACKET_SOURCES) {
            if (reason.startsWith(source)) {
                return true;
            }
        }
        return false;
    }

    /** Records the start of a packet wake, so later packets can extend it instead of re-waking. */
    public static void onWakeStarted(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String key = keyOf(appRecord);
        wakeStartedAt.put(key, now);
        lastExtensionAt.put(key, now);
        lastActivityAt.put(key, now);
    }

    /** Starts the idle clock: called when an application is frozen. */
    public static void markActivity(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        lastActivityAt.put(keyOf(appRecord), System.currentTimeMillis());
    }

    /**
     * How long this application has been without a packet event, or 0 when nothing was recorded.
     *
     * <p>Used by the keepalive: a long idle period means the server is about to drop the connection
     * the wake-up depends on.
     */
    /** Wall-clock time of the last packet event for this application, or 0 when none was seen. */
    public static long lastActivityTimestamp(AppRecord appRecord) {
        if (appRecord == null) {
            return 0L;
        }
        return lastActivityAt.getOrDefault(keyOf(appRecord), 0L);
    }

    public static long idleMs(AppRecord appRecord) {
        if (appRecord == null) {
            return 0L;
        }
        Long last = lastActivityAt.get(keyOf(appRecord));
        return last == null ? 0L : Math.max(0L, System.currentTimeMillis() - last);
    }

    /** Packets seen for this application so far; only real packet events advance it. */
    public static long packetEvents(AppRecord appRecord) {
        return appRecord == null ? 0L : packetEvents.getOrDefault(keyOf(appRecord), 0L);
    }

    public static void onPacketForUid(int uid, String source) {
        if (uid <= 0) {
            return;
        }
        List<AppRecord> appRecords = AppService.getByUid(uid);
        if (appRecords == null || appRecords.isEmpty()) {
            logSkipped(uid, "没有应用记录");
            return;
        }
        long now = System.currentTimeMillis();
        for (AppRecord appRecord : appRecords) {
            if (appRecord == null) {
                continue;
            }
            if (!AppConfigs.isNetworkReceiveApp(appRecord.getPackageName(), appRecord.getUserId())) {
                logSkipped(uid, "未勾选「允许网络消息」");
                continue;
            }
            String key = keyOf(appRecord);
            packetEvents.merge(key, 1L, Long::sum);
            if (CFreezerService.isFrozenNow(appRecord)) {
                // A frozen application wakes on every packet, with no throttle. Throttling this
                // branch was a real bug: a stream of sub-second packets (server retransmissions)
                // kept refreshing the activity clock while suppressing every wake, so the app never
                // ran and the keepalive never fired either — it stayed frozen until the connection
                // died. The pending-request map already collapses duplicate wakes.
                lastActivityAt.put(key, now);
                wakeStartedAt.put(key, now);
                lastExtensionAt.put(key, now);
                CFreezerHandler.sendTemporaryUnfreezeMessage(appRecord, source, TEMP_UNFREEZE_INTERVAL_MS);
                continue;
            }
            // Awake: throttle extensions. A download produces hundreds of events per second and none
            // of them can change the decision the first one already made.
            Long previous = lastEventAt.put(uid, now);
            if (previous != null && now - previous < MIN_EXTENSION_GAP_MS) {
                continue;
            }
            lastActivityAt.put(key, now);
            Long started = wakeStartedAt.get(key);
            if (started == null || now - started > MAX_WAKE_MS) {
                continue;
            }
            Long lastExtension = lastExtensionAt.get(key);
            if (lastExtension != null && now - lastExtension < MIN_EXTENSION_GAP_MS) {
                continue;
            }
            lastExtensionAt.put(key, now);
            // Still transferring: postpone the refreeze rather than sleeping and being woken again.
            CFreezerHandler.scheduleRefreezeAtLeast(appRecord, TEMP_UNFREEZE_INTERVAL_MS);
        }
    }

    private static String keyOf(AppRecord appRecord) {
        return appRecord.getPackageName() + "#" + appRecord.getUserId();
    }

    /**
     * Says why a packet event did not wake anything, at most once a minute per uid.
     *
     * <p>A silent skip is the difference between "the kernel never reported" and "the kernel
     * reported and we discarded it", and those need opposite fixes.
     */
    private static void logSkipped(int uid, String reason) {
        long now = System.currentTimeMillis();
        synchronized (lastSkipLog) {
            Long last = lastSkipLog.get(uid);
            if (last != null && now - last < SKIP_LOG_INTERVAL_MS) {
                return;
            }
            lastSkipLog.put(uid, now);
        }
        Log.i("ReKernel-X 网络包未唤醒 -> uid=" + uid + " 原因=" + reason);
    }
}
