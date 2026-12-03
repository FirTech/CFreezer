package nep.timeline.cfreezer.shared.local;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.shared.util.LogLineTimestamp;

public final class LsposedLogReader {
    public static final String LOG_DIR = "/data/adb/lspd/log";
    public static final int MAX_JOURNAL_LINES = 10_000;
    private static final String CURRENT_LOG = nep.timeline.cfreezer.GlobalVars.CONFIG_DIR + "/log/current.log";
    private static final String SIZE_MARKER = "__FREEZER_LOG_SIZE__=";
    private static final String PREVIEW_MARKER = "__FREEZER_PREVIEW__=";
    private static final int PREVIEW_BOUNDARY_BYTES = 64;
    private static final long PREVIEW_LARGE_APPEND_BYTES = 64 * 1024L;
    private static final int PREVIEW_SCAN_LINES = 800;
    private static final int BOOTSTRAP_DEDUP_WINDOW_LINES = 48;

    private LsposedLogReader() {
    }

    public static String readModuleLog() {
        return formatModuleLines(readModuleLogSnapshot().getLines());
    }

    public static String readDetailLog() {
        return formatDetailLines(readLines(buildReadDetailCommand()));
    }

    /**
     * Reads the canonical module journal once. The log screen uses
     * {@link #readModuleLogAfter(long)} while visible to avoid repeated full tails.
     */
    public static ModuleLogSnapshot readModuleLogSnapshot() {
        return parseModuleSnapshot(readLines(buildReadModuleCommand()), -1L);
    }

    /**
     * Returns bytes appended since {@code knownSize}; a rotated log requests a
     * replacement of the caller's current lines.
     */
    public static ModuleLogSnapshot readModuleLogAfter(long knownSize) {
        return parseModuleSnapshot(readLines(buildReadModuleIncrementalCommand(knownSize)), knownSize);
    }

    public static String formatModuleLines(List<String> lines) {
        return joinLines(formatModuleLineList(lines));
    }

    /**
     * The newest {@code limit} module lines, for the dashboard's live preview.
     *
     * <p>Deliberately not routed through {@link #formatModuleLineList}: that collapses repeated
     * lines into "(xN)", which is right for an operation summary and wrong for a tail that is meant
     * to roll. The preview shows the last N lines exactly as they were written, newest at the
     * bottom, and drops older lines as new ones arrive.
     */
    public static List<String> readRecentModuleLines(int limit) {
        return readRecentModuleLines(limit, false);
    }

    public static List<String> readRecentModuleLines(int limit, boolean keepPackageNames) {
        return formatTail(parseModuleSnapshot(readLines(buildReadModuleCommand(PREVIEW_SCAN_LINES)), -1L).getLines(),
                limit, keepPackageNames);
    }

    /** Returns null when the journal is unchanged or cannot be safely read this round. */
    @Nullable
    public static PreviewBatch readPreviewAfter(@Nullable PreviewCursor previous, int limit) {
        RootCommandExecutor.Result result = RootCommandExecutor.runQuiet(buildReadPreviewCommand(CURRENT_LOG, previous));
        return result.isSuccess() ? parsePreviewBatch(result.getOut(), limit) : null;
    }

    @Nullable
    static PreviewBatch parsePreviewBatch(List<String> output, int limit) {
        if (output.isEmpty() || !output.get(0).startsWith(PREVIEW_MARKER)) {
            return null;
        }
        String[] header = output.get(0).substring(PREVIEW_MARKER.length()).split(" ", 5);
        if (header.length != 5 || (!header[0].equals("0") && !header[0].equals("1"))) {
            return null;
        }
        long size;
        try {
            size = Long.parseLong(header[3]);
        } catch (NumberFormatException invalidSize) {
            return null;
        }
        if (size < 0) {
            return null;
        }
        String metadata = header[2] + " " + header[3] + " " + header[4];
        return new PreviewBatch(
                new PreviewCursor(header[2], size, metadata, header[1]),
                header[0].equals("1"),
                formatTail(output.subList(1, output.size()), limit, true));
    }

    static List<String> formatTail(List<String> lines, int limit) {
        return formatTail(lines, limit, false);
    }

