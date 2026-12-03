package nep.timeline.cfreezer.shared.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The published vocabulary of freeze decisions, shared by the core (which writes the structured
 * log line) and the manager (which renders the timeline card).
 *
 * <p>A code without a label is not a cosmetic problem: the timeline drops unknown vocabulary so an
 * older manager cannot render a bare token, which means a code added on the core side and not here
 * disappears silently from the card. Tests pin the vocabulary for exactly that reason.
 */
public final class DecisionReasonLabels {
    public static final String ACTION_FREEZE = "freeze";
    public static final String ACTION_THAW = "thaw";
    public static final String ACTION_EXEMPT = "exempt";
    public static final String ACTION_DEFER = "defer";
    public static final String ACTION_ROLLBACK = "rollback";
    public static final String ACTION_RECOVER = "recover";
    public static final String ACTION_KILL = "kill";
    public static final String ACTION_REFREEZE = "refreeze";

    public static final String REASON_OK = "ok";
    public static final String REASON_PARTIAL = "partial";
    public static final String REASON_INPUT = "input";
    public static final String REASON_BROADCAST = "broadcast";
    public static final String REASON_OVERLAY = "overlay";
    public static final String REASON_FOREGROUND_SERVICE = "foreground_service";
    public static final String REASON_NETWORK = "network";
    public static final String REASON_TASK = "task";
    public static final String REASON_LOCATION = "location";
    public static final String REASON_AUDIO = "audio";
    public static final String REASON_CAMERA = "camera";
    public static final String REASON_RECORDING = "recording";
    public static final String REASON_VPN = "vpn";
    public static final String REASON_VISIBLE = "visible";
    public static final String REASON_STARTUP_GUARD = "startup_guard";
    public static final String REASON_LAUNCH_GUARD = "launch_guard";
    public static final String REASON_USER_LAUNCH = "user_launch";
    public static final String REASON_LAUNCH_REQUEST = "launch_request";
    public static final String REASON_AMS_REQUEST = "ams_request";
    public static final String REASON_ANR_RECOVERY = "anr_recovery";

    public static String recoveryReason(String action) {
        return switch (action) {
            case "主动启动" -> REASON_USER_LAUNCH;
            case "启动前解冻" -> REASON_LAUNCH_REQUEST;
            case "广播派发解冻" -> "broadcast_delivery";
            case "周期任务解冻" -> "job_execution";
            case "服务派发解冻" -> "service_execution";
            case "AMS 解冻" -> REASON_AMS_REQUEST;
            case "ANR 兜底恢复" -> REASON_ANR_RECOVERY;
            default -> REASON_EXTERNAL_THAW;
        };
    }

    public static final String REASON_EXTERNAL_THAW = "external_thaw";
    public static final String REASON_REFREEZE = "refreeze";
    public static final String REASON_CONTROL = "control_application";
    public static final String REASON_HARD_PROTECTED = "hard_protected";
    public static final String REASON_POLICY_PROTECTED = "policy_protected";
    public static final String REASON_WHITELIST = "whitelist";
    public static final String REASON_BLACKLIST = "blacklist";
    public static final String REASON_WAITING_PUSH = "waiting_push";
    public static final String REASON_AUTOFILL = "autofill";
    public static final String REASON_SYSTEM_UNSUPPORTED = "system_unsupported";
    public static final String REASON_MANUAL = "manual";

    private static final Map<String, String> ACTION_LABELS = actionLabels();
    private static final Map<String, String> REASON_LABELS = reasonLabels();

    private DecisionReasonLabels() {
    }

    public static boolean hasAction(String action) {
        return ACTION_LABELS.containsKey(action);
    }

    public static boolean hasReason(String reason) {
        return REASON_LABELS.containsKey(reason);
    }

    public static String actionLabel(String action) {
        String label = ACTION_LABELS.get(action);
        return label == null ? "" : label;
    }

    public static String reasonLabel(String reason) {
        String label = REASON_LABELS.get(reason);
        return label == null ? "" : label;
    }

    public static Set<String> actions() {
        return ACTION_LABELS.keySet();
    }

