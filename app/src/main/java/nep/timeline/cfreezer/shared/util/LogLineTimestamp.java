package nep.timeline.cfreezer.shared.util;

/**
 * Reads the fixed-width timestamp the module journal puts at the start of a line.
 *
 * <p>Journal lines look like {@code 2026-10-22 14:01:43 信息 -> CFreezer -> 酷安 -> 冻结成功}.
 * The log page shows {@code 10-22 14:01:43 CFreezer -> 酷安 -> 冻结成功}: the same instant, without
 * the year and without the level token, both of which only cost width in a list that is read while
 * scrolling.
 *
 * <p>Lines that carry no leading timestamp are returned unchanged rather than stamped with the
 * current time, which would claim a time the line never had.
 */
public final class LogLineTimestamp {
    /** Width of {@code yyyy-MM-dd HH:mm:ss}. */
    private static final int FULL_LENGTH = 19;

    private LogLineTimestamp() {
    }

    /** Whether the line begins with a full {@code yyyy-MM-dd HH:mm:ss} timestamp. */
    public static boolean hasFull(String line) {
        if (line == null || line.length() < FULL_LENGTH) {
            return false;
        }
        if (line.length() > FULL_LENGTH && line.charAt(FULL_LENGTH) != ' ') {
            return false;
        }
        for (int index = 0; index < FULL_LENGTH; index++) {
            char character = line.charAt(index);
            switch (index) {
                case 4, 7 -> {
                    if (character != '-') {
                        return false;
                    }
                }
                case 10 -> {
                    if (character != ' ') {
                        return false;
                    }
                }
                case 13, 16 -> {
                    if (character != ':') {
                        return false;
                    }
                }
                default -> {
                    if (character < '0' || character > '9') {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * The compact {@code MM-dd HH:mm:ss} form of the line's leading timestamp, or an empty string
     * when the line has none.
     */
    public static String compact(String line) {
        if (!hasFull(line)) {
            return "";
        }
        return line.substring(5, 10) + " " + line.substring(11, FULL_LENGTH);
    }

    /**
     * Prefixes the line with its compact timestamp. Idempotent: a line that already starts with the
     * compact form has no full timestamp and is returned as it is.
     */
    public static String present(String line) {
        if (line == null || line.isEmpty()) {
            return "";
        }
        String compact = compact(line);
        if (compact.isEmpty()) {
            return line;
        }
        return compact + " " + line.substring(FULL_LENGTH).trim();
    }
}
