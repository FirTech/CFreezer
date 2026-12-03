package nep.timeline.cfreezer.hook.handlers;

import java.util.function.Supplier;

final class AudioPlaybackStatePolicy {
    enum PlayerEvidence {
        INACTIVE,
        STARTED_WITHOUT_ROUTE,
        STARTED_ROUTE_UNKNOWN,
        STARTED_WITH_ROUTE;

        static PlayerEvidence from(boolean started, Boolean hasOutputRoute) {
            if (!started)
                return INACTIVE;
            if (hasOutputRoute == null)
                return STARTED_ROUTE_UNKNOWN;
            return hasOutputRoute ? STARTED_WITH_ROUTE : STARTED_WITHOUT_ROUTE;
        }

        static PlayerEvidence strongest(PlayerEvidence first, PlayerEvidence second) {
            return first.compareTo(second) >= 0 ? first : second;
        }
    }

    enum SessionEvidence {
        PLAYING, PAUSED_OR_STOPPED, OTHER, UNAVAILABLE;

        Boolean isPlaying() {
            return this == UNAVAILABLE ? null : this == PLAYING;
        }
    }

    private AudioPlaybackStatePolicy() {
    }

    static Boolean resolve(PlayerEvidence player, boolean routingObserved, boolean pausedAfterLastStart,
                           boolean backgroundMusic, Supplier<SessionEvidence> session,
                           Supplier<Boolean> musicOutputActive) {
        if (player == null)
            return session.get().isPlaying();
        if (player == PlayerEvidence.INACTIVE)
            return false;
        // An empty array is also the default on ROMs that never publish routes.
        if (player == PlayerEvidence.STARTED_WITHOUT_ROUTE && routingObserved)
            return session.get().isPlaying();
        // A replacement track can report STARTED after an older one pauses and keep that
        // state after AudioPolicy stops its output. Check the negative output signal for all
        // background music, regardless of player event order or media-session availability.
        if (backgroundMusic && Boolean.FALSE.equals(musicOutputActive.get()))
            return session.get() == SessionEvidence.PLAYING;
        if (!pausedAfterLastStart)
            return true;
        return switch (session.get()) {
            case PLAYING -> true;
            case PAUSED_OR_STOPPED -> false;
            // An active device stream does not identify the paused UID.
            case OTHER, UNAVAILABLE -> backgroundMusic ? null : true;
        };
    }

    static boolean shouldKeepAudioExemption(Boolean playback, boolean recentEvidence) {
        return playback != null ? playback : recentEvidence;
    }
}
