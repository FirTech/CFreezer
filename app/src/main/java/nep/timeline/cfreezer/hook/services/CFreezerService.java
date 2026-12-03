package nep.timeline.cfreezer.hook.services;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.handlers.AudioHandler;
import nep.timeline.cfreezer.hook.hooks.android.oom.OomAdjustmentHook;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverState;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.FrozenPathPolicy;
import nep.timeline.cfreezer.hook.utils.FrozenAppRecovery;
import nep.timeline.cfreezer.hook.utils.FreezeEligibility;
import nep.timeline.cfreezer.hook.utils.FreezeVerificationResult;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.InputMethodData;
import nep.timeline.cfreezer.hook.utils.LaunchFreezeGuard;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.ProcessIdentity;
import nep.timeline.cfreezer.hook.utils.StartupFreezeGuard;
import nep.timeline.cfreezer.hook.utils.ThawPolicy;
import nep.timeline.cfreezer.hook.utils.UidFreezeFollowerPolicy;
import nep.timeline.cfreezer.shared.util.DecisionReasonLabels;
import nep.timeline.cfreezer.shared.util.FreezeStatePolicy;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.hook.utils.ForegroundAppResolver;
import nep.timeline.cfreezer.hook.utils.ForegroundPriority;
import nep.timeline.cfreezer.hook.utils.ScreenOffForegroundPolicy;
import nep.timeline.cfreezer.hook.utils.FreezeObservability;
import nep.timeline.cfreezer.hook.utils.FrameworkFreezeState;

public class CFreezerService {

    private static volatile boolean lifecycleReady;
    private static final ConcurrentHashMap<AppRecord, UnfreezeTicket> PROVIDER_THAWS_IN_FLIGHT =
            new ConcurrentHashMap<>();

    public static void setLifecycleReady(boolean ready) {
        lifecycleReady = ready;
        if (!ready) Log.w("生命周期入口不完整，暂停自动冻结，解冻恢复仍可用");
    }

    private static final long V2_VERIFICATION_RETRY_DELAY_MS = 1_000L;

    public static void freezer(AppRecord appRecord) {
        freezeApp(appRecord, false);
    }

