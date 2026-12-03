package nep.timeline.cfreezer.hook.hooks.android.oom;

final class OomLogFormatter {
    private OomLogFormatter() {
    }

    enum MaxAdjResult {
        WRITTEN("写入成功"),
        FIELD_UNAVAILABLE("字段不可用"),
        WRITE_FAILED("写入失败"),
        UNRECORDED("未记录");

        final String label;

        MaxAdjResult(String label) {
            this.label = label;
        }
    }

    static String applied(int adj, MaxAdjResult maxAdj) {
        String outcome = maxAdj == MaxAdjResult.WRITTEN ? "OOM保护生效" : "OOM保护降级";
        return outcome + " -> 档位=" + label(adj) + "(" + adj + ") MaxAdj=" + maxAdj.label + " LMKD=已写入";
    }

    static String skipped(String reason) {
        return "OOM保护跳过 -> 原因=" + reason;
    }

    private static String label(int adj) {
        return switch (adj) {
            case 0 -> "强保活";
            case 100 -> "可见";
            case 200 -> "可感知";
            case 500 -> "服务";
            case 800 -> "后台服务";
            case 900 -> "缓存";
            case 999 -> "低优先";
            default -> "自定义";
        };
    }
}
