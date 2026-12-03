package nep.timeline.cfreezer.hook.services;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import android.content.pm.ApplicationInfo;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.hooks.android.oom.OomAdjustmentHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.FreezeEligibility;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.LocalFreezeReportPolicy;
import nep.timeline.cfreezer.hook.utils.StalePidRecovery;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public class ProcessService {
    private static final Map<String, Map<Integer, ProcessRecord>> PROCESS_NAME_MAP = new ConcurrentHashMap<>();
    private static final Object lock = new Object();

    public static void addProcessRecord(Object record) {
        // AMS already supplies ApplicationInfo. Keep registry insertion ordered with removal.
        if (!(XposedHelpers.getObjectField(record, "info") instanceof ApplicationInfo))
            return;
        ProcessRecord processRecord = new ProcessRecord(record);
        AppRecord appRecord = processRecord.getAppRecord();
        if (appRecord == null)
            return;

        ProcessRecord replacedRecord;
        synchronized (lock) {
            replacedRecord = PROCESS_NAME_MAP
                    .computeIfAbsent(processRecord.getProcessName(), k -> new ConcurrentHashMap<>())
                    .put(processRecord.getRunningUid(), processRecord);
            if (replacedRecord != null) {
                AppRecord replacedApp = replacedRecord.getAppRecord();
                if (replacedApp != null) {
                    replacedApp.getProcessRecords().remove(replacedRecord);
                }
            }
            appRecord.getProcessRecords().removeIf(existing ->
                    existing.getRunningUid() == processRecord.getRunningUid()
                            && processRecord.getProcessName().equals(existing.getProcessName()));
            appRecord.getProcessRecords().add(processRecord);
        }

        if (replacedRecord != null && StalePidRecovery.shouldThaw(
                replacedRecord.getLastKnownPid(),
                processRecord.getPid(),
                replacedRecord.getFrozenMethod(),
                replacedRecord.getFrozenPath()
        )) {
            SystemMonitorSnapshot.onProcessRemoved(replacedRecord);
            CFreezerHandler.sendProcessThawMessage(replacedRecord);
        }

        markNewProcessFrozenIfCovered(appRecord, processRecord);
        // The caller is AMS's own process-start path while it holds its process lock. Publishing the
        // snapshot and computing the monitor reason walks AMS records and procfs, and queuing the
        // freeze is only needed a few seconds later -- none of that belongs on that lock: a stalled
        // PackageManager call here turns into an application that never finishes starting.
        Handlers.config.post(() -> {
            if (getProcessRecord(processRecord.getProcessName(), processRecord.getRunningUid()) != processRecord) return;
            SystemMonitorSnapshot.onProcessAdded(processRecord);
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "process_add");
            if (!FreezeEligibility.forRecord(appRecord).eligible()) {
                if (CFreezerService.isControlApplication(appRecord.getPackageName())) {
                    CFreezerService.clearControlApplicationState(appRecord);
                    SystemMonitorBinder.publishWithRetry("manager process started");
                }
                return;
            }
            if (nep.timeline.cfreezer.hook.configs.checkers.AppConfigs.limitsFrozenWake(appRecord.getPackageName(), appRecord.getUserId()))
                nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot.cached(appRecord);
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
        });
    }

    public static void removeProcessRecord(ProcessRecord processRecord) {
        removeProcessRecord(processRecord.getProcessName(), processRecord.getRunningUid(), processRecord.getInstance());
    }

    public static void removeProcessRecord(String name, int uid, Object expected) {
        ProcessRecord frozenProcess = null;
        AppRecord changedApp = null;
        AppRecord emptiedApp = null;
        boolean removed = false;

        synchronized (lock) {
            if (PROCESS_NAME_MAP.containsKey(name)) {
                Map<Integer, ProcessRecord> records = PROCESS_NAME_MAP.get(name);
                ProcessRecord processRecord = records.get(uid);
                if (processRecord == null || (expected != null && processRecord.getInstance() != expected))
                    return;
                records.remove(uid);
                if (processRecord.isFrozen()) {
                    frozenProcess = processRecord;
                }
                OomAdjustmentHook.revokeForProcessAsync(processRecord);
                SystemMonitorSnapshot.onProcessRemoved(processRecord);
                AppRecord appRecord = processRecord.getAppRecord();
                if (appRecord == null)
                    return;
                appRecord.getProcessRecords().remove(processRecord);
                if (appRecord.getProcessRecords().isEmpty()) {
                    int generation = appRecord.freezeGeneration();
                    var detached = appRecord.detachProcessState();
                    if (detached != null) {
                        Handlers.config.post(detached::clearLocationListeners);
                        var wake = detached.takeServiceWakeOnExit(generation);
                        if (wake != null) {
                            int pid = processRecord.getPid();
                            Handlers.log.post(() -> Log.i(appRecord.getLogTarget()
                                    + " -> 最后进程退出，未补冻 -> uid=" + wake.uid() + " pid=" + pid
                                    + wake.fields("process_exit") + " refreezeOutcome=no_process"));
                        }
                    }
                    emptiedApp = appRecord;
                }
                changedApp = appRecord;
                removed = true;
            }
        }

        // Outside the lock: the claim must be released only after the last process record is gone,
        // and only with the kernel's agreement. A uid-scoped freeze written for the dead processes
        // survives them; dropping the ledger without clearing it is what turned the next launch into
        // a white screen (cirno thaws the pid in the same place, for the same reason).
        if (emptiedApp != null)
            CFreezerHandler.releaseFreezeForEmptyRecord(emptiedApp);
        if (frozenProcess != null)
            CFreezerHandler.sendProcessThawMessage(frozenProcess);
        if (removed) {
            // Death is often a burst under memory pressure; the reason computation walks AMS
            // records and procfs, so it must not run on the caller's (AMS) thread.
            AppRecord removedApp = changedApp;
            Handlers.config.post(() -> CoreMonitorNotifier.notifyAppStateChanged(removedApp, "process_remove"));
        }
    }


    /**
     * A process forked into a uid cgroup that is already frozen is frozen by the kernel from birth.
     * Recording it as unfrozen until the next freeze pass made the application list show
     * "部分冻结" for a few seconds after every process spawn.
     *
     * <p>Only uid-scoped freezes qualify: with a process-scoped method a new process really is
     * unfrozen, and a process outside the application's uid (isolated sandbox) is never covered.
     */
    private static void markNewProcessFrozenIfCovered(AppRecord appRecord, ProcessRecord processRecord) {
        if (appRecord == null || processRecord == null)
            return;
        boolean sameUid = CFreezerService.shouldManageProcessUid(
                appRecord.getUid(), processRecord.getRunningUid());
        for (ProcessRecord sibling : appRecord.getProcessRecords()) {
            if (sibling == processRecord || !sibling.isFrozen())
                continue;
            if (!shouldCarryUidFreeze(appRecord.isFrozen(), sameUid,
                    sibling.getFrozenMethod(), sibling.getFrozenPath()))
                continue;
            processRecord.reconcileFrozenState(true, sibling.getFrozenMethod(), sibling.getFrozenPath());
            return;
        }
    }

    /** Pure decision behind {@link #markNewProcessFrozenIfCovered}, pinned by a unit test. */
    static boolean shouldCarryUidFreeze(boolean appFrozen, boolean sameUid,
                                        FrozenRW.Method siblingMethod, String siblingPath) {
        return appFrozen && sameUid && FrozenRW.isUidScoped(siblingMethod, siblingPath);
    }

    public static ProcessRecord getProcessRecord(Object record) {
        if (record == null)
            return null;
        String name = (String) XposedHelpers.getObjectField(record, "processName");
        int uid = XposedHelpers.getIntField(record, "uid");
        ProcessRecord tracked = getProcessRecord(name, uid);
        return tracked != null && tracked.getInstance() == record ? tracked : null;
    }

    public static ProcessRecord getProcessRecord(String processName, int uid) {
        if (processName == null || processName.isEmpty())
            return null;
        Map<Integer, ProcessRecord> map = PROCESS_NAME_MAP.get(processName);
        if (map == null)
            return null;
        return map.get(uid);
    }

    public static boolean ownsPid(Object record, int pid) {
        Object pids = ActivityManagerService.getPidsSelfLocked();
        if (pids == null || pid <= 0) return false;
        try {
            synchronized (pids) {
                return record == XposedHelpers.callMethod(pids, "get", pid);
            }
        } catch (RuntimeException | LinkageError unsupported) {
            return false;
        }
    }

    public static ProcessRecord getProcessRecordByPid(int pid) {
        ProcessRecord processRecord;
        Object mPidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
        synchronized (mPidsSelfLocked) {
            processRecord = getProcessRecord(XposedHelpers.callMethod(mPidsSelfLocked, "get", pid));
        }
        return processRecord;
    }

    /** Rebuilds one application's tracked process set from the current AMS snapshot. */
    private static AppRecord refreshApplicationProcesses(String packageName, int userId) {
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return null;
        }
        Object pidsSelfLocked;
        try {
            pidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
        } catch (Throwable ignored) {
            return appRecord;
        }
        if (pidsSelfLocked == null) {
            return appRecord;
        }
        synchronized (pidsSelfLocked) {
            try {
                int size = (int) XposedHelpers.callMethod(pidsSelfLocked, "size");
                for (int index = 0; index < size; index++) {
                    Object process = XposedHelpers.callMethod(pidsSelfLocked, "valueAt", index);
                    if (process == null) {
                        continue;
                    }
                    if (getProcessRecord(process) != null) continue;
                    ProcessRecord processRecord = new ProcessRecord(process);
                    if (!packageName.equals(processRecord.getPackageName()) || userId != processRecord.getUserId()) {
                        continue;
                    }
                    synchronized (lock) {
                        PROCESS_NAME_MAP.computeIfAbsent(processRecord.getProcessName(), k -> new ConcurrentHashMap<>())
                                .put(processRecord.getRunningUid(), processRecord);
                        appRecord.getProcessRecords().removeIf(existing ->
                                existing.getRunningUid() == processRecord.getRunningUid()
                                        && processRecord.getProcessName().equals(existing.getProcessName()));
                        appRecord.getProcessRecords().add(processRecord);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return appRecord;
    }

    public static void requestImmediateFreeze(String packageName, int userId) {
        AppRecord appRecord = refreshApplicationProcesses(packageName, userId);
        if (appRecord == null || appRecord.getProcessRecords().isEmpty()) {
            return;
        }
        CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, 0L);
    }

    public static void requestImmediateThaw(String packageName, int userId) {
        AppRecord appRecord = refreshApplicationProcesses(packageName, userId);
        if (appRecord == null || appRecord.getProcessRecords().isEmpty()) {
            return;
        }
        CFreezerService.manualThaw(appRecord);
    }

    /** How long a locally reported freeze gets to be adopted by the core before reconciliation. */
    private static final long LOCAL_FREEZE_RECONCILE_DELAY_MS = 1_500L;

    /**
     * After a freeze reported by the UI-local path has been handled, converge the actual cgroup
     * state onto the core's judgement. The core is the authority: if its book does not sanction
     * the freeze while the cgroup actually is frozen, the local write is an orphan (it would
     * hang the application's launch, because the core's recovery hook only serves sanctioned
     * freezes) and must be undone through the normal thaw path. Bounded and idempotent.
     */
    public static void reconcileLocallyReportedFreeze(String packageName, int userId) {
        Handlers.config.postDelayed(() -> {
            AppRecord appRecord = AppService.get(packageName, userId);
            if (appRecord == null) {
                return;
            }
            boolean actuallyFrozen = false;
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord == null || processRecord.isDeathProcess()) {
                    continue;
                }
                if (FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                    actuallyFrozen = true;
                    break;
                }
            }
            if (LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(appRecord.isFrozen(), actuallyFrozen)) {
                Log.i(CFreezerLogFormatter.formatHumanLine(
                        appRecord.getLogTarget(),
                        "本地冻结未被核心认可",
                        "撤销冻结 原因=核心豁免"
                ));
                CFreezerService.manualThaw(appRecord);
            }
        }, LOCAL_FREEZE_RECONCILE_DELAY_MS);
    }
}
