package nep.timeline.cfreezer.hook.utils;

import android.util.ArrayMap;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

/** Confirms an OEM priority change in the same OOM calculation that reaches the freezer. */
final class OplusKeepAliveAttribution {
    private static final int SERVICE_ADJ = 500;
    private static final int MAX_COMPONENTS_TO_INSPECT = 16;

    record Adjustment(int sequence, int from, String type, int procState) {}
    record ComponentWork(String blockedReason, boolean idleIsolatedBindings) {
        private static final ComponentWork IDLE = new ComponentWork(null, false);
        private static final ComponentWork IDLE_ISOLATED_BINDINGS = new ComponentWork(null, true);

        boolean canStayFrozen() {
            return blockedReason == null;
        }
    }

    private final Field state;
    private final Method adjustment;
    private final Method rawAdjustment;
    private final Method adjType;
    private final Method sequence;
    private final Method procState;
    private final Method adjSource;
    private final Field services;
    private final Method runningServices;
    private final Method executingServices;
    private final Field receivers;
    private final Method runningReceivers;
    private final IsolatedBindings isolatedBindings;

    private OplusKeepAliveAttribution(Class<?> process) {
        state = XposedHelpers.findField(process, "mState");
        Class<?> stateType = state.getType();
        adjustment = accessor(stateType, "getCurAdj", int.class);
        rawAdjustment = accessor(stateType, "getCurRawAdj", int.class);
        adjType = accessor(stateType, "getAdjType", String.class);
        sequence = accessor(stateType, "getAdjSeq", int.class);
        procState = accessor(stateType, "getCurProcState", int.class);
        adjSource = XposedHelpers.findMethodExactIfExists(stateType, "getAdjSource");
        services = XposedHelpers.findField(process, "mServices");
        runningServices = accessor(services.getType(), "numberOfRunningServices", int.class);
        executingServices = accessor(services.getType(), "numberOfExecutingServices", int.class);
        receivers = XposedHelpers.findField(process, "mReceivers");
        runningReceivers = accessor(receivers.getType(), "numberOfCurReceivers", int.class);
        isolatedBindings = IsolatedBindings.resolve(process.getClassLoader(), services.getType());
    }

