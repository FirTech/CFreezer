package nep.timeline.cfreezer.configs.checkers;

/**
 * Shared bounds and formatting for the global network detection threshold.
 *
 * <p>The detector compares a per-second byte rate against this value, so the slider works in
 * kilobytes per second for readability while the stored value stays bytes per second. Both the
 * settings page and the config migration funnel through these helpers so the bounds and the
 * label cannot drift apart.
 */
public final class NetworkSpeedThreshold {
    /** Slider lower bound, in bytes per second (1 KB/s). */
    public static final int MIN = 1024;
    /** Slider upper bound, in bytes per second (1024 KB/s = 1 MB/s). */
    public static final int MAX = 1024 * 1024;
    /** Default threshold in bytes per second (100 KB/s). */
    public static final int DEFAULT = 100 * 1024;

    private NetworkSpeedThreshold() {
    }

    /** Clamps a stored value into the supported range, mapping a non-positive value to the default. */
    public static int normalize(int value) {
        if (value <= 0) {
            return DEFAULT;
        }
        if (value < MIN) {
            return MIN;
        }
        if (value > MAX) {
            return MAX;
        }
        return value;
    }

    /** Human-readable threshold label, in KB/s, for the slider row. */
    public static String format(int value) {
        return Math.max(1, normalize(value) / 1024) + " KB/s";
    }
}
