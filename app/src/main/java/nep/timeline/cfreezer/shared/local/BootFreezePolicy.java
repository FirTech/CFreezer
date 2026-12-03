package nep.timeline.cfreezer.shared.local;

/**
 * Pure decisions for the boot freeze: how long to wait before the first run, and whether a
 * delivery of the boot broadcast should run at all.
 *
 * <p>Boot is the busiest moment of the device's life. Freezing targets the instant the broadcast
 * arrives races the launcher, the input method and the first foreground application. The
 * reference implementation waits 10 seconds; this keeps that delay and adds the idempotence the
 * reference lacked, because this ROM re-delivers BOOT_COMPLETED after a package install.
 *
 * <p>Kept as pure functions so both rules are unit-testable without a Context.
 */
public final class BootFreezePolicy {
    /** How long the first (and only) boot freeze waits for the system to settle. */
    public static final long SETTLE_DELAY_MS = 10_000L;

    private BootFreezePolicy() {
    }

    /** Delay before the run, given how many runs this boot has already performed. */
    public static long delayForRun(int completedRuns) {
        return completedRuns == 0 ? SETTLE_DELAY_MS : 0L;
    }

    /** Whether this delivery of the boot broadcast should start a run at all. */
    public static boolean shouldRun(int completedRuns) {
        return completedRuns == 0;
    }
}
