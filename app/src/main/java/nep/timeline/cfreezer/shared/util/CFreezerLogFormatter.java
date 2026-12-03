package nep.timeline.cfreezer.shared.util;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CFreezerLogFormatter {
    private static final String PREFIX = "CFreezer -> ";
    /** Lines written before the rename; still parsed so old LSPosed buffers keep working. */
    private static final String LEGACY_FREEZER_PREFIX = "CFreezer -> ";
    private static final String LEGACY_TOMBSTONE_PREFIX = "Legacy Tombstone -> ";
    private static final int HOOK_NAME_WIDTH = 32;
    private static final long HOOK_LOG_DEDUPE_MS = 15_000L;
    private static final Map<String, Long> LAST_HOOK_LOG_AT = new LinkedHashMap<>();

    private CFreezerLogFormatter() {
    }

    public static String trimLsposedPrefix(String line) {
        if (line == null) {
            return "";
        }
        int prefixIndex = line.indexOf(PREFIX);
        if (prefixIndex >= 0) {
            return line.substring(prefixIndex);
        }
        int legacyIndex = line.indexOf(LEGACY_FREEZER_PREFIX);
        if (legacyIndex >= 0) {
            return PREFIX + line.substring(legacyIndex + LEGACY_FREEZER_PREFIX.length());
        }
        int tombstoneIndex = line.indexOf(LEGACY_TOMBSTONE_PREFIX);
        if (tombstoneIndex >= 0) {
            return PREFIX + line.substring(tombstoneIndex + LEGACY_TOMBSTONE_PREFIX.length());
        }
        return line;
    }

    public static String formatXposedLine(String timestamp, String level, String message) {
        return PREFIX
                + safe(timestamp)
                + " "
                + safe(level).toUpperCase(Locale.ROOT)
                + " -> "
                + safe(message);
    }

    public static String formatOperation(String level, String action, String target, String detail) {
        action = LogTextNormalizer.normalize(action);
        target = LogTextNormalizer.normalize(target);
        detail = LogTextNormalizer.normalize(detail);
        String readable = formatKnownOperation(action, target, detail);
        if ("".equals(readable)) {
            return "";
        }
        if (readable != null) {
            return readable;
        }
        String object = systemTarget(target) ? "系统" : safe(target);
        String result = resultText(detail);
        String tail = stripResultFields(detail);
        return formatHumanLine(object, actionText(action) + result, tail);
    }

    public static String formatHumanLine(String object, String action, String detail) {
        StringBuilder builder = new StringBuilder(PREFIX)
                .append(safe(object).isEmpty() ? "系统" : safe(object))
                .append(" -> ")
                .append(safe(action));
        if (detail != null && !detail.isEmpty()) {
            builder.append(" -> ").append(detail);
        }
        return builder.toString();
    }

    /**
     * Appends the machine-readable decision fields to an existing detail string. The human-readable
     * prefix stays byte-for-byte what it was, so nobody who reads the journal learns a new format,
     * while the manager can group and chart the same lines without parsing prose.
     *
     * @param decision one of {@link DecisionReasonLabels}'s action codes
     * @param reason   one of {@link DecisionReasonLabels}'s reason codes
     */
    public static String formatDecisionDetail(String detail, String decision, String reason, long costMs) {
        StringBuilder builder = new StringBuilder();
        if (detail != null && !detail.isEmpty()) {
            builder.append(LogTextNormalizer.normalize(detail)).append(' ');
        }
        return builder.append("decision=").append(safe(decision))
                .append(" reason=").append(safe(reason))
                .append(" cost=").append(Math.max(0L, costMs)).append("ms")
                .toString();
    }

    /** A freeze/thaw line that keeps the readable form and carries the structured fields. */
    public static String formatDecisionLine(
            String object,
            String action,
            String detail,
            String decision,
            String reason,
            long costMs
    ) {
        return formatHumanLine(object, action, formatDecisionDetail(detail, decision, reason, costMs));
    }

    public static String formatHookSuccess(String methodName) {
        if (!shouldLogHookSuccess(methodName)) {
            return "";
        }
        return padRight(safe(methodName), HOOK_NAME_WIDTH) + " -> 成功Hook完毕!";
    }

    public static String formatMissingTargetClass(String targetClass, String methodName) {
        return safe(methodName) + " -> 挂载失败, 目标类未找到: " + safe(targetClass);
    }

    /**
     * Explains why a hook could not be installed by listing the parameter types of every
     * same-named method the target class declares, so a signature mismatch is readable
     * from the log instead of only surfacing as an exception name.
     */
    public static String formatAvailableSignatures(String methodLabel, List<String> signatures) {
        String label = safe(methodLabel);
        if (signatures == null || signatures.isEmpty()) {
            return label + " -> 挂载失败, 未找到同名方法";
        }
        StringBuilder builder = new StringBuilder(label).append(" -> 挂载失败, 可用签名:");
        for (String signature : signatures) {
            builder.append("\n  ").append(signature);
        }
        return builder.toString();
    }

    public static String appTarget(String appName, String packageName) {
        String safePackage = safe(packageName);
        String safeName = safe(appName);
        if (safeName.isEmpty() || safeName.equals(safePackage)) {
            return safePackage;
        }
        return safeName + "(" + safePackage + ")";
    }

    public static String modeDetail(int freezeMethod, int preferV2Mode) {
        String method = switch (freezeMethod) {
            case 2 -> "V2";
            case 3 -> "V1";
            case 4 -> "SIGSTOP";
            default -> "AUTO";
        };
        if (!"V2".equals(method) && !"AUTO".equals(method)) {
            return method;
        }
        return method + "/" + (preferV2Mode == 1 ? "UID" : "PID");
    }

    private static String formatKnownOperation(String action, String target, String detail) {
        Map<String, String> fields = parseFields(detail);
        String object = systemTarget(target) ? "系统" : safe(target);
        String result = fields.get("result");

        if ("false".equals(fields.get("memoryCompactAvailable"))) {
            fields.put("memoryCompact", "unsupported");
        }

        if ("Root探测".equals(action)) {
            return formatHumanLine("系统", "Root 探测" + ("available".equals(result) ? "成功" : "不可用"), null);
        }
        if ("内存清理".equals(action) && "skip".equals(result)) {
            return "";
        }
        if ("内存清理".equals(action) && "sweep_requested".equals(result)) {
            return formatHumanLine("系统", "内存回收已请求",
                    "内存占用 " + fields.getOrDefault("usedPercent", "-") + "%");
        }
        if ("内存清理".equals(action) && "sweep_skipped".equals(result)) {
            return formatHumanLine("系统", "内存回收跳过",
                    "内存占用 " + fields.getOrDefault("usedPercent", "-") + "%");
        }
        if ("内存管理".equals(action) && "true".equals(fields.get("enabled"))) {
            return formatHumanLine("系统", "内存管理已启用",
                    "阈值 " + fields.getOrDefault("threshold", "-")
                            + "%，回收 " + fields.getOrDefault("reclaimThreshold", "-") + "%");
        }
        if ("启动策略".equals(action) || "启动完成策略".equals(action) || "设置生效".equals(action)) {
            String prefix = "设置生效".equals(action) ? "设置变更后重新应用策略" : "启动策略已应用";
            return formatHumanLine("系统", prefix,
                    "Doze=" + boolText(fields.get("doze"))
                            + " 内存管理=" + boolText(fields.get("memoryManagement"))
                            + " 内存压缩=" + boolText(fields.get("memoryCompact"))
                            + " 省电策略=" + fields.getOrDefault("batteryOpt", "-"));
        }
        if (("省电策略".equals(action) || "待机策略".equals(action) || "启动待机策略".equals(action))
                && "success".equals(result)) {
            String summary = fields.get("summary");
            if (summary != null && !summary.isEmpty()) {
                return formatHumanLine("系统", action + "成功", summary.replace(',', '、'));
            }
            if (fields.containsKey("commands")) {
                return formatHumanLine("系统", action + "成功", "执行 " + fields.get("commands") + " 条命令");
            }
        }
        if ("网络哨兵".equals(action) && "system".equals(target)) {
            if ("false".equals(fields.get("enabled"))) {
                return "";
            }
            if ("true".equals(fields.get("enabled"))) {
                return formatHumanLine("网络哨兵", "已启用", "目标 " + fields.getOrDefault("targets", "0") + " 个");
            }
        }
        return null;
    }

    private static String resultText(String detail) {
        Map<String, String> fields = parseFields(detail);
        String result = fields.get("result");
        if ("success".equals(result)) {
            return "成功";
        }
        if ("failed".equals(result)) {
            return "失败";
        }
        if ("skip".equals(result)) {
            return "跳过";
        }
        return "";
    }

    private static String boolText(String value) {
        if ("unsupported".equals(value)) {
            return "\u672a\u652f\u6301";
        }
        if ("true".equals(value)) {
            return "开";
        }
        if ("false".equals(value)) {
            return "关";
        }
        return "-";
    }

    private static String actionText(String action) {
        return switch (safe(action)) {
            case "freeze" -> "冻结";
            case "thaw" -> "解冻";
            default -> safe(action);
        };
    }

    private static String stripResultFields(String detail) {
        StringBuilder builder = new StringBuilder();
        for (String token : safe(detail).split("\\s+")) {
            int separator = token.indexOf('=');
            if (separator > 0) {
                String key = token.substring(0, separator);
                if ("result".equals(key) || "error".equals(key))
                    continue;
            }
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(token);
        }
        return builder.toString();
    }

    private static Map<String, String> parseFields(String detail) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (detail == null || detail.isEmpty()) {
            return fields;
        }
        String[] tokens = detail.split("\\s+");
        for (String token : tokens) {
            int separator = token.indexOf('=');
            if (separator <= 0 || separator == token.length() - 1) {
                continue;
            }
            fields.put(token.substring(0, separator), token.substring(separator + 1));
        }
        return fields;
    }

    private static boolean systemTarget(String target) {
        return target == null || target.isEmpty() || "system".equals(target) || "root".equals(target);
    }

    private static String firstNonEmpty(String first, String second) {
        return first == null || first.isEmpty() ? safe(second) : first;
    }

    private static String padRight(String value, int width) {
        if (value.length() >= width) {
            return value;
        }
        StringBuilder builder = new StringBuilder(value);
        while (builder.length() < width) {
            builder.append(' ');
        }
        return builder.toString();
    }

    private static synchronized boolean shouldLogHookSuccess(String methodName) {
        long now = System.currentTimeMillis();
        String key = safe(methodName);
        Long last = LAST_HOOK_LOG_AT.get(key);
        if (last != null && now - last < HOOK_LOG_DEDUPE_MS) {
            return false;
        }
        LAST_HOOK_LOG_AT.put(key, now);
        return true;
    }

    private static String safe(String value) {
        return value == null ? "" : LogTextNormalizer.normalize(value);
    }
}
