package nep.timeline.cfreezer.hook.handlers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static nep.timeline.cfreezer.hook.handlers.AudioPlaybackStatePolicy.PlayerEvidence.*;
import static nep.timeline.cfreezer.hook.handlers.AudioPlaybackStatePolicy.SessionEvidence.*;

import org.junit.Test;

public class AudioPlaybackStatePolicyTest {
    @Test
    public void confirmedIdleOutputClearsResidualTracksWhileAPlayingSessionIsPreserved() {
        assertFalse(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> OTHER, () -> false));
        assertNull(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> OTHER, () -> true));
        assertNull(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> OTHER, () -> null));
        assertTrue(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> PLAYING, () -> false));
    }

    @Test
    public void idleOutputRejectsABackgroundTrackStartedAfterThePreviousPlayerPaused() {
        assertFalse(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, false, true,
                () -> OTHER, () -> false));
    }

    @Test
    public void knownIdleOutputStillRejectsStalePlaybackWithoutAnAvailableSession() {
        assertFalse(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> UNAVAILABLE, () -> false));
    }

    @Test
    public void activeOutputStillProtectsALiveTrackWithoutAMediaSession() {
        assertTrue(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, false, true,
                () -> OTHER, () -> true));
    }

    @Test
    public void unavailableSessionDoesNotTurnOtherOutputIntoEvidenceForAPausedUid() {
        assertNull(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> UNAVAILABLE, () -> true));
    }

    @Test
    public void foregroundOrNonMusicTracksDoNotUseTheMusicOutputGate() {
        assertTrue(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, false, false,
                () -> OTHER, () -> { throw new AssertionError("Unexpected music probe"); }));
    }

    @Test
    public void anotherAppsMusicCannotGrantOrRefreshThePausedAppsExemption() {
        Boolean playback = AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, true,
                () -> OTHER, () -> true);
        assertNull(playback);
        assertFalse(AudioPlaybackStatePolicy.shouldKeepAudioExemption(playback, false));
        assertTrue(AudioPlaybackStatePolicy.shouldKeepAudioExemption(playback, true));
        assertTrue(AudioPlaybackStatePolicy.resolve(STARTED_WITH_ROUTE, true, true, false,
                () -> OTHER, () -> true));
    }

    @Test public void runningTrackWinsOverPausedSession() {
        assertTrue(resolveWithoutOutput(STARTED_WITH_ROUTE, true, false, PAUSED_OR_STOPPED));
    }

    @Test public void pausedTrackWinsOverStalePlayingSession() {
        assertFalse(resolveWithoutOutput(INACTIVE, true, true, PLAYING));
    }

    @Test public void sessionCanFillInForAnUnavailablePlayerSource() {
        assertTrue(resolveWithoutOutput(null, false, false, PLAYING));
        assertFalse(resolveWithoutOutput(null, false, false, OTHER));
    }

    @Test public void startedWithoutOutputNeedsAnActivelyPlayingSessionWhenRoutingIsSupported() {
        var players = strongest(from(false, true), from(true, false));
        assertFalse(resolveWithoutOutput(players, true, true, PAUSED_OR_STOPPED));
        assertTrue(resolveWithoutOutput(players, true, false, PLAYING));
        assertNull(resolveWithoutOutput(players, true, false, UNAVAILABLE));
        assertTrue(resolveWithoutOutput(strongest(players, from(true, true)), true, false, PAUSED_OR_STOPPED));
    }

    @Test public void explicitSessionPauseConfirmsAPlayerPauseEvenIfAnotherTrackRetainsItsRoute() {
        assertFalse(resolveWithoutOutput(STARTED_WITH_ROUTE, true, true, PAUSED_OR_STOPPED));
        assertTrue(resolveWithoutOutput(STARTED_WITH_ROUTE, true, true, PLAYING));
        assertTrue(resolveWithoutOutput(STARTED_WITH_ROUTE, true, true, OTHER));
        assertTrue(resolveWithoutOutput(STARTED_WITH_ROUTE, true, true, UNAVAILABLE));
    }

    @Test public void romWithoutOutputRoutingKeepsStartedTrackFallback() {
        assertTrue(resolveWithoutOutput(from(true, false), false, false, OTHER));
        assertTrue(resolveWithoutOutput(from(true, null), true, false, OTHER));
    }

    private static Boolean resolveWithoutOutput(AudioPlaybackStatePolicy.PlayerEvidence player,
            boolean routingObserved, boolean paused, AudioPlaybackStatePolicy.SessionEvidence session) {
        return AudioPlaybackStatePolicy.resolve(player, routingObserved, paused, false, () -> session, () -> null);
    }

    @Test public void unknownPlaybackKeepsOnlyRecentEvidence() {
        assertTrue(AudioPlaybackStatePolicy.shouldKeepAudioExemption(null, true));
        assertFalse(AudioPlaybackStatePolicy.shouldKeepAudioExemption(null, false));
        assertFalse(AudioPlaybackStatePolicy.shouldKeepAudioExemption(false, true));
    }
}
