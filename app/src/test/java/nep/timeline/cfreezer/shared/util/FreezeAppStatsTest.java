package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class FreezeAppStatsTest {
    @Test
    public void countsFreezeThawFailureAndRescueSeparately() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        String key = FreezeAppStats.key("com.tencent.mm", 0);

        FreezeAppStats.recordFreeze(stats, key, 42L, 1000L);
        FreezeAppStats.recordFreeze(stats, key, 30L, 2000L);
        FreezeAppStats.recordThaw(stats, key);
        FreezeAppStats.recordFailure(stats, key);
        FreezeAppStats.recordRescue(stats, key);

        FreezeAppStats.Counters counters = stats.get(key);
        assertEquals(2, counters.freezes);
        assertEquals(1, counters.thaws);
        assertEquals(1, counters.failures);
        assertEquals(1, counters.rescues);
        assertEquals(30L, counters.lastFreezeCostMs);
        assertEquals(2000L, counters.lastFreezeAtMs);
    }

    @Test
    public void thawsDoNotCreateAFreezeCount() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();

        FreezeAppStats.recordThaw(stats, FreezeAppStats.key("com.a", 0));

        assertEquals(0, stats.get(FreezeAppStats.key("com.a", 0)).freezes);
        assertEquals(1, stats.get(FreezeAppStats.key("com.a", 0)).thaws);
    }

    @Test
    public void userIdIsPartOfTheKey() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();

        FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.a", 0), 5L, 1L);
        FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.a", 10), 5L, 1L);
        FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.a", 10), 5L, 1L);

        assertEquals(2, stats.size());
        assertEquals(1, stats.get("com.a#0").freezes);
        assertEquals(2, stats.get("com.a#10").freezes);
    }

    @Test
    public void evictionKeepsTheMapBounded() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        for (int index = 0; index < FreezeAppStats.MAX_ENTRIES + 20; index++) {
            FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.app" + index, 0), 1L, 1L);
        }

        assertEquals(FreezeAppStats.MAX_ENTRIES, stats.size());
        assertTrue("oldest entries must be the ones dropped", stats.containsKey("com.app20#0"));
    }

    @Test
    public void roundTripsThroughEncodeDecode() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        String key = FreezeAppStats.key("com.tencent.mm", 0);
        FreezeAppStats.recordFreeze(stats, key, 42L, 1700000000000L);
        FreezeAppStats.recordThaw(stats, key);
        FreezeAppStats.recordFailure(stats, key);

        Map<String, FreezeAppStats.Counters> decoded =
                FreezeAppStats.decode(FreezeAppStats.encode(stats));

        assertEquals(1, decoded.size());
        FreezeAppStats.Counters counters = decoded.get(key);
        assertEquals(1, counters.freezes);
        assertEquals(1, counters.thaws);
        assertEquals(1, counters.failures);
        assertEquals(42L, counters.lastFreezeCostMs);
        assertEquals(1700000000000L, counters.lastFreezeAtMs);
    }

    @Test
    public void malformedRowsAreSkippedWithoutLosingTheGoodOnes() {
        String encoded = "garbage\n"
                + "com.good#0|3|1|0|0|12|99\n"
                + "com.bad#0|not-a-number|1|0|0|12|99\n"
                + "no-separator|1|1|0|0|1|1";

        Map<String, FreezeAppStats.Counters> decoded = FreezeAppStats.decode(encoded);

        assertEquals(1, decoded.size());
        assertEquals(3, decoded.get("com.good#0").freezes);
    }

    @Test
    public void encodeDecodeOfEmptyMapIsEmpty() {
        assertEquals("", FreezeAppStats.encode(new LinkedHashMap<>()));
        assertTrue(FreezeAppStats.decode("").isEmpty());
        assertTrue(FreezeAppStats.decode(null).isEmpty());
    }

    @Test
    public void newlineInsideTheKeyCannotForgeARow() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        FreezeAppStats.recordFreeze(stats, "com.a\ncom.b#0|9|9|9|9|9|9#0", 1L, 1L);

        String encoded = FreezeAppStats.encode(stats);

        assertEquals(1, encoded.split("\n").length);
        assertEquals(1, FreezeAppStats.decode(encoded).size());
    }

    @Test
    public void trackedApplicationsReportsSnapshotSize() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();
        FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.a", 0), 1L, 1L);
        FreezeAppStats.recordFreeze(stats, FreezeAppStats.key("com.b", 0), 1L, 1L);

        assertEquals(2, FreezeAppStats.trackedApplications(stats));
        assertEquals(0, FreezeAppStats.trackedApplications(null));
    }

    @Test
    public void blankKeyIsRejectedInsteadOfCreatingAnAnonymousBucket() {
        Map<String, FreezeAppStats.Counters> stats = new LinkedHashMap<>();

        assertTrue(FreezeAppStats.encode(stats).isEmpty());
    }
}
