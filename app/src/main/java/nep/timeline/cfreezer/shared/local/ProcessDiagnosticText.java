package nep.timeline.cfreezer.shared.local;

import java.util.List;

/**
 * The text block behind "copy diagnostics" in the application detail sheet.
 *
 * <p>Kept as a pure function: a bug report is only useful if the same facts are always in the same
 * order, and the fields are exactly the ones that answer "why is this app in this state" — the
 * freeze method, the cgroup file that holds the freeze, and each process's state at capture time.
 */
public final class ProcessDiagnosticText {
    private ProcessDiagnosticText() {
    }

    public static String build(
            String appName,
            String packageName,
            int userId,
            String frozenType,
            String capturedAt,
            int mainPid,
            List<ProcessDetailReader.Detail> processes
    ) {
        StringBuilder builder = new StringBuilder();
        builder.append("应用: ").append(safe(appName)).append(" (").append(safe(packageName)).append(")")
                .append(" user=").append(userId).append('\n');
        builder.append("冻结: ").append(frozenType == null || frozenType.isEmpty() ? "未冻结" : frozenType).append('\n');
        builder.append("时间: ").append(safe(capturedAt)).append('\n');
        if (processes == null || processes.isEmpty()) {
            builder.append("进程: 无\n");
            return builder.toString();
        }
        for (ProcessDetailReader.Detail detail : processes) {
            builder.append("--- pid=").append(detail.getPid());
            if (detail.getPid() == mainPid) {
                builder.append(" (主进程)");
            }
            builder.append('\n');
            builder.append("state=").append(safe(detail.getState()))
                    .append(" frozen=").append(detail.isFrozen())
                    .append(" threads=").append(safe(detail.getThreads()))
                    .append(" rss=").append(safe(detail.getRssKb())).append("KB")
                    .append(" swap=").append(safe(detail.getSwapKb())).append("KB")
                    .append(" oom=").append(safe(detail.getOomAdj()))
                    .append('\n');
            builder.append("freezePath=")
                    .append(detail.isFrozen() ? safe(detail.getFreezePath()) : "未冻结")
                    .append('\n');
            builder.append("cgroup=").append(safe(detail.getCgroup())).append('\n');
        }
        return builder.toString();
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
