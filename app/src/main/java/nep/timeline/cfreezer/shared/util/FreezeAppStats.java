package nep.timeline.cfreezer.shared.util;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-application freeze counters for the manager's statistics card.
 *
 * <p>Freeze outcomes previously existed only as journal lines, so "how often was WeChat frozen
 * today, and did it ever fail" required scrolling. The core keeps the counters in memory and
 * publishes them through the same rate-limited snapshot channel the monitor already uses, so the
 * write cost stays bounded by the number of tracked applications instead of the event rate.
 */
public final class FreezeAppStats {
    public static final String SETTINGS_KEY = "cfreezer_monitor_app_stats";
    /** Bounded so an unbounded set of short-lived packages cannot grow the snapshot forever. */
    public static final int MAX_ENTRIES = 128;

    private static final char FIELD_SEPARATOR = '|';
    private static final String ROW_SEPARATOR = "\n";

    private FreezeAppStats() {
    }

    /** Mutable counters for one package#userId key. */
    public static final class Counters {
        public long freezes;
        public long thaws;
        public long failures;
        public long rescues;
        public long lastFreezeCostMs;
        public long lastFreezeAtMs;
        public long screenOffWakes, quickWakes;
        String lastVerificationFailure = "";
        long lastVerificationFailureWallMs;
        boolean frozen, backgroundWake;
        long refrozenAtMs = -1;
    }

    public static String key(String packageName, int userId) {
        return (packageName == null ? "" : packageName) + "#" + userId;
    }

    public static Counters counters(Map<String, Counters> stats, String key) {
        if (stats == null || key == null || key.isEmpty()) {
            return new Counters();
        }
        return stats.computeIfAbsent(key, ignored -> new Counters());
    }

    public static void recordFreeze(Map<String, Counters> stats, String key, long costMs, long atMs) {
        Counters counters = counters(stats, key);
        counters.freezes++;
        counters.lastFreezeCostMs = Math.max(0L, costMs);
        counters.lastFreezeAtMs = atMs;
        evictOverflow(stats);
    }

    public static void recordThaw(Map<String, Counters> stats, String key) {
        counters(stats, key).thaws++;
        evictOverflow(stats);
    }

    public static void recordFailure(Map<String, Counters> stats, String key) {
        counters(stats, key).failures++;
        evictOverflow(stats);
    }

    /** A recovery thaw issued by the ANR fallback or the external-thaw repair path. */
    public static void recordRescue(Map<String, Counters> stats, String key) {
        counters(stats, key).rescues++;
        evictOverflow(stats);
    }

    /**
     * Drops the oldest keys once the map exceeds {@link #MAX_ENTRIES}. Insertion order is the
     * eviction order, which is the closest thing to "least recently seen" without a second index.
     */
    static void evictOverflow(Map<String, Counters> stats) {
        if (stats == null) {
            return;
        }
        while (stats.size() > MAX_ENTRIES) {
            String oldest = stats.keySet().iterator().next();
            stats.remove(oldest);
        }
    }

    public static String encode(Map<String, Counters> stats) {
        if (stats == null || stats.isEmpty()) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        for (Map.Entry<String, Counters> entry : stats.entrySet()) {
            String key = sanitize(entry.getKey());
            Counters counters = entry.getValue();
            if (key.isEmpty() || counters == null) {
                continue;
            }
            if (output.length() > 0) {
                output.append(ROW_SEPARATOR);
            }
            output.append(key).append(FIELD_SEPARATOR)
                    .append(counters.freezes).append(FIELD_SEPARATOR)
                    .append(counters.thaws).append(FIELD_SEPARATOR)
                    .append(counters.failures).append(FIELD_SEPARATOR)
                    .append(counters.rescues).append(FIELD_SEPARATOR)
                    .append(counters.lastFreezeCostMs).append(FIELD_SEPARATOR)
                    .append(counters.lastFreezeAtMs);
        }
        return output.toString();
    }

    public static Map<String, Counters> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Counters> stats = new LinkedHashMap<>();
        for (String line : encoded.split(ROW_SEPARATOR)) {
            if (line == null || line.isEmpty()) {
                continue;
            }
            String[] fields = line.split("\\" + FIELD_SEPARATOR, -1);
            if (fields.length != 7) {
                continue;
            }
            String key = fields[0];
            if (key.isEmpty() || key.indexOf('#') < 0) {
                continue;
            }
            try {
                Counters counters = new Counters();
                counters.freezes = Long.parseLong(fields[1]);
                counters.thaws = Long.parseLong(fields[2]);
                counters.failures = Long.parseLong(fields[3]);
                counters.rescues = Long.parseLong(fields[4]);
                counters.lastFreezeCostMs = Long.parseLong(fields[5]);
                counters.lastFreezeAtMs = Long.parseLong(fields[6]);
                stats.put(key, counters);
            } catch (NumberFormatException ignored) {
                // A malformed row is skipped; the remaining applications still render.
            }
        }
        return stats;
    }

    /** Counts how many applications the snapshot carries, for the card's summary line. */
    public static int trackedApplications(Map<String, Counters> stats) {
        return stats == null ? 0 : stats.size();
    }

    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder output = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            output.append(character == FIELD_SEPARATOR || character == '\n' || character == '\r'
                    ? '_'
                    : character);
        }
        return output.toString();
    }
}
