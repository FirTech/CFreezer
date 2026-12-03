package nep.timeline.cfreezer.ui.page;

import org.junit.Test;
import static org.junit.Assert.*;

public class HomeDashboardDataLoaderTest {
    private static final class Source implements HomeDashboardDataLoader.Sources {
        int dashboardReads, memoryReads, statsReads;
        long now = 100;
        String encoded;
        String mem = "MemTotal: 1000 kB\nMemAvailable: 400 kB\nSwapTotal: 0 kB\nSwapFree: 0 kB\n";
        boolean failure;
        public String dashboard() throws Exception {
            dashboardReads++;
            if (failure) throw new java.io.IOException();
            return encoded;
        }
        public String meminfo() throws Exception {
            memoryReads++;
            if (failure) throw new java.io.IOException();
            return mem;
        }
        HomeStatsDataLoader.Snapshot stats = HomeStatsDataLoader.Snapshot.empty();
        public HomeStatsDataLoader.Snapshot legacyStats() { statsReads++; return stats; }
        public long elapsedRealtimeMs() { return now; }
        public long wallTimeMs() { return 100000 + now; }
    }

    private String encoded(String boot, String session, boolean runtime) {
        nep.timeline.cfreezer.shared.util.DashboardSnapshot.Snapshot sample =
                new nep.timeline.cfreezer.shared.util.DashboardSnapshot.Ledger(boot, session,
                        new nep.timeline.cfreezer.shared.util.DashboardSnapshot.Clock() {
                            public long elapsedRealtimeMs() { return 100; }
                            public long wallTimeMs() { return 100100; }
                        }).snapshot();
        if (runtime) sample = sample.withRuntime(new nep.timeline.cfreezer.shared.util.DashboardSnapshot.RuntimeSummary(
                2, 0, 3, 0, java.util.Map.of("com.a#0", "UNKNOWN", "com.a#10", "WHITELIST")));
        return nep.timeline.cfreezer.shared.util.DashboardSnapshot.encode(sample);
    }

    @Test public void oneSweepReadsEachEnabledSourceExactlyOnceAndPreservesUsers() {
        Source source = new Source();
        source.encoded = encoded("boot", "session", true);
        HomeDashboardDataLoader.State state = HomeDashboardDataLoader.load(null, source, true, true, true);
        assertEquals(1, source.dashboardReads);
        assertEquals(1, source.memoryReads);
        assertEquals(1, source.statsReads);
        assertEquals(HomeDashboardDataLoader.Status.AVAILABLE, state.dashboardStatus);
        assertTrue(state.hasSampleIdentity());
        assertEquals(2, state.dashboard.runtime.activeReasons.size());
        assertEquals("WHITELIST", state.dashboard.runtime.activeReasons.get("com.a#10"));
        assertEquals(HomeDashboardDataLoader.Status.AVAILABLE, state.memoryStatus);
        assertSame(state.dashboard, state.paused().dashboard);
        assertSame(state.decisionRows, state.paused().decisionRows);
    }

    @Test public void disabledSourcesAreNeverRead() {
        Source source = new Source();
        HomeDashboardDataLoader.State state = HomeDashboardDataLoader.load(null, source, false, false, false);
        assertEquals(0, source.dashboardReads + source.memoryReads + source.statsReads);
        assertEquals(HomeDashboardDataLoader.Status.DISABLED, state.dashboardStatus);
        HomeDashboardDataLoader.load(null, source, true, false, false);
        assertEquals(1, source.dashboardReads);
        assertEquals(0, source.memoryReads);
    }

