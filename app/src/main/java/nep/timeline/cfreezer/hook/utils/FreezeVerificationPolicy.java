package nep.timeline.cfreezer.hook.utils;

/** Keeps post-freeze consistency checks bounded so frozen apps do not prevent deep idle. */
public final class FreezeVerificationPolicy {
    private static final long FIRST_CHECK_DELAY_MS = 30_000L;
    private static final long SECOND_CHECK_DELAY_MS = 120_000L;

    private FreezeVerificationPolicy() {
    }

    public static long nextDelayMs(int completedChecks) {
        if (completedChecks <= 0) {
            return FIRST_CHECK_DELAY_MS;
        }
        if (completedChecks == 1) {
            return SECOND_CHECK_DELAY_MS;
        }
        return 0L;
    }
}
