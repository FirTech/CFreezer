package nep.timeline.cfreezer.hook.hooks.android.anr;

import android.content.pm.ApplicationInfo;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.AnrHelper;

public class ANRHelperHooks {
    private static final String PROCESS_RECORD = "com.android.server.am.ProcessRecord";
    private static final String WINDOW_PROCESS_CONTROLLER = "com.android.server.wm.WindowProcessController";
    private static final String TIMEOUT_RECORD = "com.android.internal.os.TimeoutRecord";

    public final Integer findIndex(Class<?>[] parameterTypes, String clazz) {
        for (int i = 0; i < parameterTypes.length; i++)
            if (clazz.equals(parameterTypes[i].getName()))
                return i;
        return null;
    }

    public ANRHelperHooks(ClassLoader classLoader) {
        try {
            Class<?> targetClass = XposedHelpers.findClassIfExists("com.android.server.am.AnrHelper", classLoader);

            if (targetClass == null) {
                Log.w("ANRHelperHooks 跳过挂载：com.android.server.am.AnrHelper 不存在");
                return;
            }

            Method targetMethod = findTargetMethod(targetClass);
            if (targetMethod == null) {
                Log.w("ANRHelperHooks 跳过挂载：AnrHelper 中未找到可挂的 appNotResponding/deferAppNotResponding");
                return;
            }

            Integer processRecordIndex = findIndex(targetMethod.getParameterTypes(), PROCESS_RECORD);
            Integer anrRecordIndex = findIndex(targetMethod.getParameterTypes(), "com.android.server.am.AnrHelper$AnrRecord");
            de.robv.android.xposed.XposedBridge.hookMethod(targetMethod, new AbstractMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    Object app = processRecordIndex == null ? appFromAnrRecord(param, anrRecordIndex) : param.args[processRecordIndex];
                    if (app != null)
                        AnrHelper.processingAnr(app);
                }
            });
            Log.i("ANR 兜底 -> 已挂接 " + targetMethod.toGenericString());
        } catch (Throwable throwable) {
            Log.e("ANRHelperHooks 挂载失败", throwable);
        }
    }

    private Method findTargetMethod(Class<?> targetClass) {
        // Provider forwards its short overload to the same method used directly by input dispatch.
        // Hook only the shared entry so the forwarded call issues a single authorization.
        Method shared = XposedHelpers.findMethodExactIfExists(targetClass, "appNotResponding",
                PROCESS_RECORD, String.class, ApplicationInfo.class, String.class,
                WINDOW_PROCESS_CONTROLLER, boolean.class, TIMEOUT_RECORD, boolean.class);
        if (shared != null && shared.getReturnType() == void.class)
            return shared;

        shared = XposedHelpers.findMethodExactIfExists(targetClass, "appNotResponding",
                PROCESS_RECORD, String.class, ApplicationInfo.class, String.class,
                WINDOW_PROCESS_CONTROLLER, boolean.class, String.class);
        if (shared != null && shared.getReturnType() == void.class)
            return shared;

        // The ROM's Provider overload forwards to the executor overload used by input dispatch.
        shared = XposedHelpers.findMethodExactIfExists(targetClass, "appNotResponding",
                PROCESS_RECORD, String.class, ApplicationInfo.class, String.class,
                WINDOW_PROCESS_CONTROLLER, boolean.class, ExecutorService.class, TIMEOUT_RECORD, boolean.class);
        if (shared != null && shared.getReturnType() == void.class)
            return shared;

        // Retain the single-hook fallback for ROMs with a different ANR entry.
        Method fallback = null;
        for (Method method : targetClass.getDeclaredMethods()) {
            if (!method.getReturnType().equals(void.class))
                continue;
            boolean directAnr = method.getName().equals("appNotResponding");
            boolean deferredAnr = method.getName().equals("deferAppNotResponding");
            if (!directAnr && !deferredAnr)
                continue;
            if (findIndex(method.getParameterTypes(), PROCESS_RECORD) != null) {
                if (directAnr)
                    return method;
                fallback = method;
            } else if (fallback == null && directAnr
                    && findIndex(method.getParameterTypes(), "com.android.server.am.AnrHelper$AnrRecord") != null) {
                fallback = method;
            }
        }
        return fallback;
    }

    private Object appFromAnrRecord(de.robv.android.xposed.XC_MethodHook.MethodHookParam param, Integer anrRecordIndex) {
        if (anrRecordIndex == null || param.args == null || anrRecordIndex >= param.args.length)
            return null;
        Object anrRecord = param.args[anrRecordIndex];
        if (anrRecord == null)
            return null;
        try {
            return XposedHelpers.getObjectField(anrRecord, "mApp");
        } catch (Throwable ignored) {
            return null;
        }
    }
}
