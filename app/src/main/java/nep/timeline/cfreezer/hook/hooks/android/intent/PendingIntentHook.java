package nep.timeline.cfreezer.hook.hooks.android.intent;

import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.PendingIntentKey;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.hooks.android.alarm.FrozenAlarmAudit;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.WidgetWakeEvidence;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.ReflectUtils;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

public class PendingIntentHook extends MethodHook {
    // ActivityManager.INTENT_SENDER_BROADCAST, hidden in the public SDK.
    private static final int BROADCAST_PENDING_INTENT = 1;

    public PendingIntentHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.PendingIntentRecord";
    }

    @Override
    public String getTargetMethod() {
        return "sendInner";
    }

    @Override
    public Object[] getTargetParam() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU)
            return ReflectUtils.findParameterTypesOrDefault(XposedHelpers.findClassIfExists(getTargetClass(), classLoader), getTargetMethod(), "android.app.IApplicationThread", int.class, Intent.class, String.class, IBinder.class, "android.content.IIntentReceiver", String.class, IBinder.class, String.class, int.class, int.class, int.class, Bundle.class);
        return ReflectUtils.findParameterTypesOrDefault(XposedHelpers.findClassIfExists(getTargetClass(), classLoader), getTargetMethod(), int.class, Intent.class, String.class, IBinder.class, "android.content.IIntentReceiver", String.class, IBinder.class, String.class, int.class, int.class, int.class, Bundle.class);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                PendingIntentKey pendingIntentKey;
                String action;
                boolean broadcast;
                synchronized (XposedHelpers.getObjectField(XposedHelpers.getObjectField(param.thisObject, "controller"), "mLock")) {
                    if (XposedHelpers.getBooleanField(param.thisObject, "canceled"))
                        return;

                    Object key = XposedHelpers.getObjectField(param.thisObject, "key");
                    if (key == null)
                        return;

                    pendingIntentKey = new PendingIntentKey(key);
                    Object request = BroadcastReceiverTarget.readField(key, "requestIntent");
                    action = request instanceof Intent intent ? intent.getAction() : null;
                    broadcast = Integer.valueOf(BROADCAST_PENDING_INTENT)
                            .equals(BroadcastReceiverTarget.readField(key, "type"));
                }

                String pkg = pendingIntentKey.getPackageName();
                int userId = pendingIntentKey.getUserId();
                var alarm = FrozenAlarmAudit.currentDelivery();
                AppRecord appRecord = AppService.getCached(pkg, userId);
                if (appRecord == null)
                    return;
                if (alarm != null && alarm.matches(appRecord.getUid(), pkg)
                        && alarm.ordinaryRepeating()
                        && FrozenWakePolicy.canHoldOrdinaryWork(appRecord))
                    return;

                int senderUid = Binder.getCallingUid();
                AppRecord systemUi = alarm == null && appRecord.isFrozen()
                        ? AppService.getCached("com.android.systemui", PKGUtils.getUserId(senderUid)) : null;
                if (systemUi != null && systemUi.getUid() == senderUid
                        && PKGUtils.isSystemApp(systemUi.getApplicationInfo())) {
                    authorizedSend(param, appRecord, "通知操作", UnfreezeTicket.Authorization.NOTIFICATION_INTERACTION);
                    return;
                }
                int fillInIndex = Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU ? 2 : 1;
                if (alarm == null && appRecord.isFrozen() && param.args.length > fillInIndex
                        && param.args[fillInIndex] instanceof Intent fillIn
                        && WidgetWakeEvidence.isVisibleHostRequest(senderUid, fillIn, appRecord)) {
                    authorizedSend(param, appRecord, "桌面组件操作", UnfreezeTicket.Authorization.WIDGET_INTERACTION);
                    return;
                }
                if (FrozenWakePolicy.usesUserAndNetworkWakeOnly(pkg))
                    return;
                if (BroadcastUnfreezePolicy.isKnownSelfTimer(action, pkg)
                        && !GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action))
                    return;
                if (broadcast && alarm != null && alarm.matches(appRecord.getUid(), pkg)
                        && BroadcastUnfreezePolicy.isQqMsfAction(action, pkg)
                        && !GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action))
                    return;
                // The broadcast boundary verifies the sender and each receiver's push permission.
                if (broadcast && BroadcastUnfreezePolicy.isPushAction(action))
                    return;

                // sendInner is a system-wide hot path (alarms / notification clicks / widgets).
                // Without this gate every managed package is thawed on each deliver even when both
                // the global and the per-application Intent unfreeze switches are off.
                if (!AppConfigs.shouldTemporaryUnfreezeForExplicitIntent(pkg, userId))
                    return;
                if (senderUid >= android.os.Process.FIRST_APPLICATION_UID && senderUid != appRecord.getUid()
                        && FrozenWakePolicy.canSkipBackgroundWake(appRecord)) {
                    var callers = AppService.getCachedByUid(senderUid);
                    if (callers.size() == 1 && FrozenWakePolicy.isKnownBackgroundCaller(
                            callers.get(0).getPackageName(), senderUid, appRecord.getUid())) return;
                }

                CFreezerHandler.sendTemporaryUnfreezeMessage(appRecord, "Intent", GlobalConfigs.temporaryInterval());
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra("cf.pendingAuthorization") instanceof UnfreezeTicket.Scope scope)
                    scope.close();
            }
        };
    }

    private static void authorizedSend(XC_MethodHook.MethodHookParam param, AppRecord target, String reason,
                                       UnfreezeTicket.Authorization basis) {
        var authorization = UnfreezeTicket.authorize(target, basis);
        var scope = UnfreezeTicket.enter(authorization);
        if (scope != null)
            param.setObjectExtra("cf.pendingAuthorization", scope);
        CFreezerHandler.sendTemporaryUnfreezeMessage(target, reason, 3_000L, authorization);
    }
}
