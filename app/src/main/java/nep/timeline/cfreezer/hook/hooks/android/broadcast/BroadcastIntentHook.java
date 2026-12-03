package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.content.Intent;
import android.os.Build;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.BroadcastArgsResolver;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public class BroadcastIntentHook {
    /** Upper bound for "push broadcast arrived, notification not posted yet". */
    private static final long PUSH_WAIT_MS = 2_000L;

    public BroadcastIntentHook(ClassLoader classLoader) {
        try {
            Class<?> amsClass = XposedHelpers.findClassIfExists(
                    "com.android.server.am.ActivityManagerService", classLoader);
            Class<?> controllerClass = XposedHelpers.findClassIfExists(
                    "com.android.server.am.BroadcastController", classLoader);

            Method amsMethod = amsClass == null ? null : findLongestBroadcastIntentLocked(amsClass);
            Method controllerMethod = controllerClass == null ? null : findLongestBroadcastIntentLocked(controllerClass);

            boolean amsMounted = amsMethod != null && hookBroadcastMethod(amsMethod);
            boolean controllerMounted = controllerMethod != null && hookBroadcastMethod(controllerMethod);

            // 与 Cirno 一致的并存语义：两个入口谁在挂谁，缺一个不连带放弃另一个。
            // 若 ROM 让调用链先后经过两者，策略体会执行两次 —— sendTemporaryUnfreezeMessage
            // 经 PENDING_TEMPORARY_REQUESTS 去重，重复投递只是 extend，无副作用。
            if (amsMounted)
                Log.i("\u76d1\u542c\u5e7f\u64ad\u610f\u56fe (ActivityManagerService)");
            if (controllerMounted)
                Log.i("\u76d1\u542c\u5e7f\u64ad\u610f\u56fe (BroadcastController)");
            if (!amsMounted && !controllerMounted)
                Log.e("\u65e0\u6cd5\u76d1\u542c\u5e7f\u64ad\u610f\u56fe!");
        } catch (Throwable throwable) {
            XposedBridge.log(CFreezerLogFormatter.trimLsposedPrefix(
                    "CFreezer -> \u65e0\u6cd5\u76d1\u542c\u5e7f\u64ad\u610f\u56fe, \u5f02\u5e38:"));
            XposedBridge.log(throwable);
            Log.e("\u76d1\u542c\u5e7f\u64ad\u610f\u56fe\u5931\u8d25", throwable);
        }
    }

    private static Method findLongestBroadcastIntentLocked(Class<?> clazz) {
        Method targetMethod = null;
        for (Method method : clazz.getDeclaredMethods()) {
            if (method.getName().equals("broadcastIntentLocked")
                    && (targetMethod == null
                    || targetMethod.getParameterTypes().length < method.getParameterTypes().length)) {
                targetMethod = method;
            }
        }
        return targetMethod;
    }

    private static boolean hookBroadcastMethod(Method targetMethod) {
        // Intent 下标在安装时从真实方法签名解析一次；正常 AOSP 上解析结果就是 3，与原硬编码一致。
        final int intentArgsIndex = BroadcastArgsResolver.intentIndex(targetMethod.getParameterTypes());
        if (intentArgsIndex < 0) {
            Log.e("broadcastIntentLocked 参数里找不到 Intent，跳过 " + targetMethod.getDeclaringClass().getName());
            return false;
        }

        XposedBridge.hookMethod(targetMethod, new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                int userIdIndex = BroadcastArgsResolver.userIdIndex(Build.VERSION.SDK_INT);
                if (param.args == null || param.args.length <= userIdIndex || param.args.length <= intentArgsIndex)
                    return;

                Intent intent = (Intent) param.args[intentArgsIndex];
                Object userIdArg = param.args[userIdIndex];
                if (!(userIdArg instanceof Integer))
                    return;
                int userId = (int) userIdArg;
                if (intent == null) {
                    return;
                }

                String action = intent.getAction();
                int senderUid = BroadcastArgsResolver.senderUid(param.args, Build.VERSION.SDK_INT);
                String senderPackage = param.args[1] instanceof String name ? name : null;
                boolean widgetUpdate = BroadcastUnfreezePolicy.isWidgetUpdate(
                        action, senderUid);
                boolean pushBroadcast = BroadcastUnfreezePolicy.isPushAction(action);
                boolean trustedPush = pushBroadcast && FrozenWakePolicy.verifiedPushSender(action, senderPackage, senderUid);
                if (pushBroadcast && !trustedPush) return;
                boolean standardBroadcast = !pushBroadcast
                        && GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action);
                if (standardBroadcast
                        && BroadcastUnfreezePolicy.requiresSystemSender(action)
                        && !BroadcastUnfreezePolicy.isAllowedSystemSender(
                        BroadcastArgsResolver.senderUid(param.args, Build.VERSION.SDK_INT))) {
                    return;
                }

                String packageName = intent.getComponent() == null
                        ? intent.getPackage()
                        : intent.getComponent().getPackageName();
                if (packageName == null) {
                    return;
                }

                if (userId >= 0) {
                    requestUnfreeze(packageName, userId, intent, standardBroadcast, widgetUpdate, trustedPush,
                            senderPackage, senderUid);
                } else {
                    Handlers.activity.post(() -> {
                        try {
                            requestUnfreeze(packageName, ActivityManagerService.getCurrentOrTargetUserId(),
                                    intent, standardBroadcast, widgetUpdate, trustedPush, senderPackage, senderUid);
                        } catch (RuntimeException error) {
                            Log.w("广播解冻无法解析当前用户: " + error.getClass().getSimpleName());
                        }
                    });
                }
            }
        });

        Log.i("\u76d1\u542c\u5e7f\u64ad\u610f\u56fe (" + targetMethod.getDeclaringClass().getSimpleName() + ")");
        return true;
    }

    private static void requestUnfreeze(String packageName, int userId, Intent intent,
            boolean standardBroadcast, boolean widgetUpdate, boolean trustedPush, String senderPackage, int senderUid) {
        if (widgetUpdate) {
            AppRecord target = AppService.getCached(packageName, userId);
            if (target != null && target.isFrozen()
                    && WidgetWakeEvidence.updateEvidence(intent, target) == WidgetWakeEvidence.UpdateEvidence.BOUND)
                CFreezerHandler.sendTemporaryUnfreezeMessage(target, "桌面组件更新", 1_500L,
                        UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.BOUND_WIDGET_UPDATE));
            return;
        }
        String action = intent.getAction();
        if (!standardBroadcast && BroadcastUnfreezePolicy.isKnownSelfTimer(action, packageName))
            return;
        boolean configuredPush = BroadcastUnfreezePolicy.shouldTemporaryUnfreezeSelectedPush(
                trustedPush, AppConfigs.isPushBroadcastUnfreezeApp(packageName, userId));
        if (trustedPush && !configuredPush) return;
        if (!standardBroadcast && !configuredPush
                && !AppConfigs.shouldTemporaryUnfreezeForExplicitIntent(packageName, userId)) {
            return;
        }

        AppRecord cached = AppService.getCached(packageName, userId);
        if (!configuredPush && !standardBroadcast && cached != null
                && FrozenWakePolicy.canSkipBackgroundWake(cached)
                && FrozenWakePolicy.isKnownBackgroundCaller(senderPackage, senderUid, cached.getUid()))
            return;
        if (!configuredPush && !standardBroadcast && FrozenBroadcastDeferralHook.supportsReceiverFiltering()
                && FrozenWakePolicy.isOrdinaryWakeBroadcast(action)
                && FrozenWakePolicy.isRestricted(cached))
            return;
        if (configuredPush) {
            if (cached != null) {
                CFreezerHandler.sendPushUnfreezeMessage(cached, PUSH_WAIT_MS);
            } else {
                Handlers.activity.post(() -> {
                    AppRecord record = AppService.get(packageName, userId);
                    if (record != null)
                        CFreezerHandler.sendPushUnfreezeMessage(record, PUSH_WAIT_MS);
                });
            }
        } else if (cached != null) {
            String reason = standardBroadcast ? BroadcastUnfreezePolicy.reasonFor(action) : "定向Intent";
            CFreezerHandler.sendTemporaryUnfreezeMessage(cached, reason, GlobalConfigs.temporaryInterval());
        }
    }

}
