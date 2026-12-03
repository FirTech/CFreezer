package nep.timeline.cfreezer.hook.framework;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.HookLatencyWatchdog;

/**
 * Base class for every method hook.
 *
 * <p>Isolation is the whole point: a hook runs inside system_server (AMS, ATMS, WMS, PackageManager)
 * and an exception escaping from it changes the behaviour of the method being hooked, while a slow
 * body delays the system call itself. Both are handled here, once, so no individual hook can forget
 * them -- the reference implementation makes the same guarantee with its PASSTHROUGH mode.
 */
public abstract class AbstractMethodHook extends XC_MethodHook {
    protected void beforeMethod(MethodHookParam param) throws Throwable {

    }

    protected void afterMethod(MethodHookParam param) throws Throwable {

    }

    @Override
    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
        super.beforeHookedMethod(param);
        long started = HookLatencyWatchdog.begin();
        try {
            beforeMethod(param);
        } catch (Throwable throwable) {
            logFailure(param, throwable);
        } finally {
            HookLatencyWatchdog.end(hookName(param), started);
        }
    }

    @Override
    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
        super.afterHookedMethod(param);
        long started = HookLatencyWatchdog.begin();
        try {
            afterMethod(param);
        } catch (Throwable throwable) {
            logFailure(param, throwable);
        } finally {
            HookLatencyWatchdog.end(hookName(param), started);
        }
    }

    private static String hookName(MethodHookParam param) {
        try {
            return param.method.getDeclaringClass().getSimpleName() + "#" + param.method.getName();
        } catch (Throwable ignored) {
            return "hook";
        }
    }

    /** Logging must not be the thing that finally throws into the hooked method. */
    private static void logFailure(MethodHookParam param, Throwable throwable) {
        try {
            Log.e(param.method.getName(), throwable);
        } catch (Throwable ignored) {
            // Nothing left to report with.
        }
    }
}