    public static void retryV2Verification(AppRecord appRecord, int generation) {
        String outcome;
        if (appRecord.freezeGeneration() != generation) {
            outcome = "跳过 原因=冻结状态已变化";
        } else if (CFreezerHandler.shouldDeferFreezeUntilDeadline(appRecord, false)) {
            outcome = "跳过 原因=仍在解冻保护期";
        } else {
            outcome = freezeApp(appRecord, true);
        }
        Log.i(CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(), "V2 验证重试", "结果=" + outcome));
    }

    private static String freezeApp(AppRecord appRecord, boolean verificationRetry) {
        if (!lifecycleReady)
            return "跳过 原因=核心未就绪";
        if (appRecord == null || appRecord.getFreezeMethodChange() != null)
            return "跳过 原因=冻结方式正在切换或应用已退出";
        if (nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral.isExecutionProtected(appRecord))
            return "跳过 原因=周期任务执行中";

        // The push wait window ends with the freeze attempt, whether it expired or the notification
        // already landed. Leaving the flag set would report "等待推送响应" forever.
        appRecord.getAppState().setWaitingNotification(false);

        // A refreeze that closes a kernel packet wake is machinery: it must not be counted as
        // freeze activity, or an idle IM application shows hundreds of freeze/thaw pairs a day.
        // Read (not consume) at the end: an attempt that bails out early must leave the window open
        // for the refreeze that actually happens a few seconds later.
        var broadcastWindow = appRecord.getAppState().getBroadcastWindow();
        long broadcastNow = android.os.SystemClock.elapsedRealtime();
        long remaining = broadcastWindow.remaining(broadcastNow);
        if (remaining > 0) {
            if (!verificationRetry)
                CFreezerHandler.scheduleRefreezeAtLeast(appRecord, remaining);
            return "跳过 原因=广播处理中";
        }
        boolean broadcastRefreeze = broadcastWindow.active();
        boolean mechanicalCycle = appRecord.isMechanicalWake();
        boolean recurringFrameworkWake = appRecord.recoveryHold()
                .isRepeatedFrameworkWake(android.os.SystemClock.uptimeMillis());

        FreezeEligibility.Decision eligibility = FreezeEligibility.forRecord(appRecord);
        if (!eligibility.eligible()) {
            if (eligibility.reason() == FreezeEligibility.Reason.CONTROL_APPLICATION)
                clearControlApplicationState(appRecord);
            return "跳过 原因=" + eligibility.reason();
        }

        long recoveryHoldMs = appRecord.recoveryHold().remainingMs(android.os.SystemClock.uptimeMillis());
        if (recoveryHoldMs > 0L) {
            if (!verificationRetry)
                CFreezerHandler.scheduleRefreezeAtLeast(appRecord, recoveryHoldMs);
            return "跳过 原因=解冻保护期";
        }

        long screenGraceMs = ScreenOffForegroundPolicy.remainingGraceMs(android.os.SystemClock.elapsedRealtime());
        if (appRecord.getAppState().isVisible() && screenGraceMs > 0L) {
            if (!verificationRetry)
                CFreezerHandler.sendFreezeMessage(appRecord, screenGraceMs);
            return "跳过 原因=息屏宽限期";
        }

        long launchProtectionMs = LaunchFreezeGuard.remainingMs(
                appRecord.getPackageNameWithUser(),
                android.os.SystemClock.uptimeMillis()
        );
        if (launchProtectionMs > 0L) {
            // Publish the reason so the application list can say "启动保护" instead of nothing.
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "freeze_skip_launch");
            if (!verificationRetry)
                CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, launchProtectionMs);
            return "跳过 原因=启动保护";
        }

        // A delayed freeze request can outlive an activity transition; the three foreground
        // sources below must all agree the application is in the background before anything is
        // written, because per-app force options only apply in the background.
        if (isForegroundNow(appRecord)) {
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "freeze_skip_foreground");
            // A slower retry covers a missing activity callback without polling a known visible app.
            long delay = Boolean.TRUE.equals(ForegroundAppResolver.resumedStateOf(
                    appRecord.getPackageName(), appRecord.getUserId()))
                    ? exemptionRecheckDelayMs() : GlobalConfigs.freezeInterval();
            if (!verificationRetry)
                CFreezerHandler.sendFreezeMessage(appRecord, delay);
            return "跳过 原因=应用在前台";
        }

        // Another module may have pinned this application's adj to keep LMKD away from it. The
        // framework still counts it as background, so it is frozen like any other; one line makes
        // that visible instead of leaving the user wondering why a "protected" app still freezes.
        if (ForegroundPriority.hasExternalKeepAlivePin(appRecord.getProcessRecords())) {
            Log.d(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(), "忽略外部优先级", "AMS判定=后台，照常冻结"));
        }

        // Already in the desired state: several hooks schedule a freeze on every screen-off or
        // activity switch, and each of those used to log and count another "冻结成功" though nothing
        // changed. That is what made one idle IM session show dozens of freezes with no thaws.
        if (isAlreadyFullyFrozen(appRecord)) {
            Log.d(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(), "冻结跳过", "原因=进程已全部冻结"));
            return "跳过 原因=进程已全部冻结";
        }

        String protectedReason = appRecord.protectedReason();
        if (protectedReason != null) {
            if ("输入法".equals(protectedReason)) {
                Log.i(CFreezerLogFormatter.formatDecisionLine(
                        appRecord.getLogTarget(), "豁免冻结", "原因=输入法",
                        DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_INPUT, 0L));
                FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                        DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_INPUT, 0L,
                        android.os.SystemClock.elapsedRealtime());
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "exempt_input");
            }
            return "跳过 原因=" + protectedReason;
        }

        if (deferExecutingService(appRecord, !verificationRetry))
            return "跳过 原因=AMS 服务回调执行中";
        if (deferActiveReceiver(appRecord, !verificationRetry))
            return "跳过 原因=广播接收器执行中";
        nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot.cached(appRecord);

        boolean systemApplication = PKGUtils.isSystemApp(appRecord.getApplicationInfo());
        if (systemApplication && !FrozenRW.isSystemApplicationFreezeSupported()) {
            if (appRecord.isFrozen()) {
                thaw(appRecord, UnfreezeTicket.KernelThawSource.SYSTEM_FREEZE_UNSUPPORTED);
            }
            return "跳过 原因=当前冻结方式不支持系统应用";
        }

        // Set when the ledger already says frozen and the cgroup disagrees: a repair, not a new
        // running-to-frozen transition.
        boolean repairing = false;
        if (appRecord.isFrozen()) {
            if (reconcileFrozenState(appRecord)) {
                return "跳过 原因=已确认冻结";
            }
            // Process churn, not a real thaw: a helper process spawned after the uid cgroup was
            // frozen lands unfrozen. Freeze only the newcomers and keep the ledger, instead of
            // reporting and counting another freeze for an application that never woke up.
            if (freezeNewcomersQuietly(appRecord)) {
                return "已确认冻结";
            }
            // The platform's own cached-app freezer (or a wake that bypassed our hooks) dropped the
            // freeze while the ledger still records it. The running-to-frozen transition was
            // counted when it happened, so the repair must not add a freeze or a phantom thaw to
            // the dashboard -- that accounting is what made an idle application show dozens.
            repairing = true;
            Log.d(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(), "冻结校正", "实际已解冻，重新写入"));
        }

        long startupDelayMs = StartupFreezeGuard.remainingBlockMs();
        if (startupDelayMs > 0) {
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "延迟冻结", "原因=启动保护 保持=" + startupDelayMs + "ms",
                    DecisionReasonLabels.ACTION_DEFER, DecisionReasonLabels.REASON_STARTUP_GUARD, 0L));
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_DEFER, DecisionReasonLabels.REASON_STARTUP_GUARD, 0L,
                    android.os.SystemClock.elapsedRealtime());
            if (!verificationRetry)
                CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, startupDelayMs);
            return "跳过 原因=开机保护";
        }

        boolean forceFreeze = AppConfigs.isForceFreezeBackgroundLevel(appRecord.getPackageName(), appRecord.getUserId());
        if (!forceFreeze && shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId())) {
            long networkSampleDelay = NetworkSpeedMonitor.refreshBeforeFreeze(appRecord);
            if (networkSampleDelay > 0L) {
                if (!verificationRetry)
                    CFreezerHandler.sendFreezeMessage(appRecord, networkSampleDelay);
                return "跳过 原因=等待网络采样";
            }

            long audioSampleDelay = AudioHandler.prepareForFreeze(appRecord);
            if (audioSampleDelay > 0L) {
                if (!verificationRetry)
                    CFreezerHandler.sendFreezeMessage(appRecord, audioSampleDelay);
                return "跳过 原因=等待音频状态";
            }
            String monitorReason = monitorReasonCode(appRecord);
            String activeReason = dynamicReasonLabel(monitorReason);
            if (activeReason != null) {
                String reasonCode = DecisionReasonLabels.fromMonitorReasonCode(monitorReason);
                int repeated = appRecord.changeExemptionReason(monitorReason);
                if (repeated >= 0) {
                    String detail = "原因=" + activeReason + (repeated > 0 ? " 上一原因重复=" + repeated : "");
                    Log.i(CFreezerLogFormatter.formatDecisionLine(
                            appRecord.getLogTarget(), "豁免冻结", detail,
                            DecisionReasonLabels.ACTION_EXEMPT, reasonCode, 0L));
                    FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                            DecisionReasonLabels.ACTION_EXEMPT, reasonCode, 0L,
                            android.os.SystemClock.elapsedRealtime());
                }
                CoreMonitorNotifier.publishAppReason(appRecord, monitorReason);
                // Exemptions are state, not events: an application exempted here may go background
                // without producing another event (a media app that stops playing, a stale visible
                // claim that got corrected). Without a re-check it stays unfrozen for the rest of
                // the session -- the freeze never gets asked again.
                long recheckDelay = switch (monitorReason) {
                    case "NETWORK" -> NetworkSpeedMonitor.ACTIVE_RECHECK_MS;
                    case "TASK" -> Math.max(1, appRecord.getAppState().taskProtectionRemainingMs());
                    default -> exemptionRecheckDelayMs();
                };
                if (!verificationRetry)
                    CFreezerHandler.sendFreezeMessage(appRecord, recheckDelay);
                return "跳过 原因=" + activeReason;
            }

            if (shouldDeferForOverlayUi(appRecord)) {
                Log.i(CFreezerLogFormatter.formatDecisionLine(
                        appRecord.getLogTarget(), "豁免冻结", "原因=小窗",
                        DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_OVERLAY, 0L));
                FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                        DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_OVERLAY, 0L,
                        android.os.SystemClock.elapsedRealtime());
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "exempt_overlay");
                if (!verificationRetry)
                    CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
                return "跳过 原因=小窗可见";
            }
        }

        if (!forceFreeze && appRecord.getAppState().isAccountSyncActive()) {
            return "暂缓 原因=账户同步进行中";
        }

        if (!forceFreeze
                && shouldDeferForForegroundService(appRecord)) {
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "豁免冻结", "原因=前台服务",
                    DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_FOREGROUND_SERVICE, 0L));
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_FOREGROUND_SERVICE, 0L,
                    android.os.SystemClock.elapsedRealtime());
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "exempt_foreground_service");
            if (!verificationRetry)
                CFreezerHandler.sendFreezeMessage(appRecord, exemptionRecheckDelayMs());
            return "跳过 原因=前台服务";
        }

        if (!verificationRetry && !broadcastRefreeze
                && PostFreezeMemoryMaintenance.requestPreFreezeTrim(appRecord, systemApplication, mechanicalCycle || recurringFrameworkWake)) {
            CFreezerHandler.sendFreezeMessageIgnoreMessages(
                    appRecord,
                    PostFreezeMemoryMaintenance.preFreezeSettleDelayMs()
            );
            return "暂缓 原因=等待冻结前内存修剪";
        }

        // Spend this grace only when we are about to freeze. Startup protection or a sampling
        // delay can otherwise consume the entire window before the real freeze attempt.
        if (!verificationRetry && deferIdleServiceCleanup(appRecord))
            return "跳过 原因=等待系统清理后台服务";

        List<ProcessRecord> verifiedProcesses = new ArrayList<>();
        // Pids a SIGSTOP was dispatched to but which did not verify in time. The signal may still
        // land, so the rollback has to resume them even though they never counted as frozen.
        List<ProcessRecord> stopDispatchedPids = new ArrayList<>();
        StringJoiner frozenPids = new StringJoiner(" ");
        StringJoiner failedPids = new StringJoiner(" ");
        FreezeVerificationResult failedVerification = null;
        var attemptState = appRecord.getAppState();
        long freezeStartedAt = android.os.SystemClock.elapsedRealtime();
        int thawEpochAtStart = thawEpoch(appRecord);
        int lastUid = 0;
        int targetProcessCount = 0;
        String verifiedMode = null;
        boolean uidScopedFreeze = false;
        boolean uidOperationVerified = false;
        int uidOperationUid = -1;
        // The method that verified this uid's freeze. A uid-scoped write covers every process of the
        // uid, so the second and later processes take the shortcut below instead of writing again;
        // they still have to be told which method froze them, or they are marked frozen with no
        // method and the application list cannot render their tag (observed on multi-process apps).
        FrozenRW.Method uidVerifiedMethod = null;
        String uidVerifiedPath = null;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;

            // The record may describe a process instance that is gone (AMS still had the pid, or the
            // pid was recycled). Freezing on that identity would hit a stranger; skip it instead.
            long identity = processRecord.getStartTime();
            if (!ProcessIdentity.matches(processRecord.getPid(), identity)) {
                targetProcessCount++;
                failedPids.add(processRecord.getPid() + "(身份未知或已更换)");
                break;
            }

            if (AppConfigs.isWhiteProcess(processRecord.getProcessName(), appRecord.getUserId())
                    && FrozenRW.supportsProcessScopedWhiteList())
                continue;

            if (AppConfigs.isKillProcess(processRecord.getProcessName(), appRecord.getUserId())) {
                Log.i(CFreezerLogFormatter.formatHumanLine(appRecord.getLogTarget(), "杀死进程", processRecord.getProcessName()));
                killProcessSafely(processRecord);
                processRecord.setFrozen(false);
                continue;
            }

            targetProcessCount++;
            if (uidScopedFreeze && uidOperationVerified && uidOperationUid == processRecord.getRunningUid()) {
                lastUid = processRecord.getRunningUid();
                frozenPids.add(String.valueOf(processRecord.getPid()));
                // A uid-scoped write covers every process of the uid, so this one needs no write of
                // its own -- but it does need the method that write used. The previous code called
                // setFrozen(true) here, marking the process frozen while leaving its method null;
                // the application list renders the freeze tag from that method, so these processes
                // showed as frozen with no tag.
                if (UidFreezeFollowerPolicy.shouldCarryVerifiedMethod(
                        uidOperationVerified, uidOperationUid, processRecord.getRunningUid(), uidVerifiedMethod)) {
                    processRecord.reconcileFrozenState(true, uidVerifiedMethod, uidVerifiedPath);
                } else {
                    processRecord.setFrozen(true);
                }
                verifiedProcesses.add(processRecord);
                continue;
            }
            if (processRecord.isFrozen() && FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                verifiedProcesses.add(processRecord);
                lastUid = processRecord.getRunningUid();
                frozenPids.add(String.valueOf(processRecord.getPid()));
                uidScopedFreeze = FrozenRW.isUidScoped(processRecord.getFrozenMethod(), processRecord.getFrozenPath());
                uidOperationVerified = uidScopedFreeze;
                uidOperationUid = processRecord.getRunningUid();
                uidVerifiedMethod = processRecord.getFrozenMethod();
                uidVerifiedPath = processRecord.getFrozenPath();
                continue;
            }
            processRecord.setFrozen(false);

            int uid = processRecord.getRunningUid();
            int pid = processRecord.getPid();
            FreezeVerificationResult result = verificationRetry
                    ? FrozenRW.freezeV2AndVerify(uid, pid, systemApplication)
                    : FrozenRW.freezeAndVerify(uid, pid, systemApplication);
            if (!result.verified()) {
                if (thawEpoch(appRecord) != thawEpochAtStart) {
                    // Some other exemption (overlay window, audio, location) thawed the app while
                    // this freeze was running; its cgroup write is what the verification read back
                    // as 0. Honour that thaw and stay out of the counters.
                    Log.d(appRecord.getPackageNameWithUser() + " 冻结被并发解冻打断，放弃本次冻结");
                    thaw(appRecord, UnfreezeTicket.KernelThawSource.CONCURRENT_FREEZE_CANCEL);
                    return "取消 原因=并发解冻";
                }
                failedVerification = result;
                failedPids.add(pid + "(" + result.method() + "/" + result.status() + ")");
                if (result.writeSucceeded() && result.method() == FrozenRW.Method.SIGSTOP) {
                    stopDispatchedPids.add(processRecord);
                }
                processRecord.setFrozen(false);
                break;
            }
            lastUid = uid;
            frozenPids.add(String.valueOf(pid));
            processRecord.markFrozen(result);
            verifiedProcesses.add(processRecord);
            verifiedMode = modeDetail(result);
            uidScopedFreeze = FrozenRW.isUidScoped(result.method(), result.path());
            uidOperationVerified = uidScopedFreeze;
            uidOperationUid = uid;
            uidVerifiedMethod = result.method();
            uidVerifiedPath = result.path();
        }

        if (targetProcessCount == 0)
            return "跳过 原因=没有可冻结进程";

        if (shouldRollbackVerifiedProcesses(targetProcessCount, verifiedProcesses.size())) {
            boolean rollbackSucceeded = rollbackVerifiedProcesses(appRecord, verifiedProcesses, stopDispatchedPids)
                    && (failedVerification == null || failedVerification.status() != FreezeVerificationResult.Status.CANCEL_FAILED);
            String failed = failedPids.length() == 0 ? "未完成" : failedPids.toString();
            String failureDetail = "pid=" + failed
                    + " retry=" + verificationRetry + " rollback=" + rollbackSucceeded
                    + (failedVerification == null ? "" : " wrote=" + failedVerification.writeSucceeded()
                    + " path=" + (failedVerification.path() == null ? "?" : failedVerification.path()));
            String dispatched = stopDispatchedPids.isEmpty() ? "" : " 已发STOP数=" + stopDispatchedPids.size();
            Log.e(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(),
                    "冻结验证失败",
                    "pid=" + failed + " 已验证=" + verifiedProcesses.size() + "/" + targetProcessCount + dispatched,
                    DecisionReasonLabels.ACTION_ROLLBACK,
                    DecisionReasonLabels.REASON_PARTIAL,
                    android.os.SystemClock.elapsedRealtime() - freezeStartedAt
            ));
            FreezeObservability.recordFreezeVerificationFailure(appRecord.getPackageName(), appRecord.getUserId(),
                    failureDetail,
                    android.os.SystemClock.elapsedRealtime() - freezeStartedAt,
                    android.os.SystemClock.elapsedRealtime());
            Log.i(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(),
                    rollbackSucceeded ? "冻结回滚成功" : "冻结回滚失败",
                    "pid=" + frozenPids
            ));
            if (!verificationRetry && canRetryV2Verification(failedVerification, rollbackSucceeded)) {
                // The rollback advances the generation once. A concurrent thaw invalidates this request.
                boolean queued = CFreezerHandler.sendV2VerificationRetry(
                        appRecord, V2_VERIFICATION_RETRY_DELAY_MS, thawEpochAtStart + 1);
                Log.i(CFreezerLogFormatter.formatHumanLine(appRecord.getLogTarget(), "V2 验证重试",
                        "pid=" + failed + (queued ? " 已排队 delayMs=" + V2_VERIFICATION_RETRY_DELAY_MS
                                : " 未排队（已有冻结请求或队列不可用）")));
            }
            attemptState.setFreezeVerificationFailed(true);
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "freeze_verification_failed");
            return "失败 原因=" + failed + " 回滚=" + (rollbackSucceeded ? "成功" : "失败");
        }

        if (!shouldPublishFrozenState(targetProcessCount, verifiedProcesses.size()))
            return "失败 原因=冻结结果未确认";

        // The writes above took time; a thaw (overlay, audio, location, the user opening the app)
        // may have won while they were in flight. Publishing now would leave the application frozen
        // with no event left to undo it, so the loser of that race rolls its own writes back.
        if (thawEpoch(appRecord) != thawEpochAtStart) {
            rollbackVerifiedProcesses(appRecord, verifiedProcesses, stopDispatchedPids);
            Log.d(appRecord.getPackageNameWithUser() + " 冻结被并发解冻打断，放弃本次冻结");
            return "取消 原因=并发解冻";
        }

        // Flip the ledger before reporting the freeze. A resume event can arrive while the cgroup
        // writes above were still in flight; at that moment the activity hook read isFrozen() as
        // false and skipped its thaw, so nothing would ever undo this freeze and the user faced a
        // visible but unresponsive application (taps do nothing until the periodic unfreeze).
        appRecord.setFrozen(true);
        appRecord.bumpFreezeGeneration();
        if (eligibility.exclusiveUid() && lastUid == appRecord.getUid()
                && verifiedProcesses.stream().allMatch(process -> process.getRunningUid() == appRecord.getUid())) {
            FrozenUidIndex.markExclusiveOwner(appRecord.getUid(), appRecord.getPackageName(), appRecord.freezeGeneration());
        } else {
            FrozenUidIndex.mark(appRecord.getUid());
        }
        FrameworkFreezeState.mirrorFrozen(verifiedProcesses, true);
        FrameworkFreezeState.reportUidFrozen(lastUid, true);
        if (isForegroundNow(appRecord)) {
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "冻结回滚", "原因=冻结期间应用回到前台",
                    DecisionReasonLabels.ACTION_ROLLBACK, DecisionReasonLabels.REASON_VISIBLE, 0L));
            thaw(appRecord, UnfreezeTicket.KernelThawSource.FOREGROUND_FREEZE_ROLLBACK);
            return "取消 原因=冻结期间回到前台";
        }
        nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral.onRefrozen(appRecord);

        if (!repairing) FreezeObservability.observeTransition(appRecord, true, false);
        appRecord.getAppState().setFreezeVerificationFailed(false);
        broadcastWindow.refrozen(android.os.SystemClock.elapsedRealtime());
        long freezeCostMs = android.os.SystemClock.elapsedRealtime() - freezeStartedAt;
        String protection = FrozenPathPolicy.isSystemSharedUid(lastUid) ? " 系统共享UID保护=PID" : "";
        int repeatedExemptions = appRecord.changeExemptionReason(null);
        String repeatDetail = repeatedExemptions > 0 ? " 上一豁免重复=" + repeatedExemptions : "";
        String freezeLine = CFreezerLogFormatter.formatDecisionLine(
                appRecord.getLogTarget(),
                "冻结成功",
                "uid=" + lastUid + " pid=" + frozenPids + " mode=" + (verifiedMode == null ? currentModeDetail() : verifiedMode) + protection + repeatDetail
                        + (broadcastRefreeze ? " 广播补冻，跳过内存整理" : "")
                        + appRecord.getAppState().takeRefreezeLog(thawEpochAtStart),
                DecisionReasonLabels.ACTION_FREEZE,
                DecisionReasonLabels.REASON_OK,
                freezeCostMs
        );
        if (mechanicalCycle || repairing) {
            Log.d(freezeLine);
        } else {
            Log.i(freezeLine);
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK,
                    freezeCostMs, android.os.SystemClock.elapsedRealtime());
            FreezeObservability.recordFreezeDuration(freezeCostMs);
        }
        if (nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral.isExecutionProtected(appRecord)) {
            recoverFrozenApp(appRecord, "周期任务解冻");
            return "已冻结后恢复 原因=周期任务执行中";
        }
        if (deferExecutingService(appRecord, true) || deferActiveReceiver(appRecord, true))
            return "已冻结后恢复 原因=AMS 派发进行中";
        if (shouldDestroyNetworkSockets(appRecord))
            Handlers.network.post(() -> NetworkManagementService.socketDestroy(appRecord));
        NetworkSpeedMonitor.clear(appRecord);
        registerKernelNetworkMonitor(appRecord);
        // Starts the keepalive clock: no packet for a few minutes means the connection is at risk.
        NetworkEventUnfreeze.markActivity(appRecord);
        OomAdjustmentHook.applyForFrozenAppAsync(appRecord);
        if (!broadcastRefreeze)
            PostFreezeMemoryMaintenance.scheduleCompaction(appRecord, verifiedProcesses, systemApplication,
                    mechanicalCycle || recurringFrameworkWake);
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "freeze");
        CFreezerHandler.startFreezeVerification(appRecord);
        CFreezerHandler.sendIntervalUnfreezeMessage(
                appRecord,
                AppConfigs.intervalUnfreezeDelayMs(appRecord.getPackageName(), appRecord.getUserId())
        );
        return verificationRetry ? "成功 mode=" + verifiedMode + " pid=" + frozenPids : null;
    }

    static boolean canRetryV2Verification(FreezeVerificationResult result, boolean rollbackSucceeded) {
        return rollbackSucceeded && result != null && result.method() == FrozenRW.Method.V2
                && result.writeSucceeded()
                && (result.status() == FreezeVerificationResult.Status.NOT_FROZEN
                    || result.status() == FreezeVerificationResult.Status.UNVERIFIABLE);
    }

    static boolean shouldPublishFrozenState(int targetProcessCount, int verifiedProcessCount) {
        return targetProcessCount > 0 && targetProcessCount == verifiedProcessCount;
    }

    /**
     * How long an exempted application waits before the freeze decision is asked again.
     *
     * <p>Floor of 30 s: the ordinary interval re-asks every few seconds, which would only repeat the
     * same exemption line. The point of this timer is the exemption that ends silently, so a slower
     * cadence is enough and keeps the journal readable.
     */
    static long exemptionRecheckDelayMs() {
        return Math.max(GlobalConfigs.freezeInterval(), 30_000L);
    }

    /**
     * A thaw with nothing actually frozen is a no-op: every exemption handler (input method, audio,
     * provider, launch recovery) calls {@code thaw} before knowing whether the target was frozen,
     * and logging "解冻成功" for those made the journal look like an endless freeze/thaw loop. The
     * success line is only printed when the record or the real cgroup state said frozen beforehand.
     */
    static boolean shouldLogThaw(boolean hadFrozenState) {
        return hadFrozenState;
    }

    static boolean shouldRollbackVerifiedProcesses(int targetProcessCount, int verifiedProcessCount) {
        return targetProcessCount > 0 && verifiedProcessCount < targetProcessCount;
    }

    private static boolean rollbackVerifiedProcesses(
            AppRecord appRecord,
            List<ProcessRecord> verifiedProcesses,
            List<ProcessRecord> stopDispatchedPids
    ) {
        boolean rollbackSucceeded = true;
        java.util.HashSet<String> thawedScopes = new java.util.HashSet<>();
        // Resume first: a SIGSTOP that missed its verification window is invisible to the record
        // bookkeeping, and skipping it is what left a process stopped until a manual SIGCONT.
        for (ProcessRecord process : stopDispatchedPids) {
            int pid = process.recordedPid();
            if (ProcessIdentity.matches(pid, process.recordedStartTime()))
                rollbackSucceeded &= FrozenRW.resumeStopped(pid);
        }
        for (ProcessRecord processRecord : verifiedProcesses) {
            int uid = processRecord.getRunningUid();
            int pid = processRecord.getPid();
            boolean thawed = thawTrackedProcess(processRecord, thawedScopes)
                    && !FrozenRW.isActuallyFrozen(uid, pid);
            rollbackSucceeded &= thawed;
            processRecord.setFrozen(false);
        }
        appRecord.setFrozen(false);
        appRecord.bumpFreezeGeneration();
        FrozenUidIndex.unmark(appRecord.getUid());
        FrameworkFreezeState.mirrorFrozen(verifiedProcesses, false);
        FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        SystemMonitorSnapshot.onApplicationChanged(appRecord);
        return rollbackSucceeded;
    }

    /** Called on the UID queue. Keep unconfirmed entries for the next release attempt. */
    public static boolean releaseForFreezeMethodChange(AppRecord appRecord) {
        java.util.HashSet<String> thawedScopes = new java.util.HashSet<>();
        List<ProcessRecord> released = new ArrayList<>();
        boolean allReleased = true;
        for (ProcessRecord process : appRecord.getProcessRecords()) {
            if (!process.isFrozen())
                continue;
            int uid = process.getRunningUid();
            int pid = process.getLastKnownPid();
            FrozenRW.Method method = process.getFrozenMethod();
            String path = process.getFrozenPath();
            boolean uidScoped = FrozenRW.isUidScoped(method, path);
            long recorded = process.getStartTime();
            long observed = ProcessIdentity.startTime(pid);
            boolean gone = observed == ProcessIdentity.UNKNOWN
                    ? !ProcessIdentity.isAlive(pid)
                    : recorded != ProcessIdentity.UNKNOWN && recorded != observed;
            boolean confirmed = !uidScoped && gone;
            if (!confirmed && (uidScoped || (observed != ProcessIdentity.UNKNOWN && recorded == observed))) {
                confirmed = FrozenRW.isRecordedThawConfirmed(uid, pid, method, path)
                        || (thawTrackedProcess(uid, pid, method, path, thawedScopes)
                            && FrozenRW.isRecordedThawConfirmed(uid, pid, method, path));
            }
            if (confirmed) {
                process.setFrozen(false);
                released.add(process);
            } else {
                allReleased = false;
                Log.w("冻结方式切换旧状态未确认 -> " + appRecord.getPackageNameWithUser()
                        + " pid=" + pid + " method=" + method + " path=" + path);
            }
        }
        if (allReleased && appRecord.isFrozen() && FrozenRW.isUidScopeFrozen(appRecord.getUid())) {
            allReleased = FrozenRW.thawUidScope(appRecord.getUid())
                    && !FrozenRW.isUidScopeFrozen(appRecord.getUid());
        }
        boolean clearedAppState = allReleased && (appRecord.isFrozen() || !released.isEmpty());
        if (clearedAppState) {
            appRecord.setFrozen(false);
            appRecord.bumpFreezeGeneration();
            CFreezerHandler.clearFreezeVerification(appRecord);
            CFreezerHandler.removeIntervalUnfreezeMessage(appRecord);
        }
        if (!released.isEmpty()) {
            FrameworkFreezeState.mirrorFrozen(released, false);
        }
        if (clearedAppState || !released.isEmpty()) {
            SystemMonitorSnapshot.onApplicationChanged(appRecord);
            Log.i("冻结方式切换旧状态已释放 -> " + appRecord.getPackageNameWithUser()
                    + " 已确认进程=" + released.size());
        }
        return allReleased;
    }

    public static void completeFreezeMethodChange(List<AppRecord> group, Object request) {
        if (group.stream().noneMatch(app -> app.getFreezeMethodChange() == request))
            return;
        int uid = group.get(0).getUid();
        if (FrozenUidIndex.contains(uid)) {
            FrozenUidIndex.unmark(uid);
            FrameworkFreezeState.reportUidFrozen(uid, false);
        }
        for (AppRecord appRecord : group) {
            if (!appRecord.completeFreezeMethodChange(request)) {
                continue;
            }
            try {
                if (!appRecord.getProcessRecords().isEmpty()
                        && FreezeEligibility.forRecord(appRecord).eligible()
                        && !isForegroundNow(appRecord)
                        && (!PKGUtils.isSystemApp(appRecord.getApplicationInfo())
                            || FrozenRW.isSystemApplicationFreezeSupported())) {
                    // Keep any temporary thaw deadline. The normal path rechecks exemptions.
                    CFreezerHandler.sendFreezeMessage(appRecord, 0L);
                }
            } catch (Throwable failure) {
                Log.w("冻结方式切换复查失败 -> " + appRecord.getPackageNameWithUser(), failure);
            }
        }
    }

    private static String modeDetail(FreezeVerificationResult result) {
        if (result.method() == FrozenRW.Method.V2) {
            String path = result.path();
            return path != null && path.contains("/uid_") && !path.contains("/pid_") ? "V2/UID" : "V2/进程";
        }
        return result.method().name();
    }

    /**
     * True when either source of truth says the application is frozen.
     *
     * <p>The ledger alone is not a safe gate: a uid cgroup can stay frozen after the last tracked
     * process died and the record was reset, and every caller that asked only the ledger then
     * skipped the one action that could have cleared it -- a launch recovery, a foreground thaw, a
     * keepalive wake. See {@link FreezeStatePolicy#shouldTreatAsFrozen(boolean, boolean)}.
     *
     * <p>The cgroup is read only when the ledger says "not frozen", so a normal freeze costs
     * nothing extra, and a thaw that cleared both sources still fails open.
     */
    public static boolean isFrozenNow(AppRecord appRecord) {
        if (appRecord == null)
            return false;
        boolean ledgerFrozen = appRecord.isFrozen();
        boolean uidScopedFrozen = !ledgerFrozen && FrozenRW.isUidScopeFrozen(appRecord.getUid());
        return FreezeStatePolicy.shouldTreatAsFrozen(ledgerFrozen, uidScopedFrozen);
    }

    /**
     * Gives back a freeze whose processes are all gone.
     *
     * <p>A uid-scoped cgroup outlives the processes it froze: when the last tracked process dies the
     * record is emptied and reset, and the freeze stays behind. The next start then happens inside a
     * frozen cgroup, which no force stop can clear. This is the only place allowed to forget a claim
     * without a live process, so it runs the kernel write first and drops the claim only afterwards.
     *
     * <p>Also the repair for a freeze the platform applied: the ledger and the cgroup are both
     * consulted, and the cgroup one wins. A new process that appeared while the record was being
     * emptied is left alone -- it is a live application again, and the normal freeze decision owns it.
     */
    public static void releaseFreezeForEmptyRecord(AppRecord appRecord) {
        releaseFreezeForEmptyRecord(appRecord, 0);
    }

    private static void releaseFreezeForEmptyRecord(AppRecord appRecord, int retries) {
        if (appRecord == null || !appRecord.getProcessRecords().isEmpty())
            return;
        boolean ledgerFrozen = appRecord.isFrozen();
        boolean uidScopedFrozen = FrozenRW.isUidScopeFrozen(appRecord.getUid());
        if (!FreezeStatePolicy.shouldReleaseOnEmptyRecord(ledgerFrozen, uidScopedFrozen))
            return;

        if (uidScopedFrozen) {
            int uid = appRecord.getUid();
            boolean wrote = FrozenRW.thawUidScope(uid);
            if (FrozenRW.isUidScopeFrozen(uid)) {
                Log.w("进程退出残留冻结 -> " + appRecord.getPackageNameWithUser() + " uid=" + uid
                        + " 写入=" + wrote + " 内核仍冻结 重试次数=" + retries);
                if (retries < 2) {
                    CFreezerHandler.retryEmptyFreezeRelease(appRecord,
                            () -> releaseFreezeForEmptyRecord(appRecord, retries + 1), 150L * (retries + 1));
                }
                return;
            }
            Log.i("进程退出残留解冻 -> " + appRecord.getPackageNameWithUser() + " uid=" + uid + " 内核已确认");
        }
        appRecord.forgetFrozen();
        FrozenUidIndex.unmark(appRecord.getUid());
        FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        Log.d(CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(), "解冻校正",
                "原因=进程全部退出，内核已解冻"));
        SystemMonitorSnapshot.onApplicationChanged(appRecord);
    }

    public static void verifyFrozenOrRefreeze(AppRecord appRecord) {
        if (appRecord == null || appRecord.getFreezeMethodChange() != null
                || !FreezeEligibility.forRecord(appRecord).eligible() || !isFrozenNow(appRecord))
            return;

        // A freeze must not outlive the foreground state it was decided against. This is the
        // backstop for a resume that raced the freeze writes, and for a launch-recovery lane that
        // saw the application as not-yet-frozen and produced nothing.
        if (nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral.isExecutionProtected(appRecord)) {
            recoverFrozenApp(appRecord, "周期任务解冻");
            return;
        }
        if (deferExecutingService(appRecord, true) || deferActiveReceiver(appRecord, true))
            return;
        if (isForegroundNow(appRecord)) {
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "解冻校正", "原因=冻结后应用处于前台",
                    DecisionReasonLabels.ACTION_THAW, DecisionReasonLabels.REASON_VISIBLE, 0L));
            thaw(appRecord, UnfreezeTicket.KernelThawSource.FOREGROUND_FREEZE_CORRECTION);
            // Same reason as the promotion path: nothing else may ever ask again.
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
            return;
        }

        if (reconcileFrozenState(appRecord)) {
            CFreezerHandler.completeFreezeVerificationCheck(appRecord);
            return;
        }

        // One process spawned after the freeze is not an external thaw. Catch it up and keep
        // verifying, otherwise every helper process restart turned into "系统已解冻，尝试补冻".
        if (freezeNewcomersQuietly(appRecord)) {
            CFreezerHandler.completeFreezeVerificationCheck(appRecord);
            return;
        }

        CFreezerHandler.clearFreezeVerification(appRecord);
        // A repair, not a user-visible transition: the platform's own freezer dropped the freeze.
        // It is logged at debug and not counted, because neither the freeze nor the thaw it
        // reverses was something the user did.
        Log.d(CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(), "冻结校正", "系统已解冻，尝试补冻"));
        freezer(appRecord);
        if (!isFrozenNow(appRecord) && !isForegroundNow(appRecord)) {
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "补冻失败", "原因=外部解冻校正 mode=" + currentModeDetail(),
                    DecisionReasonLabels.ACTION_ROLLBACK, DecisionReasonLabels.REASON_REFREEZE, 0L));
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_ROLLBACK, DecisionReasonLabels.REASON_REFREEZE, 0L,
                    android.os.SystemClock.elapsedRealtime());
        }
    }

    /**
     * Thaw every record of this uid the ledger still marks frozen.
     *
     * <p>Posted by the OOM adjuster when the platform promotes the uid to the top slot. That
     * promotion is authoritative and synchronous, and it covers the paths no activity event
     * reports -- a task brought forward from recents, a cold-start attach, a notification launch --
     * so it is the reactive counterpart to the launch-time protection.
     */
    public static void thawUidIfFrozen(int uid) {
        for (AppRecord appRecord : AppService.getByUid(uid)) {
            if (appRecord == null || !isFrozenNow(appRecord)) {
                continue;
            }
            // The promotion is re-checked after it was allowed to settle: an adj-0 sample during a
            // task switch is not the user's window, and thawing on it left the application unfrozen
            // with no event left to freeze it again (observed for UU远程 for a whole day).
            if (!isForegroundNow(appRecord)) {
                continue;
            }
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "解冻校正", "原因=系统将应用提升为前台",
                    DecisionReasonLabels.ACTION_THAW, DecisionReasonLabels.REASON_VISIBLE, 0L));
            thaw(appRecord, UnfreezeTicket.KernelThawSource.TOP_ADJ_CORRECTION);
            // A resumed event may never follow this path (the activity was already stopped), so the
            // next evaluation is scheduled here; freezer() skips while the application is really in
            // front, and the activity hook schedules again when it goes background.
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
        }
    }

    /**
     * Foreground state from three independent sources: the activity ledger, the window manager's
     * resumed activity, and the platform's own oom priority. Each of them can be a moment stale on
     * its own; together they answer "is this on screen right now" for the freeze decision, which is
     * what stops a delayed freeze from landing on an application the user just opened.
     */
    static boolean isForegroundNow(AppRecord appRecord) {
        boolean screenOn = ScreenOffForegroundPolicy.isScreenOn();
        if (screenOn) {
            // The window manager is the arbiter while the display is on. The activity ledger is
            // event-driven and can keep a claim the platform never retracted -- a media application
            // whose pause/stop was never delivered stays "visible" forever and is then exempted from
            // freezing for the rest of the session (MEMI, during background playback).
            Boolean windowTop = ForegroundAppResolver.resumedStateOf(
                    appRecord.getPackageName(), appRecord.getUserId());
            if (Boolean.TRUE.equals(windowTop)) {
                appRecord.getAppState().setVisible(true);
                return true;
            }
            Boolean processVisible = ForegroundAppResolver.visibleActivityState(appRecord.getProcessRecords());
            if (Boolean.TRUE.equals(processVisible)) {
                appRecord.getAppState().setVisible(true);
                return true;
            }
            if (windowTop != null || processVisible != null) {
                if (appRecord.getAppState().setVisible(false)) {
                    Log.d(CFreezerLogFormatter.formatHumanLine(
                            appRecord.getLogTarget(), "可见性校正", "原因=窗口管理器显示应用不在前台"));
                }
                // A readable window state outranks an adj that still looks like a top process.
                if (processVisible != null)
                    return false;
            } else if (appRecord.getAppState().isVisible()) {
                return true;
            }
        } else {
            if (GlobalConfigs.foregroundLastAppWhenScreenOff()
                    && ScreenOffForegroundPolicy.shouldKeepForeground(appRecord.getPackageName(), appRecord.getUserId()))
                return true;
            if (ScreenOffForegroundPolicy.remainingGraceMs(android.os.SystemClock.elapsedRealtime()) > 0L)
                return appRecord.getAppState().isVisible();
            appRecord.getAppState().setVisible(false);
            return false;
        }
        ForegroundPriority.Priority priority =
                ForegroundPriority.priorityOf(appRecord.getProcessRecords());
        if (priority == ForegroundPriority.Priority.TOP) {
            return true;
        }
        // The framework fields carry a different name on this build. Fall back to /proc, but only
        // while the launch window is open: outside it, an adj pinned by another keep-alive tool
        // must not stop the freeze. The launch window already covers the start-up race this check
        // exists for.
        return priority == ForegroundPriority.Priority.UNKNOWN
                && LaunchFreezeGuard.remainingMs(appRecord.getPackageNameWithUser(),
                android.os.SystemClock.uptimeMillis()) > 0L
                && ForegroundPriority.procSaysTop(appRecord.getProcessRecords());
    }

    /**
     * Freezes the processes that appeared after the application was frozen.
     *
     * <p>A uid-scoped cgroup freeze covers the processes that existed when it was written; a
     * process spawned afterwards is placed in its own pid cgroup and starts unfrozen, because the
     * new directory carries {@code cgroup.freeze=0}. The reconciliation read that as "the
     * application is not frozen", so every helper process spawn produced another counted
     * "冻结成功" and another "外部解冻校正" line -- one idle application showed dozens per day.
     * Freezing only the newcomers keeps the ledger truthful without reporting a new freeze event.
     *
     * @return true when nothing is left unfrozen, so the caller can stop
     */
    private static boolean freezeNewcomersQuietly(AppRecord appRecord) {
        if (!lifecycleReady) return false;
        List<ProcessRecord> pending = new ArrayList<>();
        boolean anyFrozen = false;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;
            if (FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                anyFrozen = true;
            } else {
                pending.add(processRecord);
            }
        }
        if (!anyFrozen || pending.isEmpty())
            return false;

        boolean systemApplication = PKGUtils.isSystemApp(appRecord.getApplicationInfo());
        boolean allVerified = true;
        StringJoiner pids = new StringJoiner(" ");
        for (ProcessRecord processRecord : pending) {
            if (!ProcessIdentity.matches(processRecord.getPid(), processRecord.getStartTime())) {
                allVerified = false;
                continue;
            }
            FreezeVerificationResult result = FrozenRW.freezeAndVerify(
                    processRecord.getRunningUid(), processRecord.getPid(), systemApplication);
            processRecord.markFrozen(result);
            if (result.verified()) {
                pids.add(String.valueOf(processRecord.getPid()));
            } else {
                allVerified = false;
            }
        }
        appRecord.setFrozen(allVerified);
        if (allVerified)
            FrameworkFreezeState.mirrorFrozen(pending, true);
        else
            FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        if (pids.length() > 0) {
            Log.d(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(), "增量冻结", "pid=" + pids));
        }
        return allVerified;
    }

    /**
     * Clears freeze claims the kernel does not back.
     *
     * <p>Called by the snapshot reconcile when it found frozen entries whose cgroups are not
     * frozen. Projection deliberately reads the ledger only, so this is the single place that
     * repairs the ledger itself -- otherwise "部分冻结" survived on an application whose every
     * process was running (百度网盘: all four cgroups at 0, oom=200).
     */
    public static void clearStaleFrozenLedger() {
        for (AppRecord appRecord : AppService.getCachedRecords()) {
            if (!appRecord.isFrozen() || FrozenRW.isUidScopeFrozen(appRecord.getUid())) {
                continue;
            }
            boolean anyFrozen = false;
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (isManagedApplicationProcess(appRecord, processRecord)
                        && FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                    anyFrozen = true;
                    break;
                }
            }
            if (anyFrozen) {
                continue;
            }
            appRecord.setFrozen(false);
            FrozenUidIndex.unmark(appRecord.getUid());
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                processRecord.setFrozen(false);
            }
            FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
            Log.d(CFreezerLogFormatter.formatHumanLine(
                    appRecord.getLogTarget(), "冻结状态校正", "内核已无冻结"));
            SystemMonitorSnapshot.onApplicationChanged(appRecord);
            // The old verification message now sees an unfrozen record and exits.
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
        }
    }

    private static boolean reconcileFrozenState(AppRecord appRecord) {
        boolean hasLiveProcess = false;
        boolean allFrozen = true;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;
            hasLiveProcess = true;
            boolean actuallyFrozen = FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid());
            // Re-derive the method from the live cgroup when the record lost it. A replaced
            // ProcessRecord starts with no method, and reconciliation is the only place that can
            // notice the freeze still exists: without this the process was marked frozen with a
            // null method, and the application list (which renders the tag from that method) showed
            // it as frozen with no tag -- observed for 京东 and 拼多多.
            FrozenRW.Method method = processRecord.getFrozenMethod();
            String path = processRecord.getFrozenPath();
            if (actuallyFrozen && (method == null || path == null)) {
                FrozenRW.ObservedFrozen observed = FrozenRW.observeFrozen(
                        processRecord.getRunningUid(), processRecord.getPid());
                if (observed.frozen()) {
                    method = observed.method();
                    path = observed.path();
                }
            }
            processRecord.reconcileFrozenState(actuallyFrozen, method, path);
            if (!actuallyFrozen)
                allFrozen = false;
        }

        boolean appFrozen = hasLiveProcess && allFrozen;
        appRecord.setFrozen(appFrozen);
        if (!appFrozen)
            FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        SystemMonitorSnapshot.onApplicationChanged(appRecord);
        return appFrozen;
    }

    static boolean shouldDestroyNetworkSockets(AppRecord appRecord) {
        return appRecord != null && shouldDestroyNetworkSockets(appRecord.getPackageName(), appRecord.getUserId());
    }

    static boolean shouldDestroyNetworkSockets(String packageName, int userId) {
        return !AppConfigs.isSocketApp(packageName, userId)
                && !(AppConfigs.isNetworkReceiveApp(packageName, userId)
                && GlobalConfigs.shouldHandleNetworkUnfreeze());
    }

    public static boolean shouldKeepUidSockets(int uid) {
        for (AppRecord appRecord : AppService.getByUid(uid)) {
            if (!shouldDestroyNetworkSockets(appRecord))
                return true;
        }
        return false;
    }

    public static boolean isControlApplication(String packageName) {
        return FreezeEligibility.isControlApplication(packageName);
    }

    static void clearControlApplicationState(AppRecord appRecord) {
        CFreezerHandler.removeAllAppMessages(appRecord);
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            processRecord.setFrozen(false);
        }
        appRecord.setFrozen(false);
    }

    public static boolean shouldHonorDynamicExemptions(String packageName, int userId) {
        return !AppConfigs.isForceNoExemptApp(packageName, userId);
    }

    public static boolean shouldKeepThawedByPolicy(AppRecord appRecord) {
        if (appRecord == null)
            return false;
        return shouldKeepThawedByPolicy(
                appRecord.protectedReason(),
                AppConfigs.isForceFreezeBackgroundLevel(appRecord.getPackageName(), appRecord.getUserId()),
                shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()),
                monitorReasonCode(appRecord),
                appRecord.getAppState().isVisible()
        );
    }

    static boolean shouldKeepThawedByPolicy(
            String protectedReason,
            boolean forceFreeze,
            boolean honorsDynamicExemptions,
            String dynamicReason
    ) {
        return shouldKeepThawedByPolicy(protectedReason, forceFreeze, honorsDynamicExemptions, dynamicReason, false);
    }

    static boolean shouldKeepThawedByPolicy(
            String protectedReason,
            boolean forceFreeze,
            boolean honorsDynamicExemptions,
            String dynamicReason,
            boolean uiVisible
    ) {
        if (uiVisible)
            return true;
        if (protectedReason != null)
            return true;
        return !forceFreeze
                && honorsDynamicExemptions
                && dynamicReason != null
                && !"BROADCASTING".equals(dynamicReason);
    }

    /**
     * Per-app overrides suppress background exemptions only. The foreground UI remains protected
     * so an already queued delayed freeze cannot race a return to the application.
     */
    public static String backgroundFreezeOverrideReason(String packageName, int userId, boolean uiVisible) {
        if (uiVisible)
            return null;
        if (AppConfigs.isForceNoExemptApp(packageName, userId))
            return "禁止豁免";
        if (AppConfigs.isBackgroundPlayDisabled(packageName, userId))
            return "禁止后台播放";
        return null;
    }

    /**
     * Human-readable label for a dynamic reason code. Kept separate from
     * {@link #monitorReasonCode} so the vocabulary can be pinned by tests: a code that has no
     * label here is silently swallowed (the freeze path returns
     * "no exemption"), which is exactly how the network detection would stop working without a
     * single failing test elsewhere.
     */
    static String dynamicReasonLabel(String code) {
        if (code == null)
            return null;
        return switch (code) {
            case "INPUT" -> "\u8f93\u5165\u6cd5";
            case "VISIBLE" -> "前台";
            case "WINDOW" -> "小窗";
            case "LOCATION" -> "定位";
            case "AUDIO" -> "音频";
            case "CAMERA" -> "相机";
            case "RECORDING" -> "录音";
            case "VPN" -> "VPN";
            case "BROADCASTING" -> "广播";
            case "WAITING_PUSH" -> "等待推送";
            case "NETWORK" -> "网络";
            case "TASK" -> "后台任务";
            case "FORE_GROUND" -> "前台服务";
            default -> null;
        };
    }

    public static String monitorReasonCode(AppRecord appRecord) {
        if (appRecord == null)
            return null;
        // The same foreground guard applies even when an app ignores background exemptions.
        if (isForegroundNow(appRecord))
            return "VISIBLE";
        String failure = appRecord.getAppState().isFreezeVerificationFailed() ? "FREEZE_VERIFY_FAILED" : null;
        if (!shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
            return failure;
        if (appRecord.getAppState().isWaitingNotification())
            return "WAITING_PUSH";
        if (InputMethodData.isCurrentInputMethod(appRecord.getPackageName(), appRecord.getUserId()))
            return "INPUT";
        if (LaunchFreezeGuard.remainingMs(appRecord.getPackageNameWithUser(),
                android.os.SystemClock.uptimeMillis()) > 0L)
            return "LAUNCH_GUARD";
        // A floating window (overlay / PiP) is checked before audio on purpose: an app playing in a
        // floating window also reports audio, and "音频" told the user nothing about the window they
        // were looking at. The more visible cause wins.
        if (shouldDeferForOverlayUi(appRecord))
            return "WINDOW";
        if (AppConfigs.shouldRespectLocation(appRecord.getPackageName(), appRecord.getUserId()) && appRecord.getAppState().isLocation())
            return "LOCATION";
        if (AppConfigs.shouldRespectBackgroundAudio(appRecord.getPackageName(), appRecord.getUserId()) && appRecord.getAppState().isAudio())
            return "AUDIO";
        if (appRecord.getAppState().isCamera())
            return "CAMERA";
        if (!AppConfigs.isIgnoreRecordingApp(appRecord.getPackageName(), appRecord.getUserId())
                && appRecord.getAppState().isRecording())
            return "RECORDING";
        if (appRecord.getAppState().isVpn())
            return "VPN";
        if (AppConfigs.isNetworkSpeedAllowed(appRecord.getPackageName(), appRecord.getUserId())
                && appRecord.getAppState().isNetworkActive())
            return "NETWORK";
        if (appRecord.getAppState().taskProtectionRemainingMs() > 0)
            return "TASK";
        if (shouldDeferForForegroundService(appRecord))
            return "FORE_GROUND";
        // Queried last on purpose. A receiver only runs for the moment it is dispatched, so this is
        // the only transient reason here: reporting it first would make the tag of an application
        // that also holds a service flap on every delivery. The persistent reason wins instead.
        if (receiverExemptionReason(hasActiveBroadcastReceivers(appRecord)) != null)
            return "BROADCASTING";
        return failure;
    }

    /**
     * An executing broadcast receiver is the one exemption that does not hold an application
     * thawed: the freeze path only reschedules the next attempt by freezeInterval(). It still has to
     * be reported, otherwise the monitor row shows an application that runs for no visible reason.
     */
    static String receiverExemptionReason(boolean hasActiveReceivers) {
        return hasActiveReceivers ? "BROADCASTING" : null;
    }

    private static boolean shouldDeferForOverlayUi(AppRecord appRecord) {
        // Two independent sources: WindowManager's own window-token tracking (works when the app
        // draws a TYPE_APPLICATION_OVERLAY window) and the per-process AMS flag, which older
        // releases still maintain.
        return appRecord.getAppState().isOverlay() || hasOverlayUi(appRecord);
    }

    /** How the per-application background level treats a running foreground service. */
    enum ForegroundServiceRule {
        /**
         * Level 0 "无可见窗口": the absence of a visible window is the condition, and a foreground
         * service does not change it. This is what the label says; the old behaviour of silently
         * deferring on a service made an application that merely holds one (百度网盘, oom=200)
         * unfreezable while it was invisible.
         */
        IGNORE_SERVICE,
        /**
         * Level 2 "无前台服务": freeze only while no foreground service runs. This is the
         * conservative level for applications that must keep working while they show a service.
         */
        DEFER_WHEN_PRESENT
    }

    /**
     * Maps the two per-application switches onto the foreground-service rule. The "禁止豁免"
     * (force) level wins when both are set, matching the order the freeze path applies them.
     */
    static ForegroundServiceRule foregroundServiceRule(boolean forceFreeze, boolean noForegroundServiceOnly) {
        if (!forceFreeze && noForegroundServiceOnly) {
            return ForegroundServiceRule.DEFER_WHEN_PRESENT;
        }
        return ForegroundServiceRule.IGNORE_SERVICE;
    }

    static boolean shouldDeferForegroundServiceForFreeze(
            boolean hasForegroundServices,
            boolean forceFreeze,
            boolean noForegroundServiceOnly
    ) {
        return switch (foregroundServiceRule(forceFreeze, noForegroundServiceOnly)) {
            case IGNORE_SERVICE -> false;
            case DEFER_WHEN_PRESENT -> hasForegroundServices;
        };
    }

    private static boolean shouldDeferForForegroundService(AppRecord appRecord) {
        String packageName = appRecord.getPackageName();
        int userId = appRecord.getUserId();
        if (!shouldDeferForegroundServiceForFreeze(true, AppConfigs.isForceFreezeBackgroundLevel(packageName, userId),
                AppConfigs.requiresNoForegroundService(packageName, userId)))
            return false;
        for (ProcessRecord process : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, process))
                continue;
            Boolean state = process.foregroundServiceState();
            if (state == null && UNKNOWN_FGS_LOGGED.compareAndSet(false, true))
                Log.w("前台服务字段不可读 → 暂缓冻结 uid=" + appRecord.getUid());
            if (!Boolean.FALSE.equals(state))
                return true;
        }
        return false;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean UNKNOWN_FGS_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();

    private static final java.util.concurrent.atomic.AtomicBoolean RECEIVER_FIELD_PROBED =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    // An executing onCreate/onStart/onBind has an AMS deadline. A service that merely stays
    // registered has no such deadline and must not keep the app alive.
    public static boolean hasExecutingService(AppRecord record) {
        for (ProcessRecord process : record.getProcessRecords()) {
            if (isManagedApplicationProcess(record, process)
                    && nep.timeline.cfreezer.hook.utils.ServiceExecutionState.active(process.getSystemInstance()))
                return true;
        }
        return false;
    }

    private static boolean deferIdleServiceCleanup(AppRecord app) {
        String packageName = app.getPackageName();
        if (app.isFrozen() || !nep.timeline.cfreezer.hook.utils.ServiceExecutionState.IDLE_CLEANUP_PACKAGE.equals(packageName)
                || !AppConfigs.limitsFrozenWake(packageName, app.getUserId())) return false;
        var state = app.getAppState();
        long now = android.os.SystemClock.uptimeMillis();
        long deadline = state.getIdleServiceCleanupUntil();
        if (deadline > now) {
            CFreezerHandler.sendFreezeMessageIgnoreMessages(app, deadline - now);
            return true;
        }
        if (deadline != 0) return false;
        for (ProcessRecord process : app.getProcessRecords()) {
            if (!isManagedApplicationProcess(app, process)
                    || !nep.timeline.cfreezer.hook.utils.ServiceExecutionState.hasStartedIdleCleanupService(
                    process.getSystemInstance()))
                continue;
            // On this service the platform's UID-idle cleanup can land just after normal freeze.
            // Give AMS one bounded opportunity to destroy it while the process is still runnable.
            long graceMs = 24_000L;
            if (!state.beginIdleServiceCleanupGrace(now + graceMs)) return false;
            Log.i(app.getLogTarget() + " -> 暂缓冻结 -> uid=" + app.getUid()
                    + " 原因=等待系统清理后台服务 service=YYIMService graceMs=" + graceMs);
            CFreezerHandler.sendFreezeMessageIgnoreMessages(app, graceMs);
            return true;
        }
        return false;
    }

    private static boolean deferExecutingService(AppRecord record, boolean requeue) {
        boolean executing = hasExecutingService(record);
        record.setWaitingForServiceCompletion(executing);
        if (!executing)
            return false;
        if (isFrozenNow(record))
            recoverFrozenApp(record, "服务派发解冻");
        if (record.changeExemptionReason("SERVICE_EXECUTION") >= 0)
            Log.i(CFreezerLogFormatter.formatHumanLine(record.getLogTarget(), "暂缓冻结", "AMS 服务回调执行中"));
        if (requeue)
            CFreezerHandler.sendFreezeMessage(record, Math.max(5_000L, GlobalConfigs.freezeInterval()));
        return true;
    }

    private static boolean deferActiveReceiver(AppRecord appRecord, boolean requeue) {
        if (!hasActiveBroadcastReceivers(appRecord))
            return false;
        if (isFrozenNow(appRecord))
            recoverFrozenApp(appRecord, "广播派发解冻");
        Log.i(CFreezerLogFormatter.formatDecisionLine(
                appRecord.getLogTarget(),
                "豁免冻结",
                "原因=正在执行广播接收器",
                DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_BROADCAST, 0L
        ));
        FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                DecisionReasonLabels.ACTION_EXEMPT, DecisionReasonLabels.REASON_BROADCAST, 0L,
                android.os.SystemClock.elapsedRealtime());
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "exempt_broadcast_receiver");
        if (requeue)
            CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
        return true;
    }

    public static boolean hasActiveBroadcastReceivers(AppRecord appRecord) {
        List<Object> systemProcessRecords = new ArrayList<>();
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (isManagedApplicationProcess(appRecord, processRecord))
                systemProcessRecords.add(processRecord.getSystemInstance());
        }
        probeReceiverFieldsOnce(systemProcessRecords);
        return BroadcastReceiverState.hasAnyActiveReceivers(systemProcessRecords);
    }

    // Diagnostic only (A16): logs once whether the real ProcessRecord exposes the receiver fields
    // that BroadcastReceiverState reflects on. Never changes the freeze decision.
    private static void probeReceiverFieldsOnce(List<Object> systemProcessRecords) {
        for (Object record : systemProcessRecords) {
            if (record == null)
                continue;
            if (!RECEIVER_FIELD_PROBED.compareAndSet(false, true))
                return;
            try {
                List<String> paths = BroadcastReceiverState.recognizedReceiverFieldPaths(record);
                if (!paths.isEmpty()) {
                    Log.i("接收器字段探测: 已识别 (" + record.getClass().getName() + ", 字段=" + paths + ")");
                } else {
                    Log.w("接收器字段探测: 未识别, 执行期间冻结保护在此系统上失效 ("
                            + record.getClass().getName() + ", 候选字段="
                            + BroadcastReceiverState.receiverLikeFieldNames(record) + ")");
                }
            } catch (Throwable throwable) {
                Log.w("接收器字段探测失败", throwable);
            }
            return;
        }
    }

    private static boolean hasOverlayUi(AppRecord appRecord) {
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (isManagedApplicationProcess(appRecord, processRecord) && processRecord.hasOverlayUi())
                return true;
        }
        return false;
    }

    /**
     * Counts freeze-state transitions per application.
     *
     * <p>Handlers (overlay/audio/location/recording/camera) call {@link #thaw} from their own
     * threads, so a thaw can land between the freeze's cgroup write and its verification read.
     * That race looked like "冻结验证失败" and triggered a rollback plus a refreeze. The generation
     * tells the freeze loop that another exemption won, and it yields instead of reporting a failure.
     *
     * <p>It lives on the record rather than in a side map: a static map keyed by {@link AppRecord}
     * never drops entries, so every record ever touched by a thaw stayed reachable for the life of
     * system_server.
     */
    private static int thawEpoch(AppRecord appRecord) {
        return appRecord.freezeGeneration();
    }

    public static void thaw(AppRecord appRecord, UnfreezeTicket.KernelThawSource source) {
        thaw(appRecord, false, source, null, false, null);
    }

    public static void thawForActiveTask(AppRecord appRecord) {
        thaw(appRecord, false, UnfreezeTicket.KernelThawSource.ACTIVE_TASK,
                UnfreezeTicket.authorize(appRecord, UnfreezeTicket.Authorization.ACTIVE_TASK), false, null);
    }

    public static void thawWithAuthorization(AppRecord appRecord, UnfreezeTicket authorization) {
        thaw(appRecord, false, UnfreezeTicket.KernelThawSource.AUTHORIZED_REQUEST, authorization, false, null);
    }

    public static void thawAfterConfigReload(AppRecord appRecord) {
        thaw(appRecord, UnfreezeTicket.KernelThawSource.CONFIG_RELOAD);
    }

    /** Called on the UID queue before JobScheduler may bind the target service. */
    public static boolean thawForScheduledJob(AppRecord appRecord) {
        return thawForScheduledJob(appRecord, null);
    }

    public static boolean thawForScheduledJob(AppRecord appRecord, UnfreezeTicket authorization) {
        thaw(appRecord, false, UnfreezeTicket.KernelThawSource.JOB_RECHECK, authorization, false, null);
        if (appRecord.isFrozen() || FrozenRW.isUidScopeFrozen(appRecord.getUid()))
            return false;
        for (ProcessRecord record : appRecord.getProcessRecords()) {
            if (isManagedApplicationProcess(appRecord, record)
                    && FrozenRW.isActuallyFrozen(record.getRunningUid(), record.getPid()))
                return false;
        }
        return true;
    }

    /**
     * @param keepNetworkMonitor keeps the uid registered for kernel packet events after the thaw.
     *                           Used by a network wake: packets that arrive while the app is awake
     *                           are what tell us the traffic has not finished yet.
     */
    private static void thaw(AppRecord appRecord, boolean keepNetworkMonitor,
                             UnfreezeTicket.KernelThawSource source, UnfreezeTicket authorization,
                             boolean synchronousKernelTransaction, String triggerDetail) {
        if (appRecord == null)
            return;

        // Lifecycle hooks can observe the module app, but its control process must never
        // perform redundant root thaw operations unless it was actually frozen.
        if (isControlApplication(appRecord.getPackageName())) {
            clearControlApplicationState(appRecord);
            return;
        }

        // Resolve the ledger flag against the real cgroup state before any write. The record
        // flag can lag reality (local freezer writes reach the core asynchronously), so a
        // negative ledger alone cannot skip the sweep; a read-only pass can. When neither
        // source sees a frozen process the write sweep runs for nothing, which the old
        // always-true gate paid on every high-frequency event.
        boolean hadFrozenState = isFrozenNow(appRecord);
        if (!hadFrozenState) {
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (!isManagedApplicationProcess(appRecord, processRecord))
                    continue;
                if (FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                    hadFrozenState = true;
                    break;
                }
            }
        }
        if (!ThawPolicy.shouldAttemptThaw(hadFrozenState))
            return;

        if (synchronousKernelTransaction) {
            var provider = PROVIDER_THAWS_IN_FLIGHT.get(appRecord);
            if (provider != null && provider.coversInFlightProviderThaw(appRecord.getUid(),
                    appRecord.freezeGeneration(), android.os.SystemClock.uptimeMillis())) {
                provider.log("binder_coalesced", " binderKind=sync_transaction result=provider_thaw_in_flight");
                return;
            }
        }

        boolean uidProviderThaw = authorization != null
                && authorization.authorization() == UnfreezeTicket.Authorization.FOREGROUND_PROVIDER
                && FrozenUidIndex.matchesExclusiveOwner(appRecord.getUid(), appRecord.getPackageName(),
                        authorization.generation())
                && FrozenRW.isUidScopeFrozen(appRecord.getUid());
        CFreezerHandler.removeAllAppMessages(appRecord);
        int previousGeneration = appRecord.bumpFreezeGeneration() - 1;
        boolean marked = uidProviderThaw
                && "matched".equals(authorization.authorizationCheck(appRecord.getUid(), previousGeneration))
                && PROVIDER_THAWS_IN_FLIGHT.putIfAbsent(appRecord, authorization) == null;
        try {
            releaseFrozenApp(appRecord, keepNetworkMonitor, source, authorization, previousGeneration, hadFrozenState,
                    triggerDetail);
        } catch (RuntimeException failure) {
            if (marked)
                CFreezerHandler.sendLaunchRecoveryMessage(appRecord);
            throw failure;
        } finally {
            if (marked)
                PROVIDER_THAWS_IN_FLIGHT.remove(appRecord, authorization);
        }
    }

    private static void releaseFrozenApp(AppRecord appRecord, boolean keepNetworkMonitor,
                                         UnfreezeTicket.KernelThawSource source, UnfreezeTicket authorization,
                                         int previousGeneration, boolean hadFrozenState, String triggerDetail) {
        var shadow = new ThawObservation(appRecord.getUid(), previousGeneration,
                keepNetworkMonitor ? "network_wake" : "thaw", authorization, source, triggerDetail);
        OomAdjustmentHook.revokeForAppAsync(appRecord);
        long thawStartedAt = android.os.SystemClock.elapsedRealtime();
        StringJoiner thawedPids = new StringJoiner(" ");
        StringJoiner unconfirmedPids = new StringJoiner(" ");
        List<ProcessRecord> released = new ArrayList<>();
        int lastUid = 0;
        java.util.HashSet<String> thawedScopes = new java.util.HashSet<>();
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;

            int uid = processRecord.getRunningUid();
            int pid = processRecord.getPid();
            lastUid = uid;
            if (!thawAndConfirmProcess(processRecord, thawedScopes, shadow)) {
                unconfirmedPids.add(String.valueOf(pid));
                continue;
            }
            thawedPids.add(String.valueOf(pid));
            processRecord.setFrozen(false);
            released.add(processRecord);
        }
        // A uid-scoped freeze covers processes that have no record of their own yet (a helper about
        // to spawn, a process whose record was replaced). Leaving the uid cgroup frozen made the
        // thaw a no-op for them: they started inside it and stayed stopped until the next pass.
        int appUid = appRecord.getUid();
        if (FrozenRW.isUidScopeFrozen(appUid)) {
            boolean written = FrozenRW.thawUidScopeForObservation(appUid);
            lastUid = appUid;
            boolean stillFrozen = FrozenRW.isUidScopeFrozen(appUid);
            shadow.observeWrite(written, !stillFrozen);
            if (stillFrozen) {
                shadow.finish("unconfirmed");
                Log.w("解冻后 UID 组仍冻结 -> " + appRecord.getPackageNameWithUser() + " uid=" + appUid);
                CFreezerHandler.sendLaunchRecoveryMessage(appRecord);
                return;
            }
        }
        if (unconfirmedPids.length() > 0) {
            shadow.finish("unconfirmed");
            FrameworkFreezeState.mirrorFrozen(released, false);
            Log.w("解冻未确认 -> " + appRecord.getPackageNameWithUser() + " pid=" + unconfirmedPids);
            CFreezerHandler.sendLaunchRecoveryMessage(appRecord);
            return;
        }
        shadow.finish("released");
        if (source != null && shadow.hasConfirmedWrite())
            appRecord.setLastJobRelatedThaw(new UnfreezeTicket.ConfirmedThaw(shadow.ticket, source));
        FrameworkFreezeState.mirrorFrozen(appRecord.getProcessRecords(), false);
        FrameworkFreezeState.reportUidFrozen(appUid, false);

        String wakeSummary = FrozenUidIndex.wakeSummary(appUid, appRecord.getPackageName(), previousGeneration);
        if (shouldLogThaw(hadFrozenState) && !wakeSummary.isEmpty()) {
            var wake = new WakeLogContext(appUid, previousGeneration, "");
            appRecord.getAppState().rememberWake(wake, previousGeneration + 1);
            wakeSummary = wake.fields("recover") + wakeSummary;
        }
        if (shouldLogThaw(hadFrozenState) && shadow.hasConfirmedWrite()) {
            long thawCostMs = android.os.SystemClock.elapsedRealtime() - thawStartedAt;
            FreezeObservability.observeTransition(appRecord, false, !appRecord.getAppState().isVisible());
            boolean mechanical = appRecord.isMechanicalWake();
            String line = CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), "解冻成功", "uid=" + lastUid + " pid=" + thawedPids + wakeSummary,
                    DecisionReasonLabels.ACTION_THAW, DecisionReasonLabels.REASON_OK, thawCostMs);
            if (mechanical) {
                Log.d(line);
            } else {
                Log.i(line);
                FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                        DecisionReasonLabels.ACTION_THAW, DecisionReasonLabels.REASON_OK, thawCostMs,
                        android.os.SystemClock.elapsedRealtime());
                FreezeObservability.recordThawDuration(thawCostMs);
            }
        }
        appRecord.setFrozen(false);
        FrozenUidIndex.unmark(appRecord.getUid());
        if (!keepNetworkMonitor) {
            unregisterKernelNetworkMonitor(appRecord);
        }
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "thaw");
    }

    /**
     * ReKernel-X only reports network packets for uids on its monitor list, and that list is filled
     * by an explicit command. Without it the "允许网络消息" capability does nothing: the app stays
     * frozen and its push traffic is only seen when something else wakes it.
     *
     * <p>Only uids that asked for network wake-up are registered, and they are removed on thaw, so
     * the kernel is not asked to deliver events nobody consumes.
     */
    private static final java.util.Set<Integer> KERNEL_NETWORK_UIDS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void registerKernelNetworkMonitor(AppRecord appRecord) {
        if (!AppConfigs.isNetworkReceiveApp(appRecord.getPackageName(), appRecord.getUserId())) {
            return;
        }
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            int uid = processRecord.getRunningUid();
            if (uid <= 0) {
                continue;
            }
            // A wake keeps the registration, so this runs again while already registered; the set
            // keeps that from issuing a redundant netlink command and a log line every few seconds.
            if (!KERNEL_NETWORK_UIDS.add(uid)) {
                return;
            }
            if (nep.timeline.cfreezer.hook.netlink.GenlRekernel.setMonitorNet(uid, true)) {
                Log.i(CFreezerLogFormatter.formatHumanLine(
                        appRecord.getLogTarget(), "已注册内核网络事件",
                        "uid=" + uid + " backend=ReKernel-X"));
            } else {
                KERNEL_NETWORK_UIDS.remove(uid);
            }
            return;
        }
    }

    private static void unregisterKernelNetworkMonitor(AppRecord appRecord) {
        if (!AppConfigs.isNetworkReceiveApp(appRecord.getPackageName(), appRecord.getUserId())) {
            return;
        }
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            int uid = processRecord.getRunningUid();
            if (uid > 0) {
                KERNEL_NETWORK_UIDS.remove(uid);
                nep.timeline.cfreezer.hook.netlink.GenlRekernel.setMonitorNet(uid, false);
            }
        }
    }

    /** Applies an edited process policy to an already running background application. */
    public static void reapplyProcessPolicies(AppRecord appRecord) {
        if (appRecord == null || !FreezeEligibility.forRecord(appRecord).eligible())
            return;

        boolean processScopedWhiteList = FrozenRW.supportsProcessScopedWhiteList();
        boolean stateChanged = false;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;

            String processName = processRecord.getProcessName();
            if (AppConfigs.isKillProcess(processName, appRecord.getUserId())) {
                Log.i(CFreezerLogFormatter.formatHumanLine(appRecord.getLogTarget(), "杀死进程", processName));
                killProcessSafely(processRecord);
                processRecord.setFrozen(false);
                stateChanged = true;
                continue;
            }

            if (!AppConfigs.isWhiteProcess(processName, appRecord.getUserId()))
                continue;

            if (!processScopedWhiteList) {
                Log.w(CFreezerLogFormatter.formatHumanLine(
                        appRecord.getLogTarget(),
                        "进程白名单未应用",
                        "原因=当前冻结方式不是进程级"
                ));
                continue;
            }

            int uid = processRecord.getRunningUid();
            int pid = processRecord.getPid();
            if (processRecord.isFrozen() || FrozenRW.isActuallyFrozen(uid, pid)) {
                boolean thawed = thawTrackedProcess(processRecord, new java.util.HashSet<>())
                        && !FrozenRW.isActuallyFrozen(uid, pid);
                processRecord.setFrozen(false);
                stateChanged |= thawed;
                Log.i(CFreezerLogFormatter.formatHumanLine(
                        appRecord.getLogTarget(),
                        thawed ? "进程白名单解冻" : "进程白名单解冻失败",
                        "pid=" + pid + " process=" + processName
                ));
            }
        }

        if (stateChanged) {
            reconcileFrozenState(appRecord);
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "process_policy_changed");
        }
    }

    static void manualThaw(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        CFreezerHandler.removeAllAppMessages(appRecord);
        var shadow = new ThawObservation(appRecord.getUid(), appRecord.freezeGeneration(), "manual_thaw", null);
        java.util.HashSet<String> thawedScopes = new java.util.HashSet<>();
        List<ProcessRecord> released = new ArrayList<>();
        boolean allReleased = true;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord)) {
                continue;
            }
            if (!thawAndConfirmProcess(processRecord, thawedScopes, shadow)) {
                allReleased = false;
                continue;
            }
            processRecord.setFrozen(false);
            released.add(processRecord);
        }
        if (!allReleased || FrozenRW.isUidScopeFrozen(appRecord.getUid())) {
            shadow.finish("unconfirmed");
            FrameworkFreezeState.mirrorFrozen(released, false);
            Log.w("手动解冻未确认 -> " + appRecord.getPackageNameWithUser());
            CFreezerHandler.sendLaunchRecoveryMessage(appRecord);
            return;
        }
        shadow.finish("released");
        appRecord.setFrozen(false);
        FrozenUidIndex.unmark(appRecord.getUid());
        FrameworkFreezeState.mirrorFrozen(appRecord.getProcessRecords(), false);
        FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "manual_thaw");
    }

    public static boolean recoverFrozenApp(AppRecord appRecord, String action) {
        return recoverFrozenApp(appRecord, action, null);
    }

    public static boolean recoverFrozenApp(AppRecord appRecord, String action, WakeLogContext wake) {
        return recoverFrozenApp(appRecord, action, null, false, wake, null);
    }

    public static boolean recoverWithAuthorization(AppRecord appRecord, String action, WakeLogContext wake,
                                                    UnfreezeTicket authorization) {
        return recoverFrozenApp(appRecord, action, null, false, wake, authorization);
    }

    public static void recoverFromFramework(AppRecord appRecord, int requestedPid, int reason, String trigger,
                                            UnfreezeTicket ticket) {
        recoverFromFramework(appRecord, requestedPid, reason, trigger, ticket, null);
    }

    public static void recoverFromFramework(AppRecord appRecord, int requestedPid, int reason, String trigger,
                                            UnfreezeTicket ticket, String reasonFields) {
        int generation = appRecord.freezeGeneration();
        boolean broadcast = FrameworkFreezeState.isReceiverStart(reason);
        boolean activityRecheck = FrameworkFreezeState.isActivityReevaluation(reason, trigger);
        if (broadcast || activityRecheck) {
            if (!appRecord.recoveryHold().claimFrameworkWake(generation)) {
                ticket.log("receipt", " result=deduplicated");
                return;
            }
        } else if (appRecord.recoveryHold().onFrameworkWake(android.os.SystemClock.uptimeMillis(), generation) == 0L) {
            ticket.log("receipt", " result=deduplicated");
            return;
        }
        String source = "触发=" + trigger
                + FrameworkFreezeState.activityContext(appRecord, reason)
                + (broadcast ? " 放行=广播派发 补冻=广播处理窗口"
                        : activityRecheck ? " 放行=系统界面复查 补冻=常规冻结策略" : " 放行=系统解冻请求");
        var wake = new WakeLogContext(
                appRecord.getUid(), generation, " "
                        + (reasonFields == null ? FrameworkFreezeState.describeUnfreezeReason(reason) : reasonFields)
                        + WakeLogContext.token("amsEntry", trigger));
        Log.i(appRecord.getLogTarget() + " -> AMS 解冻请求 -> uid=" + appRecord.getUid()
                + " pid=" + requestedPid + wake.fields("request"));
        if (recoverFrozenApp(appRecord, "AMS 解冻", "amsPid=" + requestedPid + " " + source, broadcast, wake, ticket))
            return;

        if (generation != appRecord.freezeGeneration()) {
            ticket.log("receipt", " result=generation_changed");
            return;
        }
        boolean matchedPid = false;
        boolean stillFrozen = FrozenRW.isUidScopeFrozen(appRecord.getUid());
        for (ProcessRecord process : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, process))
                continue;
            matchedPid |= process.getPid() == requestedPid;
            stillFrozen |= FrozenRW.isActuallyFrozen(process.getRunningUid(), process.getPid());
        }
        if (stillFrozen) {
            ticket.log("receipt", " result=still_frozen");
            Log.w("AMS 解冻未确认 -> " + appRecord.getPackageNameWithUser()
                    + " pid=" + requestedPid + " " + source + wake.fields("unconfirmed"));
            return;
        }
        // Count a hand-off once, only for the same live process and an exclusively owned freeze.
        // If the PID exited, a kernel check cannot distinguish process death from a real thaw.
        String wakeSummary = FrozenUidIndex.wakeSummary(appRecord.getUid(), appRecord.getPackageName(), generation);
        boolean frameworkThawObserved = false;
        if (matchedPid && FrozenUidIndex.releaseExclusiveOwner(
                appRecord.getUid(), appRecord.getPackageName(), generation)) {
            frameworkThawObserved = true;
            ticket.log("actual", " result=framework_already_thawed pid=" + requestedPid
                    + " authorizationCheck=" + ticket.authorizationCheck(appRecord.getUid(), generation));
            appRecord.getAppState().rememberWake(wake, generation);
            FreezeObservability.observeTransition(appRecord, false, !appRecord.getAppState().isVisible());
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_RECOVER, DecisionReasonLabels.REASON_AMS_REQUEST, 0L,
                    android.os.SystemClock.elapsedRealtime());
            Log.i(CFreezerLogFormatter.formatDecisionLine(appRecord.getLogTarget(), "AMS 已解冻",
                    "pid=" + requestedPid + " " + source + wake.fields("recover") + wakeSummary,
                    DecisionReasonLabels.ACTION_RECOVER,
                    DecisionReasonLabels.REASON_AMS_REQUEST, 0L));
        }
        if (generation != appRecord.freezeGeneration()) {
            ticket.log("receipt", " result=generation_changed");
            return;
        }
        reconcileFrozenState(appRecord);
        CFreezerHandler.clearFreezeVerification(appRecord);
        FrozenUidIndex.unmark(appRecord.getUid());
        FrameworkFreezeState.mirrorFrozen(appRecord.getProcessRecords(), false);
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, matchedPid ? "framework_thaw_verified" : "framework_state_reconciled");
        ticket.log("receipt", frameworkThawObserved ? " result=framework_already_thawed" : " result=reconciled_only");
        if (broadcast && matchedPid && !appRecord.getAppState().isVisible()) {
            var window = appRecord.getAppState().getBroadcastWindow();
            long now = android.os.SystemClock.elapsedRealtime();
            window.recoveredByFramework(now);
            CFreezerHandler.sendFreezeMessage(appRecord, window.remaining(now));
        } else {
            long remaining = appRecord.recoveryHold().remainingMs(android.os.SystemClock.uptimeMillis());
            if (activityRecheck && remaining == 0L)
                CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
            else
                CFreezerHandler.scheduleRefreezeAtLeast(appRecord, remaining);
        }
    }

    private static boolean recoverFrozenApp(AppRecord appRecord, String action, String source,
                                            boolean frameworkBroadcast,
                                            WakeLogContext wake, UnfreezeTicket ticket) {
        if (appRecord == null)
            return false;

        int generation = appRecord.freezeGeneration();
        ThawObservation shadow = ticket == null ? null
                : new ThawObservation(appRecord.getUid(), generation, action, ticket);
        long startedAt = android.os.SystemClock.elapsedRealtime();
        boolean uidWasFrozen = FrozenRW.isUidScopeFrozen(appRecord.getUid());
        boolean actuallyFrozen = uidWasFrozen;
        boolean thawSucceeded = true;
        boolean clearedPendingMessages = false;
        StringJoiner thawedPids = new StringJoiner(" ");
        int lastUid = uidWasFrozen ? appRecord.getUid() : 0;

        java.util.HashSet<String> thawedScopes = new java.util.HashSet<>();
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord))
                continue;

            int uid = processRecord.getRunningUid();
            int pid = processRecord.getPid();
            if (!FrozenRW.isActuallyFrozen(uid, pid))
                continue;

            actuallyFrozen = true;
            if (shadow == null)
                shadow = new ThawObservation(appRecord.getUid(), generation, action, null);
            if (!clearedPendingMessages) {
                CFreezerHandler.removeAllAppMessages(appRecord);
                clearedPendingMessages = true;
            }
            if (!thawAndConfirmProcess(processRecord, thawedScopes, shadow)) {
                thawSucceeded = false;
                continue;
            }
            processRecord.setFrozen(false);
            lastUid = uid;
            thawedPids.add(String.valueOf(pid));
        }

        // A freeze can outlive the process record that created it: the uid cgroup stays frozen
        // while the ledger no longer tracks a pid (the record is reset when the last process dies).
        // The next start then happens inside a frozen cgroup -- a white screen that a force stop
        // cannot clear -- and the loop above cannot help because it only walks tracked pids.
        if (FrozenRW.isUidScopeFrozen(appRecord.getUid())) {
            actuallyFrozen = true;
            if (shadow == null)
                shadow = new ThawObservation(appRecord.getUid(), generation, action, null);
            if (!clearedPendingMessages) {
                CFreezerHandler.removeAllAppMessages(appRecord);
                clearedPendingMessages = true;
            }
            lastUid = appRecord.getUid();
            boolean written = FrozenRW.thawUidScopeForObservation(lastUid);
            boolean confirmed = !FrozenRW.isUidScopeFrozen(lastUid);
            shadow.observeWrite(written, confirmed);
            thawSucceeded &= confirmed;
        }

        if (!FrozenAppRecovery.isRecoveryConfirmed(actuallyFrozen, thawSucceeded)) {
            if (shadow != null) {
                if (ticket == null)
                    shadow.finish(actuallyFrozen ? "unconfirmed" : "no_frozen_target");
                else
                    shadow.logActual();
            }
            if ("ANR 兜底恢复".equals(action)) {
                String reason = actuallyFrozen ? "原因=解冻失败" : "原因=未发现冻结进程";
                Log.i(CFreezerLogFormatter.formatHumanLine(
                        appRecord.getLogTarget(),
                        "ANR 兜底跳过",
                        reason
                ));
            }
            return false;
        }
        if (shadow != null)
            shadow.finish("released");

        String wakeSummary = FrozenUidIndex.wakeSummary(appRecord.getUid(), appRecord.getPackageName(), generation);
        if (wake != null && !wake.matches(appRecord.getUid(), generation)) wake = null;
        if (wake == null) {
            String fields = switch (action) {
                case "广播派发解冻" -> " broadcastAction=?";
                case "服务派发解冻" -> " service=?";
                default -> "";
            };
            if (!fields.isEmpty() || !wakeSummary.isEmpty())
                wake = new WakeLogContext(appRecord.getUid(), generation, fields);
        }
        int recoveryGeneration = appRecord.bumpFreezeGeneration();
        appRecord.getAppState().rememberWake(wake, recoveryGeneration);
        appRecord.setFrozen(false);
        FrozenUidIndex.unmark(appRecord.getUid());
        FrameworkFreezeState.mirrorFrozen(appRecord.getProcessRecords(), false);
        FrameworkFreezeState.reportUidFrozen(appRecord.getUid(), false);
        var broadcastWindow = appRecord.getAppState().getBroadcastWindow();
        long broadcastNow = android.os.SystemClock.elapsedRealtime();
        boolean backgroundBroadcast = !appRecord.getAppState().isVisible()
                && (frameworkBroadcast || "广播派发解冻".equals(action));
        if (backgroundBroadcast) {
            if (frameworkBroadcast)
                broadcastWindow.recoveredByFramework(broadcastNow);
            else
                broadcastWindow.recovered(broadcastNow);
        }
        boolean anr = "ANR 兜底恢复".equals(action);
        boolean repeatedAnr = anr && !appRecord.recoveryHold().onRecoveredAnr(android.os.SystemClock.uptimeMillis());
        long holdMs = appRecord.recoveryHold().remainingMs(android.os.SystemClock.uptimeMillis());
        if (shadow != null && shadow.hasConfirmedWrite()) {
            String recoveryReason = DecisionReasonLabels.recoveryReason(action);
            FreezeObservability.observeTransition(appRecord, false, !appRecord.getAppState().isVisible()
                    && !DecisionReasonLabels.REASON_LAUNCH_REQUEST.equals(recoveryReason)
                    && !DecisionReasonLabels.REASON_USER_LAUNCH.equals(recoveryReason));
            long costMs = android.os.SystemClock.elapsedRealtime() - startedAt;
            String detail = "uid=" + lastUid + " pid=" + thawedPids + " UID组冻结=" + uidWasFrozen + " 内核已确认";
            if (source != null)
                detail += " " + source;
            if (wake != null)
                detail += wake.fields("recover");
            detail += wakeSummary;
            if (holdMs > 0L)
                detail += " holdMs=" + holdMs;
            if (anr)
                detail += " repeatedAnr=" + repeatedAnr + " anrDispatch=platform";
            Log.i(CFreezerLogFormatter.formatDecisionLine(
                    appRecord.getLogTarget(), action, detail,
                    DecisionReasonLabels.ACTION_RECOVER, recoveryReason, costMs));
            FreezeObservability.recordDecision(appRecord.getPackageName(), appRecord.getUserId(),
                    DecisionReasonLabels.ACTION_RECOVER, recoveryReason, costMs,
                    android.os.SystemClock.elapsedRealtime());
        }
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "recovery_thaw");
        CFreezerHandler.recheckPendingFreezeMethodChange(appRecord);
        if (holdMs > 0L) {
            CFreezerHandler.scheduleRefreezeAtLeast(appRecord, holdMs);
        } else if (backgroundBroadcast) {
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, broadcastWindow.remaining(broadcastNow));
        } else if (FrozenAppRecovery.shouldScheduleDelayedRefreeze(true, shouldKeepThawedByPolicy(appRecord))) {
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, 5_000L);
        } else if (appRecord.protectedReason() == null) {
            // A launch guard or another transient exemption can be active during recovery.
            // Re-run the normal policy after it has had time to expire.
            CFreezerHandler.sendFreezeMessage(appRecord, exemptionRecheckDelayMs());
        }
        return true;
    }

    private static boolean thawTrackedProcess(ProcessRecord processRecord, java.util.Set<String> thawedScopes) {
        return thawTrackedProcess(processRecord.getRunningUid(), processRecord.getPid(),
                processRecord.getFrozenMethod(), processRecord.getFrozenPath(), thawedScopes);
    }

    private static boolean thawAndConfirmProcess(ProcessRecord record, java.util.Set<String> thawedScopes,
                                                  ThawObservation shadow) {
        int uid = record.getRunningUid();
        int pid = record.getPid();
        FrozenRW.Method method = record.getFrozenMethod();
        String path = record.getFrozenPath();
        if (method == null) {
            FrozenRW.ObservedFrozen observed = FrozenRW.observeFrozen(uid, pid);
            method = observed.method();
            path = observed.path();
        }
        boolean written = method == FrozenRW.Method.V2 && path != null
                ? FrozenRW.thawV2ForObservation(path)
                : method != null && thawTrackedProcess(uid, pid, method, path, thawedScopes);
        if (!ProcessIdentity.isAlive(pid)) {
            shadow.exitedProcesses++;
            return true;
        }
        boolean confirmed = FrozenRW.isRecordedThawConfirmed(uid, pid, method, path);
        if (method != null)
            shadow.observeWrite(written, confirmed);
        return confirmed;
    }

    private static final class ThawObservation {
        private final UnfreezeTicket ticket;
        private final String sourceField;
        private final String authorizationField;
        private int confirmedTargets;
        private int unconfirmedTargets;
        private int confirmedWithoutAttributedWrite;
        private int exitedProcesses;

        private ThawObservation(int uid, int generation, String reason, UnfreezeTicket supplied) {
            this(uid, generation, reason, supplied, null, null);
        }

        private ThawObservation(int uid, int generation, String reason, UnfreezeTicket supplied,
                                UnfreezeTicket.KernelThawSource source, String triggerDetail) {
            ticket = supplied == null
                    ? UnfreezeTicket.issue(uid, generation, UnfreezeTicket.Origin.EXECUTOR) : supplied;
            sourceField = (source == null ? "" : " kernelThawSource=" + source)
                    + (triggerDetail == null ? "" : WakeLogContext.token("kernelThawTrigger", triggerDetail));
            authorizationField = " authorizationCheck=" + ticket.authorizationCheck(uid, generation);
            if (supplied == null)
                ticket.log("issued", WakeLogContext.token("thawReason", reason) + sourceField);
            ticket.log("verified", " result=" + ticket.verification(uid, generation)
                    + " executorUid=" + uid + " executorGeneration=" + generation + sourceField + authorizationField);
        }

        private void observeWrite(boolean written, boolean confirmed) {
            if (!confirmed)
                unconfirmedTargets++;
            else if (written)
                confirmedTargets++;
            else
                confirmedWithoutAttributedWrite++;
        }

        // State confirmation can be shared by overlapping paths. Only the writer owns a success.
        private boolean hasConfirmedWrite() {
            return confirmedTargets > 0;
        }

        private void logActual() {
            if (hasConfirmedWrite()) {
                ticket.log("actual", " result=executor_kernel_confirmed confirmedTargets=" + confirmedTargets
                        + " unconfirmedTargets=" + unconfirmedTargets + " exitedProcesses=" + exitedProcesses
                        + sourceField + authorizationField);
            }
        }

        private void finish(String result) {
            logActual();
            String receipt = "released".equals(result) && !hasConfirmedWrite()
                    && confirmedWithoutAttributedWrite > 0 ? "confirmed_without_attributed_write" : result;
            ticket.log("receipt", " result=" + receipt + " confirmedTargets=" + confirmedTargets
                    + " confirmedWithoutAttributedWrite=" + confirmedWithoutAttributedWrite
                    + " unconfirmedTargets=" + unconfirmedTargets + " exitedProcesses=" + exitedProcesses
                    + sourceField + authorizationField);
        }
    }

    private static boolean thawTrackedProcess(int uid, int pid, FrozenRW.Method method, String path,
                                              java.util.Set<String> thawedScopes) {
        if (FrozenRW.isUidScoped(method, path)) {
            String scope = method + ":" + path + ":" + uid;
            if (thawedScopes.contains(scope)) {
                return true;
            }
            boolean written = FrozenRW.thaw(uid, pid, method, path);
            if (written)
                thawedScopes.add(scope);
            return written;
        }
        return FrozenRW.thaw(uid, pid, method, path);
    }

    public static void temporaryUnfreezeIfNeed(int uid, String reason, long interval) {
        List<AppRecord> appRecords = AppService.getByUid(uid);

        if (appRecords == null || appRecords.isEmpty())
            return;

        for (AppRecord appRecord : appRecords) {
            if (appRecord == null)
                continue;

            temporaryUnfreezeIfNeed(appRecord, reason, interval);
        }
    }

    public static void temporaryUnfreezeIfNeed(String packageName, int userId, String reason, long interval) {
        temporaryUnfreezeIfNeed(AppService.get(packageName, userId), reason, interval);
    }

    public static void temporaryUnfreezeForBinderIfNeed(int uid, String reason, long interval) {
        List<AppRecord> appRecords = AppService.getByUid(uid);

        if (appRecords == null || appRecords.isEmpty())
            return;

        for (AppRecord appRecord : appRecords) {
            if (appRecord == null)
                continue;

            temporaryUnfreezeForBinderIfNeed(appRecord, reason, interval);
        }
    }

    public static void temporaryUnfreezeForBinderIfNeed(AppRecord appRecord, String reason, long interval) {
        temporaryUnfreezeForBinderIfNeed(appRecord, reason, interval, false);
    }

    static void temporaryUnfreezeForBinderIfNeed(AppRecord appRecord, String reason, long interval,
                                                 boolean synchronousKernelTransaction) {
        if (appRecord == null
                || AppConfigs.isIgnoreBinderApp(appRecord.getPackageName(), appRecord.getUserId())
                || AppConfigs.isBinderFreezeApp(appRecord.getPackageName(), appRecord.getUserId()))
            return;

        var source = synchronousKernelTransaction ? UnfreezeTicket.KernelThawSource.SYNC_BINDER_TRANSACTION
                : UnfreezeTicket.KernelThawSource.BINDER_CALLBACK;
        temporaryUnfreezeIfNeed(appRecord, reason, interval, null, synchronousKernelTransaction, source);
    }

    /**
     * A packet wake is machinery, not user-visible activity: an idle IM session produces one per
     * few seconds, and printing each of them made the journal read as a freeze/thaw storm. The line
     * is kept at debug level so the mechanism is still diagnosable.
     */
    private static void logTemporaryUnfreeze(AppRecord appRecord, String reason, long interval,
                                             boolean mechanical) {
        String line = CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(), "临时解冻", "原因=" + reason + " 保持=" + interval + "ms");
        if (mechanical) {
            Log.d(line);
        } else {
            Log.i(line);
        }
    }

    public static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason, long interval) {
        temporaryUnfreezeIfNeed(appRecord, reason, interval, null);
    }

    public static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason, long interval,
                                              UnfreezeTicket authorization) {
        temporaryUnfreezeIfNeed(appRecord, reason, interval, authorization, false,
                UnfreezeTicket.KernelThawSource.TEMPORARY_WAKE);
    }

    private static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason, long interval,
                                                UnfreezeTicket authorization, boolean synchronousKernelTransaction,
                                                UnfreezeTicket.KernelThawSource source) {
        if (appRecord == null || !FreezeEligibility.forRecord(appRecord).eligible())
            return;

        boolean wasFrozen = appRecord.isFrozen();

        // A network wake keeps listening: if packets keep arriving, NetworkEventUnfreeze pushes the
        // refreeze deadline out instead of letting the app freeze mid-download and wake again three
        // seconds later (the freeze/thaw storm seen in the journal).
        // Both the packet event and the periodic keepalive are machinery: they exist so a frozen
        // connection survives, not because the user received anything. Treating them as activity
        // filled the journal with wake/freeze pairs the user could not explain.
        boolean networkWake = wasFrozen
                && (NetworkEventUnfreeze.isNetworkWake(reason) || NetworkKeepAlive.isKeepAlive(reason));
        // A kernel binder transaction is machinery too: the caller blocks until the frozen target
        // wakes, so these unfreeze/refreeze cycles exist for correctness and say nothing about the
        // user. Counting them is what made one idle application show dozens of freezes a day.
        boolean machineWake = wasFrozen && (networkWake || isMachineWakeReason(reason));
        if (machineWake)
            appRecord.markMechanicalWake();
        if (wasFrozen)
            logTemporaryUnfreeze(appRecord, reason, interval, machineWake);
        thaw(appRecord, networkWake, networkWake ? null : source, authorization, synchronousKernelTransaction,
                networkWake ? null : reason);
        if (networkWake) {
            NetworkEventUnfreeze.onWakeStarted(appRecord);
            registerKernelNetworkMonitor(appRecord);
        }
        if ("推送广播".equals(reason))
            CFreezerHandler.schedulePushRefreeze(appRecord, interval);
        else
            CFreezerHandler.scheduleRefreezeAtLeast(appRecord, interval);
    }

    /**
     * Reason prefixes produced by a hook on behalf of someone else rather than by the user opening
     * the application: a frozen target is woken so a binder call or a provider query can complete,
     * then refrozen seconds later. Those cycles are machinery and must not be counted as freeze or
     * thaw activity (they were 100 provider and 72 binder cycles in one day on a test device).
     */
    private static boolean isMachineWakeReason(String reason) {
        if (reason == null) {
            return false;
        }
        return reason.startsWith("内核Binder")
                || reason.startsWith("Provider")
                || reason.startsWith("Vivo Binder")
                || reason.startsWith("Vivo Network");
    }

    /**
     * Kills one process after making sure a cgroup-v1 freeze cannot swallow the signal.
     *
     * <p>A frozen v1 task holds SIGKILL until something thaws it, so a plain kill would leave the
     * process alive — and its memory held — until the 30-second sweeper noticed. Thawing first lets
     * the kill land immediately. V2 is left alone: there a frozen task dies on SIGKILL as usual.
     */
    private static void killProcessSafely(ProcessRecord processRecord) {
        if (processRecord == null) {
            return;
        }
        int pid = processRecord.getPid();
        if (pid <= 0) {
            return;
        }
        if (FrozenRW.isV1Selected()
                && FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), pid)) {
            FrozenRW.thawMembershipPid(pid);
        }
        android.os.Process.killProcess(pid);
    }

    private static String currentModeDetail() {
        nep.timeline.cfreezer.hook.configs.settings.GlobalSettings settings = GlobalVars.globalSettings;
        int freezeMethod = settings == null ? 0 : settings.freezeMethod;
        int preferV2Mode = settings == null ? 0 : settings.preferV2Mode;
        return CFreezerLogFormatter.modeDetail(freezeMethod, preferV2Mode);
    }

    static boolean shouldManageProcessUid(int applicationUid, int runningUid) {
        return applicationUid > 0 && applicationUid == runningUid;
    }

    /** Every managed process of this application is in the cgroup's frozen state right now. */
    private static boolean isAlreadyFullyFrozen(AppRecord appRecord) {
        if (!appRecord.isFrozen()) {
            return false;
        }
        boolean sawProcess = false;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (!isManagedApplicationProcess(appRecord, processRecord)) {
                continue;
            }
            sawProcess = true;
            if (!FrozenRW.isActuallyFrozen(processRecord.getRunningUid(), processRecord.getPid())) {
                return false;
            }
        }
        return sawProcess;
    }

    private static boolean isManagedApplicationProcess(AppRecord appRecord, ProcessRecord processRecord) {
        return appRecord != null
                && processRecord != null
                && !processRecord.isDeathProcess()
                && shouldManageProcessUid(appRecord.getUid(), processRecord.getRunningUid());
    }
}
