package nep.timeline.cfreezer.hook.utils;

import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import nep.timeline.cfreezer.shared.util.DashboardSnapshot;
import nep.timeline.cfreezer.shared.util.DecisionTimeline;
import nep.timeline.cfreezer.shared.util.FreezeAppStats;
import nep.timeline.cfreezer.shared.util.FreezeDurationStats;

public final class FreezeObservability {
    private static final Object LOCK = new Object();
    private static final String SESSION_ID = UUID.randomUUID().toString();
    private static DashboardSnapshot.Ledger ledger;
    private static DashboardSnapshot.Snapshot publicationSnapshot;
    private static DashboardSnapshot.Publication publication = new DashboardSnapshot.Publication();

    private FreezeObservability() { }

    private static DashboardSnapshot.Ledger ledger() {
        if (ledger == null) {
            ledger = new DashboardSnapshot.Ledger("", SESSION_ID, new DashboardSnapshot.Clock() {
                public long wallTimeMs() { return System.currentTimeMillis(); }
                public long elapsedRealtimeMs() { return SystemClock.elapsedRealtime(); }
            });
        }
        return ledger;
    }

    private static final class BootIdentity {
        static final String ID = read();
        private static String read() {
            try (BufferedReader reader = new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))) {
                String line = reader.readLine();
                String id = line == null ? "" : line.trim();
                return id.isEmpty() ? "unknown:" + SESSION_ID : id;
            } catch (Exception ignored) {
                return "unknown:" + SESSION_ID;
            }
        }
    }

    public static void recordDecision(String packageName, int userId, String action, String reason,
                                      long costMs, long nowElapsedMs) {
        synchronized (LOCK) {
            ledger().recordDecision(packageName, userId, action, reason, costMs, nowElapsedMs);
            publicationSnapshot = null;
        }
    }

    public static void observeTransition(nep.timeline.cfreezer.hook.entity.AppRecord app, boolean frozen, boolean backgroundWake) {
        synchronized (LOCK) {
            ledger().observeTransition(app.getPackageName(), app.getUserId(), frozen,
                    !ScreenOffForegroundPolicy.isScreenOn(), backgroundWake, SystemClock.elapsedRealtime());
            publicationSnapshot = null;
        }
    }

    public static void recordFreezeVerificationFailure(String packageName, int userId, String detail,
                                                        long costMs, long elapsedMs) {
        synchronized (LOCK) {
            ledger().recordVerificationFailure(packageName, userId, detail, costMs, elapsedMs);
            publicationSnapshot = null;
        }
    }

    public static void recordFreezeDuration(long costMs) {
        synchronized (LOCK) {
            ledger().recordFreezeDuration(costMs);
            publicationSnapshot = null;
        }
    }

    public static void recordThawDuration(long costMs) {
        synchronized (LOCK) {
            ledger().recordThawDuration(costMs);
            publicationSnapshot = null;
        }
    }

    private static volatile String cachedBootId = "";

    public static DashboardSnapshot.Snapshot dashboardSnapshotInMemory() {
        synchronized (LOCK) {
            return ledger().snapshot().withBootId(cachedBootId);
        }
    }

    public static DashboardSnapshot.Snapshot dashboardSnapshot() {
        String bootId = BootIdentity.ID;
        cachedBootId = bootId;
        synchronized (LOCK) {
            return ledger().snapshot().withBootId(bootId);
        }
    }

    private static DashboardSnapshot.Snapshot publicationSnapshot() {
        synchronized (LOCK) {
            if (publicationSnapshot == null) publicationSnapshot = dashboardSnapshot();
            return publicationSnapshot;
        }
    }

    public static String timelineSnapshot() {
        return DecisionTimeline.encode(publicationSnapshot().timeline);
    }

    public static String durationSnapshot() {
        DashboardSnapshot.Snapshot snapshot = publicationSnapshot();
        return encodeSummary(snapshot.freezeDuration) + ";" + encodeSummary(snapshot.thawDuration);
    }

    public static String appStatsSnapshot() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        publicationSnapshot().applications.forEach((key, c) -> {
            FreezeAppStats.Counters counters = new FreezeAppStats.Counters();
            counters.freezes = c.freezes;
            counters.thaws = c.thaws;
            counters.failures = c.failures;
            counters.rescues = c.recoveries;
            counters.lastFreezeCostMs = c.lastFreezeCostMs;
            counters.lastFreezeAtMs = c.lastFreezeAtElapsedMs;
            stats.put(key, counters);
        });
        return FreezeAppStats.encode(stats);
    }

    public static String pollDashboardChange() {
        return publication.changed(DashboardSnapshot.SETTINGS_KEY, DashboardSnapshot.encode(publicationSnapshot()));
    }

    public static String pollTimelineChange() {
        return publication.changed(DecisionTimeline.SETTINGS_KEY, timelineSnapshot());
    }

    public static String pollDurationChange() {
        return publication.changed(FreezeDurationStats.SETTINGS_KEY, durationSnapshot());
    }

    public static String pollAppStatsChange() {
        return publication.changed(FreezeAppStats.SETTINGS_KEY, appStatsSnapshot());
    }

    public static boolean writeSnapshotIfChanged(String key, String value, DashboardSnapshot.Writer writer) {
        return publication.writeIfChanged(key, value, writer);
    }

    static void resetForTests() {
        synchronized (LOCK) {
            ledger = null;
            publicationSnapshot = null;
            publication = new DashboardSnapshot.Publication();
        }
    }

    private static String encodeSummary(FreezeDurationStats.Summary summary) {
        return summary.count + "|" + summary.averageMs + "|" + summary.p50Ms
                + "|" + summary.p95Ms + "|" + summary.maxMs;
    }
}
