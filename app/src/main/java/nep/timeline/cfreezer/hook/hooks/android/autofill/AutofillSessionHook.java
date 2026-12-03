package nep.timeline.cfreezer.hook.hooks.android.autofill;

import android.content.pm.ServiceInfo;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.AutofillSessionRegistry;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.SpecialServicePolicy;

/**
 * Keeps the autofill provider thawed for the whole duration of an autofill session. The existing
 * provider-access window only covers the moment the framework reaches the provider through a
 * ContentProvider, which ends long before the user finishes with the form.
 */
public class AutofillSessionHook {
    private static final String TARGET_CLASS = "com.android.server.autofill.AutofillManagerServiceImpl";
    private static final long FAILED_SESSION_ID = 0x7fffffffL;

    public AutofillSessionHook(ClassLoader classLoader) {
        try {
            Class<?> clazz = XposedHelpers.findClassIfExists(TARGET_CLASS, classLoader);
            if (clazz == null) {
                Log.w("未找到 AutofillManagerServiceImpl，跳过自动填充会话豁免");
                return;
            }

            boolean startMounted = hookAll(clazz, "startSessionLocked", new StartCallback());
            boolean endMounted = hookAll(clazz, "removeSessionLocked", new EndCallback());
            if (!startMounted || !endMounted) {
                Log.w("自动填充会话 hook 不完整 start=" + startMounted + " end=" + endMounted);
            }
        } catch (Throwable throwable) {
            Log.e("自动填充会话豁免安装失败", throwable);
        }
    }

    /**
     * Hooks every overload by name. The signature differs between releases (API 37 widens it), and a
     * name-based scan keeps the installation working without hard-coding a parameter list.
     */
    private static boolean hookAll(Class<?> clazz, String name, AbstractMethodHook callback) {
        boolean mounted = false;
        for (Method method : clazz.getDeclaredMethods()) {
            if (!name.equals(method.getName())) {
                continue;
            }
            XposedBridge.hookMethod(method, callback);
            mounted = true;
        }
        return mounted;
    }

    static int userIdOf(Object manager) {
        try {
            return XposedHelpers.getIntField(manager, "mUserId");
        } catch (Throwable ignored) {
        }
        try {
            Object value = XposedHelpers.callMethod(manager, "getUserId");
            if (value instanceof Integer) {
                return (Integer) value;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    static String providerPackage(Object manager, int userId) {
        try {
            Object info = XposedHelpers.getObjectField(manager, "mInfo");
            if (info != null) {
                Object serviceInfo = XposedHelpers.callMethod(info, "getServiceInfo");
                if (serviceInfo instanceof ServiceInfo) {
                    String packageName = ((ServiceInfo) serviceInfo).packageName;
                    if (packageName != null && !packageName.isEmpty()) {
                        return packageName;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return SpecialServicePolicy.configuredAutofillPackage(userId);
    }

    private static final class StartCallback extends AbstractMethodHook {
        @Override
        protected void afterMethod(MethodHookParam param) {
            Object result = param.getResult();
            if (!(result instanceof Long)) {
                return;
            }
            int sessionId = (int) (((Long) result) & 0xffffffffL);
            if (sessionId == 0 || sessionId == FAILED_SESSION_ID) {
                return;
            }

            int userId = userIdOf(param.thisObject);
            String packageName = providerPackage(param.thisObject, userId);
            if (packageName == null || !AutofillSessionRegistry.start(userId, sessionId, packageName)) {
                return;
            }

            AppRecord appRecord = AppService.get(packageName, userId);
            if (appRecord == null) {
                return;
            }
            Log.i("自动填充会话开始 -> " + appRecord.getPackageNameWithUser());
            CFreezerHandler.sendThawMessage(appRecord, CFreezerHandler.THAW_FROM_AUTOFILL);
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "autofill_session_start");
        }
    }

    private static final class EndCallback extends AbstractMethodHook {
        @Override
        protected void afterMethod(MethodHookParam param) {
            Object[] args = param.args;
            if (args == null || args.length == 0 || !(args[0] instanceof Integer)) {
                return;
            }

            int userId = userIdOf(param.thisObject);
            String packageName = AutofillSessionRegistry.end(userId, (Integer) args[0]);
            if (packageName == null) {
                return;
            }

            AppRecord appRecord = AppService.get(packageName, userId);
            if (appRecord == null) {
                return;
            }
            Log.i("自动填充会话结束 -> " + appRecord.getPackageNameWithUser());
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "autofill_session_end");
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
        }
    }
}
