package nep.timeline.cfreezer.hook.utils;

import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;

import static nep.timeline.cfreezer.hook.utils.ProcessExitAttribution.accessor;
import static nep.timeline.cfreezer.hook.utils.ProcessExitAttribution.field;

/** Android 15 flushes pending OOM targets as STOP_SERVICE even when the dead process had no services. */
final class EmptyServiceExitTrace {
    private static final String PREVIOUS = "cfPreviousEmptyServiceExit";
    private static final ThreadLocal<Integer> CURRENT = new ThreadLocal<>();

    private EmptyServiceExitTrace() {}

    static void install(ClassLoader loader, Class<?> process) {
        if (Build.VERSION.SDK_INT != 35) return;
        try {
            Class<?> services = XposedHelpers.findClass("com.android.server.am.ActiveServices", loader);
            Method cleanup = accessor(services, "killServicesLocked", void.class, process, boolean.class);
            Field state = XposedHelpers.findField(process, "mServices");
            Field uid = field(process, "uid", int.class);
            Method running = accessor(state.getType(), "numberOfRunningServices", int.class);
            Method outgoing = accessor(state.getType(), "numberOfConnections", int.class);
            Method executing = accessor(state.getType(), "numberOfExecutingServices", int.class);
            XposedBridge.hookMethod(cleanup, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    Integer previous = CURRENT.get();
                    int exitingUid = ProcessExitAttribution.exitingUid();
                    if (previous == null && (exitingUid < 0 || FrozenUidIndex.isEmpty())) return;
                    param.setObjectExtra(PREVIOUS, previous == null ? -1 : previous);
                    CURRENT.remove();
                    try {
                        Object record = param.args[0];
                        if (record == null || exitingUid < 0 || uid.getInt(record) != exitingUid) return;
                        Object serviceState = state.get(record);
                        if (serviceState != null && (int) running.invoke(serviceState) == 0
                                && (int) outgoing.invoke(serviceState) == 0 && (int) executing.invoke(serviceState) == 0)
                            CURRENT.set(exitingUid);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Keep the ordinary STOP_SERVICE path if its context is incomplete.
                    }
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (!(param.getObjectExtra(PREVIOUS) instanceof Integer previous)) return;
                    if (previous < 0) CURRENT.remove();
                    else CURRENT.set(previous);
                }
            });
            Log.i("AMS 空服务退出复查 -> SDK=35 已挂接");
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("AMS 空服务退出复查降级 -> SDK=35 " + unavailable.getClass().getSimpleName());
        }
    }

    static int verifiedExitUid(int targetUid, String reason, boolean pendingBatch) {
        Integer uid = CURRENT.get();
        return uid != null && pendingBatch && "STOP_SERVICE".equals(reason)
                && ProcessExitAttribution.isOtherApplication(uid, targetUid) ? uid : -1;
    }
}