    private static List<String> formatTail(List<String> lines, int limit, boolean keepPackageNames) {
        List<String> result = new ArrayList<>();
        if (lines == null || limit <= 0) {
            return result;
        }
        for (int index = lines.size() - 1; index >= 0 && result.size() < limit; index--) {
            String line = lines.get(index);
            if (line == null || line.isEmpty() || !isFreezerLine(line)) {
                continue;
            }
            String formatted = moduleLine(line, keepPackageNames);
            // Bootstrap noise (boot policy, Root probe, config directory, memory management) arrives
            // every few minutes and would own the whole preview window. It stays in the log screen.
            if (isHookNoise(formatted) || isBootstrapSystemLine(formatted)) {
                continue;
            }
            String time = LogLineTimestamp.compact(line);
            result.add(0, time.isEmpty() ? formatted : time + " " + formatted);
        }
        return result;
    }

    public static List<String> formatModuleLineList(List<String> lines) {
        return formatModuleLineList(lines, false);
    }

    public static List<String> formatModuleLineList(List<String> lines, boolean keepPackageNames) {
        List<CollapsedLine> result = new ArrayList<>();
        for (String line : lines) {
            if (line == null || line.isEmpty()) {
                continue;
            }
            if (!isFreezerLine(line)) {
                continue;
            }
            String formatted = moduleLine(line, keepPackageNames);
            if (isHookNoise(formatted)) {
                continue;
            }
            String key = dedupeKey(formatted);
            String time = LogLineTimestamp.compact(line);
            int duplicateIndex = findDuplicate(result, key, formatted);
            if (duplicateIndex >= 0) {
                CollapsedLine duplicate = result.get(duplicateIndex);
                duplicate.count++;
                // A collapsed group is read as "this happened N times"; the time that matters is the
                // most recent occurrence, not the first one.
                if (!time.isEmpty()) {
                    duplicate.time = time;
                }
                if (duplicateIndex != result.size() - 1) {
                    result.add(result.remove(duplicateIndex));
                }
            } else {
                result.add(new CollapsedLine(key, formatted, time));
            }
        }
        List<String> output = new ArrayList<>();
        for (CollapsedLine line : result) {
            output.add(line.present());
        }
        return output;
    }

    /**
     * The module view is an operational summary. An application label is easier to scan than
     * its package name. The UI keeps both until it has identified the icon.
     */
    private static String moduleLine(String rawLine, boolean keepPackageNames) {
        String line = CFreezerLogFormatter.trimLsposedPrefix(rawLine);
        if (keepPackageNames) {
            return line;
        }
        return line.replaceFirst(
                "^(CFreezer -> [^()]+)\\([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+\\)( -> )",
                "$1$2"
        );
    }

    static String formatDetailLines(List<String> lines) {
        return joinLines(lines);
    }

    private static List<String> readLines(String command) {
        return RootCommandExecutor.runQuiet(command).getOut();
    }

    static String buildReadModuleCommand() {
        return buildReadModuleCommand(MAX_JOURNAL_LINES);
    }

    private static String buildReadModuleCommand(int maxLines) {
        return "f=" + LocalFileBinder.quote(CURRENT_LOG) + "; "
                + "if [ -f \"$f\" ]; then "
                + "printf '" + SIZE_MARKER + "%s\\n' \"$(wc -c < \"$f\")\"; "
                + "tail -n " + maxLines + " \"$f\" 2>/dev/null; fi";
    }

    static String buildReadModuleIncrementalCommand(long knownSize) {
        long safeKnownSize = Math.max(0L, knownSize);
        return "f=" + LocalFileBinder.quote(CURRENT_LOG) + "; "
                + "if [ -f \"$f\" ]; then "
                + "s=$(wc -c < \"$f\"); printf '" + SIZE_MARKER + "%s\\n' \"$s\"; "
                + "if [ \"$s\" -lt " + safeKnownSize + " ]; then "
                + "tail -n " + MAX_JOURNAL_LINES + " \"$f\" 2>/dev/null; "
                + "elif [ \"$s\" -gt " + safeKnownSize + " ]; then "
                + "tail -c +" + (safeKnownSize + 1L) + " \"$f\" 2>/dev/null; fi; fi";
    }

