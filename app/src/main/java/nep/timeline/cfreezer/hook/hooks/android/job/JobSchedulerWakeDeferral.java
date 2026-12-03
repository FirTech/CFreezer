package nep.timeline.cfreezer.hook.hooks.android.job;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.os.Build;
import android.os.SystemClock;
import android.util.ArraySet;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.JobDeferralLedger;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Holds ordinary periodic work while the target is frozen and the standby restriction still applies. */
public final class JobSchedulerWakeDeferral {
    private record Pending(Object scheduler, AppRecord app, int generation, int jobId) {}
    private record Refreeze(int uid, int jobId, long recordedAt, boolean legacySummary,
                            JobDeferralLedger.JobThaw jobThaw) {}
    private static final int MAX_PENDING_JOBS = 128;
    private static final long EXECUTION_CHECK_MS = 30_000L;
    private static final long MISSING_RUNNING_PROBE_LIMIT_MS = 20 * 60_000L;
    private static final long REFREEZE_TRACE_MS = 120_000L;

    record BatchReadiness(Field lock, Method isRunning) {
        static BatchReadiness find(Class<?> service, Class<?> status) {
            Field lock = XposedHelpers.findFieldIfExists(service, "mLock");
            Method running = XposedHelpers.findMethodExactIfExists(service, "isCurrentlyRunningLocked", status);
            if (lock == null || lock.getType().isPrimitive() || Modifier.isStatic(lock.getModifiers())
                    || running == null || running.getReturnType() != boolean.class
                    || Modifier.isStatic(running.getModifiers())) {
                return null;
            }
            return new BatchReadiness(lock, running);
        }

        boolean notStarted(Object scheduler, Object job) throws ReflectiveOperationException {
            Object schedulerLock = lock.get(scheduler);
            return schedulerLock != null && Thread.holdsLock(schedulerLock)
                    && Boolean.FALSE.equals(isRunning.invoke(scheduler, job));
        }

        boolean runningOnWorker(Object scheduler, Object job) throws ReflectiveOperationException {
            Object schedulerLock = lock.get(scheduler);
            if (schedulerLock == null)
                return false;
            synchronized (schedulerLock) {
                return Boolean.TRUE.equals(isRunning.invoke(scheduler, job));
            }
        }
    }

    private static final JobDeferralLedger LEDGER = new JobDeferralLedger();
    private static final SelfRescheduledJobs RESCHEDULES = new SelfRescheduledJobs();
    private static final ConcurrentHashMap<JobDeferralLedger.Hold, Pending> PENDING = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<JobDeferralLedger.Hold, Pending> EXECUTIONS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<AppRecord, Refreeze> REFREEZES = new ConcurrentHashMap<>();
    private static final AtomicBoolean RECHECK_QUEUED = new AtomicBoolean();
    private static volatile boolean enabled;
    private static Method refresh;
    private static BatchReadiness runningProbe;

    private JobSchedulerWakeDeferral() {}