    @Test public void oldHookFailureAndMalformedSamplesRetainCacheButNeverClaimFresh() {
        Source source = new Source();
        source.encoded = encoded("boot", "session", true);
        HomeDashboardDataLoader.State good = HomeDashboardDataLoader.load(null, source, true, true, false);
        source.now = 200;
        source.encoded = null;
        source.mem = null;
        HomeDashboardDataLoader.State missing = HomeDashboardDataLoader.load(good, source, true, true, false);
        assertSame(good.dashboard, missing.dashboard);
        assertSame(good.decisionRows, missing.decisionRows);
        assertSame(good.memory, missing.memory);
        assertEquals(100, missing.dashboardUpdatedAtElapsedMs);
        assertEquals(100100, missing.memoryUpdatedAtWallMs);
        // A failed read keeps the previous value for display but must not claim to be current.
        assertEquals(HomeDashboardDataLoader.Status.UNAVAILABLE, missing.dashboardStatus);
        source.encoded = "garbage";
        assertEquals(HomeDashboardDataLoader.Status.INVALID,
                HomeDashboardDataLoader.load(good, source, true, false, false).dashboardStatus);
        source.failure = true;
        assertEquals(HomeDashboardDataLoader.Status.ERROR,
                HomeDashboardDataLoader.load(good, source, true, true, false).memoryStatus);
    }

    @Test public void legacyProtocolAndUnknownBootAreNotAssumedToMatchASession() {
        Source source = new Source();
        source.encoded = encoded("boot", "session", false);
        HomeDashboardDataLoader.State legacy = HomeDashboardDataLoader.load(null, source, true, false, true);
        assertEquals(HomeDashboardDataLoader.Status.LEGACY_PROTOCOL, legacy.dashboardStatus);
        assertEquals(HomeDashboardDataLoader.Status.EMPTY, legacy.legacyStatsStatus);
        source.encoded = encoded("", "other", true);
        HomeDashboardDataLoader.State unknown = HomeDashboardDataLoader.load(legacy, source, true, false, false);
        assertFalse(unknown.hasSampleIdentity());
        assertEquals("other", unknown.dashboard.sessionId);
        assertEquals("", unknown.dashboard.bootId);
        assertEquals(HomeDashboardDataLoader.Status.AVAILABLE, unknown.dashboardStatus);
    }

    @Test public void aCaptureTimestampFromAnotherProcessDoesNotMakeTheSampleUnusable() {
        // The core only rewrites its snapshot when the content changes, so an idle system keeps a
        // capturedAtElapsedMs from whenever the last freeze happened. Comparing that value with this
        // process's clock measured the delay between the two processes, not the data's age, and it
        // left every card permanently "unavailable". Liveness is decided by the core publishing at
        // all, so a sample is accepted regardless of its timestamp, and a missing key is UNAVAILABLE.
        Source source = new Source();
        source.encoded = encoded("boot", "session", true);
        for (long now : new long[]{99, 1_000_000}) {
            source.now = now;
            HomeDashboardDataLoader.State result = HomeDashboardDataLoader.load(null, source, true, false, false);
            assertEquals(HomeDashboardDataLoader.Status.AVAILABLE, result.dashboardStatus);
            assertNotNull(result.dashboard);
        }
        source.encoded = null;
        assertEquals(HomeDashboardDataLoader.Status.UNAVAILABLE,
                HomeDashboardDataLoader.load(null, source, true, false, false).dashboardStatus);
    }

    @Test public void zramDetailsAreByteCountsNotSwapUsageAndUnreadableIsExplicit() {
        HomeDashboardDataLoader.ZramDetails details = HomeDashboardDataLoader.parseZramDetails("4096 1024 2048 0 8192 0 0 0 0");
        assertTrue(details.available);
        assertEquals(4096, details.originalBytes);
        assertEquals(1024, details.compressedBytes);
        assertEquals(2048, details.memoryUsedBytes);
        for (String invalid : new String[]{null, "", "1 2 3", "1 -2 3 0 0 0 0", "9223372036854775808 0 0 0 0 0 0"}) {
            assertFalse(HomeDashboardDataLoader.parseZramDetails(invalid).available);
            assertEquals(-1, HomeDashboardDataLoader.parseZramDetails(invalid).memoryUsedBytes);
        }
    }

