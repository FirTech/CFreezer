package nep.timeline.cfreezer.hook.utils;

import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;

/** Attributes a legacy thaw without participating in its authorization. */
final class LegacyServiceUnbindTrace {
    private static final String UNBIND_REASON = "updateOomAdj_unbindService";
    private static final String PREVIOUS = "cfrLegacyUnbindPrevious";
    private static final String ENTERED = "cfrLegacyUnbindEntered";

    private final ThreadLocal<Scope> current = new ThreadLocal<>();

    record Scope(Object host, boolean oomUpdate) {
        boolean matches(Object process) {
            return oomUpdate && host == process;
        }
    }

    static LegacyServiceUnbindTrace install(ClassLoader loader, Class<?> process, Method thaw) {
        if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT > 32
                || !"unfreezeAppLSP".equals(thaw.getName()) || thaw.getParameterCount() != 1) return null;
        try {
            Class<?> services = XposedHelpers.findClass("com.android.server.am.ActiveServices", loader);
            Class<?> service = XposedHelpers.findClass("com.android.server.am.ServiceRecord", loader);
            Class<?> adjuster = XposedHelpers.findClass("com.android.server.am.OomAdjuster", loader);
            Method dispatch = unbindDispatchMethod(services, service);
            Method pending = adjuster.getDeclaredMethod("performUpdateOomAdjPendingTargetsLocked", String.class);
            Field host = XposedHelpers.findField(service, "app");
            if (dispatch == null || !hasInstanceReturnType(pending, void.class) || host.getType() != process
                    || Modifier.isStatic(host.getModifiers())) return unavailable();
            var trace = new LegacyServiceUnbindTrace();
            var dispatchHook = trace.observe(dispatch, host);
            try {
                trace.observe(pending, null);
            } catch (RuntimeException | LinkageError failure) {
                dispatchHook.unhook();
                throw failure;
            }
            Log.i("AMS 旧版解绑归因 -> 已匹配服务宿主与 OOM 计算 SDK=" + Build.VERSION.SDK_INT);
            return trace;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return unavailable();
        }
    }

    static Method unbindDispatchMethod(Class<?> services, Class<?> service) throws NoSuchMethodException {
        Method method = services.getDeclaredMethod("bumpServiceExecutingLocked",
                service, boolean.class, String.class, String.class);
        return hasInstanceReturnType(method, boolean.class) ? method : null;
    }

    static Scope dispatchScope(Object host, Object phase, Object reason) {
        return host != null && "unbind".equals(phase) && UNBIND_REASON.equals(reason)
                ? new Scope(host, false) : null;
    }

    static Scope pendingScope(Scope dispatch, Object reason) {
        return dispatch != null && UNBIND_REASON.equals(reason) ? new Scope(dispatch.host(), true) : null;
    }

    String reasonFields(Object process) {
        Scope scope = current.get();
        return scope != null && scope.matches(process) ? "amsReason=-1 amsSource=UNBIND_SERVICE" : null;
    }

    private XC_MethodHook.Unhook observe(Method method, Field host) {
        return XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                Scope previous = current.get();
                Scope next;
                if (host == null) {
                    next = pendingScope(previous, param.args[0]);
                } else {
                    next = null;
                    if (!FrozenUidIndex.isEmpty() && param.args[0] != null
                            && "unbind".equals(param.args[2]) && UNBIND_REASON.equals(param.args[3])) {
                        try {
                            next = dispatchScope(host.get(param.args[0]), param.args[2], param.args[3]);
                        } catch (IllegalAccessException | RuntimeException unavailable) {
                            // A failed read also masks any outer attribution during this dispatch.
                        }
                    }
                }
                if (next == null && previous == null) return;
                param.setObjectExtra(ENTERED, Boolean.TRUE);
                param.setObjectExtra(PREVIOUS, previous);
                if (next == null) current.remove(); else current.set(next);
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra(ENTERED) == null) return;
                if (param.getObjectExtra(PREVIOUS) instanceof Scope previous) current.set(previous);
                else current.remove();
            }
        });
    }

    private static boolean hasInstanceReturnType(Method method, Class<?> type) {
        return method.getReturnType() == type && !Modifier.isStatic(method.getModifiers());
    }

    private static LegacyServiceUnbindTrace unavailable() {
        Log.i("AMS 旧版解绑归因降级 -> SDK=" + Build.VERSION.SDK_INT);
        return null;
    }
}