    public static Set<String> reasons() {
        return REASON_LABELS.keySet();
    }

    /**
     * Translates the uppercase codes {@code CFreezerService.monitorReasonCode} emits into the
     * lowercase vocabulary published here. Kept next to the labels so the two cannot drift: a code
     * added to the monitor without a case here would be dropped from the timeline as unknown.
     *
     * @return the label-vocabulary code, or {@code ""} when the monitor code is unknown
     */
    public static String fromMonitorReasonCode(String monitorCode) {
        if (monitorCode == null) {
            return "";
        }
        return switch (monitorCode) {
            case "INPUT" -> REASON_INPUT;
            case "VISIBLE" -> REASON_VISIBLE;
            case "LOCATION" -> REASON_LOCATION;
            case "AUDIO" -> REASON_AUDIO;
            case "CAMERA" -> REASON_CAMERA;
            case "RECORDING" -> REASON_RECORDING;
            case "VPN" -> REASON_VPN;
            case "NETWORK" -> REASON_NETWORK;
            case "TASK" -> REASON_TASK;
            case "WINDOW" -> REASON_OVERLAY;
            case "FORE_GROUND" -> REASON_FOREGROUND_SERVICE;
            case "BROADCASTING" -> REASON_BROADCAST;
            case "WAITING_PUSH" -> REASON_WAITING_PUSH;
            default -> "";
        };
    }

    private static Map<String, String> actionLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(ACTION_FREEZE, "冻结");
        labels.put(ACTION_THAW, "解冻");
        labels.put(ACTION_EXEMPT, "豁免");
        labels.put(ACTION_DEFER, "延迟");
        labels.put(ACTION_ROLLBACK, "回滚");
        labels.put(ACTION_RECOVER, "恢复");
        labels.put(ACTION_KILL, "杀进程");
        labels.put(ACTION_REFREEZE, "补冻");
        return labels;
    }

    private static Map<String, String> reasonLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(REASON_OK, "成功");
        labels.put(REASON_PARTIAL, "部分完成");
        labels.put(REASON_INPUT, "输入法");
        labels.put(REASON_BROADCAST, "广播接收器");
        labels.put(REASON_OVERLAY, "小窗");
        labels.put(REASON_FOREGROUND_SERVICE, "前台服务");
        labels.put(REASON_NETWORK, "网络");
        labels.put(REASON_TASK, "后台任务");
        labels.put(REASON_LOCATION, "定位");
        labels.put(REASON_AUDIO, "音频");
        labels.put(REASON_CAMERA, "相机");
        labels.put(REASON_RECORDING, "录音");
        labels.put(REASON_VPN, "VPN");
        labels.put(REASON_VISIBLE, "前台可见");
        labels.put(REASON_STARTUP_GUARD, "开机保护");
        labels.put(REASON_LAUNCH_GUARD, "启动保护");
        labels.put(REASON_USER_LAUNCH, "主动启动");
        labels.put(REASON_LAUNCH_REQUEST, "启动请求");
        labels.put("broadcast_delivery", "广播派发");
        labels.put("job_execution", "周期任务");
        labels.put("service_execution", "服务派发");
        labels.put(REASON_AMS_REQUEST, "AMS 请求");
        labels.put(REASON_ANR_RECOVERY, "ANR 兜底");
        labels.put(REASON_EXTERNAL_THAW, "外部解冻");
        labels.put(REASON_REFREEZE, "补冻");
        labels.put(REASON_CONTROL, "管理器自身");
        labels.put(REASON_HARD_PROTECTED, "核心保护");
        labels.put(REASON_POLICY_PROTECTED, "策略保护");
        labels.put(REASON_WHITELIST, "白名单");
        labels.put(REASON_BLACKLIST, "黑名单");
        labels.put(REASON_WAITING_PUSH, "等待推送响应");
        labels.put(REASON_AUTOFILL, "自动填充");
        labels.put(REASON_SYSTEM_UNSUPPORTED, "系统不支持");
        labels.put(REASON_MANUAL, "手动");
        return labels;
    }
}
