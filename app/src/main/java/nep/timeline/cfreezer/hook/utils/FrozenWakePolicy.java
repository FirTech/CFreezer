package nep.timeline.cfreezer.hook.utils;

import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Process;
import android.os.PowerManager;
import android.os.SystemClock;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

import java.util.List;

/** Guards wake decisions for a verified, exclusively managed application UID. */
public final class FrozenWakePolicy {
    private static final String ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE";
    private static final String POWER_UPDATE_REASON = "电源变化不唤醒无任务授权的后台接收者";
    private static final long LOG_INTERVAL_MS = 30_000L;
    private static final int MAX_PROCESSES_TO_REVIEW = 16;
    private static final int PER_USER_UID_RANGE = 100_000;
    private static final int FIRST_ISOLATED_APP_ID = 90_000;
    // AOSP ProcessList.CACHED_APP_MIN_ADJ and ActivityManager.PROCESS_STATE_CACHED_ACTIVITY.
    private static final int CACHED_APP_MIN_ADJ = 900;
    private static final int PROCESS_STATE_CACHED_ACTIVITY = 16;
    private static final int PROCESS_STATE_SERVICE = 10;
    private static final int PREVIOUS_APP_MIN_ADJ = 700;
    private static final int PREVIOUS_APP_MAX_ADJ = 799;
    private static final int PROCESS_STATE_LAST_ACTIVITY = 15;
    // AOSP PSC records its own OOM priority as bit 0. Inherited CPU time adds other bits.
    private static final int IMPLICIT_CPU_TIME_FROM_OWN_ADJ = 1;

    private FrozenWakePolicy() {}

    public static boolean isRestricted(AppRecord app) {
        return restrictionBlock(app) == null;
    }

    /** Default Activity and AMS policy. These gates also protect any active user-facing task. */
    public static boolean canSkipBackgroundWake(AppRecord app) {
        return backgroundWakeBlock(app) == null;
    }

    static boolean ownsFrameworkFreeze(AppRecord app) {
        return app != null && app.isFrozen()
                && FrozenUidIndex.matchesExclusiveOwner(app.getUid(), app.getPackageName(), app.freezeGeneration())
                && allTrackedProcessesFrozen(app, true);
    }

    static boolean authorizedFrameworkTarget(AppRecord app) {
        if (UnfreezeTicket.scoped(app.getUid(), app.freezeGeneration()) != null
                || app.getAppState().isVisible() || hasDynamicExemption(app)
                || LaunchFreezeGuard.remainingMs(app.getPackageNameWithUser(), SystemClock.uptimeMillis()) > 0L)
            return true;
        var role = WakeTargetSnapshot.cached(app);
        return role != null && role.protectedTarget();
    }

    public static String backgroundWakeBlock(AppRecord app) {
        if (app == null) return "目标应用记录不可用";
        String block = backgroundTargetBlock(app, true);
        if (block != null) return block;
        return hasDynamicExemption(app) ? "动态任务受保护" : null;
    }

    public static boolean isKnownBackgroundCaller(String pkg, int uid, int targetUid) {
        return backgroundCallerBlock(pkg, uid, targetUid) == null;
    }

    private static String backgroundCallerBlock(String pkg, int uid, int targetUid) {
        return backgroundCallerBlock(pkg, uid, targetUid, false);
    }

    private static String backgroundCallerBlock(String pkg, int uid, int targetUid, boolean miSoundHealthQuery) {
        if (uid == targetUid || uid % PER_USER_UID_RANGE < Process.FIRST_APPLICATION_UID
                || uid % PER_USER_UID_RANGE >= FIRST_ISOLATED_APP_ID)
            return "调用方不是普通跨应用 UID";
        if (WakeTargetSnapshot.isHomeCaller(pkg, uid)) return "调用方是当前桌面";
        AppRecord caller = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        if (caller == null || caller.getUid() != uid) return "调用应用身份待确认";
        if (caller.getAppState().isVisible()) return "调用应用有可见窗口";
        if (hasDynamicExemption(caller)) return "调用应用有受保护任务";
        if (LaunchFreezeGuard.remainingMs(caller.getPackageNameWithUser(), SystemClock.uptimeMillis()) != 0)
            return "调用应用在启动保护期";
        // MiSound's system-app role does not authorize this exact background health query.
        if (miSoundHealthQuery && caller.getApplicationInfo() != null
                && PKGUtils.isSystemApp(caller.getApplicationInfo())) return null;
        var role = WakeTargetSnapshot.cached(caller);
        if (role == null) return "调用应用的系统角色待确认";
        return role.protectionReason();
    }

