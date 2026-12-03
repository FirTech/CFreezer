package nep.timeline.cfreezer.hook.utils;

import android.content.Intent;
import android.os.Process;

import java.util.Set;

public final class BroadcastUnfreezePolicy {
    public static final String MI_PUSH_MESSAGE_ARRIVED = "com.xiaomi.mipush.MESSAGE_ARRIVED";
    public static final String MI_PUSH_RECEIVE_MESSAGE = "com.xiaomi.mipush.RECEIVE_MESSAGE";
    public static final String WECHAT_TIMER_ACTION = "ALARM_ACTION(10000)";
    public static final String WECHAT_PACKAGE = "com.tencent.mm";
    public static final String YOUPU_KEEPALIVE_ACTION = "YYIM_JUMP_CONNECTION_DEAMON_ALARM";
    public static final String YOUPU_PACKAGE = "com.yongyou.youpu";
    public static final String NETDISK_HEARTBEAT_ACTION = "com.baidu.techain.x18.ACTION_HEARTBEAT";
    private static final String NETDISK_PACKAGE = "com.baidu.netdisk";
    private static final String QQ_PACKAGE = "com.tencent.mobileqq";
    private static final String QQ_MSF_PREFIX = QQ_PACKAGE + ":MSF_";
    private static final String MI_PUSH_SENDER = "com.xiaomi.xmsf";
    private static final String PENDING_INTENT_COMPLETION = "android.app.PendingIntent$FinishedDispatcher";
    private static final String FCM_RECEIVE_SUFFIX = ".android.c2dm.intent.RECEIVE";

    private BroadcastUnfreezePolicy() {
    }

    public static boolean shouldTemporaryUnfreeze(String action, boolean ignorePushBroadcasts,
                                                   Set<String> allowedActions) {
        if (action == null || action.isEmpty()) {
            return false;
        }
        return isBootAction(action)
                || isStorageMountAction(action)
                || (allowedActions != null && allowedActions.contains(action));
    }

    public static boolean isPushAction(String action) {
        return expectedPushSender(action) != null || (action != null && action.endsWith(FCM_RECEIVE_SUFFIX));
    }

    public static boolean shouldTemporaryUnfreezeSelectedPush(
            boolean trustedSender, boolean appEnabled) {
        return trustedSender && appEnabled;
    }

    public static boolean isVerifiedPushSender(String action, String packageName, int uid) {
        String expected = expectedPushSender(action);
        return uid > 0 && expected != null && expected.equals(packageName);
    }

    public static String expectedPushSender(String action) {
        if (action == null) return null;
        return switch (action) {
            case MI_PUSH_MESSAGE_ARRIVED, MI_PUSH_RECEIVE_MESSAGE -> MI_PUSH_SENDER;
            case "com.google.android.c2dm.intent.RECEIVE" -> "com.google.android.gms";
            case "com.heytap.mcs.action.RECEIVE_MCS_MESSAGE" -> "com.heytap.mcs";
            case "com.huawei.android.push.intent.RECEIVE" -> "com.huawei.android.pushagent";
            default -> null;
        };
    }

    public static boolean isWechatTimer(String action, String senderPackage, int senderUid, int senderPid,
            int flags, boolean ordered, boolean sticky, boolean modernQueue,
            boolean hasAppResultTarget, String resultReceiverClass) {
        boolean timerDelivery = (flags & Intent.FLAG_RECEIVER_REGISTERED_ONLY) != 0
                || (ordered && (flags & Intent.FLAG_EXCLUDE_STOPPED_PACKAGES) != 0);
        return WECHAT_TIMER_ACTION.equals(action) && WECHAT_PACKAGE.equals(senderPackage)
                && senderUid > 0 && senderPid == -1 && !sticky && modernQueue && !hasAppResultTarget
                && timerDelivery && (flags & Intent.FLAG_RECEIVER_FOREGROUND) == 0
                && PENDING_INTENT_COMPLETION.equals(resultReceiverClass);
    }

    public static boolean isKnownSelfTimer(String action, String packageName) {
        return (WECHAT_TIMER_ACTION.equals(action) && WECHAT_PACKAGE.equals(packageName))
                || (YOUPU_KEEPALIVE_ACTION.equals(action) && YOUPU_PACKAGE.equals(packageName))
                || isNetdiskHeartbeatAction(action, packageName);
    }

    public static boolean isNetdiskHeartbeatAction(String action, String packageName) {
        return NETDISK_HEARTBEAT_ACTION.equals(action) && NETDISK_PACKAGE.equals(packageName);
    }

