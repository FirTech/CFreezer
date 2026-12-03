package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Versioned, cross-process Doze statistics snapshot.
 *
 * <p>The core measures Doze inside system_server and publishes one string through
 * {@code Settings.Global}; the manager process only renders it. That split is what makes the numbers
 * cover screen-off time at all -- a foreground-only sampler is stopped exactly when the device is
 * really dozing.
 *
 * <p>Layout (pipe separated, applications last so the tail may be empty):
 * <pre>
 * DOZE2|sessionId|naturalDeepMs|forcedDeepMs|lightMs|naturalEntries|forcedEntries|lastEventMs|state|lastEvent|pkg#user=ms,...
 * </pre>
 *
 * <p>Decoding never throws and never returns a partial object: a malformed or truncated value yields
 * null, and the UI says the data is unavailable rather than showing invented numbers.
 */
public final class DozeStatsSnapshot {
    public static final String SETTINGS_KEY = "freezer_doze_stats_v1";
    private static final String PREFIX = "DOZE2";
    private static final int MAX_APPS = 128;
    private static final int MAX_EVENT_CHARS = 48;

    public final String sessionId;
    public final long naturalDeepMs;
    public final long forcedDeepMs;
    public final long lightMs;
    public final long naturalEntries;
    public final long forcedEntries;
    public final long lastEventMs;
    /** Current Doze state: 0 none, 1 natural deep, 2 forced deep, 3 light. */
    public final int state;
    public final String lastEvent;
    /** {@code package#user} to milliseconds, already ranked longest first. */
    public final Map<String, Long> apps;

    public DozeStatsSnapshot(
            String sessionId,
            long naturalDeepMs,
            long forcedDeepMs,
            long lightMs,
            long naturalEntries,
            long forcedEntries,
            long lastEventMs,
            int state,
            String lastEvent,
            Map<String, Long> apps
    ) {
        this.sessionId = sessionId == null ? "" : sessionId;
        this.naturalDeepMs = Math.max(0L, naturalDeepMs);
        this.forcedDeepMs = Math.max(0L, forcedDeepMs);
        this.lightMs = Math.max(0L, lightMs);
        this.naturalEntries = Math.max(0L, naturalEntries);
        this.forcedEntries = Math.max(0L, forcedEntries);
        this.lastEventMs = lastEventMs;
        this.state = Math.max(0, Math.min(3, state));
        this.lastEvent = lastEvent == null ? "" : lastEvent;
        this.apps = apps == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(apps));
    }

    public boolean isEmpty() {
        return naturalDeepMs <= 0L && forcedDeepMs <= 0L && lightMs <= 0L && apps.isEmpty();
    }

    public String encode() {
        StringBuilder builder = new StringBuilder(96);
        builder.append(PREFIX)
                .append('|').append(clean(sessionId))
                .append('|').append(naturalDeepMs)
                .append('|').append(forcedDeepMs)
                .append('|').append(lightMs)
                .append('|').append(naturalEntries)
                .append('|').append(forcedEntries)
                .append('|').append(lastEventMs)
                .append('|').append(state)
                .append('|').append(clean(lastEvent));
        builder.append('|');
        boolean first = true;
        int written = 0;
        for (Map.Entry<String, Long> entry : apps.entrySet()) {
            if (written >= MAX_APPS) {
                break;
            }
            String key = entry.getKey();
            if (key == null || key.isEmpty()) {
                continue;
            }
            if (!first) {
                builder.append(',');
            }
            builder.append(cleanKey(key)).append('=').append(Math.max(0L, entry.getValue()));
            first = false;
            written++;
        }
        return builder.toString();
    }

    /** @return the decoded snapshot, or null when the value is absent, truncated or malformed */
    public static DozeStatsSnapshot decode(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 11 || !PREFIX.equals(parts[0])) {
            return null;
        }
        try {
            long natural = parseLong(parts[2]);
            long forced = parseLong(parts[3]);
            long light = parseLong(parts[4]);
            long naturalEntries = parseLong(parts[5]);
            long forcedEntries = parseLong(parts[6]);
            long lastEventMs = parseLong(parts[7]);
            int state = (int) parseLong(parts[8]);
            Map<String, Long> apps = new LinkedHashMap<>();
            String tail = parts[10];
            if (!tail.isEmpty()) {
                for (String row : tail.split(",")) {
                    int split = row.lastIndexOf('=');
                    if (split <= 0 || split == row.length() - 1) {
                        continue;
                    }
                    apps.put(row.substring(0, split), Math.max(0L, parseLong(row.substring(split + 1))));
                    if (apps.size() >= MAX_APPS) {
                        break;
                    }
                }
            }
            return new DozeStatsSnapshot(parts[1], natural, forced, light,
                    naturalEntries, forcedEntries, lastEventMs, state, parts[9], apps);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replace('|', ' ').replace(',', ' ').replace('=', ' ').trim();
        return cleaned.length() > MAX_EVENT_CHARS ? cleaned.substring(0, MAX_EVENT_CHARS) : cleaned;
    }

    private static String cleanKey(String key) {
        return key.replace('|', '_').replace(',', '_').replace('=', '_');
    }

    /** Derived rows for the card's ranking, longest first. */
    public List<Map.Entry<String, Long>> rankedApps() {
        List<Map.Entry<String, Long>> rows = new ArrayList<>(apps.entrySet());
        rows.sort((left, right) -> Long.compare(right.getValue(), left.getValue()));
        return rows;
    }

    /** Formats a duration as {@code 1h23m} / {@code 5m12s} / {@code 42s}, for compact card rows. */
    public static String formatDuration(long millis) {
        if (millis <= 0L) {
            return "0s";
        }
        long seconds = millis / 1000L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long remainder = seconds % 60L;
        if (hours > 0L) {
            return hours + "h" + minutes + "m";
        }
        if (minutes > 0L) {
            return minutes + "m" + remainder + "s";
        }
        return remainder + "s";
    }
}