    public static boolean isUserFacingCaller(String pkg, int uid) {
        if (uid < Process.FIRST_APPLICATION_UID) return false;
        AppRecord caller = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        return caller != null && caller.getUid() == uid
                && (caller.getAppState().isVisible() || hasDynamicExemption(caller)
                || LaunchFreezeGuard.remainingMs(caller.getPackageNameWithUser(), SystemClock.uptimeMillis()) != 0);
    }

    public static boolean isVisibleCaller(String pkg, int uid) {
        if (pkg == null || uid < Process.FIRST_APPLICATION_UID) return false;
        AppRecord caller = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        return caller != null && caller.getUid() == uid && caller.getAppState().isVisible();
    }

    public static long taskRefreezeDelay() {
        return Math.min(GlobalConfigs.freezeInterval(), 1_500L);
    }

    public static boolean shouldBlockProviderCall(AppRecord target, String authority, String caller, int uid) {
        if (target == null || !FrozenUidIndex.contains(target.getUid())) return false;
        boolean miSoundHealthQuery = ProviderProcessingPolicy.isMiSoundHealthQuery(caller, target.getPackageName(), authority)
                && uid >= Process.FIRST_APPLICATION_UID && target.getUserId() == PKGUtils.getUserId(uid);
        if (!miSoundHealthQuery) return shouldBlockComponentCall(target, "Provider", authority, caller, uid, null);

        if (UnfreezeTicket.scoped(target.getUid(), target.freezeGeneration()) != null) return false;
        String reason = backgroundWakeBlock(target);
        if (reason == null) reason = backgroundCallerBlock(caller, uid, target.getUid(), true);
        noteComponentCall(target, "Provider", authority, caller, uid, null, reason, "小米音效后台查询运动健康");
        return reason == null;
    }

    public static boolean shouldBlockComponentCall(AppRecord target, String source, String name, String caller, int uid,
                                                   String action) {
        if (target == null || !FrozenUidIndex.contains(target.getUid())) return false;
        String targetBlock = backgroundWakeBlock(target);
        String reason = targetBlock == null ? backgroundCallerBlock(caller, uid, target.getUid()) : targetBlock;
        noteComponentCall(target, source, name, caller, uid, action, reason);
        return reason == null;
    }

    public static void noteBlockedBackgroundCall(AppRecord target, String source, String name, String caller, int uid,
                                                 String action) {
        noteComponentCall(target, source, name, caller, uid, action, null);
    }

    private static void noteComponentCall(AppRecord target, String source, String name, String caller, int uid,
                                          String action, String reason) {
        noteComponentCall(target, source, name, caller, uid, action, reason, "已确认后台跨应用调用");
    }

    private static void noteComponentCall(AppRecord target, String source, String name, String caller, int uid,
                                          String action, String reason, String blockReason) {
        boolean blocked = reason == null;
        if (target.markWakeObservation(SystemClock.elapsedRealtime(), LOG_INTERVAL_MS, blocked)) {
            Handlers.log.post(() -> Log.i("后台唤醒 -> " + target.getPackageNameWithUser() + " 来源=" + source
                    + (blocked ? " 处理=拦截 原因=" + blockReason : " 处理=放行 原因=" + reason)
                    + " 调用UID=" + uid + " 目标=" + name + " callerPackage=" + caller
                    + " targetUid=" + target.getUid() + " userId=" + target.getUserId() + " action=" + action));
        }
    }

    static boolean hasDynamicExemption(AppRecord app) {
        var state = app.getAppState();
        return state.isOverlay() || state.isWaitingNotification() || state.isAudio()
                || state.isLocation() || state.isCamera() || state.isRecording() || state.isVpn()
                || state.isNetworkActive() || state.taskProtectionRemainingMs() > 0L;
    }

    /** First failed guard, in policy order. Also drives the boolean policy to keep the two aligned. */
    public static String restrictionBlock(AppRecord app) {
        if (app == null) return "目标应用记录不可用";
        if (!AppConfigs.limitsFrozenWake(app.getPackageName(), app.getUserId()))
            return "后台唤醒限制已关闭";
        String block = backgroundTargetBlock(app, true);
        if (block != null) return block;
        return hasDynamicExemption(app) ? "动态任务受保护" : null;
    }

