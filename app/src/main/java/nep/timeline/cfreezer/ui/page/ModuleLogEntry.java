package nep.timeline.cfreezer.ui.page;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nep.timeline.cfreezer.shared.util.DecisionReasonLabels;
import nep.timeline.cfreezer.shared.util.LogLineTimestamp;

/** Presentation of a formatted journal line. The raw journal remains available separately. */
final class ModuleLogEntry {
    static final String SEPARATOR = " → ";
    static final String REFREEZE_BADGE = "补冻";
    static final String INTERCEPT_BADGE = "拦截";
    private static final String ARROW = " -> ";
    private static final String MODULE_PREFIX = "CFreezer -> ";
    private static final Pattern SHORT_TIME = Pattern.compile("^\\d{2}-\\d{2} (\\d{2}:\\d{2}:\\d{2})\\s+");
    private static final Pattern DECISION = Pattern.compile(
            "(?:^|\\s)decision=([a-z_]+) reason=([a-z_]+) cost=(\\d+)ms");
    private static final Pattern MODE = Pattern.compile("(?:^|\\s)mode=(\\S+)");
    private static final String PACKAGE_NAME = "[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+";
    private static final Pattern APP_TARGET = Pattern.compile(
            "^(?:(.+)\\((" + PACKAGE_NAME + ")\\)|(" + PACKAGE_NAME + "))$");
    private static final Pattern UID = Pattern.compile("(?:^|\\s)uid=(\\d{1,10})(?=\\s|$)");
    private static final Pattern REPEATS = Pattern.compile("\\s+\\(x(\\d+)\\)$");

    final String time;
    final String title;
    final String badge;
    final String summary;
    final String decision;
    final String packageName;
    final int uid;

    private ModuleLogEntry(String time, String title, String badge, String summary, String decision,
                           String packageName, int uid) {
        this.time = time;
        this.title = title;
        this.badge = badge;
        this.summary = summary;
        this.decision = decision;
        this.packageName = packageName;
        this.uid = uid;
    }

    static ModuleLogEntry parse(String line) {
        String time = "";
        String body = line.trim();
        Matcher stamp = SHORT_TIME.matcher(body);
        if (stamp.find()) {
            time = stamp.group(1);
            body = body.substring(stamp.end());
        }
        if (body.startsWith(MODULE_PREFIX)) {
            body = body.substring(MODULE_PREFIX.length());
        }
        // Framework output can carry the timestamp after the first module prefix.
        if (LogLineTimestamp.hasFull(body)) {
            time = body.substring(11, 19);
            int messageStart = body.indexOf(ARROW, 19);
            if (messageStart >= 0) {
                body = body.substring(messageStart + ARROW.length());
            }
            if (body.startsWith(MODULE_PREFIX)) {
                body = body.substring(MODULE_PREFIX.length());
            }
        }
        Matcher repeats = REPEATS.matcher(body);
        String repeated = repeats.find() ? "共 " + repeats.group(1) + " 次" : "";
        if (!repeated.isEmpty()) {
            body = body.substring(0, repeats.start());
        }
        String[] parts = body.split(ARROW, 3);
        String title = parts[0];
        String action = parts.length == 3 ? parts[1] : "";
        String detail = parts.length > 1 ? parts[parts.length - 1] : "";
        String packageName = "";
        Matcher target = APP_TARGET.matcher(title);
        if (target.matches()) {
            packageName = target.group(2) != null ? target.group(2) : target.group(3);
            title = target.group(1) != null ? target.group(1).trim() : packageName;
        }
        int uid = packageName.isEmpty() ? -1 : parseUid(detail);
        if (packageName.isEmpty()) {
            title = ModuleLogText.action(title);
        }
        Matcher tokens = DECISION.matcher(detail);
        if (!tokens.find() || !DecisionReasonLabels.hasAction(tokens.group(1))) {
            String summary = join(ModuleLogText.operation(action, detail), repeated);
            return new ModuleLogEntry(time, title, ModuleLogText.operationBadge(detail), summary, "", packageName, uid);
        }

        String decision = tokens.group(1);
        String reason = tokens.group(2);
        String cost = tokens.group(3);
        String detailText = detail.substring(0, tokens.start()).trim();
        String wake = ModuleLogText.wakeDetail(detailText);
        boolean recovering = DecisionReasonLabels.ACTION_RECOVER.equals(decision)
                || DecisionReasonLabels.ACTION_THAW.equals(decision);
        boolean refreezing = DecisionReasonLabels.ACTION_FREEZE.equals(decision)
                && "refreeze".equals(ModuleLogText.value(detailText, "wakeStage"));
        if (!wake.isEmpty() && recovering) {
            String outcome = "解冻";
            if (!"0".equals(cost)) outcome += " " + cost + " ms";
            return new ModuleLogEntry(time, title, "", join(wake, outcome, repeated), decision, packageName, uid);
        }
        if (!wake.isEmpty() && refreezing && !action.contains("失败")) {
            return new ModuleLogEntry(time, title, REFREEZE_BADGE,
                    join(wake, "0".equals(cost) ? "" : cost + " ms", repeated), decision, packageName, uid);
        }
        Matcher mode = MODE.matcher(detailText);
        String modeLabel = mode.find() ? ModuleLogText.mode(mode.group(1)) : "";
        String reasonText = mode.replaceAll("").trim();
        String description = reasonText.startsWith("原因=") ? ModuleLogText.detail(reasonText)
                : DecisionReasonLabels.REASON_OK.equals(reason) ? "" : DecisionReasonLabels.reasonLabel(reason);
        boolean failed = action.contains("失败");
        String badge = failed ? "失败" : refreezing ? REFREEZE_BADGE : DecisionReasonLabels.actionLabel(decision);
        String summary = join(failed ? action : "", description, modeLabel,
                "0".equals(cost) ? "" : cost + " ms", repeated);
        return new ModuleLogEntry(time, title, badge, summary, decision, packageName, uid);
    }

    private static int parseUid(String detail) {
        Matcher uid = UID.matcher(detail);
        if (uid.find()) {
            try {
                return Integer.parseInt(uid.group(1));
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    private static String join(String... parts) {
        List<String> visible = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                visible.add(part);
            }
        }
        return String.join(SEPARATOR, visible);
    }
}
