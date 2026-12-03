package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.List;

import android.content.Intent;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Uses the selected receiver to guard the modern queue's early START_RECEIVER thaw. */
public final class BroadcastWakeGate {
    private static final String AM = "com.android.server.am.";
    private static final String PREVIOUS = "cf.previousBroadcastWakeScope";
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private record Access(Method processQueue, Method peek, Method isActive, Method active, Method activeIndex,
                          Field app, Field receivers, Field pendingRecord, Field pendingIndex,
                          Field service, Field adjuster, Method unfreeze) {}
    private record Held(AppRecord app, int generation, int reason, int recordId, int index) {}

    private static final class Scope {
        final Object owner;
        final Access access;
        IdentityHashMap<Object, Held> held;
        Object resumingProcess;
        UnfreezeTicket receiverAuthorization;

        Scope(Object owner, Access access) {
            this.owner = owner;
            this.access = access;
        }
    }

    private BroadcastWakeGate() {}

    public static void install(ClassLoader loader) {
        Class<?> process = XposedHelpers.findClassIfExists(AM + "ProcessRecord", loader);
        Class<?> processQueue = XposedHelpers.findClassIfExists(AM + "BroadcastProcessQueue", loader);
        Class<?> record = XposedHelpers.findClassIfExists(AM + "BroadcastRecord", loader);
        Class<?> args = XposedHelpers.findClassIfExists("com.android.internal.os.SomeArgs", loader);
        Class<?> ams = XposedHelpers.findClassIfExists(AM + "ActivityManagerService", loader);
        Class<?> adjuster = XposedHelpers.findClassIfExists(AM + "OomAdjuster", loader);
        if (process == null || processQueue == null || record == null || args == null
                || ams == null || adjuster == null) {
            Log.i("广播解冻前核验 -> 系统队列类型不可用，沿用原队列判定");
            return;
        }

        int installed = 0;
        for (String name : new String[]{"BroadcastQueueModernImpl", "BroadcastQueueImpl"}) {
            Class<?> queue = XposedHelpers.findClassIfExists(AM + name, loader);
            if (queue == null) continue;
            Method running = exact(queue, "updateRunningListLocked", void.class);
            Method dispatch = exact(queue, "dispatchReceivers", boolean.class, processQueue, record, int.class);
            Access access = new Access(exact(queue, "getProcessQueue", processQueue, process),
                    exact(processQueue, "peekNextBroadcast", args),
                    exact(processQueue, "isActive", boolean.class), exact(processQueue, "getActive", record),
                    exact(processQueue, "getActiveIndex", int.class),
                    field(processQueue, "app", process), field(record, "receivers", List.class),
                    field(args, "arg1", Object.class), field(args, "argi1", int.class),
                    field(queue, "mService", ams), field(ams, "mOomAdjuster", adjuster),
                    exact(adjuster, "unfreezeTemporarily", void.class, process, int.class));
            if (running == null || dispatch == null || access.processQueue() == null || access.peek() == null
                    || access.isActive() == null || access.active() == null || access.activeIndex() == null || access.app() == null
                    || access.receivers() == null || access.pendingRecord() == null || access.pendingIndex() == null
                    || access.service() == null || access.adjuster() == null || access.unfreeze() == null)
                continue;
            try {
                // Hook actual dispatch first so early suppression is enabled only with the matching
                // recovery path available for an allowed receiver later in the same running list.
                XposedBridge.hookMethod(dispatch, new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        resumeForDispatch(param.thisObject, param.args[0]);
                    }
                });
                XposedBridge.hookMethod(running, new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        param.setObjectExtra(PREVIOUS, CURRENT.get());
                        CURRENT.set(new Scope(param.thisObject, access));
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        Scope previous = (Scope) param.getObjectExtra(PREVIOUS);
                        if (previous == null) CURRENT.remove();
                        else CURRENT.set(previous);
                    }
                });
                installed++;
            } catch (RuntimeException | LinkageError unavailable) {
                Log.i("广播解冻前核验 -> " + name + " 降级=" + unavailable.getClass().getSimpleName());
            }
        }
        Log.i("广播解冻前核验 -> 已匹配入口=" + installed);
    }

    public static boolean inRunningList() {
        return CURRENT.get() != null;
    }

    /** Read immediately after the selected receiver was inspected for this thaw. */
    public static UnfreezeTicket receiverAuthorization(AppRecord app, int generation) {
        Scope scope = CURRENT.get();
        UnfreezeTicket ticket = scope == null ? null : scope.receiverAuthorization;
        return ticket != null && "matched".equals(ticket.authorizationCheck(app.getUid(), generation)) ? ticket : null;
    }

    /** Runs only for an owned, still-frozen process in the optimizer's START_RECEIVER path. */
    public static boolean keepFrozen(Object process, AppRecord app, int pid, int reason) {
        Scope scope = CURRENT.get();
        if (scope == null) return false;
        scope.receiverAuthorization = null;
        if (scope.resumingProcess == process) return false;
        Access access = scope.access;
        try {
            Object queue = access.processQueue().invoke(scope.owner, process);
            if (queue == null || access.app().get(queue) != process) return false;
            Object record;
            int index;
            if (Boolean.TRUE.equals(access.isActive().invoke(queue))) {
                record = access.active().invoke(queue);
                index = (int) access.activeIndex().invoke(queue);
            } else {
                // getActive() requires an active receiver. Before promotion, follow the ROM's
                // own priority selection and preserve the exact pending receiver index.
                Object pending = access.peek().invoke(queue);
                if (pending == null) return false;
                record = access.pendingRecord().get(pending);
                index = access.pendingIndex().getInt(pending);
            }
            if (!access.receivers().getDeclaringClass().isInstance(record)
                    || !(access.receivers().get(record) instanceof List<?> receivers)
                    || index < 0 || index >= receivers.size()) return false;

            Object receiver = receivers.get(index);
            var identity = BroadcastReceiverTarget.registeredReceiverIdentity(receiver);
            boolean registered = identity != null;
            if (!registered) identity = BroadcastReceiverTarget.manifestReceiverIdentity(receiver);
            if (identity == null || identity.uid != app.getUid()
                    || !app.getPackageName().equals(identity.packageName)) return false;
            String block = FrozenBroadcastDeferralHook.queueSkipReason(record, identity, registered, app);
            if (block == null) {
                scope.receiverAuthorization = FrozenBroadcastDeferralHook.deliveryAuthorization(record, app);
                return false;
            }

            Held next = new Held(app, app.freezeGeneration(), reason, System.identityHashCode(record), index);
            if (scope.held == null) scope.held = new IdentityHashMap<>();
            Held previous = scope.held.put(process, next);
            if (!next.equals(previous)) {
                Object payload = BroadcastReceiverTarget.readField(record, "intent");
                String action = payload instanceof Intent intent ? intent.getAction() : "?";
                Object callerUid = BroadcastReceiverTarget.readField(record, "callingUid");
                Object callerPackage = BroadcastReceiverTarget.readField(record, "callerPackage");
                Object receiverClass = registered ? null : BroadcastReceiverTarget.readField(
                        BroadcastReceiverTarget.readField(receiver, "activityInfo"), "name");
                Handlers.log.post(() -> Log.i("广播解冻前核验 -> " + app.getPackageNameWithUser()
                        + " action=" + action + " 处理=保持冻结 原因=" + block + " pid=" + pid
                        + " callerUid=" + callerUid + " callerPackage=" + callerPackage
                        + " receiver=" + (registered ? "registered" : app.getPackageName() + "/" + receiverClass)
                        + " targetUid=" + app.getUid() + " userId=" + app.getUserId()
                        + " broadcastId=" + Integer.toHexString(next.recordId()) + "/" + next.index()
                        + " wakeId=" + app.getUid() + "/" + next.generation()));
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static void resumeForDispatch(Object owner, Object queue) {
        Scope scope = CURRENT.get();
        if (scope == null || scope.owner != owner || scope.held == null || scope.held.isEmpty()) return;
        Access access = scope.access;
        try {
            Object process = access.app().get(queue);
            Held held = scope.held.get(process);
            if (held == null || !held.app().isFrozen() || held.generation() != held.app().freezeGeneration()) return;
            Object optimizer = access.adjuster().get(access.service().get(owner));
            // The platform already accepted this exact receiver. A previously skipped receiver
            // on the same process queue must not leave this delivery waiting on a frozen process.
            scope.resumingProcess = process;
            try {
                access.unfreeze().invoke(optimizer, process, held.reason());
                scope.held.remove(process);
            } finally {
                scope.resumingProcess = null;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            Log.w("广播解冻前核验 -> 已放行接收者恢复降级 " + unavailable.getClass().getSimpleName());
        }
    }

    private static Method exact(Class<?> owner, String name, Class<?> result, Class<?>... parameters) {
        Method method = XposedHelpers.findMethodExactIfExists(owner, name, (Object[]) parameters);
        return method != null && method.getReturnType() == result && !Modifier.isStatic(method.getModifiers())
                ? method : null;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) {
        Field field = XposedHelpers.findFieldIfExists(owner, name);
        return field != null && type.isAssignableFrom(field.getType()) && !Modifier.isStatic(field.getModifiers())
                ? field : null;
    }
}
