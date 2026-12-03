package nep.timeline.cfreezer.shared.util;

import java.util.function.BooleanSupplier;

/**
 * Waits for a SIGSTOP to become visible in {@code /proc}, instead of reading it once.
 *
 * <p>{@code kill(pid, SIGSTOP)} returns as soon as the signal is queued; the target enters
 * {@code T} a moment later. Reading the state once right after the call is therefore a race, and
 * losing it is not harmless: on this device a two-process app verified 1/2, the rollback only
 * covered the process that had already been observed as stopped, and the other one stayed in
 * {@code T} until a manual SIGCONT.
 *
 * <p>The wait is bounded and short (6 attempts, 10 ms apart). The usual case is that the state is
 * already visible on the first read, so a healthy freeze costs no extra time at all.
 */
public final class FreezeStopPolicy {
    static final int ATTEMPTS = 6;
    static final long INTERVAL_MS = 10L;

    private FreezeStopPolicy() {
    }

    /** True as soon as {@code observedStopped} reports the stopped state, or when the budget runs out. */
    public static boolean awaitStopped(BooleanSupplier observedStopped) {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (observedStopped.getAsBoolean()) {
                return true;
            }
            if (attempt == ATTEMPTS - 1) {
                break;
            }
            try {
                Thread.sleep(INTERVAL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return observedStopped.getAsBoolean();
            }
        }
        return false;
    }
}