    public static String registeredStateReceiverBlock(AppRecord app, String action) {
        if (app == null) return "目标应用记录不可用";
        if (hasDynamicExemption(app)) return "动态任务受保护";
        return backgroundTargetBlock(app, Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_SCREEN_OFF.equals(action));
    }

    public static boolean verifiedPushSender(String action, String pkg, int uid) {
        if (!BroadcastUnfreezePolicy.isVerifiedPushSender(action, pkg, uid)) return false;
        AppRecord sender = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        return sender != null && sender.getUid() == uid;
    }

    /** The confirmed self-timer rule is independent of the network and push wake preferences. */
    public static boolean isFrozenBackgroundTimerTarget(AppRecord app) {
        return canSkipBackgroundWake(app);
    }

    public static boolean maySkipRestrictedBroadcast(String action, boolean ordered, boolean sticky,
                                                     boolean hasResult, boolean hasOptions) {
        return restrictedBroadcastBlock(action, ordered, sticky, hasResult, hasOptions) == null;
    }

    public static String restrictedBroadcastBlock(String action, boolean ordered, boolean sticky,
                                                   boolean hasResult, boolean hasOptions) {
        if (ordered) return "有序广播";
        if (sticky) return "粘性广播";
        if (hasResult) return "广播带完成回调";
        if (hasOptions) return "广播带系统派发选项";
        return isOrdinaryWakeBroadcast(action) ? null : "广播动作受保护";
    }

    public static boolean isOrdinaryWakeBroadcast(String action) {
        if (action == null || isPowerStateBroadcast(action) || BroadcastUnfreezePolicy.requiresSystemSender(action))
            return false;
        return switch (action) {
            case Intent.ACTION_SHUTDOWN, Intent.ACTION_REBOOT, Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_USER_UNLOCKED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BATTERY_LOW,
                    Intent.ACTION_BATTERY_OKAY,
                    Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED,
                    Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_CONFIGURATION_CHANGED, Intent.ACTION_HEADSET_PLUG,
                    Intent.ACTION_MEDIA_BUTTON, Intent.ACTION_CLOSE_SYSTEM_DIALOGS, Intent.ACTION_PACKAGE_RESTARTED,
                    PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED,
                    "android.intent.action.SIM_STATE_CHANGED" -> false;
            default -> true;
        };
    }

    public static String defaultSystemBroadcastReason(String action, boolean screenOn, boolean packageUri) {
        if (action == null) return null;
        return switch (action) {
            case Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_REPLACED,
                    Intent.ACTION_PACKAGE_CHANGED -> packageUri ? "冻结应用无需后台观察其他应用变化" : null;
            case "android.net.conn.CONNECTIVITY_CHANGE", "android.net.wifi.SCAN_RESULTS",
                    "android.net.wifi.WIFI_STATE_CHANGED", "android.net.wifi.STATE_CHANGE",
                    "android.net.wifi.RSSI_CHANGED", "android.bluetooth.adapter.action.STATE_CHANGED",
                    "android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED" -> screenOn ? null : "息屏网络状态更新";
            default -> null;
        };
    }