    public static boolean isQqMsfAction(String action, String packageName) {
        if (!QQ_PACKAGE.equals(packageName) || action == null || !action.startsWith(QQ_MSF_PREFIX)
                || action.length() == QQ_MSF_PREFIX.length()) return false;
        for (int i = QQ_MSF_PREFIX.length(); i < action.length(); i++) {
            char digit = action.charAt(i);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }

    public static boolean isQqMsfAlarm(String action, String pkg, int senderUid, int senderPid,
            int flags, boolean sticky, boolean knownAlarm, boolean appResultTarget, String completion) {
        int protectedFlags = Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        return isQqMsfAction(action, pkg) && senderUid >= Process.FIRST_APPLICATION_UID && senderPid == -1
                && !sticky && !appResultTarget && (flags & protectedFlags) == 0
                && (PENDING_INTENT_COMPLETION.equals(completion) || (knownAlarm && completion == null));
    }

    public static boolean isNetdiskHeartbeat(String action, String senderPackage, int senderUid, int senderPid,
            int flags, boolean ordered, boolean sticky, boolean modernQueue, boolean knownAlarm,
            boolean appResultTarget, String resultReceiverClass) {
        int protectedFlags = Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        if (!isNetdiskHeartbeatAction(action, senderPackage) || senderUid < Process.FIRST_APPLICATION_UID
                || sticky || appResultTarget || (flags & protectedFlags) != 0)
            return false;
        if (!ordered && resultReceiverClass == null) return true;
        // AlarmManager's completion callback must be kept, including when every app receiver is skipped.
        return modernQueue && senderPid == -1 && (PENDING_INTENT_COMPLETION.equals(resultReceiverClass)
                || (knownAlarm && resultReceiverClass == null));
    }

    public static boolean isMiPushAction(String action) {
        return MI_PUSH_MESSAGE_ARRIVED.equals(action) || MI_PUSH_RECEIVE_MESSAGE.equals(action);
    }

    public static boolean isWidgetUpdate(String action, int senderUid) {
        return Process.SYSTEM_UID == senderUid
                && ("android.appwidget.action.APPWIDGET_UPDATE".equals(action)
                || "android.appwidget.action.APPWIDGET_ENABLED".equals(action)
                || "android.appwidget.action.APPWIDGET_ENABLE_AND_UPDATE".equals(action));
    }

    public static boolean isYoupuKeepaliveAlarm(String action, String senderPackage, int senderUid, int senderPid,
            int flags, boolean ordered, boolean sticky, boolean modernQueue,
            boolean hasAppResultTarget, String resultReceiverClass) {
        return YOUPU_KEEPALIVE_ACTION.equals(action) && YOUPU_PACKAGE.equals(senderPackage)
                && senderUid > 0 && senderPid == -1 && ordered && !sticky && modernQueue && !hasAppResultTarget
                && (flags & Intent.FLAG_RECEIVER_FOREGROUND) == 0
                && PENDING_INTENT_COMPLETION.equals(resultReceiverClass);
    }

    public static boolean isSelfTimerReceiver(BroadcastReceiverTarget.Identity receiver,
                                             String senderPackage, int senderUid) {
        return receiver != null && receiver.uid == senderUid && senderPackage.equals(receiver.packageName);
    }

    public static boolean isSystemAlarmResultTarget(Object processName, Object uid) {
        return "system".equals(processName) && Integer.valueOf(Process.SYSTEM_UID).equals(uid);
    }

    public static boolean isOrdinaryAlarmBroadcast(int flags, boolean sticky, boolean modernQueue,
            boolean hasAppResultTarget, String resultReceiverClass) {
        return !sticky && modernQueue && !hasAppResultTarget
                && (flags & Intent.FLAG_RECEIVER_FOREGROUND) == 0
                && PENDING_INTENT_COMPLETION.equals(resultReceiverClass);
    }

    public enum MiPushDelivery {
        ALLOW_PUSH_ENABLED,
        ALLOW_DELIVERY_CONTRACT,
        ALLOW_TARGET_NOT_RESTRICTABLE,
        SKIP
    }

    public static MiPushDelivery decideMiPushDelivery(boolean pushAllowed,
            boolean ordered, boolean sticky, boolean hasResult, boolean foregroundDelivery,
            boolean restrictableTarget) {
        if (pushAllowed)
            return MiPushDelivery.ALLOW_PUSH_ENABLED;
        if (ordered || sticky || hasResult || foregroundDelivery)
            return MiPushDelivery.ALLOW_DELIVERY_CONTRACT;
        return restrictableTarget ? MiPushDelivery.SKIP : MiPushDelivery.ALLOW_TARGET_NOT_RESTRICTABLE;
    }

    public static boolean requiresSystemSender(String action) {
        return isBootAction(action) || isStorageMountAction(action);
    }

    public static boolean isAllowedSystemSender(int uid) {
        return uid == 0 || uid == 1000;
    }

    public static String reasonFor(String action) {
        if (isStorageMountAction(action)) {
            return "\u5b58\u50a8\u5e7f\u64ad";
        }
        if (isBootAction(action)) {
            return "\u542f\u52a8\u5e7f\u64ad";
        }
        if (isPushAction(action)) {
            return "\u63a8\u9001\u5e7f\u64ad";
        }
        return "\u5e7f\u64ad";
    }

    private static boolean isBootAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action);
    }

    private static boolean isStorageMountAction(String action) {
        return Intent.ACTION_MEDIA_MOUNTED.equals(action)
                || Intent.ACTION_MEDIA_UNMOUNTED.equals(action)
                || Intent.ACTION_MEDIA_REMOVED.equals(action)
                || Intent.ACTION_MEDIA_CHECKING.equals(action)
                || Intent.ACTION_MEDIA_EJECT.equals(action);
    }
}
