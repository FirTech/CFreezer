package nep.timeline.cfreezer.shared.util;

import java.util.function.BooleanSupplier;

/**
 * Waits for a cgroup v2 freeze to actually land, instead of reading the control knob once.
 *
 * <p>{@code cgroup.freeze} reports what was requested: a write of 1 is accepted immediately while
 * the tasks are still running and only stop at their next freezer point, which can be a long system
 * call later. Reading that file back therefore proves nothing about the process being frozen --
 * {@code cgroup.events} line {@code frozen 1} is the kernel's completion signal.
 *
 * <p>The wait is bounded and short (6 attempts, 10 ms apart). A healthy freeze is usually already
 * visible on the first read, and a slow one simply falls back to what the older code did.
 */
public final class FreezeCompletionPolicy {
    static final int ATTEMPTS = 6;
    static final long INTERVAL_MS = 10L;

    private FreezeCompletionPolicy() {
    }

    /** True as soon as {@code observedFrozen} reports the cgroup frozen, or when the budget runs out. */
    public static boolean awaitFrozen(BooleanSupplier observedFrozen) {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (observedFrozen.getAsBoolean()) {
                return true;
            }
            if (attempt == ATTEMPTS - 1) {
                break;
            }
            try {
                Thread.sleep(INTERVAL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return observedFrozen.getAsBoolean();
            }
        }
        return false;
    }
}
