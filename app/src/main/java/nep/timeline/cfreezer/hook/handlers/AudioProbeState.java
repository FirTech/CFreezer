package nep.timeline.cfreezer.hook.handlers;

/** One outstanding playback probe per application. Events invalidate answers already in flight. */
public final class AudioProbeState {
    private static final long MAX_WAIT_MS = 1_500L;
    private static final long RESULT_MAX_AGE_MS = 2_000L;

    private long completedAt = -1L;
    private long requestedAt = -1L;
    private int revision;
    private boolean freezeCheckRequested;
    private boolean freezeChecked;

    public synchronized int begin(long now, boolean freezeCheck) {
        if (requestedAt >= 0L)
            return -1;
        // A player callback can arrive before AudioPolicy finishes stopping the output.
        // A callback probe cannot substitute for evidence taken for the freeze decision.
        if (completedAt >= 0L && now - completedAt < RESULT_MAX_AGE_MS && (!freezeCheck || freezeChecked))
            return -1;
        requestedAt = now;
        freezeCheckRequested = freezeCheck;
        return revision;
    }

    public synchronized long remainingWaitMs(long now) {
        if (requestedAt < 0L)
            return 0L;
        return Math.max(0L, MAX_WAIT_MS - (now - requestedAt));
    }

    public synchronized boolean complete(int startedRevision, long now) {
        requestedAt = -1L;
        if (revision != startedRevision)
            return false;
        completedAt = now;
        freezeChecked = freezeCheckRequested;
        return true;
    }

    public synchronized void invalidate() {
        revision++;
        completedAt = -1L;
    }
}