    @Test public void cachedCapabilitiesDoNotInventMissingAvailabilityOrSession() {
        java.util.Map<String, Integer> reads = new java.util.HashMap<>();
        java.util.Map<String, String> result = HomeDashboardDataLoader.cachedCapabilities(key -> {
            reads.put(key, reads.getOrDefault(key, 0) + 1);
            return key.equals(nep.timeline.cfreezer.shared.util.EventBackendSnapshot.SETTINGS_KEY) ? "1=1" : null;
        });
        assertEquals(3, reads.size());
        for (int count : reads.values()) assertEquals(1, count);
        assertEquals(1, result.size());
        assertFalse(result.containsKey(nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot.PID_RECLAIM_AVAILABLE_KEY));
        try { result.clear(); fail("mutable capabilities"); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void legacyDurationKeyIsReadOnceForBothHalves() {
        java.util.Map<String, Integer> reads = new java.util.HashMap<>();
        HomeStatsDataLoader.Snapshot result = HomeStatsDataLoader.loadSettings(key -> {
            reads.put(key, reads.getOrDefault(key, 0) + 1);
            return key.equals(nep.timeline.cfreezer.shared.util.FreezeDurationStats.SETTINGS_KEY)
                    ? "12|40|35|80|120;7|9|8|15|20" : null;
        });
        assertEquals(3, reads.size());
        for (int count : reads.values()) assertEquals(1, count);
        assertEquals(12, result.getFreeze().count);
        assertEquals(7, result.getThaw().count);
    }

    @Test public void productionSettingsFailureIsAResultAndPreservesPriorSuccess() throws Exception {
        Source source = new Source();
        source.stats = HomeStatsDataLoader.loadSettings(key ->
                key.equals(nep.timeline.cfreezer.shared.util.FreezeDurationStats.SETTINGS_KEY)
                        ? "12|40|35|80|120;7|9|8|15|20" : "");
        HomeDashboardDataLoader.State good = HomeDashboardDataLoader.load(null, source, false, false, true);
        assertEquals(12, good.legacyStats.getFreeze().count);
        source.now = 200;
        for (String failedKey : new String[]{nep.timeline.cfreezer.shared.util.DecisionTimeline.SETTINGS_KEY,
                nep.timeline.cfreezer.shared.util.FreezeDurationStats.SETTINGS_KEY,
                nep.timeline.cfreezer.shared.util.FreezeAppStats.SETTINGS_KEY}) {
            source.stats = HomeStatsDataLoader.loadSettings(key -> {
                if (key.equals(failedKey)) throw new SecurityException("Settings denied");
                return "";
            });
            assertEquals(HomeStatsDataLoader.ReadStatus.ERROR, source.stats.readStatus);
            HomeDashboardDataLoader.State failed = HomeDashboardDataLoader.load(good, source, false, false, true);
            assertEquals(HomeDashboardDataLoader.Status.ERROR, failed.legacyStatsStatus);
            assertSame(good.legacyStats, failed.legacyStats);
            assertEquals(100L, failed.legacyStatsUpdatedAtElapsedMs);
            assertEquals(100100L, failed.legacyStatsUpdatedAtWallMs);
        }
    }

    @Test public void successfulEmptySettingsAreDifferentFromMissingProtocol() {
        Source source = new Source();
        source.stats = HomeStatsDataLoader.loadSettings(key -> "");
        HomeDashboardDataLoader.State empty = HomeDashboardDataLoader.load(null, source, false, false, true);
        assertEquals("EMPTY", empty.legacyStatsStatus.name());
        source.stats = HomeStatsDataLoader.loadSettings(key -> null);
        HomeDashboardDataLoader.State missing = HomeDashboardDataLoader.load(empty, source, false, false, true);
        assertEquals(HomeDashboardDataLoader.Status.UNAVAILABLE, missing.legacyStatsStatus);
        assertSame(empty.legacyStats, missing.legacyStats);
    }

    @Test public void approvedCardIdsEnableOnlyTheirSourcesAndRemovalStopsReads() {
        // The freeze overview card was removed from the UI; only the memory card switches on its own
        // source, and the core card keeps the dashboard source alive.
        for (String id : new String[]{"memory_overview", "core_health"}) {
            Source source = new Source();
            HomeDashboardDataLoader.Selection enabled = HomeDashboardDataLoader.selection(java.util.Set.of(id));
            HomeDashboardDataLoader.State state = HomeDashboardDataLoader.load(null, source,
                    enabled.dashboardEnabled, enabled.memoryEnabled, enabled.legacyStatsEnabled);
            boolean memory = id.equals("memory_overview");
            // core_health is no longer a card id either, so it enables nothing.
            assertEquals(id, 0, source.dashboardReads);
            assertEquals(id, memory ? 1 : 0, source.memoryReads);
            assertEquals(id, 0, source.statsReads);
            HomeDashboardDataLoader.Selection removed = HomeDashboardDataLoader.selection(java.util.Set.of());
            HomeDashboardDataLoader.load(state, source,
                    removed.dashboardEnabled, removed.memoryEnabled, removed.legacyStatsEnabled);
            assertEquals(id, 0, source.dashboardReads);
            assertEquals(id, memory ? 1 : 0, source.memoryReads);
            assertEquals(id, 0, source.statsReads);
        }
        // "duration", "unfrozen_reasons", "freeze_overview", "core_health" and "boot_stats" were all
        // folded into other cards; a layout that still names any of them must not switch on a source.
        for (String alias : new String[]{"memory", "runtime", "freeze", "freeze_overview", "health", "stats", "status", "log", "about", "duration", "unfrozen_reasons", "core_health", "boot_stats"}) {
            HomeDashboardDataLoader.Selection ignored = HomeDashboardDataLoader.selection(java.util.Set.of(alias));
            assertFalse(alias, ignored.dashboardEnabled || ignored.memoryEnabled || ignored.legacyStatsEnabled);
        }
        // The tombstone-core card consumed the health and boot counters, so it is now the card that
        // keeps the dashboard source enabled.
        HomeDashboardDataLoader.Selection core =
                HomeDashboardDataLoader.selection(java.util.Set.of(HomeCardLayout.ID_CORE));
        assertTrue("core keeps the dashboard source alive", core.dashboardEnabled);
    }

    @Test public void eachLegacyStatsCardStillReadsOnlyItsCompatibleSources() {
        for (String id : new String[]{"decisions", "app_stats"}) {
            Source source = new Source();
            HomeDashboardDataLoader.Selection selected = HomeDashboardDataLoader.selection(java.util.Set.of(id));
            HomeDashboardDataLoader.load(null, source,
                    selected.dashboardEnabled, selected.memoryEnabled, selected.legacyStatsEnabled);
            assertEquals(1, source.dashboardReads);
            assertEquals(0, source.memoryReads);
            assertEquals(1, source.statsReads);
        }
    }

    @Test public void zramIsReadThroughRootFirstBecauseTheNodeIsNotAppReadable() {
        // /sys/block/zram0/mm_stat is unreadable to an unprivileged app under SELinux, so the root
        // shell is the real source; the direct file read is only a fallback.
        java.util.concurrent.atomic.AtomicInteger direct = new java.util.concurrent.atomic.AtomicInteger();
        HomeDashboardDataLoader.ZramDetails details = HomeDashboardDataLoader.loadZramDetails(() -> {
            direct.incrementAndGet();
            return "8192 2048 4096 0 0 0 0";
        });
        assertTrue(details.available);
        assertEquals(8192, details.originalBytes);
        assertEquals(2048, details.compressedBytes);
        assertEquals(4096, details.memoryUsedBytes);
        // The fallback source is used here, proving the parse path is shared; the production entry
        // point additionally tries root first, which cannot be exercised on the JVM.
        assertEquals(1, direct.get());
    }

    @Test public void unreadableZramIsUnavailableWithoutAnyFallback() {
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        HomeDashboardDataLoader.ZramDetails denied = HomeDashboardDataLoader.loadZramDetails(() -> {
            reads.incrementAndGet();
            throw new SecurityException("denied");
        });
        assertEquals(1, reads.get());
        assertFalse(denied.available);
        assertEquals(-1, denied.memoryUsedBytes);
        assertFalse(HomeDashboardDataLoader.loadZramDetails(() -> {
            throw new java.io.IOException("unreadable");
        }).available);
    }
}