    static OplusKeepAliveAttribution install(ClassLoader loader, Class<?> process,
            Supplier<Map<Object, Adjustment>> currentOomPass) {
        try {
            Class<?> owner = XposedHelpers.findClassIfExists("com.android.server.am.OplusKeepAliveManager", loader);
            if (owner == null) return null;
            Method adjust = XposedHelpers.findMethodExactIfExists(owner, "setImportantAppAdj", process, process);
            Field recent = XposedHelpers.findField(owner, "sProcRaiseAdjList");
            Field uid = XposedHelpers.findField(process, "uid");
            if (adjust == null || adjust.getReturnType() != void.class || Modifier.isStatic(adjust.getModifiers())
                    || !Modifier.isStatic(recent.getModifiers()) || recent.getType() != List.class
                    || uid.getType() != int.class || Modifier.isStatic(uid.getModifiers())) return null;
            OplusKeepAliveAttribution probe = new OplusKeepAliveAttribution(process);
            XposedBridge.hookMethod(adjust, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                    Map<Object, Adjustment> pass = currentOomPass.get();
                    Object target = param.args[1];
                    if (pass == null || target == null || param.args[0] == null || param.args[0] == target
                            || !FrozenUidIndex.contains(uid.getInt(target))
                            || !(recent.get(null) instanceof List<?> list) || !list.contains(target)) return;
                    Object mode = probe.state.get(target);
                    int from = (int) probe.adjustment.invoke(mode);
                    if (from <= SERVICE_ADJ) return;
                    param.setObjectExtra("cfrKeepAliveBefore", new Adjustment((int) probe.sequence.invoke(mode), from,
                            (String) probe.adjType.invoke(mode), (int) probe.procState.invoke(mode)));
                }

                @Override protected void afterMethod(MethodHookParam param) throws ReflectiveOperationException {
                    if (param.hasThrowable() || !(param.getObjectExtra("cfrKeepAliveBefore") instanceof Adjustment before))
                        return;
                    Map<Object, Adjustment> pass = currentOomPass.get();
                    Object target = param.args[1];
                    if (pass != null && probe.matches(target, before)) pass.put(target, before);
                }
            });
            return probe;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    boolean matches(Object process, Adjustment before) {
        try {
            Object mode = state.get(process);
            return mode != null && (int) sequence.invoke(mode) == before.sequence()
                    && (int) adjustment.invoke(mode) == SERVICE_ADJ && "service".equals(adjType.invoke(mode))
                    && (int) rawAdjustment.invoke(mode) == before.from()
                    && (int) procState.invoke(mode) == before.procState();
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    ComponentWork componentWork(AppRecord app, Object frozenHost, Adjustment hostPriority) {
        if (app == null) return new ComponentWork("应用记录缺失", false);
        try {
            var processes = app.getProcessRecords();
            if (processes.isEmpty() || processes.size() > MAX_COMPONENTS_TO_INSPECT)
                return new ComponentWork("进程记录范围不可确认", false);
            boolean hasIsolatedBindings = false;
            for (ProcessRecord record : processes) {
                Object process = record.getInstance();
                if (process == null) return new ComponentWork("进程记录缺失", false);
                Object serviceState = services.get(process);
                Object receiverState = receivers.get(process);
                if (serviceState == null || receiverState == null)
                    return new ComponentWork("组件记录缺失", false);
                int callbacks = (int) executingServices.invoke(serviceState);
                int broadcasts = (int) runningReceivers.invoke(receiverState);
                if (callbacks != 0 || broadcasts != 0)
                    return new ComponentWork("组件执行中 pid=" + record.getPid()
                            + " 服务回调=" + callbacks + " 广播=" + broadcasts, false);
                int count = (int) runningServices.invoke(serviceState);
                if (count == 0) continue;
                if (isolatedBindings == null || count > MAX_COMPONENTS_TO_INSPECT
                        || !FrozenWakePolicy.mayIgnoreIsolatedProcess(true, app.getUid(), record.getRunningUid()))
                    return new ComponentWork("服务绑定无法限定在本应用的隔离进程 pid=" + record.getPid(), false);
                Object processState = state.get(process);
                if (processState == null) return new ComponentWork("隔离进程状态缺失", false);
                int childState = (int) procState.invoke(processState);
                int rawAdj = (int) rawAdjustment.invoke(processState);
                String childType = (String) adjType.invoke(processState);
                boolean inherited = adjSource != null && adjSource.invoke(processState) == frozenHost
                        && FrozenWakePolicy.isInheritedRetentionPriority(
                                hostPriority.procState(), hostPriority.from(), childState, rawAdj, childType);
                if (!inherited && !FrozenWakePolicy.isBackgroundRetentionPriority(childState, rawAdj, childType))
                    return new ComponentWork("隔离进程仍受保护 pid=" + record.getPid() + " procState=" + childState
                            + " rawAdj=" + rawAdj + " adjType=" + childType, false);
                if (!isolatedBindings.hasOnlyIdleSelfBindings(process, serviceState, count, app.getUid()))
                    return new ComponentWork("隔离服务存在活动或非本应用绑定 pid=" + record.getPid(), false);
                hasIsolatedBindings = true;
            }
            return hasIsolatedBindings ? ComponentWork.IDLE_ISOLATED_BINDINGS : ComponentWork.IDLE;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return new ComponentWork("组件字段不可读取", false);
        }
    }

    private record IsolatedBindings(Method serviceAt, Field host, Field started, Field foreground,
                                    Field connections, Field clientUid, Field dead) {
        static IsolatedBindings resolve(ClassLoader loader, Class<?> processServices) {
            try {
                Class<?> service = XposedHelpers.findClass("com.android.server.am.ServiceRecord", loader);
                Class<?> client = XposedHelpers.findClass("com.android.server.am.ConnectionRecord", loader);
                Class<?> process = XposedHelpers.findClass("com.android.server.am.ProcessRecord", loader);
                Method serviceAt = XposedHelpers.findMethodExact(processServices, "getRunningServiceAt", int.class);
                if (serviceAt.getReturnType() != service || Modifier.isStatic(serviceAt.getModifiers())) return null;
                return new IsolatedBindings(serviceAt, field(service, "app", process),
                        field(service, "startRequested", boolean.class), field(service, "isForeground", boolean.class),
                        field(service, "connections", ArrayMap.class), field(client, "clientUid", int.class),
                        field(client, "serviceDead", boolean.class));
            } catch (RuntimeException | LinkageError unavailable) {
                return null;
            }
        }

        boolean hasOnlyIdleSelfBindings(Object process, Object serviceState, int count, int ownerUid)
                throws ReflectiveOperationException {
            int checked = 0;
            for (int i = 0; i < count; i++) {
                Object service = serviceAt.invoke(serviceState, i);
                if (service == null || host.get(service) != process || started.getBoolean(service)
                        || foreground.getBoolean(service) || !(connections.get(service) instanceof ArrayMap<?, ?> buckets)
                        || buckets.isEmpty() || buckets.size() > MAX_COMPONENTS_TO_INSPECT) return false;
                for (int j = 0; j < buckets.size(); j++) {
                    if (!(buckets.valueAt(j) instanceof List<?> clients) || clients.isEmpty()
                            || clients.size() > MAX_COMPONENTS_TO_INSPECT - checked) return false;
                    for (Object connection : clients) {
                        if (connection == null || dead.getBoolean(connection)
                                || clientUid.getInt(connection) != ownerUid) return false;
                        checked++;
                    }
                }
            }
            return true;
        }

        private static Field field(Class<?> owner, String name, Class<?> type) {
            Field field = XposedHelpers.findField(owner, name);
            if (field.getType() != type || Modifier.isStatic(field.getModifiers()))
                throw new IllegalArgumentException(name);
            return field;
        }
    }

    private static Method accessor(Class<?> owner, String name, Class<?> result) {
        Method method = XposedHelpers.findMethodExact(owner, name);
        if (method.getReturnType() != result || Modifier.isStatic(method.getModifiers()))
            throw new IllegalArgumentException(name);
        return method;
    }
}
