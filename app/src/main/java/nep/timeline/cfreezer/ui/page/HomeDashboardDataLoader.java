package nep.timeline.cfreezer.ui.page;

import android.content.ContentResolver;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.List;
import nep.timeline.cfreezer.shared.binders.ApplicationInterface;
import nep.timeline.cfreezer.shared.provide.ApplicationBinder;
import nep.timeline.cfreezer.shared.util.DashboardSnapshot;

public final class HomeDashboardDataLoader {
    public static final String ID_MEMORY = "memory_overview";
    public static final String ID_RUNTIME = "unfrozen_reasons";
    /**
     * Removed card: the freeze overview. Kept as a named constant because saved layouts can still
     * contain it, and {@link #selection(java.util.Set)} must keep ignoring it rather than bringing a
     * read back to life for a card the catalogue no longer has.
     */
    public static final String ID_FREEZE = "freeze_overview";
    public static final String ID_HEALTH = "core_health";
    public static final String ID_STATS = "boot_stats";
    /** Standalone Doze card: the user asked for this one to be its own card. */
    public static final String ID_DOZE = "doze_stats";

    public enum Status { DISABLED, UNAVAILABLE, INVALID, STALE, LEGACY_PROTOCOL, AVAILABLE, EMPTY, ERROR }

    public static final class Selection {
        public final boolean dashboardEnabled, memoryEnabled, legacyStatsEnabled;
        private Selection(boolean dashboard, boolean memory, boolean legacy) {
            dashboardEnabled = dashboard;
            memoryEnabled = memory;
            legacyStatsEnabled = legacy;
        }
    }

    public static Selection selection(java.util.Set<String> enabledCardIds) {
        // "app_stats" is listed because a layout saved before the card was merged into the decisions
        // card can still name it; the decisions card is the one that now consumes those counters.
        boolean legacy = enabledCardIds.contains(HomeCardLayout.ID_DECISIONS)
                || enabledCardIds.contains("app_stats");
        // The health/boot counters moved into the tombstone-core card, so that card is what keeps the
        // dashboard source alive now. The freeze overview was removed from the UI entirely, so it no
        // longer switches the dashboard read on.
        return new Selection(legacy || enabledCardIds.contains(HomeCardLayout.ID_CORE),
                enabledCardIds.contains(ID_MEMORY), legacy);
    }

    public static java.util.Map<String, String> loadCachedCapabilities(ContentResolver resolver) {
        return cachedCapabilities(key -> {
            try { return android.provider.Settings.Global.getString(resolver, key); }
            catch (Exception error) { return null; }
        });
    }

    static java.util.Map<String, String> cachedCapabilities(java.util.function.Function<String, String> reader) {
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        for (String key : new String[]{nep.timeline.cfreezer.shared.util.EventBackendSnapshot.SETTINGS_KEY,
                nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot.PID_RECLAIM_AVAILABLE_KEY,
                nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot.COMPACTION_BACKEND_KEY}) {
            String value = reader.apply(key);
            if (value != null && !value.isEmpty()) values.put(key, value);
        }
        return java.util.Collections.unmodifiableMap(values);
    }

    public interface Sources {
        String dashboard() throws Exception;
        String meminfo() throws Exception;
        HomeStatsDataLoader.Snapshot legacyStats() throws Exception;
        default HomeStatsDataLoader.Snapshot legacyStats(Runnable checkActive) throws Exception {
            checkActive.run();
            return legacyStats();
        }
        long elapsedRealtimeMs();
        long wallTimeMs();
    }

    public static final class State {
        public final DashboardSnapshot.Snapshot dashboard;
        public final List<HomeDashboardProjection.AppRow> decisionRows;
        public final MemoryOverview memory;
        public final HomeStatsDataLoader.Snapshot legacyStats;
        public final Status dashboardStatus, memoryStatus, legacyStatsStatus;
        public final long attemptedAtElapsedMs, attemptedAtWallMs;
        public final long dashboardUpdatedAtElapsedMs, dashboardUpdatedAtWallMs;
        public final long memoryUpdatedAtElapsedMs, memoryUpdatedAtWallMs;
        public final long legacyStatsUpdatedAtElapsedMs, legacyStatsUpdatedAtWallMs;
        public final boolean pollingActive;

        private State(DashboardSnapshot.Snapshot dashboard, List<HomeDashboardProjection.AppRow> decisionRows,
                      MemoryOverview memory,
                      HomeStatsDataLoader.Snapshot legacyStats, Status dashboardStatus,
                      Status memoryStatus, Status legacyStatsStatus, long elapsed, long wall,
                      long dashboardElapsed, long dashboardWall, long memoryElapsed, long memoryWall,
                      long statsElapsed, long statsWall, boolean pollingActive) {
            this.dashboard = dashboard;
            this.decisionRows = decisionRows;
            this.memory = memory;
            this.legacyStats = legacyStats;
            this.dashboardStatus = dashboardStatus;
            this.memoryStatus = memoryStatus;
            this.legacyStatsStatus = legacyStatsStatus;
            attemptedAtElapsedMs = elapsed;
            attemptedAtWallMs = wall;
            dashboardUpdatedAtElapsedMs = dashboardElapsed;
            dashboardUpdatedAtWallMs = dashboardWall;
            memoryUpdatedAtElapsedMs = memoryElapsed;
            memoryUpdatedAtWallMs = memoryWall;
            legacyStatsUpdatedAtElapsedMs = statsElapsed;
            legacyStatsUpdatedAtWallMs = statsWall;
            this.pollingActive = pollingActive;
        }

