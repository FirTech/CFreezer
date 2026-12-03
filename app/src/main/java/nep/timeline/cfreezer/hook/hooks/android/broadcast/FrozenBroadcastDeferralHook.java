package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.app.BroadcastOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.RequiresApi;

import java.lang.ref.Reference;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.hooks.android.alarm.FrozenAlarmAudit;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy.MiPushDelivery;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.ScreenOffForegroundPolicy;

/** Filters eligible receivers before the platform enqueues and wakes their processes. */
public final class FrozenBroadcastDeferralHook {
    private static final int MAX_RECEIVERS_TO_REVIEW = 32;
    private static final int MAX_RECEIVERS_TO_FILTER = 512;
    private static final int MAX_STATE_AUDIT_UIDS = 12;
    private static final long LOG_INTERVAL_MS = 30_000L;
    // Known actions and fixed outcomes. No app or caller data is retained here.
    private static final ConcurrentHashMap<String, Long> LAST_DECISIONS = new ConcurrentHashMap<>();
    private record ReceiverRemoval(int uid, String packageName, int generation) {}

    private record Signature(int intent, int callerPackage, int caller, int options, int receivers, int result, int ordered) {
        static Signature find(Class<?>[] types) {
            int intent = indexOf(types, Intent.class.getName());
            int options = indexOf(types, "android.app.BroadcastOptions");
            if (intent != 1 || intent + 5 >= types.length || options < 0 || options + 8 >= types.length
                    || types[intent + 2] != String.class || types[intent + 3] != String.class
                    || types[intent + 4] != int.class || types[intent + 5] != int.class
                    || types[options + 1] != List.class)
                return null;

            int result = options + 2;
            if ("com.android.server.am.ProcessRecord".equals(types[result].getName()))
                result++;
            if (result + 7 >= types.length || !"android.content.IIntentReceiver".equals(types[result].getName())
                    || types[result + 1] != int.class || types[result + 2] != String.class
                    || types[result + 3] != Bundle.class || types[result + 4] != boolean.class
                    || types[result + 5] != boolean.class || types[result + 6] != boolean.class
                    || types[result + 7] != int.class)
                return null;
            return new Signature(intent, intent + 2, intent + 5, options, options + 1, result, result + 4);
        }

        private static int indexOf(Class<?>[] types, String className) {
            for (int index = 0; index < types.length; index++) {
                if (types[index].getName().equals(className))
                    return index;
            }
            return -1;
        }
    }

    private static volatile boolean receiverFilterReady;
    private static final String DELIVERY_AUTHORIZATION = "cf.broadcastDeliveryAuthorization";

    private FrozenBroadcastDeferralHook() {}

    static boolean supportsReceiverFiltering() {
        return receiverFilterReady;
    }

    public static void install(ClassLoader loader) {
        Class<?> record = XposedHelpers.findClassIfExists("com.android.server.am.BroadcastRecord", loader);
        Class<?> modernQueue = XposedHelpers.findClassIfExists("com.android.server.am.BroadcastQueueModernImpl", loader);
        Class<?> renamedQueue = findRenamedModernQueue(loader);
        Class<?> legacyQueue = XposedHelpers.findClassIfExists(
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                        ? "com.android.server.am.BroadcastQueueImpl" : "com.android.server.am.BroadcastQueue", loader);
        Class<?> filter = XposedHelpers.findClassIfExists("com.android.server.am.BroadcastFilter", loader);
        int installed = 0;
        if (record != null && filter != null) {
            for (Constructor<?> constructor : record.getDeclaredConstructors()) {
                Signature shape = Signature.find(constructor.getParameterTypes());
                if (shape == null)
                    continue;
                Class<?> queueType = constructor.getParameterTypes()[0];
                if (!supportsQueue(queueType, modernQueue) && !supportsQueue(queueType, renamedQueue)
                        && !supportsQueue(queueType, legacyQueue))
                    continue;
                // Vendor queues can construct broadcast records through different overloads.
                // When constructors delegate, a receiver removed by the outer hook stays removed.
                try {
                    XposedBridge.hookMethod(constructor, new AbstractMethodHook() {
                        @Override protected void beforeMethod(XC_MethodHook.MethodHookParam param) {
                            Object queue = param.args[0];
                            boolean modern = (modernQueue != null && modernQueue.isInstance(queue))
                                    || (renamedQueue != null && renamedQueue.isInstance(queue));
                            if (modern || (legacyQueue != null && legacyQueue.isInstance(queue)))
                                handleBroadcast(param.args, shape, modern, filter);
                        }

                        @Override protected void afterMethod(XC_MethodHook.MethodHookParam param) {
                            if (param.hasThrowable() || !UnfreezeTicket.inAuthorizedScope()
                                    || !(param.args[shape.intent()] instanceof Intent intent)) return;
                            int user = (int) param.args[shape.ordered() + 3];
                            String target = intent.getComponent() == null
                                    ? intent.getPackage() : intent.getComponent().getPackageName();
                            if (user < 0 || target == null) return;
                            var app = AppService.getCached(target, user);
                            if (app == null) return;
                            var authorization = UnfreezeTicket.scoped(app.getUid(), app.freezeGeneration());
                            if (authorization == null) return;
                            switch (authorization.authorization()) {
                                case ALARM_CLOCK -> {
                                    var alarm = FrozenAlarmAudit.currentDelivery();
                                    if (alarm == null || app.getUid() != alarm.creatorUid()
                                            || !alarm.packageName().equals(target)) return;
                                }
                                case NOTIFICATION_INTERACTION, WIDGET_INTERACTION -> { }
                                default -> { return; }
                            }
                            XposedHelpers.setAdditionalInstanceField(param.thisObject, DELIVERY_AUTHORIZATION, authorization);
                        }
                    });
                    installed++;
                } catch (RuntimeException | LinkageError failure) {
                    Log.w("后台唤醒 -> 广播入队挂接失败 参数数=" + constructor.getParameterCount()
                            + " 原因=" + failure.getClass().getSimpleName());
                }
            }
        }
        receiverFilterReady = installed > 0;
        if (receiverFilterReady) {
            Log.i("后台唤醒 -> 状态广播入队策略已加载 SDK=" + Build.VERSION.SDK_INT
                    + " 构造入口数=" + installed + " 新队列=" + (renamedQueue != null));
        } else {
            Log.i("后台唤醒 -> 状态广播仅观察 SDK=" + Build.VERSION.SDK_INT + " 原因=系统签名不匹配");
        }
    }

