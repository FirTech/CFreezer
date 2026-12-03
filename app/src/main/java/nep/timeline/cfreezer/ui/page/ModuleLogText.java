package nep.timeline.cfreezer.ui.page;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nep.timeline.cfreezer.shared.util.DecisionReasonLabels;

/** Wording for the ordinary log views. The journal and diagnostic export keep their original text. */
final class ModuleLogText {
    private static final Pattern FIELD = Pattern.compile("(?<!\\S)([A-Za-z_][A-Za-z0-9_]*|原因|保持|已验证)=(\\S+)");

    private ModuleLogText() {
    }

    static String action(String value) {
        return switch (value) {
            case "冻结前内存修剪" -> "整理内存";
            case "内存压缩成功" -> "内存已压缩";
            case "内存压缩修复" -> "恢复内存压缩";
            case "内存压缩修复成功" -> "内存压缩已恢复";
            case "已注册内核网络事件" -> "网络解冻监听已开启";
            case "白名单恢复成功" -> "白名单已恢复";
            case "创建目录成功" -> "配置目录已就绪";
            case "启动策略已应用" -> "启动策略已生效";
            case "设置变更后重新应用策略" -> "设置已生效";
            case "AMS 冻结状态同步" -> "AMS 冻结同步";
            case "Root 探测成功" -> "Root 可用";
            case "Root 探测不可用" -> "Root 不可用";
            default -> value;
        };
    }

    static String mode(String value) {
        return switch (value) {
            case "V2/UID" -> "V2/UID";
            case "V2/PID", "V2/进程" -> "V2/PID";
            case "V1" -> "V1 冻结";
            case "SIGSTOP" -> "SIGSTOP";
            case "AUTO/UID" -> "自动（UID）";
            case "AUTO/PID" -> "自动（PID）";
            case "all" -> "处理匿名内存和文件缓存";
            case "anon" -> "处理匿名内存";
            case "file" -> "处理文件缓存";
            default -> value;
        };
    }

    private static boolean isBroadcastPolicy(String fields) {
        return fields.startsWith("小米推送 action=") || fields.startsWith("推送广播 action=")
                || fields.startsWith("状态广播 action=");
    }

    static String operationBadge(String fields) {
        if (isBroadcastPolicy(fields) && "跳过接收者".equals(value(fields, "处理")))
            return ModuleLogEntry.INTERCEPT_BADGE;
        if (fields.contains(" 来源=周期Job jobId=") && "补冻成功".equals(value(fields, "结果")))
            return ModuleLogEntry.REFREEZE_BADGE;
        return "";
    }

    static String operation(String action, String fields) {
        if ("Doze 命令失败".equals(action)) {
            String outcome = switch (value(fields, "step")) {
                case "enable" -> "启用 Doze 失败";
                case "force-idle" -> "进入 Doze 失败";
                case "unforce" -> "退出强制 Doze 失败";
                default -> action;
            };
            if (fields.contains("stopped at QUICK_DOZE_DELAY"))
                return outcome + ModuleLogEntry.SEPARATOR + "停在快速打盹等待";
            String code = value(fields, "exit");
            if ("not_run".equals(code)) return outcome + ModuleLogEntry.SEPARATOR + "命令未执行";
            return code.isEmpty() ? outcome : outcome + ModuleLogEntry.SEPARATOR + "退出码 " + code;
        }
        if (isBroadcastPolicy(fields)) {
            String name = value(fields, "action");
            String result = value(fields, "处理");
            int reasonAt = fields.indexOf(" 原因=");
            String headline = "广播 " + WakeLogLabels.broadcast(name);
            if ("跳过接收者".equals(result)) {
                String count = value(fields, "接收者");
                String target = value(fields, "target");
                if ((fields.startsWith("小米推送 action=") || fields.startsWith("推送广播 action="))
                        && !target.isEmpty())
                    return headline + ModuleLogEntry.SEPARATOR + "未允许推送" + ModuleLogEntry.SEPARATOR + target;
                return headline + (count.isEmpty() ? "" : " · " + count + " 个接收者");
            }
            headline += ModuleLogEntry.SEPARATOR + result;
            if (reasonAt < 0) return headline;
            String reason = fields.substring(reasonAt + " 原因=".length());
            for (String raw : new String[]{" target=", " 接收者=", " senderUid="}) {
                int end = reason.indexOf(raw);
                if (end >= 0) reason = reason.substring(0, end);
            }
            return headline + " → " + reason;
        }
        String jobId = value(fields, "jobId");
        int jobSource = fields.indexOf(" 来源=周期Job ");
        if (jobSource > 0 && !jobId.isEmpty()) {
            String result = value(fields, "结果");
            if ("补冻成功".equals(result)) {
                return fields.substring(0, jobSource) + ModuleLogEntry.SEPARATOR + "周期任务 #" + jobId;
            }
            String outcome = switch (result) {
                case "内核确认解冻" -> "已解冻";
                case "收到开始回执" -> "已开始";
                case "系统确认完成" -> "已完成";
                default -> result;
            };
            if (outcome.isEmpty()) {
                String handling = value(fields, "处理");
                outcome = switch (handling) {
                    case "暂缓调度" -> "已延期";
                    case "提交系统复查" -> "已交回系统";
                    default -> handling;
                };
            }
            if (!outcome.isEmpty()) {
                return fields.substring(0, jobSource) + ModuleLogEntry.SEPARATOR
                        + "周期任务 #" + jobId + ModuleLogEntry.SEPARATOR + outcome;
            }
        }
        String wakeStage = value(fields, "wakeStage");
        if (!wakeStage.isEmpty()) {
            String source = wakeDetail(fields);
            if (!source.isEmpty()) {
                String separator = ModuleLogEntry.SEPARATOR;
                switch (wakeStage) {
                    case "request": return source + separator + "请求解冻";
                    case "unconfirmed": return source + separator + "解冻未确认";
                    case "service_done": return source + separator + "回调回执";
                    case "service_ack_unobserved": return source + separator + "未见回执";
                    case "process_exit": return "进程退出未补冻" + separator + source;
                    default: break;
                }
            }
        }
        if (action.isEmpty()) return detail(action(fields));
        String label = action(action);
        String broadcast = value(fields, "action");
        if (action.startsWith("广播") && !broadcast.isEmpty()) {
            String outcome = switch (action) {
                case "广播派发" -> "派发";
                case "广播接收端完成" -> "回执";
                case "广播系统结束接收" -> "系统结束接收";
                case "广播系统标记已送达" -> "系统标记送达";
                case "广播派发返回（无完成回执）" -> "派发返回";
                case "广播完成后检查补冻" -> "检查补冻";
                default -> action.substring("广播".length());
            };
            int costAt = fields.lastIndexOf(" 耗时=");
            if (costAt >= 0) {
                int end = fields.indexOf(' ', costAt + 4);
                String ms = fields.substring(costAt + 4, end < 0 ? fields.length() : end);
                outcome += " " + (ms.endsWith("ms") ? ms.substring(0, ms.length() - 2) + " ms" : ms);
            }
            return "广播 " + WakeLogLabels.broadcast(broadcast) + ModuleLogEntry.SEPARATOR + outcome;
        }
        return switch (action) {
            case "内存压缩成功", "内存压缩修复", "内存压缩修复成功", "已注册内核网络事件",
                    "白名单恢复成功", "创建目录成功", "启动策略已应用",
                    "设置变更后重新应用策略" -> label;
            default -> fields.isEmpty() ? label : label + ModuleLogEntry.SEPARATOR + detail(fields);
        };
    }