        public static State empty() {
            return new State(null, List.of(), MemoryOverview.unavailable(), HomeStatsDataLoader.Snapshot.empty(),
                    Status.UNAVAILABLE, Status.UNAVAILABLE, Status.UNAVAILABLE,
                    -1, -1, -1, -1, -1, -1, -1, -1, false);
        }

        public State paused() {
            if (!pollingActive) return this;
            return new State(dashboard, decisionRows, memory, legacyStats, dashboardStatus, memoryStatus,
                    legacyStatsStatus, attemptedAtElapsedMs, attemptedAtWallMs,
                    dashboardUpdatedAtElapsedMs, dashboardUpdatedAtWallMs,
                    memoryUpdatedAtElapsedMs, memoryUpdatedAtWallMs,
                    legacyStatsUpdatedAtElapsedMs, legacyStatsUpdatedAtWallMs, false);
        }



        public boolean hasSampleIdentity() {
            return dashboard != null && !dashboard.bootId.isEmpty() && !dashboard.sessionId.isEmpty();
        }


    }

    private HomeDashboardDataLoader() { }

    /**
     * Whether a captured sample is recent enough to publish as current. Still needed after the
     * freshness *display* was removed: a snapshot older than this must not be presented as this
     * session's live data.
     */
    private static boolean fresh(long now, long then) {
        return then >= 0 && now >= then && now - then <= MAX_AGE_MS;
    }

    /** A snapshot older than this is treated as stale rather than as live data. */
    private static final long MAX_AGE_MS = 10000L;


    public static Sources sources(ContentResolver resolver) {
        return new Sources() {
            public String dashboard() throws Exception {
                ApplicationInterface binder = ApplicationBinder.getInstance();
                return binder == null ? null : binder.getDashboardSnapshot();
            }
            public String meminfo() throws IOException { return readText("/proc/meminfo"); }
            public HomeStatsDataLoader.Snapshot legacyStats() { return HomeStatsDataLoader.load(resolver); }
            public HomeStatsDataLoader.Snapshot legacyStats(Runnable checkActive) {
                return HomeStatsDataLoader.load(resolver, checkActive);
            }
            public long elapsedRealtimeMs() { return SystemClock.elapsedRealtime(); }
            public long wallTimeMs() { return System.currentTimeMillis(); }
        };
    }

    static State load(State previous, Sources sources, boolean dashboardEnabled,
                      boolean memoryEnabled, boolean legacyStatsEnabled) {
        return load(previous, sources, dashboardEnabled, memoryEnabled, legacyStatsEnabled, () -> { });
    }

