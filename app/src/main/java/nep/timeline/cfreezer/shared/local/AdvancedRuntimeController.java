package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.RemoteException;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import nep.timeline.cfreezer.shared.binders.FrozenInterface;
import nep.timeline.cfreezer.shared.provide.FrozenBinder;
import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.binder.BinderService;
import nep.timeline.cfreezer.configs.ConfigManager;
import nep.timeline.cfreezer.configs.checkers.BatteryOptModeChecker;
import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.constant.CommonConstants;
import nep.timeline.cfreezer.utils.PackageUtils;
import nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot;

public final class AdvancedRuntimeController {
    private static final String TAG = "FreezerRuntime";
    private static final long MEMORY_SKIP_LOG_INTERVAL_MS = 10 * 60 * 1000L;
    private static final long MEMORY_RECLAIM_DELAY_MS = 5 * 1000L;
    // Re-arms the usage check instead of running once per settings change. The check itself is
    // cheap (one /proc/meminfo read) and the actual reclaim is requested from the core, which
    // enforces its own per-PID cooldowns.
    private static final long MEMORY_RECLAIM_INTERVAL_MS = 10 * 60 * 1000L;
    private static final long RUNTIME_POLICY_DEDUP_MS = 15 * 1000L;
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    private static ScheduledFuture<?> memoryReclaimTask;
    private static final Map<Integer, ScheduledFuture<?>> FREEZE_TASKS = new ConcurrentHashMap<>();
    private static Context memoryContext;
    private static volatile Context runtimeContext;
    private static final java.util.concurrent.atomic.AtomicBoolean bootPolicyPending =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static long lastMemorySkipLogAt;
    private static long lastMemoryReclaimAt;
    private static String lastRuntimePolicyFingerprint = "";
    private static long lastRuntimePolicyAt;

    private AdvancedRuntimeController() {
    }

    public static void onAppReady(Context context) {
        runtimeContext = context.getApplicationContext();
        if (!CoreActivation.isActive(runtimeContext))
            return;
        ensureConfig(context);
        normalizeFreezeSettings();
        if (!beginRuntimePolicyApply(false)) {
            return;
        }
        logRuntimeSettings("启动策略");
        applyPowerPolicy();
        applyStandbyPolicy();
        configureMemoryManagement(context);
    }

    public static void onSettingsChanged(Context context) {
        runtimeContext = context.getApplicationContext();
        if (!CoreActivation.isActive(runtimeContext))
            return;
        ensureConfig(context);
        normalizeFreezeSettings();
        beginRuntimePolicyApply(true);
        logRuntimeSettings("设置生效");
        applyPowerPolicy();
        applyStandbyPolicy();
        configureMemoryManagement(context);
    }

    public static void onBootCompleted(Context context) {
        bootPolicyPending.set(true);
        onCoreConnected(context);
    }

    public static void onCoreConnected(Context context) {
        Context appContext = context.getApplicationContext();
        SCHEDULER.execute(() -> {
            if (!CoreActivation.isActive(appContext))
                return;

            onAppReady(appContext);
            if (bootPolicyPending.getAndSet(false)) {
                GlobalSettings settings = GlobalVars.globalSettings;
                if (settings != null && settings.bootFreeze)
                    scheduleBootFreeze(appContext);
            }
        });
    }

    private static final java.util.concurrent.atomic.AtomicInteger BOOT_FREEZE_RUNS =
            new java.util.concurrent.atomic.AtomicInteger(0);