    static String buildReadPreviewCommand(String path, @Nullable PreviewCursor previous) {
        long offset = previous == null ? 0 : previous.size;
        String oldFile = LocalFileBinder.quote(previous == null ? "" : previous.fileId);
        String oldMetadata = LocalFileBinder.quote(previous == null ? "" : previous.metadata);
        String oldBoundary = LocalFileBinder.quote(previous == null ? "-" : previous.boundary);
        String stat = "stat -Lc '%d:%i %s %y'";
        // Check that the path still names the same snapshot after reading.
        // The small boundary probe catches an in-place truncation that regrew past the offset.
        // Do not publish partial UTF-8 records or advance the cursor if a writer races the read.
        return "( f=" + LocalFileBinder.quote(path) + "; "
                + "if [ ! -e \"$f\" ]; then printf '" + PREVIEW_MARKER + "1 - missing 0 -\\n'; exit 0; fi; "
                + "meta=$(" + stat + " \"$f\") || exit 1; set -- $meta; size=$2; "
                + "if [ \"$meta\" = " + oldMetadata + " ]; then exit 0; fi; "
                + "boundary() { od -A n -v -t x1 -j \"$1\" -N \"$2\" \"$f\" | tr -d '[:space:]'; }; "
                + "count=$((size < " + PREVIEW_BOUNDARY_BYTES + " ? size : " + PREVIEW_BOUNDARY_BYTES + ")); "
                + "anchor=-; if [ \"$count\" -gt 0 ]; then "
                + "anchor=$(boundary \"$((size - count))\" \"$count\"); "
                + "[ \"${#anchor}\" -eq \"$((count * 2))\" ] || exit 1; "
                + "case \"$anchor\" in *0a) ;; *) exit 1;; esac; fi; "
                + "reset=1; if [ \"$1\" = " + oldFile + " ] && [ \"$size\" -gt " + offset + " ]; then "
                + (offset == 0 ? "reset=0; " : "if [ \"$(boundary " + Math.max(0, offset - PREVIEW_BOUNDARY_BYTES)
                + " " + Math.min(offset, PREVIEW_BOUNDARY_BYTES) + ")\" = " + oldBoundary + " ]; then reset=0; fi; ")
                + "fi; "
                + "printf '" + PREVIEW_MARKER + "%s %s %s\\n' \"$reset\" \"$anchor\" \"$meta\"; "
                + "if [ \"$reset\" = 1 ]; then tail -n " + PREVIEW_SCAN_LINES + " \"$f\" || exit 1; "
                + "elif [ \"$((size - " + offset + "))\" -gt " + PREVIEW_LARGE_APPEND_BYTES + " ]; then "
                + "tail -c +" + (offset + 1) + " \"$f\" | tail -n " + PREVIEW_SCAN_LINES + "; "
                + "else tail -c +" + (offset + 1) + " \"$f\" || exit 1; fi; "
                + "[ \"$(" + stat + " \"$f\")\" = \"$meta\" ]; )";
    }

    static String buildReadDetailCommand() {
        return "f=$(ls -t " + LocalFileBinder.quote(LOG_DIR) + "/* 2>/dev/null | head -n 1); "
                + "if [ -n \"$f\" ]; then tail -n 1000 \"$f\" 2>/dev/null; fi";
    }

    private static boolean isFreezerLine(String line) {
        if (line == null) return false;
        if (line.contains("CFreezer ->") || line.contains("Freezer ->") || line.contains("Legacy Tombstone ->"))
            return true;
        // The journal writes wake-policy outcomes directly after its time and level.
        if (!LogLineTimestamp.hasFull(line)) return false;
        int arrow = line.indexOf(" -> ", 19);
        if (arrow < 0) return false;
        int message = arrow + 4;
        if (!line.startsWith("后台唤醒 -> ", message)) return false;
        return line.startsWith("后台唤醒 -> 状态广播 action=", message)
                || line.startsWith("后台唤醒 -> 小米推送 action=", message)
                || line.indexOf(" 来源=周期Job jobId=", message) >= 0;
    }

    private static boolean isHookNoise(String line) {
        if (line.contains("后台唤醒 -> 亮屏广播判定 -> ")
                || line.contains("Deferring boot-sensitive system hooks")
                || line.contains("Installing deferred boot-sensitive system hooks")
                || line.contains("OOM MaxAdj hook installed")
                || line.contains("Provider access hook installed")) {
            return true;
        }
        return line.contains("成功Hook完毕") || line.contains("Hook complete");
    }