    static State load(State previous, Sources sources, boolean dashboardEnabled,
                      boolean memoryEnabled, boolean legacyStatsEnabled, Runnable checkActive) {
        checkActive.run();
        State old = previous == null ? State.empty() : previous;
        DashboardSnapshot.Snapshot dashboard = old.dashboard;
        MemoryOverview memory = old.memory;
        HomeStatsDataLoader.Snapshot stats = old.legacyStats;
        Status ds = Status.DISABLED, ms = Status.DISABLED, ss = Status.DISABLED;
        long de = old.dashboardUpdatedAtElapsedMs, dw = old.dashboardUpdatedAtWallMs;
        long me = old.memoryUpdatedAtElapsedMs, mw = old.memoryUpdatedAtWallMs;
        long se = old.legacyStatsUpdatedAtElapsedMs, sw = old.legacyStatsUpdatedAtWallMs;
        if (dashboardEnabled) {
            checkActive.run();
            try {
                String encoded = sources.dashboard();
                checkActive.run();
                DashboardSnapshot.Snapshot candidate = DashboardSnapshot.decode(encoded);
                if (encoded == null) ds = Status.UNAVAILABLE;
                else if (candidate == null) ds = Status.INVALID;
                else {
                    // No age check on capturedAtElapsedMs. That value is written by the core and read
                    // by this process, so comparing it against our own elapsed clock measured the
                    // delay between the two processes, not the data's age -- and the core only
                    // rewrites the snapshot when its content changes, so an idle system kept a
                    // timestamp from boot time and every card reported "unavailable" forever.
                    // Liveness is decided by the core publishing at all (a missing key is UNAVAILABLE).
                    dashboard = candidate;
                    de = sources.elapsedRealtimeMs();
                    dw = sources.wallTimeMs();
                    ds = candidate.runtime == null ? Status.LEGACY_PROTOCOL : Status.AVAILABLE;
                }
            } catch (java.util.concurrent.CancellationException cancelled) {
                throw cancelled;
            } catch (Exception error) { ds = Status.ERROR; }
        }
        if (memoryEnabled) {
            checkActive.run();
            try {
                String text = sources.meminfo();
                checkActive.run();
                MemoryOverview candidate = MemoryOverview.parse(text);
                if (candidate.physicalAvailable || candidate.swapAvailable) {
                    memory = candidate;
                    me = sources.elapsedRealtimeMs();
                    mw = sources.wallTimeMs();
                    ms = Status.AVAILABLE;
                } else ms = Status.UNAVAILABLE;
            } catch (java.util.concurrent.CancellationException cancelled) {
                throw cancelled;
            } catch (Exception error) { ms = Status.ERROR; }
        }
        if (legacyStatsEnabled) {
            checkActive.run();
            try {
                HomeStatsDataLoader.Snapshot candidate = sources.legacyStats(checkActive);
                checkActive.run();
                if (candidate == null || candidate.readStatus == HomeStatsDataLoader.ReadStatus.INCOMPLETE) {
                    ss = Status.UNAVAILABLE;
                } else if (candidate.readStatus == HomeStatsDataLoader.ReadStatus.ERROR) {
                    ss = Status.ERROR;
                } else {
                    stats = candidate;
                    se = sources.elapsedRealtimeMs();
                    sw = sources.wallTimeMs();
                    ss = candidate.readStatus == HomeStatsDataLoader.ReadStatus.EMPTY
                            ? Status.EMPTY : Status.LEGACY_PROTOCOL;
                }
            } catch (java.util.concurrent.CancellationException cancelled) {
                throw cancelled;
            } catch (Exception error) { ss = Status.ERROR; }
        }
        checkActive.run();
        // The home card and its icon warm-up consume the same projection. Keep it with the
        // snapshot so re-entering the route does not sort and scan the timeline on the UI thread.
        List<HomeDashboardProjection.AppRow> decisionRows = dashboard == old.dashboard
                ? old.decisionRows : HomeDashboardProjection.appRows(dashboard);
        return new State(dashboard, decisionRows, memory, stats, ds, ms, ss,
                sources.elapsedRealtimeMs(), sources.wallTimeMs(), de, dw, me, mw, se, sw, true);
    }

    public static final class ZramDetails {
        public final boolean available;
        public final long originalBytes, compressedBytes, memoryUsedBytes;
        private ZramDetails(boolean available, long original, long compressed, long used) {
            this.available = available;
            originalBytes = original;
            compressedBytes = compressed;
            memoryUsedBytes = used;
        }
    }

    public static ZramDetails parseZramDetails(String text) {
        if (text != null && text.length() <= 4096) {
            String[] parts = text.trim().split("\\s+");
            if (parts.length >= 7) {
                try {
                    long original = Long.parseLong(parts[0]);
                    long compressed = Long.parseLong(parts[1]);
                    long used = Long.parseLong(parts[2]);
                    for (String part : parts) if (Long.parseLong(part) < 0) throw new NumberFormatException();
                    return new ZramDetails(true, original, compressed, used);
                } catch (NumberFormatException ignored) { }
            }
        }
        return new ZramDetails(false, -1, -1, -1);
    }

    public interface ZramSource {
        String read() throws IOException;
    }

    /**
     * Reads ZRAM statistics, preferring the root shell.
     *
     * <p>The {@code /sys/block/zram0/mm_stat} node is not readable by an unprivileged app under
     * SELinux, so the direct file read usually fails and every card reported "unavailable" on a
     * device where the data is in fact present. The manager already holds root, so the node is read
     * through the root shell first and the plain file read remains only as a fallback.
     *
     * <p>Called on demand from the memory card's detail page, never from the dashboard's periodic
     * sampling: a root round trip every couple of seconds would be a real cost for a number that
     * only changes slowly.
     */
    public static ZramDetails loadZramDetails() {
        return loadZramDetails(() -> {
            try {
                nep.timeline.cfreezer.shared.local.RootCommandExecutor.Result result =
                        nep.timeline.cfreezer.shared.local.RootCommandExecutor.runQuiet(
                                "cat /sys/block/zram0/mm_stat 2>/dev/null");
                if (result != null && result.isSuccess()) {
                    java.util.List<String> lines = result.getOut();
                    if (lines != null && !lines.isEmpty()) {
                        String joined = String.join(" ", lines).trim();
                        if (!joined.isEmpty()) {
                            return joined;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to the direct read below.
            }
            return readText("/sys/block/zram0/mm_stat");
        });
    }

    public static ZramDetails loadZramDetails(ZramSource source) {
        try { return parseZramDetails(source.read()); }
        catch (IOException | SecurityException error) { return parseZramDetails(null); }
    }

    private static String readText(String path) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            StringBuilder result = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                if (result.length() + count > 131072) throw new IOException("oversized memory source");
                result.append(buffer, 0, count);
            }
            return result.toString();
        }
    }
}
