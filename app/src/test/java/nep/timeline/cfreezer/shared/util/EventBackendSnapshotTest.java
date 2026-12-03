package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class EventBackendSnapshotTest {
    @Test
    public void roundTripsAvailabilityWithoutReasonsOrRuntimeState() {
        Map<Integer, Boolean> input = new LinkedHashMap<>();
        input.put(100, true);
        input.put(104, false);

        Map<Integer, Boolean> decoded = EventBackendSnapshot.decode(EventBackendSnapshot.encode(input));

        assertTrue(decoded.get(100));
        assertFalse(decoded.get(104));
    }

    @Test
    public void ignoresMalformedEntries() {
        Map<Integer, Boolean> decoded = EventBackendSnapshot.decode("100=1;bad;104=x");
        assertEquals(2, decoded.size());
        assertTrue(decoded.get(100));
        assertFalse(decoded.get(104));
    }

    @Test
    public void channelEvidenceIsBackwardCompatibleAndKeepsIndependentStatuses() {
        String encoded = EventBackendSnapshot.appendMillet("100=1;102=1", Map.of(
                EventBackendSnapshot.Channel.NETWORK, EventBackendSnapshot.Status.RECEIVED,
                EventBackendSnapshot.Channel.BINDER, EventBackendSnapshot.Status.WAITING,
                EventBackendSnapshot.Channel.SIGNAL, EventBackendSnapshot.Status.MISSING
        ));
        assertEquals(Map.of(100, true, 102, true), EventBackendSnapshot.decode(encoded));
        var millet = EventBackendSnapshot.decodeMillet(encoded + ";millet.MONITOR=FUTURE");
        assertEquals(EventBackendSnapshot.Status.RECEIVED, millet.get(EventBackendSnapshot.Channel.NETWORK));
        assertEquals(EventBackendSnapshot.Status.WAITING, millet.get(EventBackendSnapshot.Channel.BINDER));
        assertEquals(EventBackendSnapshot.Status.MISSING, millet.get(EventBackendSnapshot.Channel.SIGNAL));
        assertFalse(millet.containsKey(EventBackendSnapshot.Channel.MONITOR));
        assertTrue(EventBackendSnapshot.decodeMillet("102=1").isEmpty());
    }
}