    private static String dedupeKey(String line) {
        // Match the current prefix before the legacy one: "Freezer ->" is a substring of
        // "CFreezer ->", and anchoring on the wrong one left the timestamp inside the key.
        String prefix = line.contains("CFreezer ->")
                ? "CFreezer ->"
                : (line.contains("Freezer ->") ? "Freezer ->" : null);
        if (prefix != null) {
            String freezerLine = line.substring(line.indexOf(prefix));
            // Core logs include a timestamp and level after the common prefix. They are
            // presentation metadata, not part of the operation identity.
            return freezerLine.replaceFirst(
                    "^" + java.util.regex.Pattern.quote(prefix)
                            + " \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} \\S+ -> ",
                    prefix + " "
            );
        }
        int firstArrow = line.indexOf(" -> ");
        return firstArrow >= 0 ? line.substring(firstArrow + 4) : line;
    }

    /**
     * Boot and settings application produces several idempotent system lines
     * between two identical passes. Collapse only that bounded bootstrap group;
     * lifecycle actions such as freeze/thaw are deliberately never reordered.
     */
    private static int findDuplicate(List<CollapsedLine> result, String key, String formatted) {
        if (!result.isEmpty() && result.get(result.size() - 1).key.equals(key)) {
            return result.size() - 1;
        }
        if (!isBootstrapSystemLine(formatted)) {
            return -1;
        }
        int start = Math.max(0, result.size() - BOOTSTRAP_DEDUP_WINDOW_LINES);
        for (int index = result.size() - 1; index >= start; index--) {
            CollapsedLine candidate = result.get(index);
            if (candidate.key.equals(key) && isBootstrapSystemLine(candidate.text)) {
                return index;
            }
        }
        return -1;
    }

    private static boolean isBootstrapSystemLine(String line) {
        if (line == null || !line.startsWith("CFreezer -> 系统 -> ")) {
            return false;
        }
        return line.contains("启动策略")
                || line.contains("启动完成策略")
                || line.contains("设置变更后重新应用策略")
                || line.contains("省电策略成功")
                || line.contains("待机策略成功")
                || line.contains("内存管理")
                || line.contains("Root 探测成功")
                || line.contains("创建目录成功");
    }

    private static String joinLines(List<String> lines) {
        StringBuilder builder = new StringBuilder();
        for (String line : lines) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(line);
        }
        return builder.toString();
    }

    private static ModuleLogSnapshot parseModuleSnapshot(List<String> rawLines, long knownSize) {
        long size = 0L;
        boolean sizeFound = false;
        List<String> lines = new ArrayList<>();
        for (String line : rawLines) {
            if (!sizeFound && line != null && line.startsWith(SIZE_MARKER)) {
                sizeFound = true;
                try {
                    size = Long.parseLong(line.substring(SIZE_MARKER.length()).trim());
                } catch (NumberFormatException ignored) {
                    size = 0L;
                }
                continue;
            }
            if (line != null && !line.isEmpty()) {
                lines.add(line);
            }
        }
        return new ModuleLogSnapshot(size, knownSize >= 0L && size < knownSize, lines);
    }

    private static final class CollapsedLine {
        private final String key;
        private final String text;
        /** Compact {@code MM-dd HH:mm:ss} of the newest occurrence, or empty when it has none. */
        private String time;
        private int count = 1;

        private CollapsedLine(String key, String text, String time) {
            this.key = key;
            this.text = text;
            this.time = time;
        }

        private String present() {
            String stamped = time.isEmpty() ? text : time + " " + text;
            return count > 1 ? stamped + " (x" + count + ")" : stamped;
        }
    }

    public static final class PreviewCursor {
        private final String fileId;
        private final long size;
        private final String metadata;
        private final String boundary;

        private PreviewCursor(String fileId, long size, String metadata, String boundary) {
            this.fileId = fileId;
            this.size = size;
            this.metadata = metadata;
            this.boundary = boundary;
        }
    }

    public static final class PreviewBatch {
        public final PreviewCursor cursor;
        public final boolean reset;
        public final List<String> lines;

        private PreviewBatch(PreviewCursor cursor, boolean reset, List<String> lines) {
            this.cursor = cursor;
            this.reset = reset;
            this.lines = lines;
        }
    }

    public static final class ModuleLogSnapshot {
        private final long size;
        private final boolean reset;
        private final List<String> lines;

        private ModuleLogSnapshot(long size, boolean reset, List<String> lines) {
            this.size = size;
            this.reset = reset;
            this.lines = new ArrayList<>(lines);
        }

        public long getSize() {
            return size;
        }

        public boolean isReset() {
            return reset;
        }

        public List<String> getLines() {
            return new ArrayList<>(lines);
        }
    }
}