    /** Live system updates whose state is available independently of receiver delivery. */
    public static String frozenSystemUpdateReason(String action, String callerPackage, int callerUid,
                                                  int flags, boolean ordered, boolean sticky,
                                                  boolean initialSticky, boolean hasResult) {
        if (action == null || ordered || initialSticky || hasResult)
            return null;
        if (Intent.ACTION_USER_PRESENT.equals(action) && !sticky && trustedUnlockSender(callerPackage, callerUid))
            return "解锁仅恢复实际操作目标";
        if (callerUid != Process.SYSTEM_UID) return null;
        boolean registeredOnly = (flags & Intent.FLAG_RECEIVER_REGISTERED_ONLY) != 0;
        // BatteryService may send from a system context without an attributed package.
        boolean trustedSystem = callerPackage == null || "android".equals(callerPackage);
        if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
            // Filter live fan-out; the framework retains its sticky state and initial replay.
            return registeredOnly && trustedSystem
                    ? "电量快照仅跳过已冻结后台接收者" : null;
        }
        // USB_STATE is a sticky state snapshot. Filter the live recipient list only;
        // initial replay, the stored snapshot and the broadcast flags belong to the platform.
        if (isPowerStateBroadcast(action))
            return trustedSystem && (!sticky || ACTION_USB_STATE.equals(action)) ? POWER_UPDATE_REASON : null;
        if (trustedSystem && isNetworkStateSnapshot(action))
            return "网络状态快照不唤醒已冻结的后台接收者";
        if (sticky) return null;
        // System broadcasts can have no attributed package on vendor builds.
        if (trustedSystem) {
            String passiveReason = passiveSystemFanoutReason(action);
            if (passiveReason != null) return passiveReason;
        }
        if (!trustedSystem) return null;
        return switch (action) {
            case PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> registeredOnly ? "打盹状态更新" : null;
            case WifiManager.RSSI_CHANGED_ACTION -> "无线信号强度更新";
            case WifiManager.SCAN_RESULTS_AVAILABLE_ACTION ->
                    "android".equals(callerPackage) ? "无线网络扫描结果更新" : null;
            default -> null;
        };
    }

    public static String frozenPackageRestartReason(String action, String callerPackage, int callerUid,
                                                    boolean ordered, boolean sticky, boolean hasResult) {
        return Intent.ACTION_PACKAGE_RESTARTED.equals(action) && callerUid == Process.SYSTEM_UID
                && (callerPackage == null || "android".equals(callerPackage)) && !ordered && !sticky && !hasResult
                ? "无关应用停止不唤醒后台接收者" : null;
    }

    private static boolean isNetworkStateSnapshot(String action) {
        return WifiManager.WIFI_STATE_CHANGED_ACTION.equals(action)
                || WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(action)
                || "android.net.conn.CONNECTIVITY_CHANGE".equals(action);
    }

    public static boolean isLegacyOrderedStateAction(String action) {
        return Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_SCREEN_OFF.equals(action)
                || PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action);
    }

    public static String frozenLegacyOrderedStateReason(String action, String sender, int uid, int flags,
            boolean sticky, boolean hasResult, String localResultReceiver) {
        int required = Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND;
        if (sticky || uid != Process.SYSTEM_UID || !"android".equals(sender) || (flags & required) != required)
            return null;
        if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action))
            return hasResult && localResultReceiver != null
                    && localResultReceiver.startsWith("com.android.server.DeviceIdleController$")
                    ? "打盹状态更新，保留有序系统维护回执" : null;
        if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_SCREEN_OFF.equals(action)) {
            if (!hasResult) return "有序屏幕状态更新不唤醒已冻结的后台接收者";
            if (localResultReceiver != null && localResultReceiver.startsWith("com.android.server.power.Notifier$"))
                return "有序屏幕状态更新，保留电源系统回执";
        }
        return null;
    }

    public static boolean isDozeMaintenanceResult(String action, String callerPackage, int callerUid,
                                                  boolean localBinder, String callbackClass) {
        return PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action) && callerUid == Process.SYSTEM_UID
                && callerPackage == null && localBinder && callbackClass != null
                && callbackClass.startsWith("com.android.server.DeviceIdleController$");
    }

    public static boolean isPassiveSystemFanout(String action) {
        return isPowerStateBroadcast(action) || passiveSystemFanoutReason(action) != null;
    }

    public static boolean isPowerStateBroadcast(String action) {
        return Intent.ACTION_POWER_CONNECTED.equals(action) || Intent.ACTION_POWER_DISCONNECTED.equals(action)
                || BatteryManager.ACTION_CHARGING.equals(action) || BatteryManager.ACTION_DISCHARGING.equals(action)
                || ACTION_USB_STATE.equals(action);
    }

    private static String passiveSystemFanoutReason(String action) {
        if (Intent.ACTION_USER_PRESENT.equals(action)) return "解锁仅恢复实际操作目标";
        if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(action)) return "关闭系统弹窗不唤醒后台接收者";
        return null;
    }

    private static boolean trustedUnlockSender(String pkg, int uid) {
        if (uid == Process.SYSTEM_UID) return pkg == null || "android".equals(pkg);
        if (!"com.android.systemui".equals(pkg)) return false;
        AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        return app != null && app.getUid() == uid && PKGUtils.isSystemApp(app.getApplicationInfo());
    }

    static boolean maySkipBatchOomWake(String source, int procState, boolean exempt,
                                      boolean foregroundActivities, int activeReceivers) {
        if ("START_RECEIVER".equals(source)) return activeReceivers == 0;
        return activeReceivers == 0 && procState >= 4 && !exempt && !foregroundActivities
                && (isVisibilityRecheck(source) || "ALLOWLIST".equals(source));
    }

    public static boolean maySkipBackgroundOomWake(String source, int procState, int adjustment,
                                                    boolean protectedByFramework) {
        return isVisibilityRecheck(source)
                && procState >= PROCESS_STATE_CACHED_ACTIVITY && adjustment >= CACHED_APP_MIN_ADJ
                && !protectedByFramework;
    }

    static boolean maySkipUnprotectedReconfiguration(String source, int procState, int adjustment,
                                                       boolean protectedByFramework, boolean unboundBackground) {
        return "OOM_ADJ_RECONFIGURATION".equals(source) && unboundBackground && !protectedByFramework
                && procState >= PROCESS_STATE_CACHED_ACTIVITY && adjustment >= CACHED_APP_MIN_ADJ;
    }

    private static boolean isVisibilityRecheck(String source) {
        return "ACTIVITY".equals(source) || "UI_VISIBILITY".equals(source) || "OOM_ADJ_FOLLOW_UP".equals(source);
    }

    static boolean maySkipUnrelatedOomReevaluation(String source, int procState, boolean exempt,
                                                  boolean hasForegroundActivities, boolean hasAdjSource,
                                                  boolean unrelatedProviderRelease, boolean unrelatedProcessExit) {
        // TOP and BOUND_TOP can represent current user work. An isolated OOM pass by itself
        // does not authorize a frozen application in a lower state or prove an IPC dependency.
        if (procState < 4 || exempt || hasForegroundActivities || hasAdjSource) return false;
        return isVisibilityRecheck(source) || "OOM_ADJ_RECONFIGURATION".equals(source)
                || "ALLOWLIST".equals(source) || "UID_IDLE".equals(source)
                || "REMOVE_TASK".equals(source) || "RESTRICTION_CHANGE".equals(source)
                || ("REMOVE_PROVIDER".equals(source) && unrelatedProviderRelease)
                || ("PROCESS_END".equals(source) && unrelatedProcessExit);
    }

    public static boolean usesUserAndNetworkWakeOnly(String packageName) {
        return BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(packageName);
    }

    /** Only an OOM recomputation belongs here. Direct AMS component delivery has its own contracts. */
    static boolean isWechatPassiveRecheck(String source, int procState, boolean unboundBackground,
                                          boolean unrelatedProviderRelease, boolean unrelatedProcessExit) {
        if (procState < PROCESS_STATE_SERVICE || !unboundBackground) return false;
        return isVisibilityRecheck(source) || "ALLOWLIST".equals(source) || "OOM_ADJ_RECONFIGURATION".equals(source)
                || ("REMOVE_PROVIDER".equals(source) && unrelatedProviderRelease)
                || ("PROCESS_END".equals(source) && unrelatedProcessExit);
    }

    static boolean hasOnlyImplicitRetentionCpuTime(int procState, int adj, int maxAdj, int cpuReasons,
                                                    int implicitCpuReasons) {
        return procState == PROCESS_STATE_LAST_ACTIVITY && adj >= PREVIOUS_APP_MIN_ADJ && adj <= PREVIOUS_APP_MAX_ADJ
                && maxAdj >= CACHED_APP_MIN_ADJ && cpuReasons == 0
                && implicitCpuReasons == IMPLICIT_CPU_TIME_FROM_OWN_ADJ;
    }

    static boolean isBackgroundRetentionPriority(int procState, int adj, String adjType) {
        if (procState >= PROCESS_STATE_CACHED_ACTIVITY) return adj >= CACHED_APP_MIN_ADJ;
        if (procState != PROCESS_STATE_LAST_ACTIVITY) return false;
        if ("previous-expired".equals(adjType)) return adj >= CACHED_APP_MIN_ADJ;
        return adj >= PREVIOUS_APP_MIN_ADJ && adj <= PREVIOUS_APP_MAX_ADJ
                && ("previous".equals(adjType) || "recent-provider".equals(adjType));
    }

    static boolean isInheritedRetentionPriority(int hostState, int hostAdj,
                                                int childState, int childAdj, String childType) {
        return hostState == PROCESS_STATE_LAST_ACTIVITY && childState == hostState
                && hostAdj >= PREVIOUS_APP_MIN_ADJ && hostAdj < PREVIOUS_APP_MAX_ADJ
                && childAdj == hostAdj + 1 && "service".equals(childType);
    }

    /** The memory retention classification is useful only inside the matching system OOM callback. */
    static boolean maySkipRetentionOomWake(String source, int procState, int adj, String adjType,
                                          boolean unboundBackground, boolean confirmedProviderRelease,
                                          boolean unrelatedProviderRelease) {
        if (!unboundBackground) return false;
        boolean providerRelease = "REMOVE_PROVIDER".equals(source);
        if (providerRelease) {
            if (procState >= PROCESS_STATE_CACHED_ACTIVITY && adj >= CACHED_APP_MIN_ADJ)
                return confirmedProviderRelease || unrelatedProviderRelease;
            if (!confirmedProviderRelease) return false;
        } else if (!isVisibilityRecheck(source)) {
            return false;
        }
        return procState == PROCESS_STATE_LAST_ACTIVITY && adj >= PREVIOUS_APP_MIN_ADJ && adj <= PREVIOUS_APP_MAX_ADJ
                && ("recent-provider".equals(adjType) || (!providerRelease && "previous".equals(adjType)));
    }

    private static String backgroundTargetBlock(AppRecord app, boolean targetsHostUid) {
        if (!app.isFrozen()) return "应用当前未标记冻结";
        if (app.getAppState().isVisible()) return "应用窗口可见";
        if (!FrozenUidIndex.matchesExclusiveOwner(app.getUid(), app.getPackageName(), app.freezeGeneration()))
            return "未确认当前冻结由此应用独占 UID";
        if (AppConfigs.isWhiteApp(app.getPackageName(), app.getUserId())) return "应用在白名单";
        if (LaunchFreezeGuard.remainingMs(app.getPackageNameWithUser(), SystemClock.uptimeMillis()) != 0L)
            return "应用在启动保护期";
        if (!allTrackedProcessesFrozen(app, targetsHostUid)) return "未确认所有受管进程冻结";
        var decision = WakeTargetSnapshot.cached(app);
        if (decision == null) return "系统角色保护状态待确认";
        return decision.protectedTarget() ? "已命中保护：" + decision.protectionReason() : null;
    }

    private static boolean allTrackedProcessesFrozen(AppRecord app, boolean targetsHostUid) {
        List<ProcessRecord> processes = app.getProcessRecords();
        int size = processes.size();
        if (size == 0 || size > MAX_PROCESSES_TO_REVIEW)
            return false;
        int checked = 0;
        boolean foundFrozenTarget = false;
        for (ProcessRecord process : processes) {
            if (++checked > MAX_PROCESSES_TO_REVIEW) return false;
            int processUid = process.getRunningUid();
            if (mayIgnoreIsolatedProcess(targetsHostUid, app.getUid(), processUid)) continue;
            if (processUid != app.getUid() || !process.isFrozen())
                return false;
            foundFrozenTarget = true;
        }
        return foundFrozenTarget;
    }

    /** A host-UID decision excludes separately sandboxed child processes. */
    static boolean mayIgnoreIsolatedProcess(boolean targetsHostUid, int applicationUid, int processUid) {
        return targetsHostUid && applicationUid > 0 && processUid > 0 && processUid != applicationUid
                && applicationUid / PER_USER_UID_RANGE == processUid / PER_USER_UID_RANGE
                && processUid % PER_USER_UID_RANGE >= FIRST_ISOLATED_APP_ID;
    }

    public static boolean canHoldOrdinaryWork(AppRecord app) {
        return canSkipBackgroundWake(app);
    }

    public static boolean isGlobalAutostartBroadcast(String action, int flags, boolean ordered, boolean sticky,
                                                     boolean hasResult, boolean hasOptions) {
        return action != null && !action.isEmpty() && !action.startsWith("android.")
                && !BroadcastUnfreezePolicy.isPushAction(action)
                && (flags & (Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)) == 0
                && restrictedBroadcastBlock(action, ordered, sticky, hasResult, hasOptions) == null;
    }

    public static String globalAutostartSenderBlock(String pkg, int uid, int pid) {
        if (pkg == null || pid <= 0) return "发送进程身份待确认";
        String reason = backgroundCallerBlock(pkg, uid, -1);
        if (reason != null) return reason;
        AppRecord caller = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        if (caller == null || caller.getUid() != uid) return "发送应用身份待确认";
        if (PKGUtils.isSystemApp(caller.getApplicationInfo())) return "系统发送方";
        // A platform delegate can carry an application's UID. Require its actual sender PID too.
        List<ProcessRecord> processes = caller.getProcessRecords();
        if (processes.size() > MAX_PROCESSES_TO_REVIEW) return "发送应用进程超过检查上限";
        for (ProcessRecord process : processes)
            if (process.getPid() == pid && process.getRunningUid() == uid) return null;
        return "发送 PID 与 UID 归属不匹配";
    }

    public static String globalAutostartReceiverBlock(AppRecord target, int senderUid) {
        if (target.getUid() == senderUid) return "发送和接收属于同一 UID";
        if (target.getUserId() != PKGUtils.getUserId(senderUid)) return "接收者属于其他用户空间";
        if (PKGUtils.isSystemApp(target.getApplicationInfo())) return "系统接收者";
        if (UnfreezeTicket.scoped(target.getUid(), target.freezeGeneration()) != null) return "接收者有有效业务券";
        return backgroundWakeBlock(target);
    }

    public static AppRecord backgroundPeerBroadcastTarget(Intent intent, int userId, int senderUid,
            String senderPackage, boolean ordered, boolean sticky, boolean hasResult, boolean hasOptions) {
        if (!isOrdinaryWakeBroadcast(intent.getAction()) || ordered || sticky || hasResult || hasOptions
                || intent.getSelector() != null || intent.getData() != null || intent.getClipData() != null
                || (intent.getFlags() & (Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) != 0)
            return null;
        var component = intent.getComponent();
        String pkg = component == null ? intent.getPackage() : component.getPackageName();
        if (userId < 0 || pkg == null || pkg.equals(senderPackage)
                || GlobalConfigs.shouldTemporaryUnfreezeBroadcast(intent.getAction())) return null;
        AppRecord target = AppService.getCached(pkg, userId);
        return target != null && FrozenUidIndex.contains(target.getUid()) && canSkipBackgroundWake(target)
                && isKnownBackgroundCaller(senderPackage, senderUid, target.getUid()) ? target : null;
    }

    public static boolean mayDeferStateBroadcast(String action, int callerUid, int flags, boolean ordered,
                                                boolean initialSticky, boolean hasResultCallback,
                                                boolean occupiedOptions, boolean screenOn) {
        int required = Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_REPLACE_PENDING;
        return !screenOn && !ordered && !initialSticky && !hasResultCallback && !occupiedOptions
                && callerUid == Process.SYSTEM_UID && isSnapshotAction(action)
                && (flags & required) == required && (flags & Intent.FLAG_RECEIVER_FOREGROUND) == 0;
    }

    public static boolean maySkipRegisteredStateBroadcast(String action, int callerUid, int flags,
                                                          boolean ordered, boolean sticky, boolean hasResult,
                                                          boolean modernQueue) {
        return registeredStateBroadcastBlock(action, callerUid, flags, ordered, sticky, hasResult, modernQueue) == null;
    }

    public static String registeredStateBroadcastBlock(String action, int callerUid, int flags,
                                                        boolean ordered, boolean sticky, boolean hasResult,
                                                        boolean modernQueue) {
        if (callerUid != Process.SYSTEM_UID) return "发送方不是系统 UID";
        if (ordered) return "有序广播";
        if (sticky) return "粘性广播";
        if ((flags & Intent.FLAG_RECEIVER_REGISTERED_ONLY) == 0) return "广播未限定动态接收器";
        // The modern queue completes the system screen-transition callback even with zero receivers.
        if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_SCREEN_OFF.equals(action))
            return !hasResult || modernQueue ? null : "旧广播队列需要完成回调";
        if (!Intent.ACTION_TIME_TICK.equals(action)) return "广播动作不在基础规则内";
        return hasResult ? "广播带完成回调" : null;
    }

    private static boolean isSnapshotAction(String action) {
        return Intent.ACTION_BATTERY_CHANGED.equals(action)
                || android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(action);
    }

    public static void observe(AppRecord app, String source, boolean deferred) {
        String action = deferred ? "请求系统延后" : "系统处理";
        if (app == null || !app.isFrozen() || !AppConfigs.limitsFrozenWake(app.getPackageName(), app.getUserId())
                || !app.markWakeObservation(SystemClock.elapsedRealtime(), LOG_INTERVAL_MS, deferred))
            return;
        Handlers.log.post(() -> {
            String message = "后台唤醒 -> " + app.getPackageNameWithUser() + " 来源=" + source + " 处理=" + action;
            if (deferred)
                Log.i(message);
            else
                Log.d(message);
        });
    }
}
