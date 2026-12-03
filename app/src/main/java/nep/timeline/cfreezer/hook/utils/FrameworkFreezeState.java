package nep.timeline.cfreezer.hook.utils;

import android.content.pm.ProviderInfo;
import android.os.Build;
import android.util.SparseArray;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastWakeGate;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

/**
 * Mirrors verified cgroup freezes into AMS on platforms with a compatible thaw hand-off.
 * Kernel-based launch recovery and UID callbacks can operate independently of the process mirror.
 */
public final class FrameworkFreezeState {
    /** {@code CachedAppOptimizer.UID_FROZEN_STATE_FROZEN} / {@code ..._UNFROZEN}. */
    private static final int UID_FROZEN_STATE_FROZEN = 1;
    private static final int UID_FROZEN_STATE_UNFROZEN = 2;

    private static final int UNKNOWN = 0;
    private static final int AVAILABLE = 1;
    private static final int UNSUPPORTED = 2;

    private static final AtomicInteger PROCESS_FIELD = new AtomicInteger(UNKNOWN);
    private static final AtomicInteger UID_CALLBACKS = new AtomicInteger(UNKNOWN);
    private static volatile OptimizerFields optimizerFields;
    private static volatile OptimizerAccess optimizerAccess;
    private static volatile Map<Integer, String> unfreezeReasons = Map.of();
    private static final String OOM_FREEZE_REEVALUATION = "OOM 冻结状态复查";
    private static final String OOM_DIRECT_TARGET = "OOM 关联进程临时解冻";
    private record FreezeReevaluation(Method method, int reasonIndex, Class<?> policyOwner) {}
    private record OomScope(int reason, String source, String description, String origin, int passId,
                            String phase, Object reevaluatedProcess, Object dispatchTarget,
                            Map<Object, OplusKeepAliveAttribution.Adjustment> keepAliveAdjustments) {}
    private static final AtomicInteger NEXT_OOM_PASS = new AtomicInteger();
    private static final ThreadLocal<OomScope> OOM_SCOPE = new ThreadLocal<>();
    private static final ThreadLocal<LegacyOomPass> LEGACY_OOM_PASS = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> LEGACY_ACTIVITY_UPDATE = new ThreadLocal<>();
    private static final class LegacyOomPass {
        final String source;
        final String reason;
        final boolean activityTrim;
        Object process;

        LegacyOomPass(String source, String reason, boolean activityTrim) {
            this.source = source;
            this.reason = reason;
            this.activityTrim = activityTrim;
        }

        boolean matches(Object[] thawArguments) {
            if (process != null) return process == thawArguments[0];
            // The platform can inline apply into the full trim loop. This exact loop and the
            // optimizer's matching Activity reason still identify the process being reevaluated.
            return activityTrim && thawArguments.length == 2 && reason.equals(thawArguments[1]);
        }
    }
    private record LegacyVisibility(Field state, Method procState, Method foreground, Method relationship,
                                    Method adjustment, Method adjustmentType) {
        static LegacyVisibility resolve(Class<?> process) {
            Field state = XposedHelpers.findFieldIfExists(process, "mState");
            if (state == null || Modifier.isStatic(state.getModifiers())) return null;
            Class<?> type = state.getType();
            Method procState = ProcessImportanceFields.instanceAccessor(type, "getCurProcState", int.class);
            Method foreground = ProcessImportanceFields.instanceAccessor(type, "hasForegroundActivities", boolean.class);
            Method relationship = ProcessImportanceFields.instanceAccessor(type, "getAdjSource", Object.class);
            return procState == null || foreground == null || relationship == null
                    ? null : new LegacyVisibility(state, procState, foreground, relationship,
                            ProcessImportanceFields.instanceAccessor(type, "getCurAdj", int.class),
                            ProcessImportanceFields.instanceAccessor(type, "getAdjType", String.class));
        }

        boolean isUnrelatedBackground(Object process, String source) {
            try {
                Object record = state.get(process);
                return record != null && FrozenWakePolicy.maySkipUnrelatedOomReevaluation(source,
                        (int) procState.invoke(record), false, (boolean) foreground.invoke(record),
                        relationship.invoke(record) != null, false, false);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return false;
            }
        }
        boolean isIdleRetention(Object process) {
            if (adjustment == null || adjustmentType == null) return false;
            try {
                Object record = state.get(process);
                return record != null && !(boolean) foreground.invoke(record) && relationship.invoke(record) == null
                        && FrozenWakePolicy.isBackgroundRetentionPriority((int) procState.invoke(record),
                                (int) adjustment.invoke(record), (String) adjustmentType.invoke(record));
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return false;
            }
        }
    }

    private record LegacyNativeFreeze(Field optimizer, Field frozen) {
        static LegacyNativeFreeze resolve(Class<?> process, Method unfreeze) {
            if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT > 32
                    || !"unfreezeAppLSP".equals(unfreeze.getName()) || unfreeze.getParameterCount() != 1) return null;
            Field optimizer = XposedHelpers.findFieldIfExists(process, "mOptRecord");
            if (optimizer == null || Modifier.isStatic(optimizer.getModifiers())) return null;
            Field frozen = XposedHelpers.findFieldIfExists(optimizer.getType(), "mFrozen");
            return frozen != null && frozen.getType() == boolean.class && !Modifier.isStatic(frozen.getModifiers())
                    ? new LegacyNativeFreeze(optimizer, frozen) : null;
        }