    public static void install(ClassLoader loader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
            return;
        try {
            Class<?> service = XposedHelpers.findClass("com.android.server.job.JobSchedulerService", loader);
            Class<?> status = XposedHelpers.findClass("com.android.server.job.controllers.JobStatus", loader);
            Method ready = XposedHelpers.findMethodExact(service, "isReadyToBeExecutedLocked", status, boolean.class);
            Method changed = XposedHelpers.findMethodExactIfExists(service, "onControllerStateChanged", ArraySet.class);
            if (changed == null)
                changed = XposedHelpers.findMethodExact(service, "onControllerStateChanged");
            Method sourceUid = XposedHelpers.findMethodExact(status, "getSourceUid");
            Method targetUid = XposedHelpers.findMethodExact(status, "getUid");
            Method sourcePackage = XposedHelpers.findMethodExact(status, "getSourcePackageName");
            Method jobInfo = XposedHelpers.findMethodExact(status, "getJob");
            Method attempts = previousAttemptsMethod(status);
            OneShotEvidence oneShot = OneShotEvidence.resolve(status, targetUid, sourceUid, jobInfo, attempts);
            BatchReadiness batch = BatchReadiness.find(service, status);
            if (ready.getReturnType() != boolean.class || changed.getReturnType() != void.class
                    || sourceUid.getReturnType() != int.class || targetUid.getReturnType() != int.class
                    || sourcePackage.getReturnType() != String.class || jobInfo.getReturnType() != JobInfo.class
                    || attempts.getReturnType() != int.class)
                throw new IllegalStateException("JobScheduler return types");

            refresh = changed;
            runningProbe = batch;
            installCompletion(service, status, oneShot);
            RunningPeriodicJobs.install(loader, status, targetUid, jobInfo);
            XposedBridge.hookMethod(ready, new AbstractMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!enabled || !Boolean.TRUE.equals(param.getResult()))
                        return;
                    try {
                        Object status = param.args[0];
                        boolean rejectActive = (boolean) param.args[1];
                        JobDeferralLedger.Hold existing = PENDING.isEmpty() ? null : LEDGER.find(status);
                        if (existing != null && existing.isHandingOff()) {
                            if (rejectActive || (batch != null && batch.notStarted(param.thisObject, status)))
                                param.setResult(false);
                            return;
                        }
                        if (FrozenUidIndex.isEmpty())
                            return;
                        int uid = (int) sourceUid.invoke(status);
                        if (!FrozenUidIndex.contains(uid) || uid != (int) targetUid.invoke(status))
                            return;
                        String pkg = (String) sourcePackage.invoke(status);
                        AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(uid));
                        if (app == null || app.getUid() != uid || !FrozenWakePolicy.canHoldOrdinaryWork(app))
                            return;
                        JobInfo job = (JobInfo) jobInfo.invoke(status);
                        if (job == null || job.isExpedited() || job.isImportantWhileForeground()
                                || isHighPriority(job)
                                || isUserInitiated(job) || (int) attempts.invoke(status) > 0 || job.getService() == null
                                || !pkg.equals(job.getService().getPackageName()))
                            return;
                        boolean chained = !job.isPeriodic() && oneShot != null && oneShot.isChained(status);
                        if (!job.isPeriodic() && !chained) return;
                        // In the batch path Android also evaluates running jobs. Read its running
                        // state on the same scheduler lock before influencing readiness.
                        if (!rejectActive && (batch == null || !batch.notStarted(param.thisObject, status)))
                            return;
                        JobDeferralLedger.Hold hold = defer(param.thisObject, status, app, job.getId());
                        if (hold == null)
                            return;
                        param.setResult(false);
                        if (hold.firstReadinessDecision(rejectActive)) {
                            Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                                    + " 来源=周期Job jobId=" + job.getId() + " 处理=暂缓调度 rejectActive=" + rejectActive
                                    + " kind=" + (chained ? "自重排单次" : "系统周期")
                                    + " 原因=等待目标授权或解冻"));
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                        disable(failure);
                    }
                }
            });
            enabled = true;
            SyncAdapterWakeHook.install(loader, ready, changed, sourceUid, targetUid, sourcePackage, jobInfo, batch);
            boolean startAudit = installStartAudit(loader, status, sourcePackage, jobInfo);
            Log.i("后台唤醒 -> 普通周期 Job 延期适配已加载 SDK=" + Build.VERSION.SDK_INT
                    + " 批量调度=" + (batch != null ? "已接入" : "平台处理")
                    + " 开始回执=" + (startAudit ? "已接入" : "不可用")
                    + " 单次重排证据=" + (oneShot == null ? "不可用" : "已接入")
                    + " 复查入口参数数=" + changed.getParameterCount());
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private static boolean isHighPriority(JobInfo job) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && job.getPriority() >= JobInfo.PRIORITY_HIGH;
    }

    private static boolean isUserInitiated(JobInfo job) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && job.isUserInitiated();
    }

    private static Method previousAttemptsMethod(Class<?> status) {
        Method attempts = XposedHelpers.findMethodExactIfExists(status, "getNumPreviousAttempts");
        return attempts != null ? attempts : XposedHelpers.findMethodExact(status, "getNumFailures");
    }

    private record OneShotEvidence(Field enqueuedAt, Method namespace, Method uid, Method sourceUid,
                                   Method jobInfo, Method attempts) {
        static OneShotEvidence resolve(Class<?> status, Method uid, Method sourceUid, Method jobInfo, Method attempts) {
            Field enqueued = XposedHelpers.findFieldIfExists(status, "enqueueTime");
            Method namespace = XposedHelpers.findMethodExactIfExists(status, "getNamespace");
            if (enqueued == null || enqueued.getType() != long.class || Modifier.isStatic(enqueued.getModifiers())
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                            && (namespace == null || namespace.getReturnType() != String.class))) return null;
            return new OneShotEvidence(enqueued, namespace, uid, sourceUid, jobInfo, attempts);
        }

        private SelfRescheduledJobs.Key key(Object status) throws ReflectiveOperationException {
            JobInfo job = (JobInfo) jobInfo.invoke(status);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || job == null || job.isPeriodic()
                    || job.isExpedited() || job.isImportantWhileForeground()
                    || isUserInitiated(job) || isHighPriority(job) || job.getService() == null
                    || job.getMinLatencyMillis() <= 0 || (int) attempts.invoke(status) > 0) return null;
            int owner = (int) uid.invoke(status);
            String pkg = job.getService().getPackageName();
            if (owner < android.os.Process.FIRST_APPLICATION_UID || owner != (int) sourceUid.invoke(status)) return null;
            AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(owner));
            if (app == null || app.getUid() != owner || FrozenWakePolicy.isUserFacingCaller(pkg, owner)) return null;
            return new SelfRescheduledJobs.Key(owner, namespace == null ? null : (String) namespace.invoke(status),
                    job.getService().flattenToShortString(), job.getId(), job.getMinLatencyMillis(),
                    job.getMaxExecutionDelayMillis());
        }

        boolean isChained(Object status) throws ReflectiveOperationException {
            var key = key(status);
            long enqueued = enqueuedAt.getLong(status);
            return key != null && enqueued > 0 && RESCHEDULES.isChained(key, enqueued, SystemClock.elapsedRealtime());
        }

        void finished(Object status) {
            try {
                var key = key(status);
                if (key == null) return;
                long enqueued = enqueuedAt.getLong(status);
                if (enqueued > 0 && RESCHEDULES.finished(key, enqueued, SystemClock.elapsedRealtime())) {
                    Handlers.log.post(() -> Log.i("后台唤醒 -> 单次Job重复调度 证据=后台完成附近反复重排"
                            + " uid=" + key.uid() + " service=" + key.component() + " jobId=" + key.id()
                            + " delayMs=" + key.delay() + " deadlineMs=" + key.deadline()));
                }
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                // One-shot evidence is optional. Keep the periodic scheduler guard working.
            }
        }
    }

    private static void installCompletion(Class<?> service, Class<?> status, OneShotEvidence oneShot) {
        Method completed = XposedHelpers.findMethodExactIfExists(
                service, "onJobCompletedLocked", status, int.class, int.class, boolean.class);
        if (completed == null)
            completed = XposedHelpers.findMethodExact(service, "onJobCompletedLocked", status, int.class, boolean.class);
        if (completed.getReturnType() != void.class)
            throw new IllegalStateException("JobScheduler completion return type");
        int success = successfulStopReason();
        XposedBridge.hookMethod(completed, new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                int reason = (int) param.args[param.args.length - 2];
                boolean retry = (boolean) param.args[param.args.length - 1];
                boolean successful = !param.hasThrowable() && reason == success && !retry;
                if (successful && oneShot != null) oneShot.finished(param.args[0]);
                if (EXECUTIONS.isEmpty() && !RunningPeriodicJobs.hasRuns()) return;
                JobDeferralLedger.Hold hold = LEDGER.find(param.args[0]);
                if (hold != null)
                    noteTrace(hold.jobThaw(), "completed",
                            " successful=" + successful + " stopReason=" + reason + " reschedule=" + retry);
                String outcome = successful
                        ? "系统确认完成" : "系统结束任务";
                RunningPeriodicJobs.finished(param.args[0], outcome, reason);
                Pending pending = hold == null ? null : EXECUTIONS.get(hold);
                if (pending == null)
                    return;
                Handlers.jobDeferral.post(() -> finishExecution(hold, pending, outcome
                        + " stopReason=" + reason + " reschedule=" + retry));
            }
        });
    }

    private static int successfulStopReason() {
        Field success = XposedHelpers.findFieldIfExists(JobParameters.class, "INTERNAL_STOP_REASON_SUCCESSFUL_FINISH");
        try {
            return success == null ? Integer.MIN_VALUE : success.getInt(null);
        } catch (IllegalAccessException | RuntimeException ignored) {
            return Integer.MIN_VALUE;
        }
    }

    private static boolean installStartAudit(ClassLoader loader, Class<?> status, Method sourcePackage, Method jobInfo) {
        try {
            Class<?> context = XposedHelpers.findClass("com.android.server.job.JobServiceContext", loader);
            Field running = XposedHelpers.findField(context, "mRunningJob");
            Method started = XposedHelpers.findMethodExact(context, "handleStartedLocked", boolean.class);
            if (running.getType() != status || started.getReturnType() != void.class)
                return false;
            XposedBridge.hookMethod(started, new AbstractMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                    Object status = running.get(param.thisObject);
                    JobDeferralLedger.Hold hold = LEDGER.find(status);
                    // The framework calls this method only for the start acknowledgment. It
                    // already checks the verb, which newer ROMs inline as a constant.
                    if (hold == null || !hold.firstStartAcknowledgment())
                        return;
                    String pkg = (String) sourcePackage.invoke(status);
                    int id = ((JobInfo) jobInfo.invoke(status)).getId();
                    long now = SystemClock.elapsedRealtime();
                    boolean stillHeld = hold.blocksDispatch();
                    noteTrace(hold.jobThaw(), "started", " holdActive=" + stillHeld);
                    Handlers.log.post(() -> Log.i("后台唤醒 -> " + pkg + " 来源=周期Job jobId=" + id
                            + " 结果=收到开始回执 holdActive=" + stillHeld + " elapsedMs=" + (now - hold.admittedAt)));
                }
            });
            return true;
        } catch (RuntimeException | LinkageError failure) {
            Log.w("后台唤醒 -> 周期 Job 开始回执不可用 SDK=" + Build.VERSION.SDK_INT + " 原因=" + failure);
            return false;
        }
    }

    private static JobDeferralLedger.Hold defer(Object scheduler, Object status, AppRecord app, int jobId) {
        JobDeferralLedger.Hold existing = LEDGER.find(status);
        if (existing != null)
            return existing.blocksDispatch() ? existing : null;
        long now = SystemClock.elapsedRealtime();
        JobDeferralLedger.Admission admission = LEDGER.admit(status, now);
        if (admission == null)
            return null;
        JobDeferralLedger.Hold hold = admission.hold();
        if (!admission.first())
            return hold.blocksDispatch() ? hold : null;

        Pending pending = new Pending(scheduler, app, app.freezeGeneration(), jobId);
        if (PENDING.size() >= MAX_PENDING_JOBS) {
            hold.release();
            return null;
        }
        PENDING.put(hold, pending);
        if (!shouldKeepHolding(pending))
            recheck();
        return hold;
    }

    /** Rechecks held jobs after a UID or authorization change. */
    public static void recheck() {
        if (PENDING.isEmpty() || !RECHECK_QUEUED.compareAndSet(false, true))
            return;
        if (!Handlers.jobDeferral.post(() -> {
            RECHECK_QUEUED.set(false);
            for (var entry : PENDING.entrySet()) {
                JobDeferralLedger.Hold hold = entry.getKey();
                if (hold.job() == null) submit(hold, entry.getValue(), "任务已移除");
                else if (hold.isDeferred() && !shouldKeepHolding(entry.getValue()))
                    releaseAfterStandby(hold, entry.getValue());
            }
        })) {
            RECHECK_QUEUED.set(false);
        }
    }

    private static boolean shouldKeepHolding(Pending pending) {
        return enabled && pending.generation() == pending.app().freezeGeneration()
                && FrozenWakePolicy.canHoldOrdinaryWork(pending.app());
    }

    private static void releaseAfterStandby(JobDeferralLedger.Hold hold, Pending pending) {
        AppRecord app = pending.app();
        if (!enabled || !app.isFrozen() || pending.generation() != app.freezeGeneration()) {
            submit(hold, pending, "条件解除");
            return;
        }
        var batch = new ArrayList<Map.Entry<JobDeferralLedger.Hold, Pending>>();
        if (!hold.beginHandoff())
            return;
        batch.add(Map.entry(hold, pending));
        // A single thaw can release other accepted jobs for the same observed UID freeze.
        for (var entry : PENDING.entrySet()) {
            Pending other = entry.getValue();
            if (other.app() == app && other.generation() == pending.generation()
                    && entry.getKey().job() != null && entry.getKey().beginHandoff())
                batch.add(Map.entry(entry.getKey(), other));
        }
        note(pending, "处理=待机限制解除 elapsedMs=" + (SystemClock.elapsedRealtime() - hold.admittedAt));
        if (!CFreezerHandler.postOnAppQueue(app, () -> thawAndSubmit(app, pending.generation(), batch))) {
            for (var entry : batch)
                submit(entry.getKey(), entry.getValue(), "解冻队列不可用");
        }
    }

    private static void thawAndSubmit(AppRecord app, int generation,
                                     ArrayList<Map.Entry<JobDeferralLedger.Hold, Pending>> batch) {
        boolean thawed = false;
        try {
            if (batch.stream().anyMatch(entry -> shouldKeepHolding(entry.getValue()))) {
                for (var entry : batch) entry.getKey().resumeDeferral();
                recheck();
                return;
            }
            if (enabled && app.isFrozen() && app.freezeGeneration() == generation
                    && AppService.getCached(app.getPackageName(), app.getUserId()) == app) {
                for (var entry : batch)
                    EXECUTIONS.put(entry.getKey(), entry.getValue());
                var authorization = AppConfigs.isWhiteApp(app.getPackageName(), app.getUserId())
                        ? UnfreezeTicket.authorize(app, UnfreezeTicket.Authorization.APPROVED_JOB) : null;
                thawed = CFreezerService.thawForScheduledJob(app, authorization);
                if (!thawed)
                    thawed = CFreezerService.thawForScheduledJob(app, authorization);
            }
        } catch (RuntimeException | LinkageError failure) {
            Log.w("后台唤醒 -> 周期 Job 解冻异常 " + app.getPackageNameWithUser(), failure);
        } finally {
            boolean confirmed = thawed;
            Handlers.jobDeferral.post(() -> {
                for (var entry : batch) {
                    JobDeferralLedger.Hold hold = entry.getKey();
                    Pending pending = entry.getValue();
                    if (!hold.isHandingOff()) continue;
                    if (confirmed) {
                        note(pending, "结果=内核确认解冻");
                        submit(hold, pending, "解冻后");
                        scheduleExecutionCheck(hold, pending, SystemClock.uptimeMillis());
                    } else {
                        submit(hold, pending, "解冻未确认或条件已变");
                        if (EXECUTIONS.get(hold) == pending)
                            finishExecution(hold, pending, "解冻未确认");
                    }
                }
            });
        }
    }

    private static void submit(JobDeferralLedger.Hold hold, Pending pending, String reason) {
        AppRecord app = pending.app();
        var thaw = app.getLastJobRelatedThaw();
        if (thaw != null && thaw.matchesGeneration(app.getUid(), pending.generation(), app.freezeGeneration()))
            hold.linkConfirmedThaw(pending.jobId(), thaw);
        if (!hold.release())
            return;
        PENDING.remove(hold, pending);
        Object job = hold.job();
        if (job == null)
            return;
        try {
            if (refresh.getParameterCount() == 0) {
                refresh.invoke(pending.scheduler());
            } else {
                ArraySet<Object> jobs = new ArraySet<>(1);
                jobs.add(job);
                refresh.invoke(pending.scheduler(), jobs);
            }
            long heldMs = SystemClock.elapsedRealtime() - hold.admittedAt;
            noteTrace(hold.jobThaw(), "handoff", " heldMs=" + heldMs);
            note(pending, "处理=提交系统复查 原因=" + reason + " heldMs=" + heldMs);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            disable(failure);
        }
    }

    private static void scheduleExecutionCheck(JobDeferralLedger.Hold hold, Pending pending, long submittedAt) {
        Handlers.jobDeferral.postDelayed(() -> {
            if (EXECUTIONS.get(hold) != pending)
                return;
            Object job = hold.job();
            if (job != null && mayStillBeRunning(hold, pending, job, submittedAt)) {
                scheduleExecutionCheck(hold, pending, submittedAt);
                return;
            }
            finishExecution(hold, pending, "等待系统执行回执超时");
        }, EXECUTION_CHECK_MS);
    }

    private static boolean mayStillBeRunning(JobDeferralLedger.Hold hold, Pending pending, Object job, long submittedAt) {
        try {
            if (runningProbe != null)
                return runningProbe.runningOnWorker(pending.scheduler(), job);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Log.w("后台唤醒 -> 无法复查周期 Job 运行状态", failure);
        }
        return hold.hasStarted() && SystemClock.uptimeMillis() - submittedAt < MISSING_RUNNING_PROBE_LIMIT_MS;
    }

    private static void finishExecution(JobDeferralLedger.Hold hold, Pending pending, String outcome) {
        AppRecord app = pending.app();
        CFreezerHandler.postOnAppQueue(app, () -> {
            if (!EXECUTIONS.remove(hold, pending))
                return;
            note(pending, "结果=" + outcome);
            if (isExecutionProtected(app))
                return;
            rememberRefreeze(app, pending.jobId(), hold.jobThaw(), true);
            note(pending, "处理=按原策略补冻");
            CFreezerHandler.scheduleBackgroundCheck(app, FrozenWakePolicy.taskRefreezeDelay());
        });
    }

    public static boolean isExecutionProtected(AppRecord app) {
        if (RunningPeriodicJobs.protects(app))
            return true;
        for (Pending pending : EXECUTIONS.values()) {
            if (pending.app() == app)
                return true;
        }
        return false;
    }

    public static void onRefrozen(AppRecord app) {
        Refreeze trace = REFREEZES.remove(app);
        if (trace != null && trace.uid() == app.getUid()
                && SystemClock.uptimeMillis() - trace.recordedAt() < REFREEZE_TRACE_MS) {
            var jobThaw = trace.jobThaw();
            if (jobThaw != null && app.freezeGeneration() == jobThaw.thaw().ticket().generation() + 2)
                noteTrace(jobThaw, "refrozen", " refrozenGeneration=" + app.freezeGeneration());
            if (trace.legacySummary())
                Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser() + " 来源=周期Job jobId="
                        + trace.jobId() + " 结果=补冻成功"));
        }
    }

    static void recordRunningRefreeze(Object status, AppRecord app, int jobId) {
        JobDeferralLedger.Hold hold = LEDGER.find(status);
        var jobThaw = hold == null ? null : hold.jobThaw();
        if (jobThaw != null && app.freezeGeneration() == jobThaw.thaw().ticket().generation() + 1)
            rememberRefreeze(app, jobId, jobThaw, false);
    }

    private static void rememberRefreeze(AppRecord app, int jobId, JobDeferralLedger.JobThaw jobThaw,
                                        boolean legacySummary) {
        var trace = new Refreeze(app.getUid(), jobId, SystemClock.uptimeMillis(), legacySummary, jobThaw);
        if (legacySummary) {
            REFREEZES.put(app, trace);
        } else if (REFREEZES.putIfAbsent(app, trace) != null) {
            return;
        }
        Handlers.jobDeferral.postDelayed(() -> REFREEZES.remove(app, trace), REFREEZE_TRACE_MS);
        noteTrace(jobThaw, "refreeze_scheduled", "");
    }

    private static void noteTrace(JobDeferralLedger.JobThaw jobThaw, String stage, String detail) {
        if (jobThaw != null)
            Log.i("JOB_WAKE_TRACE mode=shadow" + jobThaw.thaw().fields()
                    + " jobId=" + jobThaw.jobId() + " jobStage=" + stage + detail);
    }

    private static void note(Pending pending, String message) {
        Handlers.log.post(() -> Log.i("后台唤醒 -> " + pending.app().getPackageNameWithUser()
                + " 来源=周期Job jobId=" + pending.jobId() + " " + message));
    }

    private static void disable(Throwable failure) {
        enabled = false;
        Handlers.log.post(() -> Log.w("后台唤醒 -> 周期 Job 交回系统 SDK=" + Build.VERSION.SDK_INT
                + " 原因=" + failure));
        recheck();
    }
}
