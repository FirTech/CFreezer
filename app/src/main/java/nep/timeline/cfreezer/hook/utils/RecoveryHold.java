package nep.timeline.cfreezer.hook.utils;

/** Minimum time a recovered app can run after an AMS wake or an ANR. */
public final class RecoveryHold {
    private static final long INITIAL_FRAMEWORK_HOLD_MS = 15_000L;
    private static final long MAX_FRAMEWORK_HOLD_MS = 120_000L;
    private static final long FRAMEWORK_BURST_WINDOW_MS = 180_000L;
    private static final long ANR_HOLD_MS = 120_000L;
    private static final long ANR_REPEAT_WINDOW_MS = 600_000L;

    private long until;
    private long frameworkAt = -1L;
    private long frameworkDelay;
    private int frameworkGeneration = -1;
    private long lastAnrAt = -1L;

    public synchronized long onFrameworkWake(long now, int generation) {
        if (!claimFrameworkWake(generation))
            return 0L;

        frameworkDelay = nextDelay(now, frameworkAt, frameworkDelay);
        frameworkAt = now;
        until = Math.max(until, now + frameworkDelay);
        return frameworkDelay;
    }

    private static long nextDelay(long now, long last, long delay) {
        return last >= 0L && now - last <= FRAMEWORK_BURST_WINDOW_MS
                ? Math.min(MAX_FRAMEWORK_HOLD_MS, delay * 2L) : INITIAL_FRAMEWORK_HOLD_MS;
    }

    /** Deduplicates hand-offs by freeze generation, including wakes with their own refreeze policy. */
    public synchronized boolean claimFrameworkWake(int generation) {
        if (generation == frameworkGeneration)
            return false;
        frameworkGeneration = generation;
        return true;
    }

    /** Returns whether this is the first recovered ANR in the incident window. */
    public synchronized boolean onRecoveredAnr(long now) {
        boolean first = lastAnrAt < 0L || now - lastAnrAt >= ANR_REPEAT_WINDOW_MS;
        lastAnrAt = now;
        until = Math.max(until, now + ANR_HOLD_MS);
        return first;
    }

    public synchronized boolean isRepeatedFrameworkWake(long now) {
        return frameworkDelay > INITIAL_FRAMEWORK_HOLD_MS && now - frameworkAt <= FRAMEWORK_BURST_WINDOW_MS;
    }

    public synchronized long remainingMs(long now) {
        return Math.max(0L, until - now);
    }
}