        boolean isClear(Object process) {
            try {
                Object record = optimizer.get(process);
                return record != null && !frozen.getBoolean(record);
            } catch (IllegalAccessException | RuntimeException unavailable) {
                return false;
            }
        }
    }

    private record LegacyOomAttribution(BroadcastReceiverState.ActivityReader receivers, LegacyVisibility visibility) {}
    private static final ThreadLocal<Object> PROVIDER_REMOVAL = new ThreadLocal<>();
    private static volatile ProcessImportanceFields processImportance;
    private static volatile BroadcastReceiverState.ActivityReader receiverCount;
    private static volatile ProviderRemovalFields providerRemovalFields;
    private static volatile ProcessExitAttribution processExitAttribution;
    private static volatile OplusKeepAliveAttribution oplusKeepAlive;

    private record ProcessImportance(int procState, int adj, boolean shouldNotFreeze, boolean exempt,
                                     boolean pending, boolean cpuTime, boolean implicitRetentionOnly) {
        boolean maySkip(String source) {
            return FrozenWakePolicy.maySkipBackgroundOomWake(source, procState, adj, isProtected());
        }

        boolean isProtected() {
            return shouldNotFreeze || exempt || pending || cpuTime;
        }

    }

    private record ProviderRemovalFields(Field client, Field provider, Field info, Field process,
                                         Field clientPid, Field processName, Field uid) {
        boolean matchesTarget(Object connection, Object target) {
            if (connection == null || process == null) return false;
            try {
                Object record = provider.get(connection);
                return record != null && process.get(record) == target;
            } catch (IllegalAccessException | RuntimeException unavailable) {
                return false;
            }
        }

        boolean isUnrelatedTo(Object connection, Object target) {
            if (connection == null || uid == null || process == null) return false;
            try {
                Object record = provider.get(connection);
                Object owner = record == null ? null : process.get(record);
                Object caller = client.get(connection);
                int targetUid = uid.getInt(target);
                int ownerUid = ownerUid(record, owner);
                int callerUid = caller == null ? -1 : uid.getInt(caller);
                return ownerUid > 0 && callerUid > 0 && ownerUid != targetUid && callerUid != targetUid;
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return false;
            }
        }

        private int ownerUid(Object record, Object owner) throws IllegalAccessException {
            if (uid == null || record == null) return -1;
            if (owner != null) return uid.getInt(owner);
            ProviderInfo declared = (ProviderInfo) info.get(record);
            // Removal can clear the host record before the OOM pass. Multiprocess providers
            // may execute under the client's UID, so only a single declared owner is usable.
            return declared == null || declared.multiprocess || declared.applicationInfo == null
                    ? -1 : declared.applicationInfo.uid;
        }

        String describe(Object connection) {
            if (connection == null) return " providerRelease=未捕获";
            try {
                Object caller = client.get(connection);
                Object record = provider.get(connection);
                ProviderInfo providerInfo = record == null ? null : (ProviderInfo) info.get(record);
                return " provider=" + (providerInfo == null ? "?" : providerInfo.authority)
                        + " providerOwnerUid=" + ownerUid(record, record == null ? null : process.get(record))
                        + " providerClientPid=" + (caller == null ? -1 : clientPid.getInt(caller))
                        + " providerClientUid=" + (uid == null || caller == null ? -1 : uid.getInt(caller))
                        + " providerClient=" + (caller == null ? "?" : processName.get(caller));
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return " providerRelease=字段读取失败";
            }
        }
    }

    private record RetentionSignals(String adjType, int schedGroup, boolean foregroundActivities, boolean hasAdjSource) {
        boolean unboundBackground() {
            // AOSP ProcessList.SCHED_GROUP_BACKGROUND.
            return schedGroup == 0 && !foregroundActivities && !hasAdjSource;
        }
    }

    private record ProcessImportanceFields(Field state, Method procState, Method adjustment, Method freezeAllowed,
                                           Method shouldNotFreeze, Method shouldNotFreezeReason,
                                           Method freezeExempt, Method pendingFreeze,
                                           Method capability, int cpuCapability, int implicitCpuCapability,
                                           Method cpuReasons, Method implicitCpuReasons, Method maxAdjustment,
                                           Method adjType, Method adjSource, Method schedulingGroup, Method foregroundActivities) {
        static ProcessImportanceFields resolve(Class<?> process, FreezeReevaluation reevaluation, OptimizerFields optimizer) {
            if (optimizer.processOptimizer() == null)
                return null;
            Class<?> processParameter = reevaluation.method().getParameterTypes()[0];
            boolean controller = reevaluation.policyOwner() != null;
            Field state = controller ? null : XposedHelpers.findFieldIfExists(process, "mState");
            if (!controller && state == null)
                return null;
            Class<?> stateType = controller ? processParameter : state.getType();
            Class<?> optimizerType = optimizer.processOptimizer().getType();
            Method procState = instanceAccessor(stateType, "getCurProcState", int.class);
            Method adjustment = instanceAccessor(stateType, "getCurAdj", int.class);
            Method freezeAllowed = controller ? XposedHelpers.findMethodExactIfExists(
                    reevaluation.policyOwner(), "getFreezePolicy", processParameter) : null;
            Method protectedFromFreeze = controller ? null : instanceAccessor(optimizerType, "shouldNotFreeze", boolean.class);
            Method exempt = controller ? null : instanceAccessor(optimizerType, "isFreezeExempt", boolean.class);
            Method pending = instanceAccessor(optimizerType, "isPendingFreeze", boolean.class);
            boolean freezeProtectionAvailable = controller
                    ? freezeAllowed != null && freezeAllowed.getReturnType() == boolean.class
                          && Modifier.isStatic(freezeAllowed.getModifiers())
                    : protectedFromFreeze != null && exempt != null;
            int cpuCapability = frameworkCapability("PROCESS_CAPABILITY_CPU_TIME");
            int implicitCpuCapability = controller
                    ? frameworkCapability("PROCESS_CAPABILITY_IMPLICIT_CPU_TIME") : 0;
            Method capability = instanceAccessor(stateType, "getCurCapability", int.class);
            return procState == null || adjustment == null || !freezeProtectionAvailable
                    || pending == null || (cpuCapability != 0 && capability == null) ? null
                    : new ProcessImportanceFields(state, procState, adjustment, freezeAllowed, protectedFromFreeze,
                            controller ? null : instanceAccessor(optimizerType, "shouldNotFreezeReason", int.class),
                            exempt, pending, capability, cpuCapability, implicitCpuCapability,
                            controller ? instanceAccessor(stateType, "getCurCpuTimeReasons", int.class) : null,
                            controller ? instanceAccessor(stateType, "getCurImplicitCpuTimeReasons", int.class) : null,
                            controller ? instanceAccessor(stateType, "getMaxAdj", int.class) : null,
                            instanceAccessor(stateType, "getAdjType", String.class),
                            instanceAccessor(stateType, "getAdjSource", Object.class),
                            instanceAccessor(stateType, "getCurrentSchedulingGroup", int.class),
                            instanceAccessor(stateType, controller ? "getHasForegroundActivities"
                                    : "hasForegroundActivities", boolean.class));
        }

        private static int frameworkCapability(String name) {
            Field field = XposedHelpers.findFieldIfExists(android.app.ActivityManager.class, name);
            return field == null || field.getType() != int.class || !Modifier.isStatic(field.getModifiers()) ? 0
                    : XposedHelpers.getStaticIntField(android.app.ActivityManager.class, name);
        }

        private static Method instanceAccessor(Class<?> owner, String name, Class<?> result) {
            Method method = XposedHelpers.findMethodExactIfExists(owner, name);
            return method != null && method.getReturnType() == result && !Modifier.isStatic(method.getModifiers())
                    ? method : null;
        }

        ProcessImportance read(Object record, Object optimizer) {
            try {
                Object stateRecord = state == null ? record : state.get(record);
                if (stateRecord == null || optimizer == null)
                    return null;
                boolean protectedFromFreeze = freezeAllowed != null
                        ? !(boolean) freezeAllowed.invoke(null, stateRecord) : (boolean) shouldNotFreeze.invoke(optimizer);
                int stateValue = (int) procState.invoke(stateRecord);
                int adj = (int) adjustment.invoke(stateRecord);
                int capabilities = capability == null ? 0 : (int) capability.invoke(stateRecord);
                boolean implicitRetentionOnly = protectedFromFreeze && implicitCpuCapability != 0
                        && capabilities == implicitCpuCapability && cpuReasons != null && implicitCpuReasons != null
                        && maxAdjustment != null && FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(stateValue, adj,
                                (int) maxAdjustment.invoke(stateRecord), (int) cpuReasons.invoke(stateRecord),
                                (int) implicitCpuReasons.invoke(stateRecord));
                return new ProcessImportance(
                        stateValue, adj,
                        protectedFromFreeze, freezeExempt != null && (boolean) freezeExempt.invoke(optimizer),
                        (boolean) pendingFreeze.invoke(optimizer),
                        (capabilities & cpuCapability) != 0, implicitRetentionOnly);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return null;
            }
        }

        RetentionSignals readRetention(Object record) {
            if (adjType == null || adjSource == null || schedulingGroup == null || foregroundActivities == null)
                return null;
            try {
                Object stateRecord = state == null ? record : state.get(record);
                if (stateRecord == null) return null;
                return new RetentionSignals((String) adjType.invoke(stateRecord),
                        (int) schedulingGroup.invoke(stateRecord), (boolean) foregroundActivities.invoke(stateRecord),
                        adjSource.invoke(stateRecord) != null);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return null;
            }
        }

        String describeProtection(Object record, Object optimizer) {
            try {
                Object stateRecord = state == null ? record : state.get(record);
                return " 系统冻结保护原因="
                        + (shouldNotFreezeReason == null ? "不可读" : shouldNotFreezeReason.invoke(optimizer))
                        + (stateRecord == null || adjType == null ? "" : " 原优先级来源=" + adjType.invoke(stateRecord));
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return " 系统冻结保护原因=读取失败";
            }
        }
    }
    // Guarded by CachedAppOptimizer.mFreezerLock, the same lock as native unfreeze.
    private record OptimizerMirror(WeakReference<AppRecord> app, int generation) {}
    private static final WeakHashMap<Object, OptimizerMirror> OPTIMIZER_MIRRORS = new WeakHashMap<>();

    private record OptimizerFields(Field processOptimizer, Field frozen, Field pid, Field lock, Field nativeProcesses) {
        Object processState(Object process) throws IllegalAccessException {
            return processOptimizer == null ? process : processOptimizer.get(process);
        }

        String path() {
            return processOptimizer == null ? "ProcessRecord.mFrozen" : "mOptRecord.mFrozen";
        }
    }

    private record OptimizerAccess(Object lock, SparseArray<?> nativeProcesses) {
    }

    private FrameworkFreezeState() {
    }

    public static void installProcessMirror(ClassLoader classLoader) {
        try {
            Class<?> processClass = XposedHelpers.findClass("com.android.server.am.ProcessRecord", classLoader);
            ProcessExitCallbacks.install(classLoader, processClass);
            Class<?> optimizer = XposedHelpers.findClass("com.android.server.am.CachedAppOptimizer", classLoader);
            try {
                unfreezeReasons = readUnfreezeReasons(classLoader, optimizer);
            } catch (RuntimeException | LinkageError ignored) {
                // Wake attribution is optional. A ROM that hides constants can still thaw.
            }
            Field processOptimizer = XposedHelpers.findFieldIfExists(processClass, "mOptRecord");
            Field frozen = processOptimizer == null ? null
                    : XposedHelpers.findFieldIfExists(processOptimizer.getType(), "mFrozen");
            if (frozen == null) {
                processOptimizer = null;
                frozen = XposedHelpers.findField(processClass, "mFrozen");
            }
            OptimizerFields fields = new OptimizerFields(processOptimizer,
                    frozen,
                    java.util.Objects.requireNonNull(ProcessPidField.resolve(processClass), "pid / mPid"),
                    XposedHelpers.findField(optimizer, "mFreezerLock"),
                    XposedHelpers.findField(optimizer, "mFrozenProcesses"));
            Method unfreeze = XposedHelpers.findMethodExactIfExists(
                    optimizer, "unfreezeAppInternalLSP", processClass, int.class, boolean.class);
            if (unfreeze == null) {
                unfreeze = XposedHelpers.findMethodExactIfExists(
                        optimizer, "unfreezeAppInternalLSP", processClass, int.class);
            }
            if (unfreeze == null) {
                unfreeze = XposedHelpers.findMethodExact(
                        optimizer, "unfreezeAppInternalLSP", processClass);
            }
            Class<?> unfreezeReturn = unfreeze.getReturnType();
            Field shadowUid = NativeThawShadow.optimizerUidField(unfreeze, processClass);
            XposedBridge.hookMethod(unfreeze, new AbstractMethodHook() {
                private static final String SHADOW = "cf.optimizerThawShadow";

                @Override
                protected void beforeMethod(MethodHookParam param) throws Throwable {
                    int reason = param.args.length > 1 ? (int) param.args[1] : -1;
                    boolean force = param.args.length > 2 && Boolean.TRUE.equals(param.args[2]);
                    boolean canSkip = !force && (unfreezeReturn == boolean.class || unfreezeReturn == void.class);
                    NativeThawShadow.Attempt observed = null;
                    if (shadowUid != null && param.args[0] != null) {
                        try {
                            Object process = param.args[0];
                            int pid = fields.pid.getInt(process);
                            Object lock = fields.lock.get(param.thisObject);
                            boolean platformOwned = lock != null && Thread.holdsLock(lock)
                                    && ((SparseArray<?>) fields.nativeProcesses.get(param.thisObject)).get(pid) == process;
                            observed = NativeThawShadow.optimizerAttempt(shadowUid.getInt(process), pid, reason, force,
                                    fields.frozen.getBoolean(fields.processState(process)), platformOwned);
                            if (observed != null) param.setObjectExtra(SHADOW, observed);
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                            // Diagnostics never stand in the way of the existing AMS hook.
                        }
                    }
                    if (handOffOptimizerThaw(param.thisObject, param.args[0], fields, reason, canSkip, observed)) {
                        if (observed != null) observed.existingSkip = true;
                        param.setResult(unfreezeReturn == boolean.class ? Boolean.FALSE : null);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!(param.getObjectExtra(SHADOW) instanceof NativeThawShadow.Attempt observed)) return;
                    String nativeAfter = "unknown";
                    try {
                        nativeAfter = fields.frozen.getBoolean(fields.processState(param.args[0])) ? "frozen" : "unfrozen";
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                        // The method return and observation ID are still recorded.
                    }
                    observed.finish(param, nativeAfter);
                }
            });
            Log.i("NATIVE_THAW_SHADOW entry=optimizer_internal status="
                    + (shadowUid != null ? "installed" : "signature_missing"));
            optimizerFields = fields;
            installOomAttribution(classLoader, processClass, optimizer, fields);
            Log.i("AMS 冻结状态同步 -> 已接入 " + fields.path() + " SDK=" + Build.VERSION.SDK_INT
                    + " 解冻钩子=" + unfreeze.getName() + " 参数数=" + unfreeze.getParameterCount());
        } catch (Throwable throwable) {
            Log.i("NATIVE_THAW_SHADOW entry=optimizer_internal status=unavailable");
            noteUnavailable(PROCESS_FIELD, "AMS 进程冻结位 / 解冻钩子 SDK=" + Build.VERSION.SDK_INT, throwable);
            installThawObserver(classLoader);
        }
    }

    /** Observe legacy requests without claiming platform freezer ownership or changing Binder state. */
    private static void installThawObserver(ClassLoader loader) {
        try {
            Class<?> optimizer = XposedHelpers.findClass("com.android.server.am.CachedAppOptimizer", loader);
            Class<?> record = XposedHelpers.findClass("com.android.server.am.ProcessRecord", loader);
            Method method = legacyThawMethod(optimizer, record);
            if (method != null) {
                var legacyOom = installLegacyOomScope(loader, record);
                var nativeFreeze = legacyOom == null || legacyOom.visibility() == null
                        ? null : LegacyNativeFreeze.resolve(record, method);
                var unbindTrace = LegacyServiceUnbindTrace.install(loader, record, method);
                XposedBridge.hookMethod(method, new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        if (nativeFreeze != null && !FrozenUidIndex.isEmpty() && nativeFreeze.isClear(param.args[0]))
                            param.setObjectExtra("cfrLegacyNativeNotFrozen", Boolean.TRUE);
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.hasThrowable()) return;
                        ProcessRecord process = nep.timeline.cfreezer.hook.services.ProcessService.getProcessRecord(param.args[0]);
                        if (process == null || !process.isFrozen()) return;
                        AppRecord app = process.getAppRecord();
                        int pid = process.getPid();
                        if (app == null || !app.isFrozen() || pid <= 0) return;
                        int generation = app.freezeGeneration();
                        String trigger = "旧版 AMS 解冻入口";
                        var pass = LEGACY_OOM_PASS.get();
                        if (legacyOom != null && pass != null && pass.matches(param.args)) {
                            boolean processEnd = "PROCESS_END".equals(pass.source);
                            String label = switch (pass.source) {
                                case "PROCESS_END" -> "进程退出";
                                case "ACTIVITY" -> "任务栈";
                                default -> "可见性";
                            };
                            trigger = "旧版 AMS " + label + "复查 oomReason=" + pass.source
                                    + " oomReasonRaw=" + pass.reason + " oomPhase=全量"
                                    + (pass.activityTrim ? " oomScope=updateAndTrimProcessLSP" : "");
                            if ((processEnd || legacyOom.visibility() != null
                                    && legacyOom.visibility().isUnrelatedBackground(pass.process, pass.source))
                                    && skipLegacyOomHandoff(app, legacyOom.receivers(), pid, generation,
                                            trigger, pass.source)) return;
                        } else if (nativeFreeze != null
                                && Boolean.TRUE.equals(param.getObjectExtra("cfrLegacyNativeNotFrozen"))
                                && legacyOom.visibility().isIdleRetention(param.args[0])) {
                            trigger = "旧版 AMS 本地冻结复查 nativeFrozenBefore=false";
                            if (skipLegacyOomHandoff(app, legacyOom.receivers(), pid, generation,
                                    trigger, "IDLE_RETENTION")) return;
                        }
                        if (process.claimFrameworkWake(generation)) {
                            String reasonFields = unbindTrace == null ? null : unbindTrace.reasonFields(param.args[0]);
                            noteWake(app, pid, reasonFields == null ? describeUnfreezeReason(-1) : reasonFields,
                                    trigger, false);
                            CFreezerHandler.sendFrameworkRecoveryMessage(app, generation, pid, -1, trigger,
                                    reasonFields);
                        }
                    }
                });
                Log.i("AMS 解冻请求观察 -> " + method.toGenericString() + "，使用本地账本 原生冻结位="
                        + (nativeFreeze != null));
                return;
            }
            Log.w("AMS 解冻观察入口缺失，使用启动与前台事件恢复");
        } catch (Throwable failure) {
            Log.w("AMS 解冻观察降级 SDK=" + Build.VERSION.SDK_INT, failure);
        }
    }

    private static boolean skipLegacyOomHandoff(AppRecord app, BroadcastReceiverState.ActivityReader counts,
                                                 int pid, int generation, String trigger, String oomSource) {
        if (!FrozenWakePolicy.canSkipBackgroundWake(app) || FrozenWakePolicy.authorizedFrameworkTarget(app))
            return false;
        int receivers = activeReceivers(app, counts);
        boolean activeService = receivers == 0
                && nep.timeline.cfreezer.hook.services.CFreezerService.hasExecutingService(app);
        boolean processEnd = "PROCESS_END".equals(oomSource);
        boolean dependency = ProcessExitAttribution.hasProvenDependency(app);
        if (AmsWakeAuthorization.decide(true, true, true, false, receivers, activeService, dependency)
                != AmsWakeAuthorization.Decision.KEEP_FROZEN) return false;
        String exitContext = processEnd ? " exitingUid=" + ProcessExitAttribution.exitingUid() : "";
        var source = switch (oomSource) {
            case "PROCESS_END" -> FrozenUidIndex.WakeSource.AMS_SKIPPED;
            case "ACTIVITY" -> FrozenUidIndex.WakeSource.AMS_LEGACY_ACTIVITY_SKIPPED;
            case "IDLE_RETENTION" -> FrozenUidIndex.WakeSource.AMS_LEGACY_IDLE_SKIPPED;
            default -> FrozenUidIndex.WakeSource.AMS_LEGACY_VISIBILITY_SKIPPED;
        };
        String observation = FrozenUidIndex.noteWake(app.getUid(), app.getPackageName(), generation,
                source, trigger);
        if (observation != null) {
            Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                    + " 处理=跳过 AMS 解冻 原因=逐UID复查无实际工作授权"
                    + " wakeId=" + app.getUid() + "/" + generation + " pid=" + pid
                    + exitContext + " 触发=" + trigger));
        }
        return true;
    }

    private static LegacyOomAttribution installLegacyOomScope(ClassLoader loader, Class<?> process) {
        try {
            Class<?> adjuster = XposedHelpers.findClass("com.android.server.am.OomAdjuster", loader);
            Method full = exactInstanceVoid(adjuster, "performUpdateOomAdjLSP", String.class);
            Method apply = legacyOomApplyMethod(adjuster, process);
            var receivers = BroadcastReceiverState.ActivityReader.resolve(process);
            if (full == null || apply == null || receivers == null) return null;
            boolean applyHasReason = apply.getParameterCount() == 5;
            Class<?> ams = XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader);
            Field pid = XposedHelpers.findFieldIfExists(process, "mPid");
            var exits = pid == null ? null : ProcessExitAttribution.install(loader, ams, process, pid);
            LegacyVisibility visibility = LegacyVisibility.resolve(process);
            Class<?> localService = XposedHelpers.findClassIfExists(
                    "com.android.server.am.ActivityManagerService$LocalService", loader);
            Method activityUpdate = exactInstanceVoid(localService, "updateOomAdj");
            if (visibility != null && activityUpdate != null) traceLegacyActivityUpdate(activityUpdate);
            traceLegacyOomPass(full, 0, false);
            Method activityTrim = null;
            if (applyHasReason && visibility != null) {
                Class<?> activeUids = XposedHelpers.findClassIfExists("com.android.server.am.ActiveUids", loader);
                if (activeUids != null) {
                    activityTrim = XposedHelpers.findMethodExactIfExists(adjuster, "updateAndTrimProcessLSP",
                            long.class, long.class, long.class, activeUids, String.class);
                    if (activityTrim != null && (activityTrim.getReturnType() != boolean.class
                            || Modifier.isStatic(activityTrim.getModifiers()))) activityTrim = null;
                }
                if (activityTrim != null) traceLegacyOomPass(activityTrim, 4, true);
            }
            // ART can inline the freeze recheck into apply. Capture the exact process in that full pass.
            XposedBridge.hookMethod(apply, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    var pass = LEGACY_OOM_PASS.get();
                    if (pass == null) return;
                    param.setObjectExtra("cfrLegacyOomPass", pass);
                    param.setObjectExtra("cfrLegacyOomTarget", pass.process);
                    boolean samePass = Boolean.TRUE.equals(param.args[1])
                            && (!applyHasReason || pass.reason.equals(param.args[4]));
                    pass.process = samePass ? param.args[0] : null;
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.getObjectExtra("cfrLegacyOomPass") instanceof LegacyOomPass pass)
                        pass.process = param.getObjectExtra("cfrLegacyOomTarget");
                }
            });
            Log.i("AMS 旧版复查归因 -> SDK=" + Build.VERSION.SDK_INT
                    + " 应用签名=" + apply.toGenericString()
                    + " 全量=true 活动广播计数=true 退出依赖=" + (exits != null)
                    + " 可见性信号=" + (visibility != null)
                    + " 任务栈=" + (visibility != null && activityUpdate != null)
                    + " ActivityTrim=" + (activityTrim == null ? "unavailable" : activityTrim.toGenericString()));
            return new LegacyOomAttribution(receivers, visibility);
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("AMS 旧版复查归因降级 -> SDK=" + Build.VERSION.SDK_INT);
            return null;
        }
    }

    private static void traceLegacyOomPass(Method method, int reasonIndex, boolean activityTrim) {
        XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                var previous = LEGACY_OOM_PASS.get();
                String reason = (String) param.args[reasonIndex];
                String source = AmsWakeAuthorization.legacyFullPassSource(reason,
                        !activityTrim && Boolean.TRUE.equals(LEGACY_ACTIVITY_UPDATE.get()));
                if (activityTrim && !"ACTIVITY".equals(source)) return;
                boolean scoped = source != null && !FrozenUidIndex.isEmpty();
                if (previous == null && !scoped) return;
                param.setObjectExtra("cfrLegacyOomEntered", Boolean.TRUE);
                param.setObjectExtra("cfrLegacyOomPrevious", previous);
                if (scoped) LEGACY_OOM_PASS.set(new LegacyOomPass(source, reason, activityTrim));
                else LEGACY_OOM_PASS.remove();
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra("cfrLegacyOomEntered") == null) return;
                if (param.getObjectExtra("cfrLegacyOomPrevious") instanceof LegacyOomPass previous)
                    LEGACY_OOM_PASS.set(previous);
                else LEGACY_OOM_PASS.remove();
            }
        });
    }

    static Method legacyOomApplyMethod(Class<?> adjuster, Class<?> process) {
        for (Class<?>[] parameters : new Class<?>[][]{
                {process, boolean.class, long.class, long.class, String.class},
                {process, boolean.class, long.class, long.class}}) {
            try {
                Method method = adjuster.getDeclaredMethod("applyOomAdjLSP", parameters);
                if (method.getReturnType() == boolean.class && !Modifier.isStatic(method.getModifiers()))
                    return method;
            } catch (NoSuchMethodException ignored) {
                // Android 12/12L do not pass the raw OOM reason to apply.
            }
        }
        return null;
    }

    private static void traceLegacyActivityUpdate(Method method) {
        // The legacy no-argument ATM handoff reports the generic OOM reason.
        XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                param.setObjectExtra("cfrLegacyActivityPrevious", LEGACY_ACTIVITY_UPDATE.get());
                LEGACY_ACTIVITY_UPDATE.set(Boolean.TRUE);
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(param.getObjectExtra("cfrLegacyActivityPrevious")))
                    LEGACY_ACTIVITY_UPDATE.set(Boolean.TRUE);
                else LEGACY_ACTIVITY_UPDATE.remove();
            }
        });
    }

    static Method legacyThawMethod(Class<?> optimizer, Class<?> process) {
        for (String name : new String[]{"unfreezeAppLSP", "unfreezeAppLocked"}) {
            for (Class<?>[] parameters : new Class<?>[][]{{process}, {process, String.class}}) {
                try {
                    Method method = optimizer.getDeclaredMethod(name, parameters);
                    if (method.getReturnType() == void.class && !Modifier.isStatic(method.getModifiers()))
                        return method;
                } catch (NoSuchMethodException ignored) {
                    // Older images differ in both the name and the reason parameter.
                }
            }
        }
        return null;
    }

    private static boolean handOffOptimizerThaw(Object optimizer, Object systemRecord, OptimizerFields fields,
                                                 int reason, boolean canSkip, NativeThawShadow.Attempt observed)
            throws IllegalAccessException {
        if (systemRecord == null)
            return false;
        synchronized (fields.lock.get(optimizer)) {
            OptimizerMirror mirror = OPTIMIZER_MIRRORS.get(systemRecord);
            if (mirror == null)
                return false;
            int pid = fields.pid.getInt(systemRecord);
            SparseArray<?> nativeProcesses = (SparseArray<?>) fields.nativeProcesses.get(optimizer);
            if (nativeProcesses.get(pid) == systemRecord) {
                OPTIMIZER_MIRRORS.remove(systemRecord);
                return false;
            }
            AppRecord app = mirror.app().get();
            // A recovery advances the generation before its cgroup writes and mirror cleanup.
            // An optimizer callback in that interval must not claim a new freeze from this mirror.
            if (app == null) return false;
            int currentGeneration = app.freezeGeneration();
            if (mirror.generation() != currentGeneration) {
                if (observed != null)
                    observed.noteMirrorGenerationAdvanced(mirror.generation(), currentGeneration);
                return false;
            }
            OomScope scope = OOM_SCOPE.get();
            String source = unfreezeReasons.get(reason);
            boolean sameTarget = scope != null && scope.reevaluatedProcess() == systemRecord;
            Object dispatchTarget = scope == null ? null : scope.dispatchTarget();
            boolean batch = scope != null && ("全量".equals(scope.phase()) || "批量".equals(scope.phase()));
            boolean passiveStopReason = source == null || "UNKNOWN".equals(source) || "STOP_SERVICE".equals(source);
            int emptyServiceExitUid = passiveStopReason && scope != null
                    ? EmptyServiceExitTrace.verifiedExitUid(app.getUid(), scope.source(), "批量".equals(scope.phase())) : -1;
            boolean reevaluation = emptyServiceExitUid >= 0 || AmsWakeAuthorization.matchesReevaluation(
                    source, scope == null ? null : scope.source(), sameTarget || batch || dispatchTarget != null);
            boolean receiverPreflight = canSkip && "START_RECEIVER".equals(source) && BroadcastWakeGate.inRunningList();
            // Only expand enforcement inside the exact per-process OOM callback. An outer
            // Activity pass alone can also surround unrelated Provider and Service requests.
            boolean autostartCandidate = !reevaluation && canSkip && scope != null
                    && dispatchTarget == null && GlobalConfigs.blockBackgroundAutostart()
                    && AmsWakeAuthorization.isAutostartVisibilityReevaluation(source, scope.source(), sameTarget && batch);
            boolean ownsFreeze = (reevaluation || receiverPreflight || autostartCandidate)
                    && FrozenWakePolicy.ownsFrameworkFreeze(app);
            if (receiverPreflight && ownsFreeze && BroadcastWakeGate.keepFrozen(systemRecord, app, pid, reason))
                return true;
            boolean ownsUid = (reevaluation || autostartCandidate) && ownsFreeze;
            boolean authorized = ownsUid && FrozenWakePolicy.authorizedFrameworkTarget(app);
            boolean receiverTarget = ownsUid && dispatchTarget != null
                    && AmsWakeAuthorization.isDirectReceiverTarget(source,
                            appUidForDispatch(dispatchTarget), app.getUid());
            int activeReceivers = ownsUid && !authorized ? activeReceivers(app) : -1;
            boolean activeService = reevaluation && ownsUid && !authorized && activeReceivers <= 0
                    && nep.timeline.cfreezer.hook.services.CFreezerService.hasExecutingService(app);
            boolean processEnd = "PROCESS_END".equals(source)
                    || (reevaluation && "PROCESS_END".equals(scope.source()));
            int exitingUid = processEnd ? ProcessExitAttribution.exitingUid() : -1;
            boolean dependency = ownsUid && processEnd && ProcessExitAttribution.hasProvenDependency(app);
            boolean autostartSkip = autostartCandidate && ownsUid && !authorized && activeReceivers == 0
                    && FrozenWakePolicy.canSkipBackgroundWake(app)
                    && isCachedVisibilityRecheck(app, systemRecord, fields.processState(systemRecord), scope.source());
            var decision = AmsWakeAuthorization.decide(reevaluation || autostartSkip, canSkip,
                    ownsUid, authorized || receiverTarget,
                    activeReceivers, activeService, dependency);
            if (decision == AmsWakeAuthorization.Decision.KEEP_FROZEN) {
                String trigger = scope.description() + oomPassFields(scope);
                if (noteWake(app, pid, reason, trigger, true) || processEnd || emptyServiceExitUid >= 0
                        || autostartSkip) {
                    int generation = app.freezeGeneration();
                    String signals = reevaluationSignals(systemRecord, fields.processState(systemRecord), source);
                    Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                            + " 处理=跳过 AMS 解冻 原因=" + (autostartSkip
                            ? "拦截后台自启：已确认缓存进程界面复查无授权" : "逐UID复查无实际工作授权")
                            + " " + describeUnfreezeReason(reason)
                            + " wakeId=" + app.getUid() + "/" + generation + " pid=" + pid
                            + (processEnd ? " exitingUid=" + exitingUid : "")
                            + (emptyServiceExitUid >= 0
                                    ? " serviceCleanup=empty_exit exitingUid=" + emptyServiceExitUid : "")
                            + " 触发=" + trigger + signals));
                }
                return true;
            }
            if (decision == AmsWakeAuthorization.Decision.PLATFORM_ONLY
                    || (AmsWakeAuthorization.requiresVerifiedScope(source) && !reevaluation)) {
                if (app != null && noteWake(app, pid, reason, visibilityTrigger(reason), true)) {
                    Handlers.log.post(() -> Log.i("AMS 复查交回系统 -> " + app.getPackageNameWithUser()
                            + " " + describeUnfreezeReason(reason) + " pid=" + pid
                            + (processEnd ? " exitingUid=" + exitingUid : "")
                            + " 原因=" + (!reevaluation ? "复查作用域未确认" : !ownsUid ? "冻结归属未确认"
                            : !canSkip ? "原生调用契约要求运行" : "活动接收者不可读")
                            + (scope == null ? "" : oomPassFields(scope))));
                }
                return false;
            }

            // Keep native pending-freeze and UID cleanup. CFreezer's cgroup-only mirror
            // does not have a matching native Binder freeze to undo.
            fields.frozen.setBoolean(fields.processState(systemRecord), false);
            OPTIMIZER_MIRRORS.remove(systemRecord);
            if (app != null) {
                String basis = decision != AmsWakeAuthorization.Decision.RECOVER_TARGET ? ""
                        : authorized ? " 逐UID授权=前台、启动或受保护任务"
                        : receiverTarget || activeReceivers > 0 ? " 逐UID授权=实际广播接收者"
                        : activeService ? " 逐UID授权=服务回调执行中" : " 逐UID授权=已确认退出依赖";
                String trigger = visibilityTrigger(reason) + (reevaluation || sameTarget ? oomPassFields(scope) : "") + basis;
                noteWake(app, pid, reason, trigger, false);
                int generation = mirror.generation();
                var authorization = UnfreezeTicket.scoped(app.getUid(), generation);
                if (authorization == null && receiverPreflight && ownsFreeze)
                    authorization = BroadcastWakeGate.receiverAuthorization(app, generation);
                if (authorization == null && generation == app.freezeGeneration()
                        && decision == AmsWakeAuthorization.Decision.RECOVER_TARGET) {
                    var proven = dependency ? UnfreezeTicket.Authorization.VERIFIED_EXIT_DEPENDENCY
                            : authorized && app.getAppState().isVisible() ? UnfreezeTicket.Authorization.VISIBLE_WINDOW
                            : authorized && FrozenWakePolicy.hasDynamicExemption(app) ? UnfreezeTicket.Authorization.ACTIVE_TASK
                            : null;
                    authorization = UnfreezeTicket.authorize(app, proven);
                }
                UnfreezeTicket ticket = CFreezerHandler.sendFrameworkRecoveryMessage(
                        app, generation, pid, reason, trigger, null, authorization);
                if (observed != null) observed.handoff = ticket;
                Handlers.log.post(() -> Log.d("AMS 解冻转交 -> " + app.getPackageNameWithUser()
                        + " pid=" + pid + " " + describeUnfreezeReason(reason) + " 触发=" + trigger));
            }
            return false;
        }
    }

    private static boolean isCachedVisibilityRecheck(AppRecord app, Object process, Object optimizerState, String source) {
        var importance = processImportance;
        if (importance == null) return false;
        var state = importance.read(process, optimizerState);
        var retention = importance.readRetention(process);
        if (state == null || retention == null || !state.maySkip(source) || !retention.unboundBackground()) return false;
        for (var tracked : app.getProcessRecords()) {
            // Unknown execution state cannot establish that the entire target UID is idle.
            if (ServiceExecutionState.activeCount(tracked.getSystemInstance()) != 0) return false;
        }
        return true;
    }

    private static int activeReceivers(AppRecord app) {
        return activeReceivers(app, receiverCount);
    }

    private static int activeReceivers(AppRecord app, BroadcastReceiverState.ActivityReader counts) {
        if (counts == null) return -1;
        boolean unknown = false;
        for (var process : app.getProcessRecords()) {
            int count = counts.read(process.getSystemInstance());
            if (count > 0) return count;
            unknown |= count < 0;
        }
        return unknown ? -1 : 0;
    }

    private static int appUidForDispatch(Object systemRecord) {
        var record = nep.timeline.cfreezer.hook.services.ProcessService.getProcessRecord(systemRecord);
        AppRecord app = record == null ? null : record.getAppRecord();
        if (app != null) return app.getUid();
        Object uid = BroadcastReceiverTarget.readField(systemRecord, "uid");
        return uid instanceof Integer value ? value : -1;
    }

    private static String reevaluationSignals(Object process, Object optimizerState, String source) {
        var importance = processImportance;
        if (importance == null) return "";
        var state = importance.read(process, optimizerState);
        var retention = importance.readRetention(process);
        Object connection = "REMOVE_PROVIDER".equals(source) ? PROVIDER_REMOVAL.get() : null;
        var provider = providerRemovalFields;
        OomScope scope = OOM_SCOPE.get();
        var adjustment = scope == null || scope.keepAliveAdjustments() == null ? null
                : scope.keepAliveAdjustments().get(process);
        return " 进程状态=" + state + " 保留状态=" + retention
                + (adjustment == null ? "" : " ColorOS保活原优先级=" + adjustment.from())
                + (connection == null || provider == null ? "" : provider.describe(connection));
    }

    private static boolean noteWake(AppRecord app, int pid, int reason, String trigger, boolean skipped) {
        return noteWake(app, pid, describeUnfreezeReason(reason), trigger, skipped);
    }

    private static boolean noteWake(AppRecord app, int pid, String reasonFields, String trigger, boolean skipped) {
        int generation = app.freezeGeneration();
        String observation = FrozenUidIndex.noteWake(app.getUid(), app.getPackageName(), generation,
                skipped ? FrozenUidIndex.WakeSource.AMS_SKIPPED : FrozenUidIndex.WakeSource.AMS,
                reasonFields + " pid=" + pid + " 触发=" + trigger);
        if (observation != null)
            Handlers.log.post(() -> Log.d("解冻请求观察 -> " + observation));
        return observation != null;
    }

    private static void installOomAttribution(ClassLoader loader, Class<?> processClass, Class<?> optimizer,
                                              OptimizerFields fields) {
        try {
            Field pid = fields.pid();
            Class<?> constants = XposedHelpers.findClass("android.app.ActivityManagerInternal", loader);
            Map<Integer, String> reasons = readOomSources(constants);
            Class<?> ams = XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader);
            Class<?> adjuster = XposedHelpers.findClassIfExists("com.android.server.am.OomAdjuster", loader);
            boolean full = traceOomScope(XposedHelpers.findMethodExactIfExists(ams,
                    "updateOomAdjLocked", int.class), reasons, "OOM 全量更新", null, 0);
            boolean pending = traceOomScope(XposedHelpers.findMethodExactIfExists(ams,
                    "updateOomAdjPendingTargetsLocked", int.class), reasons, "OOM 待处理目标更新", null, 0);
            boolean target = traceOomScope(XposedHelpers.findMethodExactIfExists(ams,
                    "updateOomAdjLocked", processClass, int.class), reasons, "OOM 单目标及依赖", pid, 1);
            Class<?> dependencyOwner = adjuster == null ? optimizer : adjuster;
            boolean dependencies = traceOomScope(XposedHelpers.findMethodExactIfExists(dependencyOwner,
                    "unfreezeTemporarily", processClass, int.class), reasons, OOM_DIRECT_TARGET, pid, 1);
            FreezeReevaluation freezeUpdate = findFreezeReevaluation(loader, adjuster, processClass);
            boolean reevaluation = freezeUpdate != null && traceOomScope(
                    freezeUpdate.method(), reasons, OOM_FREEZE_REEVALUATION, pid, freezeUpdate.reasonIndex());
            if (reevaluation)
                processImportance = ProcessImportanceFields.resolve(processClass, freezeUpdate, fields);
            receiverCount = BroadcastReceiverState.ActivityReader.resolve(processClass);
            boolean providerRelease = installProviderRemovalAttribution(loader, processClass, fields);
            if (processImportance != null) {
                processExitAttribution = ProcessExitAttribution.install(loader, ams, processClass, pid);
                if (processExitAttribution != null) EmptyServiceExitTrace.install(loader, processClass);
                oplusKeepAlive = OplusKeepAliveAttribution.install(loader, processClass, () -> {
                    OomScope scope = OOM_SCOPE.get();
                    return scope == null ? null : scope.keepAliveAdjustments();
                });
            }
            if (adjuster != null) {
                // Pending OOM work can begin on the adjuster's handler without passing through AMS.
                traceOomPasses(adjuster, processClass, reasons, pid);
                Class<?> modern = XposedHelpers.findClassIfExists("com.android.server.am.OomAdjusterModernImpl", loader);
                if (modern != null && adjuster.isAssignableFrom(modern))
                    traceOomPasses(modern, processClass, reasons, pid);
            }
            Log.i("AMS 解冻归因 -> SDK=" + Build.VERSION.SDK_INT + " 全量=" + full + " 批量=" + pending
                    + " 单目标=" + target + " 依赖=" + dependencies
                    + " 冻结复查=" + reevaluation + " 后台限制=" + (processImportance != null)
                    + " 活动广播计数=" + (receiverCount != null)
                    + (receiverCount != null && receiverCount.receiving() != null ? " 依据=进程活动接收标志" : "")
                    + " 复查原因数=" + reasons.size() + " Provider释放=" + providerRelease
                    + " 进程退出归因=" + (processExitAttribution != null)
                    + " ColorOS保活归因=" + (oplusKeepAlive != null)
                    + (reevaluation ? " 方法=" + freezeUpdate.method().toGenericString() : ""));
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("AMS 解冻归因降级 -> SDK=" + Build.VERSION.SDK_INT + " 原因="
                    + unavailable.getClass().getSimpleName());
        }
    }

    private static void traceOomPasses(Class<?> adjuster, Class<?> process, Map<Integer, String> reasons, Field pid) {
        traceOomScope(exactInstanceVoid(adjuster, "performUpdateOomAdjLSP", int.class),
                reasons, "OOM 全量计算", null, 0);
        traceOomScope(exactInstanceVoid(adjuster, "performUpdateOomAdjPendingTargetsLocked", int.class),
                reasons, "OOM 批量计算", null, 0);
        Method single = XposedHelpers.findMethodExactIfExists(adjuster, "performUpdateOomAdjLSP", process, int.class);
        if (single != null && single.getReturnType() == boolean.class && !Modifier.isStatic(single.getModifiers()))
            traceOomScope(single, reasons, "OOM 单目标计算", pid, 1);
    }

    private static FreezeReevaluation findFreezeReevaluation(ClassLoader loader, Class<?> adjuster, Class<?> process) {
        Method method = legacyFreezeReevaluation(adjuster, process);
        if (method != null)
            return new FreezeReevaluation(method, 1, null);
        Class<?> controllerAdjuster = XposedHelpers.findClassIfExists("com.android.server.am.psc.OomAdjuster", loader);
        Class<?> internal = XposedHelpers.findClassIfExists("com.android.server.am.psc.ProcessRecordInternal", loader);
        if (controllerAdjuster == null || internal == null || !internal.isAssignableFrom(process))
            return null;
        Class<?> callback = XposedHelpers.findClassIfExists(
                "com.android.server.am.ActivityManagerService$OomAdjusterCallback", loader);
        // The adjuster method is a small wrapper that ART can inline into the recomputation.
        Method callbackMethod = exactInstanceVoid(callback, "onProcessFreezabilityChanged",
                internal, boolean.class, int.class, boolean.class, int.class, int.class);
        if (callbackMethod != null)
            return new FreezeReevaluation(callbackMethod, 2, controllerAdjuster);
        method = exactInstanceVoid(controllerAdjuster, "updateAppFreezeStateLSP",
                internal, int.class, boolean.class, int.class, int.class);
        return method == null ? null : new FreezeReevaluation(method, 1, controllerAdjuster);
    }

    static Method legacyFreezeReevaluation(Class<?> adjuster, Class<?> process) {
        String name = "updateAppFreezeStateLSP";
        Method method = exactInstanceVoid(adjuster, name, process, int.class, boolean.class, int.class);
        if (method == null)
            method = exactInstanceVoid(adjuster, name, process, int.class, boolean.class);
        return method != null ? method : exactInstanceVoid(adjuster, name, process, int.class);
    }

    private static Method exactInstanceVoid(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null)
            return null;
        try {
            Method method = owner.getDeclaredMethod(name, parameters);
            return method.getReturnType() == void.class && !Modifier.isStatic(method.getModifiers()) ? method : null;
        } catch (NoSuchMethodException unavailable) {
            return null;
        }
    }

    static Map<Integer, String> readOomSources(Class<?> constants) {
        String prefix = "OOM_ADJ_REASON_";
        Map<Integer, String> sources = new HashMap<>();
        for (Field field : constants.getDeclaredFields()) {
            if (!field.getName().startsWith(prefix) || field.getType() != int.class
                    || !Modifier.isStatic(field.getModifiers())) continue;
            try {
                field.setAccessible(true);
                int value = field.getInt(null);
                if (value <= 0) continue;
                String name = field.getName().substring(prefix.length());
                if ("FOLLOW_UP".equals(name) || "RECONFIGURATION".equals(name)) name = "OOM_ADJ_" + name;
                sources.put(value, name);
            } catch (IllegalAccessException | RuntimeException ignored) {
                // A missing ROM constant does not change wake policy.
            }
        }
        return Map.copyOf(sources);
    }

    private static boolean traceOomScope(Method method, Map<Integer, String> reasons, String label, Field pid,
                                         int reasonIndex) {
        if (method == null)
            return false;
        try {
            XposedBridge.hookMethod(method, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) throws IllegalAccessException {
                    int reason = (int) param.args[reasonIndex];
                    OomScope previous = OOM_SCOPE.get();
                    boolean reevaluation = OOM_FREEZE_REEVALUATION.equals(label);
                    String source = reasons.get(reason);
                    if (source == null || FrozenUidIndex.isEmpty()) {
                        if (reevaluation && previous != null) {
                            param.setObjectExtra("cfrOomEntered", Boolean.TRUE);
                            param.setObjectExtra("cfrOomPrevious", previous);
                            OOM_SCOPE.remove();
                        }
                        return;
                    }
                    Object target = pid != null && pid.getDeclaringClass().isInstance(param.args[0])
                            ? param.args[0] : null;
                    String caller = target == null ? label : label + " 起点PID=" + pid.getInt(target);
                    param.setObjectExtra("cfrOomEntered", Boolean.TRUE);
                    if (previous != null)
                        param.setObjectExtra("cfrOomPrevious", previous);
                    boolean sameReason = previous != null && previous.reason() == reason;
                    String phase = switch (label) {
                        case "OOM 全量计算" -> "全量";
                        case "OOM 批量计算" -> "批量";
                        case "OOM 单目标计算" -> "单目标";
                        default -> sameReason ? previous.phase() : "未知";
                    };
                    boolean samePass = sameReason && phase.equals(previous.phase());
                    OOM_SCOPE.set(new OomScope(reason, source, caller,
                            sameReason ? previous.origin() : caller,
                            samePass ? previous.passId() : NEXT_OOM_PASS.incrementAndGet(),
                            phase, reevaluation ? target : null,
                            OOM_DIRECT_TARGET.equals(label) ? target : sameReason ? previous.dispatchTarget() : null,
                            sameReason ? previous.keepAliveAdjustments()
                                    : oplusKeepAlive == null || !isOomWake(source) ? null : new IdentityHashMap<>(2)));
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.getObjectExtra("cfrOomEntered") == null)
                        return;
                    Object previous = param.getObjectExtra("cfrOomPrevious");
                    if (previous instanceof OomScope scope)
                        OOM_SCOPE.set(scope);
                    else
                        OOM_SCOPE.remove();
                }
            });
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("AMS 解冻归因入口未接入 -> " + method.getName());
            return false;
        }
    }

    private static String oomPassFields(OomScope scope) {
        return " oomPass=" + scope.passId() + " oomReason=" + scope.source() + " oomPhase=" + scope.phase();
    }

    private static boolean installProviderRemovalAttribution(ClassLoader loader, Class<?> process, OptimizerFields fields) {
        try {
            Class<?> helper = XposedHelpers.findClass("com.android.server.am.ContentProviderHelper", loader);
            Class<?> connection = XposedHelpers.findClass("com.android.server.am.ContentProviderConnection", loader);
            Method removal = XposedHelpers.findMethodExactIfExists(helper, "handleProviderRemoval",
                    connection, boolean.class, boolean.class);
            if (removal == null || removal.getReturnType() != void.class) return false;
            Field client = XposedHelpers.findField(connection, "client");
            Field provider = XposedHelpers.findField(connection, "provider");
            Field info = XposedHelpers.findFieldIfExists(provider.getType(), "info");
            if (info == null)
                info = XposedHelpers.findFieldIfExists(provider.getType(), "mProviderInfo");
            Field providerProcess = XposedHelpers.findFieldIfExists(provider.getType(), "proc");
            if (providerProcess == null)
                providerProcess = XposedHelpers.findFieldIfExists(provider.getType(), "mProc");
            Field processName = XposedHelpers.findField(process, "processName");
            Field uid = XposedHelpers.findFieldIfExists(process, "uid");
            if (client.getType() != process || info == null || info.getType() != ProviderInfo.class
                    || providerProcess == null || providerProcess.getType() != process
                    || processName.getType() != String.class) return false;
            XposedBridge.hookMethod(removal, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    if (FrozenUidIndex.isEmpty() || param.args[0] == null || !Boolean.TRUE.equals(param.args[2]))
                        return;
                    param.setObjectExtra("cfrProviderEntered", Boolean.TRUE);
                    param.setObjectExtra("cfrProviderPrevious", PROVIDER_REMOVAL.get());
                    PROVIDER_REMOVAL.set(param.args[0]);
                }
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!Boolean.TRUE.equals(param.getObjectExtra("cfrProviderEntered"))) return;
                    Object previous = param.getObjectExtra("cfrProviderPrevious");
                    if (previous == null) PROVIDER_REMOVAL.remove();
                    else PROVIDER_REMOVAL.set(previous);
                }
            });
            providerRemovalFields = new ProviderRemovalFields(client, provider, info, providerProcess,
                    fields.pid(), processName, uid != null && uid.getType() == int.class
                            && !Modifier.isStatic(uid.getModifiers()) ? uid : null);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    public static boolean isActivityReevaluation(int reason, String trigger) {
        if (trigger == null || !trigger.startsWith(OOM_FREEZE_REEVALUATION))
            return false;
        String source = unfreezeReasons.get(reason);
        return "ACTIVITY".equals(source) || "UI_VISIBILITY".equals(source) || "OOM_ADJ_FOLLOW_UP".equals(source);
    }

    private static boolean isOomWake(String source) {
        return AmsWakeAuthorization.isReevaluationReason(source);
    }

    private static String visibilityTrigger(int reason) {
        String source = unfreezeReasons.get(reason);
        if (!isOomWake(source))
            return "AMS";
        OomScope scope = OOM_SCOPE.get();
        return scope == null || !source.equals(scope.source()) ? source + " 入口未识别" : scope.description();
    }

    public static boolean isReceiverStart(int reason) {
        return "START_RECEIVER".equals(unfreezeReasons.get(reason));
    }

    public static String activityContext(AppRecord app, int reason) {
        String source = unfreezeReasons.get(reason);
        if (!"ACTIVITY".equals(source) && !"UI_VISIBILITY".equals(source))
            return "";
        var recent = ScreenOffForegroundPolicy.lastForegroundApp();
        String front = recent == null ? "?" : recent.packageName + "#" + recent.userId;
        boolean launchPending = LaunchFreezeGuard.remainingMs(app.getPackageNameWithUser(),
                android.os.SystemClock.uptimeMillis()) > 0L;
        return " 最近前台=" + front + " 目标可见缓存=" + app.getAppState().isVisible()
                + " 启动保护=" + launchPending;
    }

    private static Map<Integer, String> readUnfreezeReasons(ClassLoader loader, Class<?> optimizer) {
        String prefix = "UNFREEZE_REASON_";
        Map<Integer, String> labels = new HashMap<>();
        for (Field field : optimizer.getDeclaredFields()) {
            if (field.getType() != int.class || !Modifier.isStatic(field.getModifiers())
                    || !field.getName().startsWith(prefix))
                continue;
            try {
                field.setAccessible(true);
                labels.put(field.getInt(null), field.getName().substring(prefix.length()));
            } catch (IllegalAccessException | RuntimeException ignored) {
                // Keep the original number when the ROM does not expose a label.
            }
        }
        // Some builds inline the optimizer constants but keep the platform conversion method.
        try {
            Class<?> oomReasons = XposedHelpers.findClassIfExists("android.app.ActivityManagerInternal", loader);
            Method converter = XposedHelpers.findMethodExactIfExists(optimizer, "getUnfreezeReasonCodeFromOomAdjReason",
                    int.class);
            if (oomReasons != null && converter != null && Modifier.isStatic(converter.getModifiers())
                    && converter.getReturnType() == int.class) {
                addMappedUnfreezeReason(labels, oomReasons, converter, "ACTIVITY", "ACTIVITY");
                addMappedUnfreezeReason(labels, oomReasons, converter, "UI_VISIBILITY", "UI_VISIBILITY");
                addMappedUnfreezeReason(labels, oomReasons, converter, "FOLLOW_UP", "OOM_ADJ_FOLLOW_UP");
                addMappedUnfreezeReason(labels, oomReasons, converter, "GET_PROVIDER", "GET_PROVIDER");
                addMappedUnfreezeReason(labels, oomReasons, converter, "REMOVE_PROVIDER", "REMOVE_PROVIDER");
                addMappedUnfreezeReason(labels, oomReasons, converter, "START_RECEIVER", "START_RECEIVER");
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Keep the labels already read from the optimizer.
        }
        return Map.copyOf(labels);
    }

    private static void addMappedUnfreezeReason(Map<Integer, String> labels, Class<?> oomReasons,
                                                Method converter, String oomName, String label) {
        try {
            Field field = XposedHelpers.findFieldIfExists(oomReasons, "OOM_ADJ_REASON_" + oomName);
            if (field != null && field.getType() == int.class && Modifier.isStatic(field.getModifiers())) {
                int reason = (int) converter.invoke(null, field.getInt(null));
                // Zero is the platform's unspecified reason, never a match for a precise policy.
                if (reason > 0) labels.putIfAbsent(reason, label);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The mapping is optional on older and vendor variants.
        }
    }

    public static String describeUnfreezeReason(int reason) {
        return "amsReason=" + reason + " amsSource=" + unfreezeReasons.getOrDefault(reason, "UNKNOWN");
    }

    private static OptimizerAccess getOptimizerAccess(OptimizerFields fields) throws IllegalAccessException {
        OptimizerAccess current = optimizerAccess;
        if (current != null)
            return current;
        Object ams = ActivityManagerService.instance;
        if (ams == null)
            return null;
        Field direct = XposedHelpers.findFieldIfExists(ams.getClass(), "mCachedAppOptimizer");
        Object optimizer = direct == null ? null : direct.get(ams);
        if (optimizer == null) {
            Object oomAdjuster = XposedHelpers.getObjectField(ams, "mOomAdjuster");
            optimizer = XposedHelpers.getObjectField(oomAdjuster, "mCachedAppOptimizer");
        }
        if (optimizer == null)
            return null;
        current = new OptimizerAccess(fields.lock.get(optimizer), (SparseArray<?>) fields.nativeProcesses.get(optimizer));
        optimizerAccess = current;
        return current;
    }

    private static void mirrorOptimizerProcess(ProcessRecord process, Object systemRecord, boolean frozen,
                                               OptimizerFields fields) throws IllegalAccessException {
        OptimizerAccess optimizer = getOptimizerAccess(fields);
        if (optimizer == null)
            return;
        AppRecord appRecord = frozen ? process.getAppRecord() : null;
        int pid = process.getPid();
        synchronized (optimizer.lock) {
            Object processOptimizer = fields.processState(systemRecord);
            if (processOptimizer == null)
                return;
            if (optimizer.nativeProcesses.get(pid) == systemRecord) {
                OPTIMIZER_MIRRORS.remove(systemRecord);
                return;
            }
            if (frozen) {
                if (appRecord == null || pid <= 0 || CFreezerHandler.isLaunchRecoveryPending(appRecord))
                    return;
                OptimizerMirror previous = OPTIMIZER_MIRRORS.get(systemRecord);
                if (fields.frozen.getBoolean(processOptimizer)
                        && (previous == null || previous.app().get() != appRecord))
                    return;
                fields.frozen.setBoolean(processOptimizer, true);
                OPTIMIZER_MIRRORS.put(systemRecord,
                        new OptimizerMirror(new WeakReference<>(appRecord), appRecord.freezeGeneration()));
            } else {
                if (OPTIMIZER_MIRRORS.remove(systemRecord) == null)
                    return;
                fields.frozen.setBoolean(processOptimizer, false);
            }
        }
        noteAvailability(PROCESS_FIELD, fields.path());
        Log.d("AMS 冻结同步 -> " + process.getPackageName() + " pid=" + pid + " frozen=" + frozen);
    }

    /** Sets the platform's per-process frozen flag to match what the cgroup now says. */
    public static void mirrorFrozen(List<ProcessRecord> processRecords, boolean frozen) {
        OptimizerFields fields = optimizerFields;
        if (fields == null || processRecords == null || processRecords.isEmpty()
                || (frozen && PROCESS_FIELD.get() == UNSUPPORTED))
            return;
        for (ProcessRecord processRecord : processRecords) {
            if (processRecord == null)
                continue;
            try {
                Object systemRecord = processRecord.getInstance();
                if (systemRecord == null)
                    continue;
                mirrorOptimizerProcess(processRecord, systemRecord, frozen, fields);
            } catch (Throwable throwable) {
                noteUnavailable(PROCESS_FIELD, "进程冻结位", throwable);
                return;
            }
        }
    }

    /**
     * Tells the framework's uid-frozen listeners that this uid changed state.
     *
     * <p>Posted instead of called inline: the callback list is a {@code RemoteCallbackList}, and a
     * client that is wedged (a manager app being frozen itself, for one) must not stall the freeze
     * queue that called us.
     */
    public static void reportUidFrozen(int uid, boolean frozen) {
        if (uid <= 0 || UID_CALLBACKS.get() == UNSUPPORTED)
            return;
        Handlers.config.post(() -> reportUidFrozenNow(uid, frozen));
    }

    private static void reportUidFrozenNow(int uid, boolean frozen) {
        try {
            Object activityManager = ActivityManagerService.instance;
            if (activityManager == null) {
                return;
            }
            Object callbacks = XposedHelpers.getObjectField(
                    activityManager, "mUidFrozenStateChangedCallbackList");
            if (callbacks == null) {
                throw new NoSuchFieldError("mUidFrozenStateChangedCallbackList");
            }
            int[] uids = {uid};
            int[] states = {frozen ? UID_FROZEN_STATE_FROZEN : UID_FROZEN_STATE_UNFROZEN};
            synchronized (callbacks) {
                int count = (int) XposedHelpers.callMethod(callbacks, "beginBroadcast");
                try {
                    for (int i = 0; i < count; i++) {
                        Object callback = XposedHelpers.callMethod(callbacks, "getBroadcastItem", i);
                        XposedHelpers.callMethod(callback, "onUidFrozenStateChanged", uids, states);
                    }
                } finally {
                    XposedHelpers.callMethod(callbacks, "finishBroadcast");
                }
            }
            noteAvailability(UID_CALLBACKS, "uid 冻结状态广播");
        } catch (Throwable throwable) {
            noteUnavailable(UID_CALLBACKS, "uid 冻结状态广播", throwable);
        }
    }

    private static void noteAvailability(AtomicInteger state, String what) {
        if (state.compareAndSet(UNKNOWN, AVAILABLE)) {
            Log.i("框架状态镜像 -> " + what + "可写，系统与账本同步");
        }
    }

    private static void noteUnavailable(AtomicInteger state, String what, Throwable throwable) {
        if (state.getAndSet(UNSUPPORTED) != UNSUPPORTED) {
            Log.w("框架状态镜像 -> " + what + "不可用（" + throwable.getClass().getSimpleName()
                    + ": " + throwable.getMessage() + "），使用 CFreezer 解冻兜底");
        }
    }
}
