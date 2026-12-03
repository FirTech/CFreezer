package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

import nep.timeline.cfreezer.shared.util.FreezeDurationStats;

public class HomeStatsDataLoaderTest {
    @Test
    public void parsesBothHalvesOfTheDurationSnapshot() {
        String encoded = "12|40|35|80|120;7|9|8|15|20";

        FreezeDurationStats.Summary freeze = HomeStatsDataLoader.freezeSummary(encoded);
        FreezeDurationStats.Summary thaw = HomeStatsDataLoader.thawSummary(encoded);

        assertEquals(12, freeze.count);
        assertEquals(40L, freeze.averageMs);
        assertEquals(80L, freeze.p95Ms);
        assertEquals(120L, freeze.maxMs);
        assertEquals(7, thaw.count);
        assertEquals(15L, thaw.p95Ms);
    }

    @Test
    public void malformedHalfYieldsEmptySummaryRatherThanTheOtherHalf() {
        // Only the invalid half is dropped; the half that did arrive still renders.
        assertEquals(0, HomeStatsDataLoader.freezeSummary("garbage;7|9|8|15|20").count);
        assertEquals(7, HomeStatsDataLoader.thawSummary("garbage;7|9|8|15|20").count);
        // A snapshot with only the freeze half is a truncated write: the readable half must still
        // render, while the absent one stays empty rather than borrowing the other's numbers.
        assertEquals(12, HomeStatsDataLoader.freezeSummary("12|40|35|80|120").count);
        assertEquals(0, HomeStatsDataLoader.thawSummary("12|40|35|80|120").count);
    }

    @Test
    public void emptyAndNullSnapshotsAreSafe() {
        assertEquals(0, HomeStatsDataLoader.freezeSummary(null).count);
        assertEquals(0, HomeStatsDataLoader.freezeSummary("").count);
        assertEquals(0, HomeStatsDataLoader.thawSummary(null).count);
    }

    @Test
    public void decisionsNewestFirstReversesWithoutMutatingTheSource() {
        HomeStatsDataLoader.Snapshot snapshot = new HomeStatsDataLoader.Snapshot(
                List.of(
                        new nep.timeline.cfreezer.shared.util.DecisionTimeline.Row(1L, "com.a", 0, "freeze", "ok", 1L),
                        new nep.timeline.cfreezer.shared.util.DecisionTimeline.Row(2L, "com.b", 0, "thaw", "ok", 1L)
                ),
                FreezeDurationStats.Summary.empty(),
                FreezeDurationStats.Summary.empty(),
                java.util.Collections.emptyMap()
        );

        List<nep.timeline.cfreezer.shared.util.DecisionTimeline.Row> newestFirst =
                HomeStatsDataLoader.decisionsNewestFirst(snapshot);

        assertEquals("com.b", newestFirst.get(0).packageName);
        assertEquals("com.a", newestFirst.get(1).packageName);
        assertEquals("com.a", snapshot.getDecisions().get(0).packageName);
    }

    @Test
    public void newestFirstOfEmptySnapshotIsEmptyNotAnError() {
        assertTrue(HomeStatsDataLoader.decisionsNewestFirst(null).isEmpty());
        assertTrue(HomeStatsDataLoader.decisionsNewestFirst(HomeStatsDataLoader.Snapshot.empty()).isEmpty());
        assertFalse(HomeStatsDataLoader.Snapshot.empty().getFreeze().count > 0);
    }
}
