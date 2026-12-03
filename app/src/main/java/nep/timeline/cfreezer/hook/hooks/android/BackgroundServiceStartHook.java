package nep.timeline.cfreezer.hook.hooks.android;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Rejects direct background calls before ActiveServices modifies the connection or start state. */
public final class BackgroundServiceStartHook {
    private BackgroundServiceStartHook() {}

    public static void install(ClassLoader loader) {
        Class<?> services = XposedHelpers.findClassIfExists("com.android.server.am.ActiveServices", loader);
        Class<?> ams = XposedHelpers.findClassIfExists("com.android.server.am.ActivityManagerService", loader);
        int count = installEntryPoints(services, false) + installEntryPoints(ams, true);
        if (count > 0) Log.i("后台唤醒 -> 已接入后台服务调用判定 入口=" + count);
    }

    private static int installEntryPoints(Class<?> service, boolean binderEntry) {
        if (service == null) return 0;
        int count = 0;
        for (Method method : service.getDeclaredMethods()) {
            Class<?>[] types = method.getParameterTypes();
            String name = method.getName();
            boolean start = !binderEntry && "startServiceLocked".equals(name);
            boolean bind = binderEntry ? ("bindService".equals(name) && types.length == 8)
                    || ("bindServiceInstance".equals(name) && (types.length == 9 || isExtendedBind(types, 13)))
                    : "bindServiceLocked".equals(name);
            int packageIndex = start ? startPackageIndex(method, types) : bind ? bindPackageIndex(method, types) : -1;
            if (packageIndex < 0) continue;
            int userIndex = start ? packageIndex + (types[packageIndex + 1] == String.class ? 2 : 1)
                    : packageIndex + 1;
            try {
                XposedBridge.hookMethod(method, new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        if (FrozenUidIndex.isEmpty() || param.args[0] == null)
                            return;
                        if (start && Boolean.TRUE.equals(param.args[5]))
                            return;
                        Object arg = param.args[start ? 1 : 2];
                        if (!(arg instanceof Intent intent) || intent.getSelector() != null
                                || intent.getData() != null || intent.getClipData() != null
                                || (intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)) != 0)
                            return;
                        ComponentName component = intent.getComponent();
                        String pkg = component == null ? intent.getPackage() : component.getPackageName();
                        if (pkg == null) return;
                        // AMS captures the real UID before clearing Binder identity for startService.
                        int uid = start ? (int) param.args[4] : Binder.getCallingUid();
                        var target = AppService.getCached(pkg, (int) param.args[userIndex]);
                        String caller = (String) param.args[packageIndex];
                        boolean observedTileBind = !start && TilePassiveBindHook.stripMarker(intent, param, 2);
                        if (!start && target != null && UnfreezeTicket.scoped(target.getUid(), target.freezeGeneration()) == null
                                && TileColdBindHook.isSystemUiTileBind(intent, caller, uid)) {
                            var tileClick = TileColdBindHook.take(intent, target, caller, uid);
                            if (tileClick != null) {
                                param.setObjectExtra("cf.serviceAuthorization", UnfreezeTicket.enter(tileClick));
                                return;
                            }
                            if (observedTileBind && TileColdBindHook.isServerReady()
                                    && FrozenWakePolicy.canSkipBackgroundWake(target)) {
                                FrozenWakePolicy.noteBlockedBackgroundCall(target, "快捷设置磁贴被动绑定",
                                        component.flattenToShortString(), caller, uid, intent.getAction());
                                param.setResult(0);
                                return;
                            }
                        }
                        if (FrozenWakePolicy.shouldBlockComponentCall(target, start ? "服务启动" : "服务绑定",
                                component == null ? pkg : component.flattenToShortString(), caller, uid, intent.getAction())) {
                            param.setResult(start ? null : 0);
                        } else if (target != null && target.getUid() != uid && FrozenWakePolicy.isVisibleCaller(caller, uid)
                                && UnfreezeTicket.scoped(target.getUid(), target.freezeGeneration()) == null) {
                            var scope = UnfreezeTicket.enter(
                                    UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.FOREGROUND_SERVICE));
                            if (scope != null)
                                param.setObjectExtra("cf.serviceAuthorization", scope);
                        }
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.getObjectExtra("cf.serviceAuthorization") instanceof UnfreezeTicket.Scope scope)
                            scope.close();
                    }
                });
                count++;
            } catch (RuntimeException | LinkageError failure) {
                Log.w("后台唤醒 -> 服务入口交回系统 原因=" + failure.getClass().getSimpleName());
            }
        }
        return count;
    }

    private static int startPackageIndex(Method method, Class<?>[] types) {
        if (types.length < 8 || method.getReturnType() != ComponentName.class || !isApplicationThread(types[0])
                || types[1] != Intent.class || types[2] != String.class || types[3] != int.class
                || types[4] != int.class || types[5] != boolean.class || types[6] != String.class)
            return -1;
        if (types[7] == int.class || (types.length > 8 && types[7] == String.class && types[8] == int.class))
            return 6;
        return -1;
    }

    static int bindPackageIndex(Method method, Class<?>[] types) {
        int count = types.length;
        int packageIndex = isExtendedBind(types, 14) ? 11 : count - 2;
        if (types.length < 8
                || method.getReturnType() != int.class || !isApplicationThread(types[0]) || types[1] != IBinder.class
                || types[2] != Intent.class || types[3] != String.class
                || !"android.app.IServiceConnection".equals(types[4].getName())
                || (types[5] != int.class && types[5] != long.class)
                || types[packageIndex] != String.class || types[packageIndex + 1] != int.class)
            return -1;
        return packageIndex;
    }

    private static boolean isExtendedBind(Class<?>[] types, int count) {
        return types.length == count && types[6] == String.class && types[7] == boolean.class
                && types[8] == int.class && types[9] == String.class && isApplicationThread(types[10])
                && types[11] == String.class && types[12] == int.class
                && (count == 13 || types[13] == long.class);
    }

    private static boolean isApplicationThread(Class<?> type) {
        return "android.app.IApplicationThread".equals(type.getName());
    }
}
