package nep.timeline.cfreezer.hook.utils;

/**
 * Pure decision logic for the per-application network-speed detection.
 *
 * <p>An application the user marked with network detection must not be frozen while it is
 * actively transferring data. "Actively" is measured as the throughput between two successive
 * netstats samples of that UID, compared against the user-configured threshold. Both directions
 * count, because a download and an upload are equally good reasons to stay alive.
 *
 * <p>Kept pure so the arithmetic, the first-sample case and the regression guard are unit
 * testable without an Android runtime.
 */
public final class NetworkSpeedPolicy {
    private static final long MAX_HOLD_MS = 15_000L;
    private static final int IDLE_SAMPLES_TO_RELEASE = 3;

    public record TransferHold(long untilMs, int idleSamples) {
        public static final TransferHold NONE = new TransferHold(0, 0);

        public boolean isActive(long now) {
            return now < untilMs;
        }

        public TransferHold sample(long now, boolean measured, long rxRate, long txRate, int threshold) {
            if (threshold <= 0) return NONE;
            // A configured rate starts protection. An established transfer can continue at a
            // lower rate without treating an isolated packet or ACK as sustained throughput.
            boolean active = isActive(now);
            long continuationRate = Math.min(threshold, Math.max(4096, threshold / 4));
            if (measured && (exceedsThreshold(rxRate, txRate, threshold)
                    || (active && rxRate + txRate >= continuationRate)))
                return new TransferHold(now + MAX_HOLD_MS, 0);
            if (!active) return NONE;
            if (!measured) return this;
            int next = idleSamples + 1;
            return next >= IDLE_SAMPLES_TO_RELEASE ? NONE : new TransferHold(untilMs, next);
        }
    }

    private NetworkSpeedPolicy() {
    }

    /**
     * Throughput in bytes per second between two cumulative counter samples.
     *
     * @param previousBytes cumulative bytes at the previous sample
     * @param currentBytes  cumulative bytes at this sample
     * @param elapsedMs     milliseconds between the samples
     * @return bytes per second, never negative; 0 when the interval is unusable or the counters
     * went backwards (a counter reset must not look like a huge negative or positive rate)
     */
    public static long bytesPerSecond(long previousBytes, long currentBytes, long elapsedMs) {
        if (elapsedMs <= 0L) {
            return 0L;
        }
        long delta = currentBytes - previousBytes;
        if (delta <= 0L) {
            return 0L;
        }
        return delta * 1000L / elapsedMs;
    }

    /**
     * Whether the application is transferring more than the threshold right now.
     *
     * @param rxBytesPerSecond receive rate
     * @param txBytesPerSecond transmit rate
     * @param thresholdBytesPerSecond configured threshold; a non-positive threshold disables the
     *                                 detection and never holds an application thawed
     */
    public static boolean exceedsThreshold(long rxBytesPerSecond, long txBytesPerSecond, int thresholdBytesPerSecond) {
        if (thresholdBytesPerSecond <= 0) {
            return false;
        }
        return rxBytesPerSecond + txBytesPerSecond > thresholdBytesPerSecond;
    }
}
