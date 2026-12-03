package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.*;

import java.lang.reflect.Field;
import java.util.function.Supplier;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.shared.util.DashboardSnapshot;
import nep.timeline.cfreezer.shared.util.DecisionTimeline;
import nep.timeline.cfreezer.shared.util.FreezeAppStats;
import nep.timeline.cfreezer.shared.util.FreezeDurationStats;

public class FreezeObservabilitySnapshotTest {
    @Before public void installPureClockLedger() throws Exception {
        FreezeObservability.resetForTests();
        Field ledger = FreezeObservability.class.getDeclaredField("ledger");
        ledger.setAccessible(true);
        ledger.set(null, new DashboardSnapshot.Ledger("test-boot", "test-session", new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return 1700000000123L; }
            public long elapsedRealtimeMs() { return 500L; }
        }));
    }

    @After public void reset() { FreezeObservability.resetForTests(); }

    @Test public void coreRecordsCorrectDomainsAndPublishesEveryChannelOnlyAfterSuccess() {
        FreezeObservability.recordDecision("com.a", 10, "freeze", "ok", 8L, 321L);
        FreezeObservability.recordFreezeDuration(8L);
        FreezeObservability.recordThawDuration(4L);
        DashboardSnapshot.Snapshot snapshot = FreezeObservability.dashboardSnapshot();
        assertEquals("test-session", snapshot.sessionId);
        assertEquals(1700000000123L, snapshot.timeline.get(0).wallTimeMs);
        assertEquals(321L, snapshot.applications.get("com.a#10").lastFreezeAtElapsedMs);
        assertEquals(8L, snapshot.freezeDuration.lastMs);
        assertEquals(4L, snapshot.thawDuration.lastMs);
        retry(DashboardSnapshot.SETTINGS_KEY, FreezeObservability::pollDashboardChange);
        retry(DecisionTimeline.SETTINGS_KEY, FreezeObservability::pollTimelineChange);
        retry(FreezeDurationStats.SETTINGS_KEY, FreezeObservability::pollDurationChange);
        retry(FreezeAppStats.SETTINGS_KEY, FreezeObservability::pollAppStatsChange);
        FreezeObservability.recordDecision("com.a", 10, "thaw", "ok", 4L, 400L);
        assertNotNull(FreezeObservability.pollDashboardChange());
        assertNotNull(FreezeObservability.pollTimelineChange());
        assertNotNull(FreezeObservability.pollAppStatsChange());
        assertNull(FreezeObservability.pollDurationChange());
    }

    private void retry(String key, Supplier<String> poller) {
        String pending = poller.get();
        assertNotNull(pending);
        assertEquals(pending, poller.get());
        assertFalse(FreezeObservability.writeSnapshotIfChanged(key, pending, (k, v) -> false));
        assertEquals(pending, poller.get());
        try {
            FreezeObservability.writeSnapshotIfChanged(key, pending, (k, v) -> {
                throw new IllegalStateException("provider unavailable");
            });
            fail("expected provider failure");
        } catch (IllegalStateException expected) { }
        assertEquals(pending, poller.get());
        assertTrue(FreezeObservability.writeSnapshotIfChanged(key, pending, (k, v) -> true));
        assertNull(poller.get());
        assertFalse(FreezeObservability.writeSnapshotIfChanged(key, pending, (k, v) -> {
            fail("unchanged IPC"); return true;
        }));
    }

    @Test public void emptySessionOverwritesAllLegacyChannelsInsteadOfRetainingOldData() {
        retry(DashboardSnapshot.SETTINGS_KEY, FreezeObservability::pollDashboardChange);
        retry(DecisionTimeline.SETTINGS_KEY, FreezeObservability::pollTimelineChange);
        retry(FreezeDurationStats.SETTINGS_KEY, FreezeObservability::pollDurationChange);
        retry(FreezeAppStats.SETTINGS_KEY, FreezeObservability::pollAppStatsChange);
        assertEquals("", FreezeObservability.timelineSnapshot());
        assertEquals("", FreezeObservability.appStatsSnapshot());
        assertEquals(0L, FreezeObservability.dashboardSnapshot().freezes);
    }

    @Test public void acknowledgingAnOlderSnapshotDoesNotLoseANewerDecision() {
        FreezeObservability.recordDecision("com.a", 0, "freeze", "ok", 1L, 1L);
        String old = FreezeObservability.pollDashboardChange();
        FreezeObservability.recordDecision("com.a", 0, "freeze", "ok", 1L, 2L);
        FreezeObservability.writeSnapshotIfChanged(DashboardSnapshot.SETTINGS_KEY, old, (k, v) -> true);
        String newer = FreezeObservability.pollDashboardChange();
        assertNotNull(newer);
        assertEquals(2L, DashboardSnapshot.decode(newer).freezes);
    }
}