    /**
     * Queues the boot freeze once per boot. This ROM re-delivers BOOT_COMPLETED after a package
     * install (observed 2026-10-12), and the reference implementation ran an immediate freeze for
     * every delivery — repeating the whole target sweep while the system was still settling.
     */
    private static void scheduleBootFreeze(Context context) {
        if (!BootFreezePolicy.shouldRun(BOOT_FREEZE_RUNS.get())) {
            return;
        }
        BOOT_FREEZE_RUNS.incrementAndGet();
        Context appContext = context == null ? null : context.getApplicationContext();
        long delay = BootFreezePolicy.delayForRun(0);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> freezeBootTargets(appContext),
                delay
        );
    }

    static void resetBootFreezeRunsForTests() {
        BOOT_FREEZE_RUNS.set(0);
    }

    static void cancelUidTasks(int uid) {
        cancelTask(FREEZE_TASKS, uid);
    }

    static void scheduleFreezeUid(Context context, int uid, long intervalMs) {
        if (uid <= 0 || intervalMs <= 0) {
            return;
        }
        if (LocalProcessTools.isSystemSharedUid(uid)) {
            OperationLogger.warn("定时冻结", "uid=" + uid, "result=skip reason=system_shared_uid");
            return;
        }
        Context appContext = context == null ? null : context.getApplicationContext();
        replaceScheduledTask(FREEZE_TASKS, uid, intervalMs, () -> {
            if (!CoreActivation.isActive(appContext))
                return;
            // Route through the frozen binder so the shared dynamic-protection gate
            // (LocalFreezeProtectionPolicy) and the core-ledger report run for this path too.
            FrozenInterface frozen = FrozenBinder.getInstance();
            if (frozen == null) {
                OperationLogger.warn("定时冻结", "uid=" + uid, "result=skip reason=no_frozen_binder");
                return;
            }
            try {
                if (appContext != null && !LocalFrozenBinder.shouldFreezeUid(appContext, uid)) {
                    OperationLogger.info("豁免", "uid=" + uid, "reason=scheduled_rule_check");
                    frozen.thawWithUID(uid);
                    return;
                }
                OperationLogger.info("定时冻结", "uid=" + uid, "intervalMs=" + intervalMs);
                frozen.freezerWithUID(uid);
            } catch (RemoteException e) {
                OperationLogger.warn("定时冻结", "uid=" + uid,
                        "result=failed reason=" + e.getClass().getSimpleName());
            }
        });
    }

    private static void replaceScheduledTask(
            Map<Integer, ScheduledFuture<?>> tasks,
            int uid,
            long delayMs,
            Runnable action
    ) {
        ScheduledFuture<?> previous = tasks.remove(uid);
        if (previous != null) {
            previous.cancel(false);
        }
        final ScheduledFuture<?>[] holder = new ScheduledFuture<?>[1];
        holder[0] = SCHEDULER.schedule(() -> {
            tasks.remove(uid, holder[0]);
            action.run();
        }, delayMs, TimeUnit.MILLISECONDS);
        tasks.put(uid, holder[0]);
    }

    private static void cancelTask(Map<Integer, ScheduledFuture<?>> tasks, int uid) {
        ScheduledFuture<?> task = tasks.remove(uid);
        if (task != null) {
            task.cancel(false);
        }
    }

    private static void ensureConfig(Context context) {
        if (context == null) {
            return;
        }
        nep.timeline.cfreezer.shared.util.AlarmAppProtection.refresh(context);
        BinderService.register(context.getApplicationContext());
        if (GlobalVars.globalSettings == null || GlobalVars.applicationSettings == null) {
            ConfigManager.readConfigWithBinder();
        }
    }

    private static void applyPowerPolicy() {
        List<String> commands = AdvancedRuntimePolicy.planPowerCommands(GlobalVars.globalSettings);
        if (commands.isEmpty()) {
            return;
        }
        boolean allSucceeded = true;
        for (String command : commands) {
            RootCommandExecutor.Result result = RootCommandExecutor.runWithOutput(command);
            if (!result.isSuccess()) {
                allSucceeded = false;
                OperationLogger.warn("Doze 命令失败", "system", dozeFailureDetail(command, result));
            }
        }
        if (allSucceeded) {
            OperationLogger.info("省电策略", "system",
                    "commands=" + commands.size() + " summary=" + powerSummary(GlobalVars.globalSettings)
                            + " result=success");
        }
    }

    static String dozeFailureDetail(String command, RootCommandExecutor.Result result) {
        String out = dozeCommandOutput(result.getOut());
        String err = dozeCommandOutput(result.getErr());
        Integer exitCode = result.getExitCode();
        return "step=" + command.substring(command.lastIndexOf(' ') + 1)
                + " exit=" + (exitCode == null ? "not_run" : exitCode)
                + " command=" + command + " stdout=" + out + " stderr=" + err;
    }

    private static String dozeCommandOutput(List<String> lines) {
        String message = String.join(" | ", lines).replace('\r', ' ').replace('\n', ' ').trim();
        if (message.isEmpty()) return "-";
        return message.length() <= 320 ? message : message.substring(0, 320) + "…";
    }

    public static void onStandbyTargetsChanged() {
        SCHEDULER.execute(() -> {
            if (CoreActivation.isActive(runtimeContext))
                applyStandbyPolicy();
        });
    }

    private static synchronized void applyStandbyPolicy() {
        if (GlobalVars.globalSettings == null || GlobalVars.applicationSettings == null)
            return;
        int mode = BatteryOptModeChecker.getBatteryOptMode() == BatteryOptModeChecker.BatteryOptMode.FULL ? 2 : 0;
        StandbyTakeover.reconcile(runtimeContext, mode,
                GlobalVars.applicationSettings);
        List<String> standby = AdvancedRuntimePolicy.planStandbyCommands(
                GlobalVars.globalSettings,
                GlobalVars.applicationSettings
        );
        List<String> restore = AdvancedRuntimePolicy.planDozeWhitelistRestore(
                GlobalVars.globalSettings,
                GlobalVars.applicationSettings
        );
        if (standby.isEmpty() && restore.isEmpty()) {
            return;
        }
        List<String> commands = new ArrayList<>(standby);
        commands.addAll(restore);
        RootCommandExecutor.Result result = RootCommandExecutor.run(
                "待机策略",
                "commands=" + commands.size() + " summary=" + standbySummary(GlobalVars.globalSettings),
                commands.toArray(new String[0])
        );
        if (!result.isSuccess()) {
            Log.w(TAG, "Standby policy command failed: " + result.getErr());
        }
    }

    /** Re-writes only the whitelist entries; cheap enough to repeat after boot. */
    static void applyWhitelistRestore() {
        if (!CoreActivation.isActive(runtimeContext))
            return;
        try {
            List<String> commands = AdvancedRuntimePolicy.planDozeWhitelistRestore(
                    GlobalVars.globalSettings,
                    GlobalVars.applicationSettings
            );
            if (commands.isEmpty()) {
                return;
            }
            RootCommandExecutor.Result result = RootCommandExecutor.run(
                    "白名单恢复",
                    "commands=" + commands.size(),
                    commands.toArray(new String[0])
            );
            if (!result.isSuccess()) {
                Log.w(TAG, "Doze whitelist restore failed: " + result.getErr());
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "Doze whitelist restore failed", throwable);
        }
    }

    /** Throttled re-write on unlock, for platforms that rebuild the list while running. */
    private static final long WHITELIST_RESTORE_MIN_INTERVAL_MS = 30 * 60 * 1000L;
    private static long lastWhitelistRestoreAt;

    public static void onScreenOn() {
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (AdvancedRuntimeController.class) {
            if (lastWhitelistRestoreAt != 0L && now - lastWhitelistRestoreAt < WHITELIST_RESTORE_MIN_INTERVAL_MS) {
                return;
            }
            lastWhitelistRestoreAt = now;
        }
        try {
            SCHEDULER.execute(AdvancedRuntimeController::applyWhitelistRestore);
        } catch (Throwable ignored) {
            // A rejected task only costs one retry.
        }
    }

    private static void normalizeFreezeSettings() {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null) {
            return;
        }
        int freezeMethod = AdvancedRuntimePolicy.migrateFreezeMethod(
                settings.freezeMethod,
                settings.freezeMethodSchemaVersion
        );
        int preferV2Mode = AdvancedRuntimePolicy.normalizePreferV2Mode(settings.preferV2Mode);
        int compactMode = settings.memoryCompact
                ? AdvancedRuntimePolicy.normalizeEnabledCompactMode(settings.compactMode)
                : settings.compactMode;
        if (settings.freezeMethod != freezeMethod
                || settings.preferV2Mode != preferV2Mode
                || settings.compactMode != compactMode
                || settings.freezeMethodSchemaVersion != AdvancedRuntimePolicy.FREEZE_METHOD_SCHEMA_FREEZER_UI) {
            settings.freezeMethod = freezeMethod;
            settings.preferV2Mode = preferV2Mode;
            settings.compactMode = compactMode;
            settings.freezeMethodSchemaVersion = AdvancedRuntimePolicy.FREEZE_METHOD_SCHEMA_FREEZER_UI;
            ConfigManager.saveConfigWithBinder(false);
        }
    }

    private static synchronized void configureMemoryManagement(Context context) {
        if (memoryReclaimTask != null) {
            memoryReclaimTask.cancel(false);
            memoryReclaimTask = null;
        }
        GlobalSettings settings = GlobalVars.globalSettings;
        memoryContext = context == null ? null : context.getApplicationContext();
        if (memoryContext == null || settings == null) {
            return;
        }
        repairPlatformCompaction(settings);
        repairHansDaemon(settings);
        if (!settings.memoryManagement) {
            return;
        }
        OperationLogger.info("\u5185\u5b58\u7ba1\u7406", "system", "enabled=true threshold=" + settings.memoryThreshold + " reclaimThreshold=" + settings.memoryReclaimThreshold);
        scheduleMemoryReclaimCheckLocked(MEMORY_RECLAIM_DELAY_MS);
    }

    /**
     * Some OEM builds ship the platform app-compaction switch turned off
     * ({@code use_compaction=false}; the AOSP default is true). CachedAppOptimizer then throws
     * internally on every request and the whole feature is silently lost. When the user asked
     * for compaction, read the live platform value and restore it.
     *
     * <p>The stored {@code device_config} entry does not survive a reboot on the test ROM
     * (verified 2026-10-13), but repairing writes the entry, which fires the DeviceConfig
     * listener that initialises the compaction thread for the running boot. The repair
     * therefore runs from every settings-application path ({@code onAppReady},
     * {@code onSettingsChanged}, {@code onBootCompleted}) and never assumes persistence.
     * The read and the write are both no-ops on builds that never had the flag.
     */
    private static void repairPlatformCompaction(GlobalSettings settings) {
        if (!settings.memoryCompact) {
            return;
        }
        RootCommandExecutor.Result read = RootCommandExecutor.runQuiet(
                AdvancedRuntimePolicy.platformCompactionReadCommand());
        String reported = read.getOut().isEmpty() ? "" : read.getOut().get(0).trim();
        if (!AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, reported)) {
            return;
        }
        RootCommandExecutor.Result repair = RootCommandExecutor.run(
                "\u5185\u5b58\u538b\u7f29\u4fee\u590d",
                "platform=use_compaction previous=" + reported,
                AdvancedRuntimePolicy.platformCompactionEnableCommand()
        );
        OperationLogger.info(
                "\u5185\u5b58\u538b\u7f29\u4fee\u590d",
                "system",
                "result=" + (repair.isSuccess() ? "enabled" : "failed")
                        + " setting=" + AdvancedRuntimePolicy.PLATFORM_COMPACTION_FLAG
        );
    }

    /**
     * Restores the OPLUS {@code hans} daemon when the Hans event backend is selected but the
     * daemon is stopped. The kernel then drops every binder/network/signal event with
     * {@code genlmsg_unicast failed err=-111} and binder thaw is silently dead; starting the
     * daemon restores the channel (verified on the test device 2026-10-14). Every gate mirrors
     * the hook's own activation conditions, so other backends are never touched.
     */
    private static void repairHansDaemon(GlobalSettings settings) {
        if (settings == null) {
            return;
        }
        RootCommandExecutor.Result read = RootCommandExecutor.runQuiet(
                AdvancedRuntimePolicy.hansDaemonStateCommand());
        String reported = read.getOut().isEmpty() ? "" : read.getOut().get(0).trim();
        if (!AdvancedRuntimePolicy.shouldRepairHansDaemon(settings, reported)) {
            return;
        }
        RootCommandExecutor.Result repair = RootCommandExecutor.run(
                "Hans\u4fee\u590d",
                "daemon=stopped backend=" + settings.advancedFreezeBackend,
                AdvancedRuntimePolicy.hansDaemonStartCommand()
        );
        OperationLogger.info(
                "Hans\u4fee\u590d",
                "system",
                "result=" + (repair.isSuccess() ? "started" : "failed")
        );
    }

    public static void onApplicationSwitch(Context context) {
        if (!CoreActivation.isActive(context))
            return;
        synchronized (AdvancedRuntimeController.class) {
            if (context != null) {
                memoryContext = context.getApplicationContext();
            }
            if (memoryContext == null) {
                return;
            }
            GlobalSettings settings = GlobalVars.globalSettings;
            if (settings == null) {
                return;
            }
            // The boot-time repair can lose the race with root: the su call fails, and nothing
            // retries until the next settings change, which left the Hans channel dead for the
            // whole session. Retry from here, throttled so a root shell is not spawned per switch.
            repairHansDaemonIfDue(settings);
            if (!settings.memoryManagement) {
                return;
            }
            scheduleMemoryReclaimCheckLocked(MEMORY_RECLAIM_DELAY_MS);
        }
    }

    private static final long HANS_REPAIR_RETRY_MS = 5 * 60_000L;
    private static volatile long lastHansRepairAt = -HANS_REPAIR_RETRY_MS;

    private static void repairHansDaemonIfDue(GlobalSettings settings) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastHansRepairAt < HANS_REPAIR_RETRY_MS) {
            return;
        }
        lastHansRepairAt = now;
        repairHansDaemon(settings);
    }

    private static void scheduleMemoryReclaimCheckLocked(long delayMs) {
        if (memoryContext == null) {
            return;
        }
        if (memoryReclaimTask != null) {
            memoryReclaimTask.cancel(false);
        }
        Context appContext = memoryContext;
        memoryReclaimTask = SCHEDULER.schedule(() -> {
            synchronized (AdvancedRuntimeController.class) {
                memoryReclaimTask = null;
            }
            runMemoryReclaim(appContext);
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private static void runMemoryReclaim(Context context) {
        if (!CoreActivation.isActive(context))
            return;
        GlobalSettings settings = GlobalVars.globalSettings;
        int usedPercent = LocalProcessTools.memoryUsedPercent();
        long now = android.os.SystemClock.elapsedRealtime();
        if (!AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, usedPercent, lastMemoryReclaimAt, now)) {
            if (now - lastMemorySkipLogAt >= MEMORY_SKIP_LOG_INTERVAL_MS) {
                lastMemorySkipLogAt = now;
                // No-op memory checks are intentionally not logged to keep long-running logs quiet.
            }
            rescheduleMemoryReclaim(context);
            return;
        }
        lastMemoryReclaimAt = now;
        if (settings == null || !settings.memoryCompact || settings.compactMode <= 0) {
            OperationLogger.info(
                    "\u5185\u5b58\u68c0\u67e5",
                    "system",
                    "usedPercent=" + usedPercent + " result=threshold_reached compression=disabled"
            );
            rescheduleMemoryReclaim(context);
            return;
        }
        // The threshold requests a real sweep from the core. The sweep only compacts processes
        // the core has verified as frozen; the application process must never write cgroup or
        // reclaim state itself, or an active application could be hit. See
        // PostFreezeMemoryMaintenance.reclaimFrozenProcesses.
        boolean requested = CoreFreezeCommand.requestMemoryReclaim(context);
        OperationLogger.info(
                "内存清理",
                "system",
                "usedPercent=" + usedPercent + " result=" + (requested ? "sweep_requested" : "sweep_skipped")
        );
        rescheduleMemoryReclaim(context);
    }

    /** Re-arms the periodic usage check; a one-shot future used to make the feature run once. */
    private static void rescheduleMemoryReclaim(Context context) {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null || !settings.memoryManagement) {
            return;
        }
        scheduleMemoryReclaimCheckLocked(MEMORY_RECLAIM_INTERVAL_MS);
    }

    private static String powerSummary(GlobalSettings settings) {
        if (settings == null) {
            return "未知";
        }
        List<String> actions = new java.util.ArrayList<>();
        if (settings.useDoze) {
            actions.add("进入Doze");
        }
        return String.join(",", actions);
    }

    private static String standbySummary(GlobalSettings settings) {
        if (settings == null) {
            return "未知";
        }
        List<String> actions = new java.util.ArrayList<>();
        if (settings.batteryOptControlMode == 1) {
            actions.add("接管电池优化");
        } else if (settings.batteryOptControlMode == 2) {
            actions.add("限制后台待机");
        } else if (settings.batteryOptControlMode == 3) {
            actions.add("加入电池白名单");
        }
        return String.join(",", actions);
    }

    private static void freezeBootTargets(Context context) {
        if (!CoreActivation.isActive(context))
            return;
        forEachRunningTarget(context, (packageName, userId, uid) -> {
            try {
                FrozenInterface frozen = FrozenBinder.getInstance();
                if (frozen != null) {
                    frozen.freezer(packageName, userId);
                }
            } catch (RemoteException e) {
                Log.w(TAG, "Boot freeze failed for " + packageName, e);
            }
        });
    }

    private static void forEachRunningTarget(Context context, RunningTargetConsumer consumer) {
        forEachRunningApp(context, (packageName, userId, uid) -> {
            if (CommonConstants.isWhitelistApps(packageName)) {
                return;
            }
            PackageInfo packageInfo = PackageUtils.getPackageInfoAsUser(context.getPackageManager(), packageName, 0, userId);
            boolean systemApp = PackageUtils.isSystemUIChecker(context, packageInfo);
            String key = PackageUtils.toConfigKey(userId, packageName, true);
            if (AdvancedRuntimePolicy.shouldFreezeOnBoot(key, systemApp, GlobalVars.applicationSettings)) {
                consumer.accept(packageName, userId, uid);
            }
        });
    }

    private static void forEachRunningApp(Context context, RunningTargetConsumer consumer) {
        if (context == null || GlobalVars.applicationSettings == null) {
            return;
        }
        LocalApplicationBinder runningBinder = new LocalApplicationBinder(context.getApplicationContext());
        List<String> running;
        try {
            running = runningBinder.getRunningApplication();
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to read running apps", e);
            return;
        }
        for (String entry : running) {
            RunningTarget target = RunningTarget.parse(entry);
            if (target == null) {
                continue;
            }
            consumer.accept(target.packageName, target.userId, target.uid);
        }
    }

    private interface RunningTargetConsumer {
        void accept(String packageName, int userId, int uid);
    }

    private static void logRuntimeSettings(String action) {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null) {
            OperationLogger.warn(action, "system", "result=skip reason=no_global_settings");
            return;
        }
        OperationLogger.info(
                action,
                "system",
                "doze=" + settings.useDoze
                        + " memoryManagement=" + settings.memoryManagement
                        + " memoryCompact=" + settings.memoryCompact
                        + " memoryCompactBackend=" + publishedCompactionBackend()
                        + " compactMode=" + settings.compactMode
                        + " compactThrottle=" + settings.compactThrottle
                        + " batteryOpt=" + settings.batteryOptControlMode
        );
    }

    private static synchronized boolean beginRuntimePolicyApply(boolean force) {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null) {
            return true;
        }
        String fingerprint = settings.useDoze
                + ":" + settings.memoryManagement
                + ":" + settings.memoryCompact
                + ":" + settings.compactMode
                + ":" + settings.batteryOptControlMode;
        long now = android.os.SystemClock.elapsedRealtime();
        if (!force
                && fingerprint.equals(lastRuntimePolicyFingerprint)
                && now - lastRuntimePolicyAt < RUNTIME_POLICY_DEDUP_MS) {
            return false;
        }
        lastRuntimePolicyFingerprint = fingerprint;
        lastRuntimePolicyAt = now;
        return true;
    }

    private static String publishedCompactionBackend() {
        Context context = memoryContext;
        if (context == null) {
            return "unknown";
        }
        return MemoryMaintenanceSnapshot.decodeCompactionBackend(
                Settings.Global.getString(
                        context.getContentResolver(),
                        MemoryMaintenanceSnapshot.COMPACTION_BACKEND_KEY
                )
        );
    }

    private static final class RunningTarget {
        final String packageName;
        final int userId;
        final int uid;

        private RunningTarget(String packageName, int userId, int uid) {
            this.packageName = packageName;
            this.userId = userId;
            this.uid = uid;
        }

        static RunningTarget parse(String value) {
            if (value == null) {
                return null;
            }
            String[] parts = value.split(":");
            if (parts.length != 3) {
                return null;
            }
            try {
                return new RunningTarget(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }
}