    static String wakeDetail(String fields) {
        String broadcast = value(fields, "broadcastAction");
        if (!broadcast.isEmpty()) return "广播 " + WakeLogLabels.broadcast(broadcast);
        String service = value(fields, "service");
        if (!service.isEmpty()) return WakeLogLabels.service(service, value(fields, "servicePhase"));
        String ams = value(fields, "amsSource");
        return ams.isEmpty() ? "" : "AMS " + WakeLogLabels.ams(ams, value(fields, "amsReason"));
    }

    static String value(String fields, String name) {
        String prefix = " " + name + "=";
        int position = fields.startsWith(name + "=") ? name.length() + 1 : fields.indexOf(prefix);
        if (position < 0) return "";
        if (!fields.startsWith(name + "=")) position += prefix.length();
        int end = fields.indexOf(' ', position);
        return fields.substring(position, end < 0 ? fields.length() : end);
    }

    static String detail(String detail) {
        String text = detail.replace("activity_manager use_compaction", "系统内存压缩开关")
                .replace("use_compaction", "系统内存压缩开关")
                .replace("进入Doze", "进入打盹模式")
                .replace("进入 Doze", "进入打盹模式");
        Matcher fields = FIELD.matcher(text);
        StringBuffer translated = new StringBuffer(text.length());
        while (fields.find()) {
            fields.appendReplacement(translated,
                    Matcher.quoteReplacement(field(fields.group(1), fields.group(2))));
        }
        fields.appendTail(translated);
        return translated.toString();
    }

    private static String field(String name, String value) {
        return switch (name) {
            case "process" -> "进程 " + value;
            case "commands" -> "执行 " + value + " 条命令";
            case "mode" -> mode(value);
            case "backend" -> switch (value) {
                case "ams" -> "由 Android 系统执行";
                case "proc" -> "由内核回收进程内存";
                default -> "执行方式 " + value;
            };
            case "setting", "platform" -> "设置项 " + value;
            case "previous" -> "原状态 " + switch (value) {
                case "true" -> "开启";
                case "false" -> "关闭";
                default -> value;
            };
            case "path" -> "路径 " + value;
            case "buildId" -> "构建版本 " + value;
            case "Doze" -> "打盹 " + value;
            case "SDK" -> "Android 接口版本 " + value;
            case "cost" -> "用时 " + value;
            case "reason", "原因" -> {
                String label = DecisionReasonLabels.reasonLabel(value);
                yield label.isEmpty() ? value : label;
            }
            case "保持", "已验证" -> name + " " + value;
            default -> name + "=" + value;
        };
    }
}
