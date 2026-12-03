package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bounded, cross-process decision timeline for the manager's home card.
 *
 * <p>The core already writes one human-readable line per freeze decision, but those lines are a
 * journal: reading them back requires parsing prose and they are truncated to the log's tail. This
 * snapshot keeps the same decisions in a compact, fixed-width-safe form (no field ever carries the
 * row separator) so the manager can render "why did this app freeze / not freeze" without touching
 * the log. The vocabulary matches {@link DecisionReasonLabels}, so a code that has no label there
 * is dropped here rather than rendering as a bare token.
 */
public final class DecisionTimeline {
    public static final String SETTINGS_KEY = "cfreezer_monitor_decision_timeline";
    /** Enough to cover a burst of freezes plus the exemptions that preceded them. */
    public static final int MAX_ROWS = 40;

    private static final char FIELD_SEPARATOR = '|';
    private static final String ROW_SEPARATOR = "\n";

    private DecisionTimeline() {
    }

    public static final class Row {
        public final long timeSeconds;
        public final long sequence;
        public final long wallTimeMs;
        private final long legacyTimeSeconds;
        public final String packageName;
        public final int userId;
        public final String action;
        public final String reason;
        public final long costMs;

        public Row(long timeSeconds, String packageName, int userId, String action, String reason, long costMs) {
            this(0L, 0L, timeSeconds, packageName, userId, action, reason, costMs);
        }

        public Row(long sequence, long wallTimeMs, String packageName, int userId,
                   String action, String reason, long costMs) {
            this(sequence, wallTimeMs, 0L, packageName, userId, action, reason, costMs);
            if (sequence <= 0L || wallTimeMs <= 0L
                    || !DashboardSnapshot.validEvent(packageName, userId, action, reason, costMs)) {
                throw new IllegalArgumentException("Invalid decision event");
            }
        }

        private Row(long sequence, long wallTimeMs, long legacyTimeSeconds, String packageName,
                    int userId, String action, String reason, long costMs) {
            this.sequence = sequence;
            this.wallTimeMs = wallTimeMs;
            this.legacyTimeSeconds = legacyTimeSeconds;
            this.timeSeconds = wallTimeMs > 0L ? wallTimeMs / 1000L : 0L;
            this.packageName = sanitize(packageName);
            this.userId = userId;
            this.action = sanitize(action);
            this.reason = sanitize(reason);
            if (costMs < 0L) throw new IllegalArgumentException("Negative decision cost");
            this.costMs = costMs;
        }
    }

    /**
     * Appends a row, keeping the newest {@code capacity} rows. Pure so the trimming rule is pinned
     * by tests instead of by whatever the caller's deque happens to do.
     */
    public static List<Row> append(List<Row> rows, Row row, int capacity) {
        List<Row> result = new ArrayList<>(rows == null ? Collections.emptyList() : rows);
        if (row != null) {
            result.add(row);
        }
        int limit = capacity <= 0 ? 1 : capacity;
        while (result.size() > limit) {
            result.remove(0);
        }
        return result;
    }

    public static String encode(List<Row> rows) {
        if (rows == null || rows.isEmpty()) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        for (Row row : rows) {
            if (!isValid(row)) {
                continue;
            }
            if (output.length() > 0) {
                output.append(ROW_SEPARATOR);
            }
            if (row.sequence > 0L) {
                output.append("v2").append(FIELD_SEPARATOR)
                        .append(row.sequence).append(FIELD_SEPARATOR)
                        .append(row.wallTimeMs).append(FIELD_SEPARATOR);
            } else {
                output.append(row.legacyTimeSeconds).append(FIELD_SEPARATOR);
            }
            output
                    .append(row.packageName).append(FIELD_SEPARATOR)
                    .append(row.userId).append(FIELD_SEPARATOR)
                    .append(row.action).append(FIELD_SEPARATOR)
                    .append(row.reason).append(FIELD_SEPARATOR)
                    .append(row.costMs);
        }
        return output.toString();
    }

    public static List<Row> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return Collections.emptyList();
        }
        List<Row> rows = new ArrayList<>();
        for (String line : encoded.split(ROW_SEPARATOR)) {
            Row row = decodeRow(line);
            if (row != null) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static Row decodeRow(String line) {
        if (line == null || line.isEmpty()) {
            return null;
        }
        String[] fields = line.split("\\" + FIELD_SEPARATOR, -1);
        if (fields.length != 6 && fields.length != 8) {
            return null;
        }
        try {
            Row row;
            if (fields.length == 8 && "v2".equals(fields[0])) {
                row = new Row(Long.parseLong(fields[1]), Long.parseLong(fields[2]),
                        fields[3], Integer.parseInt(fields[4]), fields[5], fields[6], Long.parseLong(fields[7]));
            } else if (fields.length == 6) {
                row = new Row(Long.parseLong(fields[0]), fields[1], Integer.parseInt(fields[2]),
                        fields[3], fields[4], Long.parseLong(fields[5]));
            } else {
                return null;
            }
            return isValid(row) ? row : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * A row is meaningful only when both its action and its reason are part of the published
     * vocabulary. Dropping unknown pairs keeps a future core from rendering as a raw token in an
     * older manager, and keeps malformed rows from consuming card space.
     */
    private static boolean isValid(Row row) {
        return row != null
                && ((row.sequence > 0L && row.wallTimeMs > 0L) || row.legacyTimeSeconds > 0L)
                && row.packageName != null
                && !row.packageName.isEmpty()
                && DecisionReasonLabels.hasAction(row.action)
                && DecisionReasonLabels.hasReason(row.reason);
    }

    /** Fields travel inside a one-line-per-row snapshot, so separators must not survive. */
    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() > DashboardSnapshot.MAX_PACKAGE_BYTES) {
            throw new IllegalArgumentException("Decision field exceeds limit");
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
