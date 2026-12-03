package nep.timeline.cfreezer.hook.framework;

import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public abstract class MethodHook {
    public final int ANY_VERSION = -1;
    public final ClassLoader classLoader;
    private XC_MethodHook.Unhook unhook = null;
    private final List<XC_MethodHook.Unhook> unhooks = new ArrayList<>();

    public MethodHook(ClassLoader classLoader) {
        this.classLoader = classLoader;
        try {
            startHook();
        } catch (Throwable throwable) {
            if (!isIgnoreError())
                Log.e(getTargetMethod(), throwable);
        }
    }

    public final boolean isInstalled() {
        return unhook != null || !unhooks.isEmpty();
    }

    public abstract String getTargetClass();

    public abstract String getTargetMethod();

    public abstract Object[] getTargetParam();

    public abstract XC_MethodHook getTargetHook();

    public int getMinVersion() {
        return ANY_VERSION;
    }

    public boolean isIgnoreError() {
        return false;
    }

    public boolean shouldHookAllMethods() {
        return false;
    }

    public void startHook() {
        int minVersion = getMinVersion();
        if (minVersion == ANY_VERSION || Build.VERSION.SDK_INT >= minVersion) {
            XC_MethodHook targetHook = getTargetHook();

            if (targetHook == null)
                return;

            String targetMethod = getTargetMethod();
            String targetClass = getTargetClass();
            try {
                if (shouldHookAllMethods() && targetMethod != null) {
                    Class<?> clazz = XposedHelpers.findClass(targetClass, classLoader);
                    var installed = XposedBridge.hookAllMethods(clazz, targetMethod, targetHook);
                    if (installed.isEmpty())
                        throw new NoSuchMethodError(targetClass + "." + targetMethod + " 命中 0 个入口");
                    unhooks.addAll(installed);
                    logHookSuccess(getTargetMethod());
                    return;
                }

                Object[] targetParam = getTargetParam();
                ArrayList<Object> param = new ArrayList<>(Arrays.asList(targetParam));
                param.add(targetHook);
                if (targetMethod == null)
                    unhook = XposedHelpers.findAndHookConstructor(targetClass, classLoader, param.toArray());
                else
                    unhook = XposedHelpers.findAndHookMethod(targetClass, classLoader, targetMethod, param.toArray());
                logHookSuccess(getTargetMethod());
            } catch (Throwable throwable) {
                if (!isIgnoreError())
                    logAvailableSignatures(targetClass, targetMethod);
                throw throwable;
            }
        }
    }

    private void logHookSuccess(String methodName) {
        String message = CFreezerLogFormatter.formatHookSuccess(methodName);
        if (!message.isEmpty())
            Log.i(message);
    }

    /**
     * Turns a failed installation into a readable log line: the parameter types the target
     * class actually declares for the requested method, or the fact that the class is absent.
     * Without this a signature mismatch only surfaces as an exception class name.
     */
    private void logAvailableSignatures(String targetClass, String methodName) {
        if (methodName == null)
            return;

        try {
            Class<?> clazz = XposedHelpers.findClassIfExists(targetClass, classLoader);
            if (clazz == null) {
                Log.w(CFreezerLogFormatter.formatMissingTargetClass(targetClass, methodName));
                return;
            }

            List<String> signatures = new ArrayList<>();
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.getName().equals(methodName))
                    signatures.add(Arrays.toString(method.getParameterTypes()));
            }
            Log.w(CFreezerLogFormatter.formatAvailableSignatures(methodName, signatures));
        } catch (Throwable ignored) {
        }
    }

    public void unhook() {
        for (XC_MethodHook.Unhook hook : unhooks)
            hook.unhook();
        unhooks.clear();

        if (unhook == null)
            return;

        unhook.unhook();
        unhook = null;
    }
}
