package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Rolling freeze/thaw duration samples for the manager's performance card.
 *
 * <p>The core already knows how long its own cgroup writes take, but the only place it surfaced was
 * prose in the journal. These samples stay in a fixed-capacity ring so a long-running system_server
 * accumulates nothing, and the summary is computed on demand from the same array the writer owns.
 */
public final class FreezeDurationStats {
    public static final String SETTINGS_KEY = "cfreezer_monitor_freeze_durations";
    /** Sized so p95 is still meaningful while the interval-unfreeze churn cannot grow memory. */
    public static final int MAX_SAMPLES = 64;

    private FreezeDurationStats() {
    }

    /** A summary of the samples currently held. All values are milliseconds and non-negative. */
    public static final class Summary {
        public final int count;
        public final long averageMs;
        public final long p50Ms;
        public final long p95Ms;
        public final long maxMs;
        public final long lastMs;

        public Summary(int count, long averageMs, long p50Ms, long p95Ms, long maxMs, long lastMs) {
            this.count = count;
            this.averageMs = averageMs;
            this.p50Ms = p50Ms;
            this.p95Ms = p95Ms;
            this.maxMs = maxMs;
            this.lastMs = lastMs;
        }

        public static Summary empty() {
            return new Summary(0, 0L, 0L, 0L, 0L, 0L);
        }
    }

    /**
     * Appends one sample to a fixed-capacity ring, shifting the oldest out when full.
     *
     * @return the new sample count, never larger than {@code ring.length}
     */
    public static int append(long[] ring, int count, long value) {
        if (ring == null || ring.length == 0) {
            return 0;
        }
        long sample = Math.max(0L, value);
        if (count < 0) {
            count = 0;
        }
        if (count < ring.length) {
            ring[count] = sample;
            return count + 1;
        }
        System.arraycopy(ring, 1, ring, 0, ring.length - 1);
        ring[ring.length - 1] = sample;
        return ring.length;
    }

    public static Summary summarize(long[] ring, int count) {
        if (ring == null || count <= 0) {
            return Summary.empty();
        }
        int size = Math.min(count, ring.length);
        long[] sorted = new long[size];
        System.arraycopy(ring, 0, sorted, 0, size);
        java.util.Arrays.sort(sorted);

        long total = 0L;
        for (long sample : sorted) {
            total += sample;
        }
        return new Summary(
                size,
                total / size,
                percentile(sorted, 50),
                percentile(sorted, 95),
                sorted[size - 1],
                ring[size - 1]
        );
    }

    /**
     * Nearest-rank percentile over a sorted array. The index is clamped so a single sample returns
     * that sample for every percentile instead of falling off the array.
     */
    static long percentile(long[] sorted, int percent) {
        if (sorted == null || sorted.length == 0) {
            return 0L;
        }
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        int index = Math.min(sorted.length, Math.max(1, rank)) - 1;
        return sorted[index];
    }

    /** Serialises the live samples; the card rebuilds the summary from them on the manager side. */
    public static String encode(long[] ring, int count) {
        if (ring == null || count <= 0) {
            return "";
        }
        int size = Math.min(count, ring.length);
        List<String> parts = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            parts.add(Long.toString(ring[index]));
        }
        return String.join(",", parts);
    }

    public static long[] decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return new long[0];
        }
        String[] parts = encoded.split(",");
        long[] samples = new long[parts.length];
        int written = 0;
        for (String part : parts) {
            final long sample;
            try {
                sample = Math.max(0L, Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // A malformed sample is dropped rather than poisoning the percentile math.
                continue;
            }
            samples[written++] = sample;
        }
        if (written == samples.length) {
            return samples;
        }
        long[] trimmed = new long[written];
        System.arraycopy(samples, 0, trimmed, 0, written);
        return trimmed;
    }
}
