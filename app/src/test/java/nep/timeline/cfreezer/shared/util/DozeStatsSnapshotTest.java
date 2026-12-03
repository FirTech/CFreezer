package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class DozeStatsSnapshotTest {

    private static DozeStatsSnapshot sample() {
        Map<String, Long> apps = new LinkedHashMap<>();
        apps.put("com.example.a#0", 12_000L);
        apps.put("com.example.b#0", 3_000L);
        return new DozeStatsSnapshot("sess-1", 60_000L, 30_000L, 5_000L, 4L, 2L, 9_000L, 1,
                "进入自然打盹", apps);
    }

    @Test public void aSnapshotSurvivesTheRoundTrip() {
        DozeStatsSnapshot decoded = DozeStatsSnapshot.decode(sample().encode());

        assertNotNull(decoded);
        assertEquals("sess-1", decoded.sessionId);
        assertEquals(60_000L, decoded.naturalDeepMs);
        assertEquals(30_000L, decoded.forcedDeepMs);
        assertEquals(5_000L, decoded.lightMs);
        assertEquals(4L, decoded.naturalEntries);
        assertEquals(2L, decoded.forcedEntries);
        assertEquals(9_000L, decoded.lastEventMs);
        assertEquals("进入自然打盹", decoded.lastEvent);
        assertEquals(1, decoded.state);
        assertEquals(Long.valueOf(12_000L), decoded.apps.get("com.example.a#0"));
        assertEquals(Long.valueOf(3_000L), decoded.apps.get("com.example.b#0"));
    }

    @Test public void anEmptyApplicationTailStillDecodes() {
        DozeStatsSnapshot snapshot = new DozeStatsSnapshot("s", 1L, 2L, 3L, 4L, 5L, 6L, 1, "e",
                Map.of());
        DozeStatsSnapshot decoded = DozeStatsSnapshot.decode(snapshot.encode());

        assertNotNull(decoded);
        assertTrue(decoded.apps.isEmpty());
        assertEquals(1L, decoded.naturalDeepMs);
    }

    @Test public void malformedValuesYieldNullRatherThanPartialNumbers() {
        // A truncated or foreign value must not be rendered as a real reading.
        assertNull(DozeStatsSnapshot.decode(null));
        assertNull(DozeStatsSnapshot.decode(""));
        assertNull(DozeStatsSnapshot.decode("DOZE1|old|format"));
        assertNull(DozeStatsSnapshot.decode("DOZE2|only|three|fields"));
    }

    @Test public void separatorsInsideTheEventTextCannotBreakTheLayout() {
        DozeStatsSnapshot snapshot = new DozeStatsSnapshot("s|1", 1L, 0L, 0L, 0L, 0L, 0L, 2,
                "a|b,c=d", Map.of());
        DozeStatsSnapshot decoded = DozeStatsSnapshot.decode(snapshot.encode());

        assertNotNull(decoded);
        assertEquals(1L, decoded.naturalDeepMs);
        assertTrue("the event text is cleaned, not used as a separator", decoded.lastEvent.length() > 0);
    }

    @Test public void negativeValuesAreClampedInsteadOfPropagating() {
        DozeStatsSnapshot snapshot = new DozeStatsSnapshot("s", -5L, -1L, -2L, -3L, -4L, -9L, 0, "",
                Map.of());
        assertEquals(0L, snapshot.naturalDeepMs);
        assertEquals(0L, snapshot.forcedDeepMs);
        assertEquals(0L, snapshot.lightMs);
        assertEquals(0L, snapshot.naturalEntries);
        assertEquals(0L, snapshot.forcedEntries);
    }

    @Test public void anUnknownApplicationRowIsSkippedRatherThanGuessed() {
        DozeStatsSnapshot decoded = DozeStatsSnapshot.decode(
                "DOZE2|s|1|2|3|4|5|6|1|e|,broken,=9,ok#0=7");
        assertNotNull(decoded);
        assertEquals(Long.valueOf(7L), decoded.apps.get("ok#0"));
        assertTrue(decoded.apps.size() <= 2);
    }

    @Test public void progressIsEmptyWhenNothingHasBeenObserved() {
        DozeStatsSnapshot snapshot = new DozeStatsSnapshot("s", 0L, 0L, 0L, 0L, 0L, -1L, 0, "", Map.of());
        assertTrue(snapshot.isEmpty());
    }

    @Test public void durationFormattingStaysCompact() {
        assertEquals("0s", DozeStatsSnapshot.formatDuration(0L));
        assertEquals("42s", DozeStatsSnapshot.formatDuration(42_000L));
        assertEquals("5m12s", DozeStatsSnapshot.formatDuration(312_000L));
        assertEquals("1h23m", DozeStatsSnapshot.formatDuration(4_980_000L));
    }
}
