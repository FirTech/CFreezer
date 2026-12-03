package nep.timeline.cfreezer.hook.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AudioProbeStateTest {
    @Test public void slowProbeHasAFiniteWaitAndIsNotEnqueuedMultipleTimes() {
        AudioProbeState state = new AudioProbeState();
        int revision = state.begin(0L, true);
        assertEquals(0, revision);
        assertEquals(-1, state.begin(1L, true));
        assertEquals(1_000L, state.remainingWaitMs(500L));
        assertEquals(0L, state.remainingWaitMs(1_500L));
        assertEquals(-1, state.begin(1_501L, true));
        assertTrue(state.complete(revision, 2_000L));
        assertEquals(-1, state.begin(2_001L, true));
    }

    @Test public void aRecentPlayerEventProbeCannotVetoAFreeze() {
        AudioProbeState state = new AudioProbeState();
        int playbackEvent = state.begin(100L, false);
        assertTrue(state.complete(playbackEvent, 110L));
        assertEquals(-1, state.begin(120L, false));

        int background = state.begin(121L, true);
        assertTrue(background >= 0);
        assertTrue(state.complete(background, 132L));
        assertEquals(-1, state.begin(140L, true));
    }

    @Test public void anInFlightPlayerEventProbeDoesNotCountAsFreezeEvidence() {
        AudioProbeState state = new AudioProbeState();
        int playbackEvent = state.begin(100L, false);
        assertEquals(-1, state.begin(101L, true));
        assertTrue(state.complete(playbackEvent, 102L));
        assertTrue(state.begin(103L, true) >= 0);
    }

    @Test public void aNewPlayerEventInvalidatesAnInFlightResult() {
        AudioProbeState state = new AudioProbeState();
        int beforeStop = state.begin(0L, true);
        state.invalidate();
        assertFalse(state.complete(beforeStop, 1L));
        int afterStop = state.begin(2L, true);
        assertEquals(1, afterStop);
        assertTrue(state.complete(afterStop, 3L));
    }
}