    static UnfreezeTicket deliveryAuthorization(Object record, AppRecord app) {
        Object link = XposedHelpers.getAdditionalInstanceField(record, DELIVERY_AUTHORIZATION);
        if (link instanceof UnfreezeTicket ticket
                && "matched".equals(ticket.authorizationCheck(app.getUid(), app.freezeGeneration())))
            return ticket;
        return null;
    }

    private static Class<?> findRenamedModernQueue(ClassLoader loader) {
        // Android 14 also used this name for the legacy queue, with no per-process scheduling.
        Class<?> queue = XposedHelpers.findClassIfExists("com.android.server.am.BroadcastQueueImpl", loader);
        Class<?> processQueue = XposedHelpers.findClassIfExists("com.android.server.am.BroadcastProcessQueue", loader);
        return queue != null && processQueue != null
                && XposedHelpers.findMethodExactIfExists(queue, "scheduleReceiverWarmLocked", processQueue) != null
                ? queue : null;
    }

    private static boolean supportsQueue(Class<?> parameter, Class<?> implementation) {
        return implementation != null && parameter.isAssignableFrom(implementation);
    }

    private static void handleBroadcast(Object[] args, Signature shape, boolean modern, Class<?> filter) {
        if (FrozenUidIndex.isEmpty() || !(args[shape.intent()] instanceof Intent intent))
            return;
        String action = intent.getAction();
        int senderUid = (int) args[shape.caller()];
        if (!(args[shape.receivers()] instanceof List<?> receivers) || receivers.isEmpty())
            return;

        boolean ordered = (boolean) args[shape.ordered()];
        boolean initialSticky = (boolean) args[shape.ordered() + 2];
        boolean sticky = (boolean) args[shape.ordered() + 1] || initialSticky;
        Object result = args[shape.result()];
        boolean hasResult = result != null;
        int userId = (int) args[shape.ordered() + 3];
        if (BroadcastUnfreezePolicy.isWidgetUpdate(action, senderUid)) {
            ComponentName component = intent.getComponent();
            if (component != null && userId >= 0 && !ordered && !sticky && !hasResult) {
                AppRecord target = AppService.getCached(component.getPackageName(), userId);
                if (FrozenWakePolicy.canSkipBackgroundWake(target)
                        && WidgetWakeEvidence.updateEvidence(intent, target) == WidgetWakeEvidence.UpdateEvidence.NOT_BOUND)
                    filterFrozenReceivers(args, shape, action, receivers, filter, "非状态广播",
                            "桌面组件更新", false, target, "桌面组件实例未绑定", null, null, false, false);
            }
            return;
        }
        if (BroadcastUnfreezePolicy.expectedPushSender(action) != null
                && filterPush(args, shape, intent, receivers, filter, ordered, sticky, hasResult)) {
            return;
        }
        String senderPackage = (String) args[shape.callerPackage()];
        String changedPackage = changedPackage(intent);
        String systemUpdate = systemStateSkipReason(intent, senderPackage, senderUid,
                ordered, sticky, initialSticky, result, changedPackage);
        if (systemUpdate != null) {
            // Do not change the options of a mixed system broadcast. Filter only the verified
            // frozen recipients allowed by the action's policy before AMS can wake them.
            filterFrozenReceivers(args, shape, action, receivers, filter, "系统状态更新",
                    "系统状态更新", false, null, null, systemUpdate, changedPackage,
                    !FrozenWakePolicy.isPassiveSystemFanout(action), false);
            return;
        }
        if (modern && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && (Intent.ACTION_BATTERY_CHANGED.equals(action)
                || PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(action))) {
            defer(args, shape, intent, action, receivers, filter);
            return;
        }
        var alarm = FrozenAlarmAudit.currentDelivery();
        if ((BroadcastUnfreezePolicy.WECHAT_TIMER_ACTION.equals(action)
                || BroadcastUnfreezePolicy.YOUPU_KEEPALIVE_ACTION.equals(action)
                || BroadcastUnfreezePolicy.NETDISK_HEARTBEAT_ACTION.equals(action)
                || BroadcastUnfreezePolicy.isQqMsfAction(action, senderPackage)
                || (alarm != null && alarm.ordinaryRepeating()))
                && filterSelfTimer(args, shape, intent, receivers, filter, senderUid, ordered, sticky, modern, alarm))
            return;
        String basicBlock = basicBroadcastBlock(intent, senderUid, ordered, sticky, hasResult, modern);
        String strictBlock = AppConfigs.hasFrozenWakeRestrictions()
                ? FrozenWakePolicy.restrictedBroadcastBlock(action, ordered, sticky, hasResult, args[shape.options()] != null)
                : "没有应用开启后台唤醒限制";
        if (strictBlock == null && FrozenWakePolicy.isUserFacingCaller((String) args[shape.callerPackage()], senderUid))
            strictBlock = "发送方正在前台或执行受保护任务";
        boolean hasOptions = args[shape.options()] != null;
        AppRecord peerTarget = FrozenWakePolicy.backgroundPeerBroadcastTarget(intent, userId, senderUid,
                senderPackage, ordered, sticky, hasResult, hasOptions);
        String systemReason = senderUid == Process.SYSTEM_UID && !ordered && !sticky && !hasResult && !hasOptions
                && intent.getComponent() == null && intent.getPackage() == null
                && (intent.getFlags() & Intent.FLAG_RECEIVER_FOREGROUND) == 0
                && !GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action)
                ? FrozenWakePolicy.defaultSystemBroadcastReason(action, ScreenOffForegroundPolicy.isScreenOn(),
                        changedPackage != null && !changedPackage.isEmpty()) : null;
        boolean screenOn = Intent.ACTION_SCREEN_ON.equals(action);
        boolean globalBackground = isGlobalBackgroundBroadcast(intent, senderPackage, senderUid,
                (int) args[shape.caller() - 1], ordered, sticky, hasResult, hasOptions);
        if (basicBlock == null || strictBlock == null || screenOn || peerTarget != null
                || systemReason != null || globalBackground)
            filterFrozenReceivers(args, shape, action, receivers, filter, basicBlock, strictBlock,
                    screenOn, peerTarget, "已确认后台跨应用广播", systemReason, changedPackage, false, globalBackground);
    }

    private static boolean filterSelfTimer(Object[] args, Signature shape, Intent intent, List<?> receivers,
            Class<?> filter, int senderUid, boolean ordered, boolean sticky, boolean modern,
            FrozenAlarmAudit.Delivery alarm) {
        if (receivers.size() > MAX_RECEIVERS_TO_FILTER || !FrozenUidIndex.contains(senderUid))
            return false;
        Object result = args[shape.result()];
        String completion = result == null ? null : result.getClass().getName();
        Object resultApp = shape.result() > shape.receivers() + 1 ? args[shape.result() - 1] : null;
        String action = intent.getAction();
        String senderPackage = (String) args[shape.callerPackage()];
        int senderPid = (int) args[shape.caller() - 1];
        boolean youpu = BroadcastUnfreezePolicy.YOUPU_KEEPALIVE_ACTION.equals(action);
        boolean wechat = BroadcastUnfreezePolicy.WECHAT_TIMER_ACTION.equals(action);
        boolean netdisk = BroadcastUnfreezePolicy.isNetdiskHeartbeatAction(action, senderPackage);
        boolean qqMsf = BroadcastUnfreezePolicy.isQqMsfAction(action, senderPackage);
        boolean generic = !youpu && !wechat && !netdisk && !qqMsf;
        // Modern queues can associate an in-process completion callback with system_server.
        boolean systemResultTarget = resultApp != null && BroadcastUnfreezePolicy.isSystemAlarmResultTarget(
                BroadcastReceiverTarget.readField(resultApp, "processName"),
                BroadcastReceiverTarget.readField(resultApp, "uid"));
        boolean appResultTarget = resultApp != null && !systemResultTarget;
        boolean validTimer;
        if (youpu) {
            validTimer = BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(action, senderPackage, senderUid, senderPid,
                    intent.getFlags(), ordered, sticky, modern, appResultTarget, completion);
        } else if (wechat) {
            validTimer = BroadcastUnfreezePolicy.isWechatTimer(action, senderPackage, senderUid, senderPid,
                    intent.getFlags(), ordered, sticky, modern, appResultTarget, completion);
        } else if (netdisk) {
            validTimer = BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, senderPackage, senderUid, senderPid,
                    intent.getFlags(), ordered, sticky, modern, alarm != null && alarm.matches(senderUid, senderPackage),
                    result != null && appResultTarget, completion);
        } else if (qqMsf) {
            validTimer = BroadcastUnfreezePolicy.isQqMsfAlarm(action, senderPackage, senderUid, senderPid,
                    intent.getFlags(), sticky, alarm != null && alarm.matches(senderUid, senderPackage),
                    appResultTarget, completion);
        } else {
            validTimer = senderPid == -1 && alarm != null && alarm.matches(senderUid, senderPackage)
                    && FrozenWakePolicy.isOrdinaryWakeBroadcast(action) && !BroadcastUnfreezePolicy.isPushAction(action)
                    && BroadcastUnfreezePolicy.isOrdinaryAlarmBroadcast(intent.getFlags(), sticky,
                            modern, appResultTarget, completion);
        }
        if (!validTimer) {
            if (netdisk)
                noteDecision("NetdiskHeartbeat/contract", action, "放行",
                        "心跳派发契约未核实 senderUid=" + senderUid + " senderPid=" + senderPid
                                + " ordered=" + ordered + " sticky=" + sticky + " hasAppResult=" + appResultTarget
                                + " completion=" + completion + " flags=" + Integer.toHexString(intent.getFlags()), 0);
            return false;
        }

        int userId = PKGUtils.getUserId(senderUid);
        if (GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action)) {
            if (netdisk)
                noteDecision(action, "放行", "已单独配置百度心跳广播放行");
            return false;
        }
        ComponentName component = intent.getComponent();
        if ((component != null && (!(netdisk || qqMsf) || !senderPackage.equals(component.getPackageName())))
                || intent.getData() != null || intent.getClipData() != null || intent.getSelector() != null
                || (intent.getPackage() != null && !senderPackage.equals(intent.getPackage())))
            return false;
        AppRecord target = AppService.getCached(senderPackage, userId);
        if (target == null || target.getUid() != senderUid)
            return false;
        if (netdisk) {
            String targetBlock = FrozenWakePolicy.backgroundWakeBlock(target);
            if (targetBlock != null) {
                noteDecision("NetdiskHeartbeat/target", action, "放行",
                        targetBlock + " target=" + senderPackage + "#" + userId + " senderUid=" + senderUid, 0);
                return false;
            }
        } else if (generic ? !FrozenWakePolicy.canHoldOrdinaryWork(target)
                : !FrozenWakePolicy.isFrozenBackgroundTimerTarget(target)) {
            return false;
        }

        List<Object> retained = null;
        for (int i = 0; i < receivers.size(); i++) {
            Object receiver = receivers.get(i);
            var identity = filter.isInstance(receiver) ? BroadcastReceiverTarget.registeredReceiverIdentity(receiver)
                    : (netdisk || qqMsf) && component != null
                    ? BroadcastReceiverTarget.manifestReceiverIdentity(receiver) : null;
            if (BroadcastUnfreezePolicy.isSelfTimerReceiver(identity, senderPackage, senderUid)) {
                if (retained == null) {
                    retained = new ArrayList<>(receivers.size());
                    retained.addAll(receivers.subList(0, i));
                }
            } else if (retained != null) {
                retained.add(receiver);
            }
        }
        if (retained == null) {
            if (netdisk)
                noteDecision(action, "放行", "没有核实为百度网盘自身的接收者");
            return false;
        }

        // Preserve the ordered result receiver so the system can complete alarm delivery.
        args[shape.receivers()] = retained;
        String reason = youpu ? "友空间已冻结，默认跳过自身连接保活" : wechat
                ? "微信已冻结，默认跳过自身定时回调" : netdisk ? "百度网盘已冻结，默认跳过自身心跳"
                : qqMsf ? "QQ 已冻结，默认跳过自身 MSF 定时保活" : "息屏未充电，跳过本次普通周期闹钟广播";
        String logKey = generic ? "RepeatingAlarm" : youpu ? "YoupuKeepalive" : wechat ? "WeChatTimer"
                : qqMsf ? "QqMsfAlarm" : "NetdiskHeartbeat";
        noteDecision(logKey, action, "跳过接收者",
                reason + " target=" + target.getPackageNameWithUser()
                        + " senderUid=" + senderUid + " wakeId=" + senderUid + "/" + target.freezeGeneration()
                        + (systemResultTarget ? " resultTarget=system" : ""),
                receivers.size() - retained.size());
        return true;
    }

    private static String basicBroadcastBlock(Intent intent, int senderUid, boolean ordered, boolean sticky,
                                              boolean hasResult, boolean modern) {
        if (intent.getPackage() != null || intent.getComponent() != null || intent.getData() != null)
            return "广播带显式目标或数据";
        String block = FrozenWakePolicy.registeredStateBroadcastBlock(intent.getAction(), senderUid,
                intent.getFlags(), ordered, sticky, hasResult, modern);
        if (block != null) return block;
        return GlobalConfigs.shouldTemporaryUnfreezeBroadcast(intent.getAction()) ? "已配置广播放行" : null;
    }

    private static boolean filterPush(Object[] args, Signature shape, Intent intent, List<?> receivers,
            Class<?> filter, boolean ordered, boolean sticky, boolean hasResult) {
        String targetPackage = intent.getComponent() == null
                ? intent.getPackage() : intent.getComponent().getPackageName();
        int senderUid = (int) args[shape.caller()];
        String senderPackage = (String) args[shape.callerPackage()];
        String logKey = BroadcastUnfreezePolicy.isMiPushAction(intent.getAction()) ? "MiPush" : "Push";
        if (!FrozenWakePolicy.verifiedPushSender(intent.getAction(), senderPackage, senderUid)) {
            noteDecision(logKey + "/sender", intent.getAction(), "按普通广播判断",
                    "未确认推送发送方 target=" + targetPackage, 0);
            return false;
        }
        if (receivers.size() > MAX_RECEIVERS_TO_FILTER)
            return true;

        boolean foreground = (intent.getFlags() & Intent.FLAG_RECEIVER_FOREGROUND) != 0;
        List<Object> retained = null;
        for (int i = 0; i < receivers.size(); i++) {
            Object receiver = receivers.get(i);
            var identity = filter.isInstance(receiver) ? BroadcastReceiverTarget.registeredReceiverIdentity(receiver)
                    : BroadcastReceiverTarget.manifestReceiverIdentity(receiver);
            MiPushDelivery decision = null;
            if (identity != null && (targetPackage == null || targetPackage.equals(identity.packageName))
                    && FrozenUidIndex.contains(identity.uid)) {
                String receiverPackage = identity.packageName;
                int userId = PKGUtils.getUserId(identity.uid);
                boolean pushAllowed = AppConfigs.isPushBroadcastUnfreezeApp(receiverPackage, userId);
                // An options bundle can carry a temporary allowlist, which is applied only to
                // receivers that reach the queue. Ordered delivery and callbacks still pass.
                AppRecord target = receiverTarget(identity);
                String block = !pushAllowed ? FrozenWakePolicy.backgroundWakeBlock(target) : null;
                decision = BroadcastUnfreezePolicy.decideMiPushDelivery(
                        pushAllowed, ordered, sticky, hasResult, foreground, block == null);
                String contract = ordered ? "有序广播" : sticky ? "粘性广播"
                        : hasResult ? "广播带完成回调" : foreground ? "前台广播" : "";
                String correlation = target == null ? "" : new WakeLogContext(identity.uid,
                        target.freezeGeneration(), "").correlationFields("push_policy");
                notePushDecision(logKey, intent.getAction(), decision, receiverPackage, userId, senderUid,
                        senderPackage, contract, block, correlation);
            }
            if (decision == MiPushDelivery.SKIP) {
                if (retained == null) {
                    retained = new ArrayList<>(receivers.size());
                    retained.addAll(receivers.subList(0, i));
                }
            } else if (retained != null) {
                retained.add(receiver);
            }
        }
        if (retained != null)
            args[shape.receivers()] = retained;
        return true;
    }

    private static void notePushDecision(String logKey, String action, MiPushDelivery decision, String target, int userId,
                                            int senderUid, String senderPackage, String contract, String block,
                                            String correlation) {
        String reason = switch (decision) {
            case ALLOW_PUSH_ENABLED -> "应用允许推送广播解冻";
            case ALLOW_DELIVERY_CONTRACT -> contract;
            case ALLOW_TARGET_NOT_RESTRICTABLE -> block;
            case SKIP -> "应用已冻结且未允许推送";
        };
        noteDecision(logKey + "/" + decision.name() + "/" + reason, action,
                decision == MiPushDelivery.SKIP ? "跳过接收者" : "放行",
                reason + " target=" + target + "#" + userId + " senderPkg=" + senderPackage
                        + " senderUid=" + senderUid + correlation, 0);
    }

    private static boolean filterFrozenReceivers(Object[] args, Signature shape, String action,
                                                 List<?> receivers, Class<?> filter,
                                                 String basicBlock, String strictBlock, boolean screenOn,
                                                 AppRecord selectedTarget, String selectedReason,
                                                 String systemReason, String changedPackage, boolean systemRegisteredOnly,
                                                 boolean globalBackground) {
        int size = receivers.size();
        if (size > MAX_RECEIVERS_TO_FILTER) {
            if (screenOn) {
                Handlers.log.post(() -> Log.i("后台唤醒 -> 亮屏广播判定 -> action=" + action
                        + " 处理=保留全部接收者 原因=接收者超过检查上限 count=" + size));
            }
            return false;
        }

        // The record builds per-receiver state from this list in its constructor.
        // Keep original indices and the sender callback untouched outside this new record.
        List<Object> retained = null;
        List<ReceiverRemoval> removals = null;
        boolean powerAudit = systemReason != null && FrozenWakePolicy.isPowerStateBroadcast(action);
        HashSet<Integer> audited = screenOn || powerAudit ? new HashSet<>() : null;
        int strictCount = 0;
        int selectedCount = 0;
        int systemCount = 0;
        int globalCount = 0;
        for (int i = 0; i < size; i++) {
            Object receiver = receivers.get(i);
            boolean registered = filter.isInstance(receiver);
            var identity = registered ? BroadcastReceiverTarget.registeredReceiverIdentity(receiver)
                    : strictBlock == null || globalBackground || screenOn || selectedTarget != null
                            || (systemReason != null && !systemRegisteredOnly)
                            ? BroadcastReceiverTarget.manifestReceiverIdentity(receiver) : null;
            AppRecord target = receiverTarget(identity);
            String strictReason = strictBlock == null ? FrozenWakePolicy.restrictionBlock(target) : strictBlock;
            boolean restricted = strictReason == null;
            String basicReason = basicBlock;
            if (!restricted && basicReason == null) {
                basicReason = registered ? FrozenWakePolicy.registeredStateReceiverBlock(target, action) : "不是动态接收器";
            }
            boolean selected = selectedTarget != null && selectedTarget == target;
            boolean systemSelected = systemReason != null && (!systemRegisteredOnly || registered) && target != null
                    && !target.getPackageName().equals(changedPackage)
                    && !PKGUtils.isSystemApp(target.getApplicationInfo())
                    && FrozenWakePolicy.canSkipBackgroundWake(target);
            boolean reviewAutostart = globalBackground && target != null;
            String autostartPass = reviewAutostart
                    ? FrozenWakePolicy.globalAutostartReceiverBlock(target, (int) args[shape.caller()]) : null;
            boolean globalSelected = reviewAutostart && autostartPass == null;
            if (selected || systemSelected || globalSelected || restricted || basicReason == null) {
                if (selected)
                    selectedCount++;
                else if (systemSelected)
                    systemCount++;
                else if (globalSelected)
                    globalCount++;
                else if (restricted)
                    strictCount++;
                if (retained == null) {
                    retained = new ArrayList<>(size);
                    retained.addAll(receivers.subList(0, i));
                }
                if (audited != null && audited.size() < MAX_STATE_AUDIT_UIDS && audited.add(identity.uid)) {
                    if (removals == null) removals = new ArrayList<>();
                    removals.add(new ReceiverRemoval(identity.uid, identity.packageName, target.freezeGeneration()));
                }
            } else {
                if (autostartPass != null)
                    noteDecision("全局后台自启接收者放行/" + autostartPass, action, "放行",
                            "拦截后台自启：" + autostartPass + " targetUid=" + target.getUid(), 0);
                if (retained != null) retained.add(receiver);
                if (audited != null && identity != null && (target != null || FrozenUidIndex.contains(identity.uid))
                        && audited.size() < MAX_STATE_AUDIT_UIDS && audited.add(identity.uid)) {
                    if (powerAudit) {
                        String reason = target != null && PKGUtils.isSystemApp(target.getApplicationInfo())
                                ? "系统接收者" : FrozenWakePolicy.backgroundWakeBlock(target);
                        noteStateReceiverPass((Intent) args[shape.intent()], (int) args[shape.caller()],
                                identity, target, " 原因=" + reason);
                    } else {
                        noteStateReceiverPass((Intent) args[shape.intent()], (int) args[shape.caller()],
                                identity, target, " 基础规则=" + basicReason + " 严格规则=" + strictReason);
                    }
                }
            }
        }
        if (retained == null)
            return false;

        args[shape.receivers()] = retained;
        if (removals != null)
            noteStateReceiverRemovals((Intent) args[shape.intent()], (int) args[shape.caller()], removals);
        int skipped = size - retained.size();
        if (strictCount > 0)
            noteStrictDecision(action, strictCount);
        if (selectedCount > 0)
            noteDecision(selectedReason, action, "跳过接收者", selectedReason
                    + " target=" + selectedTarget.getPackageNameWithUser()
                    + " wakeId=" + selectedTarget.getUid() + "/" + selectedTarget.freezeGeneration(), selectedCount);
        if (systemCount > 0)
            noteDecision(action, "跳过接收者", systemReason, systemCount);
        if (globalCount > 0)
            noteDecision("全局后台自启", action, "跳过接收者", "拦截后台自启：后台跨应用广播无授权", globalCount);
        int basicCount = skipped - strictCount - selectedCount - systemCount - globalCount;
        if (basicCount > 0)
            noteDecision(action, "跳过接收者", "已冻结的后台动态接收器", basicCount);
        return true;
    }

    private static void noteStateReceiverRemovals(Intent intent, int senderUid, List<ReceiverRemoval> removals) {
        int intentId = System.identityHashCode(intent);
        String action = intent.getAction();
        String label = stateBroadcastAuditLabel(action);
        Handlers.log.post(() -> {
            for (ReceiverRemoval removal : removals) {
                int uid = removal.uid();
                Log.i("后台唤醒 -> " + label + " -> action=" + action
                        + " target=" + removal.packageName() + "#" + PKGUtils.getUserId(uid)
                        + " uid=" + uid + " senderUid=" + senderUid + " intentId=" + Integer.toHexString(intentId)
                        + " 处理=跳过接收者 wakeId=" + uid + "/" + removal.generation());
            }
        });
    }

    private static String stateBroadcastAuditLabel(String action) {
        return Intent.ACTION_SCREEN_ON.equals(action) ? "亮屏广播判定" : "电源广播判定";
    }

    private static void noteStateReceiverPass(Intent intent, int senderUid, BroadcastReceiverTarget.Identity identity,
                                              AppRecord target, String details) {
        int uid = identity.uid;
        String pkg = identity.packageName;
        int intentId = System.identityHashCode(intent);
        int generation = target == null ? -1 : target.freezeGeneration();
        String action = intent.getAction();
        String label = stateBroadcastAuditLabel(action);
        Handlers.log.post(() -> Log.i("后台唤醒 -> " + label + " -> action=" + action
                + " target=" + pkg + "#" + PKGUtils.getUserId(uid) + " uid=" + uid + " senderUid=" + senderUid
                + " intentId=" + Integer.toHexString(intentId) + " 处理=保留接收者"
                + details
                + (generation < 0 ? "" : " wakeId=" + uid + "/" + generation)));
    }

    // Arbitrary app-provided actions must not create unbounded keys in the per-action log cache.
    private static void noteStrictDecision(String action, int count) {
        noteDecision("强限制", action, "跳过接收者", "已冻结且开启后台唤醒限制", count);
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private static void defer(Object[] args, Signature shape, Intent intent, String action, List<?> receivers,
                              Class<?> filter) {
        if (ScreenOffForegroundPolicy.isScreenOn()) {
            noteDecision(action, "放行", "亮屏或外接显示可用");
            return;
        }
        if (intent.getPackage() != null || intent.getComponent() != null
                || GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action)) {
            noteDecision(action, "放行", "显式目标或已配置广播放行");
            return;
        }
        if (!FrozenWakePolicy.mayDeferStateBroadcast(action, (int) args[shape.caller()],
                intent.getFlags(), (boolean) args[shape.ordered()], (boolean) args[shape.ordered() + 2],
                args[shape.result()] != null, false, false)) {
            noteDecision(action, "放行", "系统发送方、可合并标记或派发契约不匹配");
            return;
        }

        Object existingOptions = args[shape.options()];
        boolean platformDeferred = existingOptions instanceof BroadcastOptions options
                && options.getDeferralPolicy() == BroadcastOptions.DEFERRAL_POLICY_UNTIL_ACTIVE;
        if (platformDeferred) {
            noteDecision(action, "沿用系统延期", "系统已标记延至活跃");
            return;
        }
        if (existingOptions != null || receivers.size() > MAX_RECEIVERS_TO_REVIEW) {
            noteDecision(action, "放行", "已有广播选项或接收者超出检查上限");
            return;
        }
        AppRecord first = null;
        for (Object receiver : receivers) {
            AppRecord target = filter.isInstance(receiver) ? receiverTarget(receiver) : null;
            if (!FrozenWakePolicy.canSkipBackgroundWake(target)) target = null;
            if (target == null) {
                // This option applies to the entire record. Leave mixed recipients to the system.
                noteDecision(action, "放行", "含非动态接收器或未确认可保持冻结的目标");
                return;
            }
            if (first == null)
                first = target;
        }
        args[shape.options()] = BroadcastOptions.makeBasic()
                .setDeferralPolicy(BroadcastOptions.DEFERRAL_POLICY_UNTIL_ACTIVE);
        FrozenWakePolicy.observe(first, action, true);
        noteDecision(action, "请求系统延期", "息屏且所有动态接收者可保持冻结");
    }

    private static AppRecord receiverTarget(Object receiver) {
        return receiverTarget(BroadcastReceiverTarget.registeredReceiverIdentity(receiver));
    }

    private static AppRecord receiverTarget(BroadcastReceiverTarget.Identity target) {
        if (target == null || !FrozenUidIndex.contains(target.uid))
            return null;
        AppRecord app = AppService.getCached(target.packageName, PKGUtils.getUserId(target.uid));
        return app != null && app.getUid() == target.uid ? app : null;
    }

    private static boolean isGlobalBackgroundBroadcast(Intent intent, String senderPackage, int senderUid,
                                                        int senderPid, boolean ordered, boolean sticky,
                                                        boolean hasResult, boolean hasOptions) {
        if (!GlobalConfigs.blockBackgroundAutostart() || !isUntargetedStateBroadcast(intent)
                || FrozenAlarmAudit.currentDelivery() != null
                || !FrozenWakePolicy.isGlobalAutostartBroadcast(intent.getAction(), intent.getFlags(),
                        ordered, sticky, hasResult, hasOptions)
                || GlobalConfigs.shouldTemporaryUnfreezeBroadcast(intent.getAction())) return false;
        String reason = FrozenWakePolicy.globalAutostartSenderBlock(senderPackage, senderUid, senderPid);
        if (reason != null)
            noteDecision("全局后台自启放行/" + reason, intent.getAction(), "放行",
                    "拦截后台自启：" + reason + " senderUid=" + senderUid, 0);
        return reason == null;
    }

    private static boolean isUntargetedStateBroadcast(Intent intent) {
        return intent.getPackage() == null && intent.getComponent() == null && intent.getData() == null
                && intent.getClipData() == null && intent.getSelector() == null;
    }

    private static String changedPackage(Intent intent) {
        return "package".equals(intent.getScheme()) && intent.getData() != null
                ? intent.getData().getSchemeSpecificPart() : null;
    }

    private static String systemStateSkipReason(Intent intent, String senderPackage, int senderUid,
                                                boolean ordered, boolean sticky, boolean initialSticky,
                                                Object result, String changedPackage) {
        String action = intent.getAction();
        if (!Intent.ACTION_USER_PRESENT.equals(action) && GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action))
            return null;
        boolean hasResult = result != null;
        if (isUntargetedStateBroadcast(intent)) {
            if (ordered && Build.VERSION.SDK_INT <= Build.VERSION_CODES.TIRAMISU
                    && FrozenWakePolicy.isLegacyOrderedStateAction(action)) {
                return FrozenWakePolicy.frozenLegacyOrderedStateReason(action, senderPackage, senderUid,
                        intent.getFlags(), sticky || initialSticky, hasResult,
                        legacySystemResultReceiver(senderPackage, senderUid, result));
            }
            // The local DeviceIdleController completion belongs to the platform. Filtering
            // these recipients leaves the callback and its system receivers in the record.
            boolean maintenanceResult = result instanceof Binder && FrozenWakePolicy.isDozeMaintenanceResult(
                    action, senderPackage, senderUid, true, result.getClass().getName());
            String reason = FrozenWakePolicy.frozenSystemUpdateReason(action, senderPackage, senderUid,
                    intent.getFlags(), ordered, sticky, initialSticky, hasResult && !maintenanceResult);
            return reason != null && maintenanceResult ? reason + "，保留系统维护回执" : reason;
        }
        if (changedPackage == null || changedPackage.isEmpty() || intent.getPackage() != null
                || intent.getComponent() != null || intent.getClipData() != null || intent.getSelector() != null)
            return null;
        return FrozenWakePolicy.frozenPackageRestartReason(action, senderPackage, senderUid,
                ordered, sticky || initialSticky, hasResult);
    }

    private static String legacySystemResultReceiver(String sender, int uid, Object result) {
        if (!"android".equals(sender) || uid != Process.SYSTEM_UID || !(result instanceof Binder)
                || !"android.app.LoadedApk$ReceiverDispatcher$InnerReceiver".equals(result.getClass().getName()))
            return null;
        Object dispatcher = BroadcastReceiverTarget.readField(result, "mStrongRef");
        if (dispatcher == null && BroadcastReceiverTarget.readField(result, "mDispatcher") instanceof Reference<?> ref)
            dispatcher = ref.get();
        Object receiver = BroadcastReceiverTarget.readField(dispatcher, "mReceiver");
        return receiver instanceof android.content.BroadcastReceiver ? receiver.getClass().getName() : null;
    }

    static String queueSkipReason(Object record, BroadcastReceiverTarget.Identity identity,
                                  boolean registered, AppRecord target) {
        if (!FrozenWakePolicy.canSkipBackgroundWake(target)
                || !(BroadcastReceiverTarget.readField(record, "intent") instanceof Intent intent)
                || !(BroadcastReceiverTarget.readField(record, "callingUid") instanceof Integer senderUid)
                || !(BroadcastReceiverTarget.readField(record, "ordered") instanceof Boolean ordered)
                || !(BroadcastReceiverTarget.readField(record, "sticky") instanceof Boolean sticky)
                || !(BroadcastReceiverTarget.readField(record, "initialSticky") instanceof Boolean initialSticky))
            return null;
        String action = intent.getAction();
        Object sender = BroadcastReceiverTarget.readField(record, "callerPackage");
        String senderPackage = sender instanceof String name ? name : null;
        Object result = BroadcastReceiverTarget.readField(record, "resultTo");
        if (FrozenWakePolicy.verifiedPushSender(action, senderPackage, senderUid)) {
            boolean allow = AppConfigs.isPushBroadcastUnfreezeApp(identity.packageName, target.getUserId());
            return BroadcastUnfreezePolicy.decideMiPushDelivery(allow, ordered, sticky || initialSticky,
                    result != null, (intent.getFlags() & Intent.FLAG_RECEIVER_FOREGROUND) != 0, true)
                    == MiPushDelivery.SKIP ? "应用已冻结且未允许可信推送" : null;
        }
        if (!Intent.ACTION_USER_PRESENT.equals(action) && GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action))
            return null;
        String changedPackage = changedPackage(intent);
        String reason = systemStateSkipReason(intent, senderPackage, senderUid,
                ordered, sticky, initialSticky, result, changedPackage);
        if (reason != null && (registered || FrozenWakePolicy.isPassiveSystemFanout(action))
                && !identity.packageName.equals(changedPackage)
                && !PKGUtils.isSystemApp(target.getApplicationInfo())) return reason;
        if (intent.getPackage() == null && intent.getComponent() == null && intent.getData() == null) {
            if (registered && basicBroadcastBlock(intent, senderUid, ordered, sticky || initialSticky,
                    result != null, false) == null && FrozenWakePolicy.registeredStateReceiverBlock(target, action) == null)
                return "冻结后台状态接收者";
        }
        if (FrozenWakePolicy.backgroundPeerBroadcastTarget(intent, target.getUserId(), senderUid, senderPackage,
                ordered, sticky || initialSticky, result != null,
                BroadcastReceiverTarget.readField(record, "options") != null) == target)
            return "已确认后台跨应用广播";
        if (BroadcastReceiverTarget.readField(record, "callingPid") instanceof Integer callerPid
                && isGlobalBackgroundBroadcast(intent, senderPackage, senderUid, callerPid, ordered,
                        sticky || initialSticky, result != null, BroadcastReceiverTarget.readField(record, "options") != null)
                && deliveryAuthorization(record, target) == null
                && FrozenWakePolicy.globalAutostartReceiverBlock(target, senderUid) == null)
            return "拦截后台自启：后台跨应用广播无授权";
        boolean qqMsf = BroadcastUnfreezePolicy.isQqMsfAction(action, senderPackage);
        if ((!qqMsf && !BroadcastUnfreezePolicy.isKnownSelfTimer(action, senderPackage))
                || !BroadcastUnfreezePolicy.isSelfTimerReceiver(identity, senderPackage, senderUid)
                || intent.getData() != null || intent.getClipData() != null || intent.getSelector() != null)
            return null;
        if (qqMsf) {
            Object resultApp = BroadcastReceiverTarget.readField(record, "resultToApp");
            boolean appResult = resultApp != null && !BroadcastUnfreezePolicy.isSystemAlarmResultTarget(
                    BroadcastReceiverTarget.readField(resultApp, "processName"),
                    BroadcastReceiverTarget.readField(resultApp, "uid"));
            var alarm = FrozenAlarmAudit.currentDelivery();
            return BroadcastReceiverTarget.readField(record, "callingPid") instanceof Integer pid
                    && BroadcastUnfreezePolicy.isQqMsfAlarm(action, senderPackage, senderUid, pid,
                    intent.getFlags(), sticky || initialSticky, alarm != null && alarm.matches(senderUid, senderPackage),
                    appResult, result == null ? null : result.getClass().getName())
                    ? "QQ 已冻结，默认跳过自身 MSF 定时保活" : null;
        }
        if (BroadcastUnfreezePolicy.isNetdiskHeartbeatAction(action, senderPackage)) {
            Object resultApp = BroadcastReceiverTarget.readField(record, "resultToApp");
            boolean appResult = resultApp != null && !BroadcastUnfreezePolicy.isSystemAlarmResultTarget(
                    BroadcastReceiverTarget.readField(resultApp, "processName"),
                    BroadcastReceiverTarget.readField(resultApp, "uid"));
            Object pid = BroadcastReceiverTarget.readField(record, "callingPid");
            var alarm = FrozenAlarmAudit.currentDelivery();
            if (pid instanceof Integer senderPid && BroadcastUnfreezePolicy.isNetdiskHeartbeat(
                    action, senderPackage, senderUid, senderPid, intent.getFlags(), ordered,
                    sticky || initialSticky, true, alarm != null && alarm.matches(senderUid, senderPackage),
                    appResult, result == null ? null : result.getClass().getName()))
                return "已冻结百度网盘自身心跳";
        }
        return !ordered && !sticky && !initialSticky && result == null
                && (intent.getFlags() & Intent.FLAG_RECEIVER_FOREGROUND) == 0
                ? "已冻结应用自身心跳或保活" : null;
    }

    private static void noteDecision(String action, String decision, String reason) {
        noteDecision(action, decision, reason, 0);
    }

    private static void noteDecision(String action, String decision, String reason, int skipped) {
        noteDecision(action + "/" + reason, action, decision, reason, skipped);
    }

    private static void noteDecision(String key, String action, String decision, String reason, int skipped) {
        long now = SystemClock.uptimeMillis();
        Long previous = LAST_DECISIONS.get(key);
        if (previous == null ? LAST_DECISIONS.putIfAbsent(key, now) != null
                : now - previous < LOG_INTERVAL_MS || !LAST_DECISIONS.replace(key, previous, now))
            return;
        String type = key.startsWith("MiPush/") ? "小米推送" : key.startsWith("Push/") ? "推送广播" : "状态广播";
        Handlers.log.post(() -> Log.i("后台唤醒 -> " + type + " action=" + action + " 处理=" + decision
                + " 原因=" + reason + (skipped > 0 ? " 接收者=" + skipped : "")));
    }
}
