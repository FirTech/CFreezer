package nep.timeline.cfreezer.hook.threads;

import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;

import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.stream.Collectors;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.FreezeEligibility;
import nep.timeline.cfreezer.hook.utils.RefreezeDeadlinePolicy;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.FreezeVerificationPolicy;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

public class CFreezerHandler {
    public static final int MSG_FREEZE = 0;
    public static final int MSG_INTERVAL_UNFREEZE = 1;
    public static final int MSG_THAW = 2;
    static final int THAW_FROM_CONFIG_RELOAD = 1;
    public static final int THAW_FROM_AUTOFILL = 2;
    public static final int THAW_FROM_INPUT_METHOD = 3;
    public static final int MSG_PROCESS_THAW = 3;
    public static final int MSG_TEMPORARY_UNFREEZE = 4;
    public static final int MSG_TEMPORARY_BINDER_UNFREEZE = 5;
    public static final int MSG_VERIFY_FREEZE = 6;
    public static final int MSG_LAUNCH_RECOVERY = 7;
    public static final int MSG_TOP_ADJ_THAW = 8;
    static final int FREEZE_VERIFICATION_RETRY = 1;
    /**
     * Freeze/thaw work runs on a fixed set of queues routed by UID ({@link CFreezerQueueSharding}).
     * One application's messages always ride the same queue, so per-app ordering, cancellation
     * and dedup stay correct, while distinct applications proceed in parallel -- a long
     * multi-process freeze no longer delays an unrelated application's thaw. The reference
     * implementation reaches the same property with per-app locks on the caller's thread; this
     * module keeps all cgroup I/O off system-server callers, so it separates the queues instead.
     */
    private static final Handler[] HANDLERS = createHandlers();
    private static final Handler LAUNCH_RECOVERY_HANDLER = Handlers.makeHandlerForeground("LaunchRecovery", true);
    // Only the matching message may run after an earlier deadline replaces it.
    private static final Map<AppRecord, Message> FREEZE_MESSAGES = new ConcurrentHashMap<>();
    private static final Map<AppRecord, Long> REFREEZE_DEADLINES = new ConcurrentHashMap<>();
    private static final Map<AppRecord, Long> PUSH_REFREEZE_DEADLINES = new ConcurrentHashMap<>();
    private static final Map<AppRecord, Integer> FREEZE_VERIFICATION_COUNTS = new ConcurrentHashMap<>();
    private static final Map<AppRecord, UnfreezeRequest> PENDING_TEMPORARY_REQUESTS = new ConcurrentHashMap<>();
    private static final Map<Integer, UnfreezeRequest> PENDING_UID_TEMPORARY_REQUESTS = new ConcurrentHashMap<>();
    private static final Set<AppRecord> PENDING_LAUNCH_RECOVERIES = ConcurrentHashMap.newKeySet();
    private static final long[] LAUNCH_RETRY_DELAYS_MS = {120L, 350L, 900L};
    private static final long[] METHOD_CHANGE_RETRY_DELAYS_MS = {100L, 500L, 2_000L};

    private static Handler[] createHandlers() {
        Handler[] handlers = new Handler[CFreezerQueueSharding.SHARD_COUNT];
        for (int index = 0; index < handlers.length; index++) {
            handlers[index] = new CFreezerMessageHandler(Handlers.makeLooper("Freezer-" + index));
        }
        return handlers;
    }

    /** The queue that owns this UID's messages. Deterministic, so removal targets the same queue. */
    private static Handler handlerFor(int uid) {
        return HANDLERS[CFreezerQueueSharding.shardIndex(uid)];
    }

    private static Handler handlerFor(AppRecord appRecord) {
        return handlerFor(appRecord.getUid());
    }

    public static boolean postOnAppQueue(AppRecord appRecord, Runnable operation) {
        return handlerFor(appRecord).post(operation);
    }

    /** Old-mode release and the new decision ride the same queue as normal work for this UID. */
    public static void scheduleFreezeMethodChange(int previousMethod, int currentMethod) {
        List<AppRecord> records = AppService.getCachedRecords().stream()
                .filter(app -> app.isFrozen() || !app.getProcessRecords().isEmpty())
                .collect(Collectors.toList());
        Object request = new Object();
        for (AppRecord record : records) {
            record.setFreezeMethodChange(request);
        }
        Log.i("冻结方式已切换 -> 方式=" + previousMethod + "→" + currentMethod
                + " 提交复查=" + records.size());
        for (var entry : records.stream().collect(Collectors.groupingBy(AppRecord::getUid)).entrySet()) {
            int uid = entry.getKey();
            List<AppRecord> group = entry.getValue();
            handlerFor(uid).post(() -> finishFreezeMethodChange(uid, group, request, 0));
        }
    }

    private static void finishFreezeMethodChange(int uid, List<AppRecord> group, Object request, int attempt) {
        boolean allReleased = true;
        boolean active = false;
        for (AppRecord record : group) {
            if (record.getFreezeMethodChange() != request)
                continue;
            active = true;
            try {
                allReleased &= CFreezerService.releaseForFreezeMethodChange(record);
            } catch (Throwable failure) {
                allReleased = false;
                Log.w("冻结方式切换旧状态检查失败 -> " + record.getPackageNameWithUser(), failure);
            }
        }
        if (!active)
            return;
        if (!allReleased) {
            if (attempt < METHOD_CHANGE_RETRY_DELAYS_MS.length) {
                handlerFor(uid).postDelayed(() -> finishFreezeMethodChange(uid, group, request, attempt + 1),
                        METHOD_CHANGE_RETRY_DELAYS_MS[attempt]);
            } else {
                Log.w("冻结方式切换待恢复 -> uid=" + uid + " 旧状态未确认释放");
            }
            return;
        }
        try {
            CFreezerService.completeFreezeMethodChange(group, request);
        } catch (Throwable failure) {
            Log.w("冻结方式切换完成处理失败 -> uid=" + uid, failure);
        }
    }

    public static void recheckPendingFreezeMethodChange(AppRecord record) {
        Object request = record.getFreezeMethodChange();
        if (request == null)
            return;
        int uid = record.getUid();
        handlerFor(uid).post(() -> finishFreezeMethodChange(
                uid, AppService.getByUid(uid), request, METHOD_CHANGE_RETRY_DELAYS_MS.length));
    }

    public static void removeAppMessage(AppRecord appRecord) {
        if (appRecord == null)
            return;
        Handler handler = handlerFor(appRecord);
        synchronized (handler) {
            FREEZE_MESSAGES.remove(appRecord);
            handler.removeMessages(MSG_FREEZE, appRecord);
        }
    }

    public static void removeIntervalUnfreezeMessage(AppRecord appRecord) {
        if (appRecord == null)
            return;
        Handler handler = handlerFor(appRecord);
        if (handler.hasMessages(MSG_INTERVAL_UNFREEZE, appRecord))
            handler.removeMessages(MSG_INTERVAL_UNFREEZE, appRecord);
    }

    public static void removeThawMessage(AppRecord appRecord) {
        if (appRecord == null)
            return;
        Handler handler = handlerFor(appRecord);
        if (handler.hasMessages(MSG_THAW, appRecord))
            handler.removeMessages(MSG_THAW, appRecord);
    }

    public static void removeVerifyFreezeMessage(AppRecord appRecord) {
        if (appRecord == null)
            return;
        Handler handler = handlerFor(appRecord);
        if (handler.hasMessages(MSG_VERIFY_FREEZE, appRecord))
            handler.removeMessages(MSG_VERIFY_FREEZE, appRecord);
    }

    public static void removeAllAppMessages(AppRecord appRecord) {
        if (appRecord == null)
            return;
        removeAppMessage(appRecord);
        removeIntervalUnfreezeMessage(appRecord);
        removeThawMessage(appRecord);
        removeVerifyFreezeMessage(appRecord);
        FREEZE_VERIFICATION_COUNTS.remove(appRecord);
        REFREEZE_DEADLINES.remove(appRecord);
        PUSH_REFREEZE_DEADLINES.remove(appRecord);
        UnfreezeRequest request = PENDING_TEMPORARY_REQUESTS.remove(appRecord);
        if (request != null)
            request.cancel();
    }

    private enum QueuePolicy { KEEP, EARLIEST, REPLACE }

    public static void sendFreezeMessage(AppRecord appRecord, long delay) {
        scheduleFreeze(appRecord, delay, QueuePolicy.KEEP, false, 0);
    }

    public static void scheduleBackgroundCheck(AppRecord appRecord, long delay) {
        scheduleFreeze(appRecord, delay, QueuePolicy.EARLIEST, false, 0);
    }

    public static void sendFreezeMessageIgnoreMessages(AppRecord appRecord, long delay) {
        scheduleFreeze(appRecord, delay, QueuePolicy.REPLACE, false, 0);
    }

    public static boolean sendV2VerificationRetry(AppRecord appRecord, long delay, int generation) {
        return scheduleFreeze(appRecord, delay, QueuePolicy.KEEP, true, generation);
    }

    private static boolean scheduleFreeze(AppRecord appRecord, long delay, QueuePolicy policy,
                                          boolean verificationRetry, int generation) {
        if (appRecord == null)
            return false;
        Handler handler = handlerFor(appRecord);
        long due = SystemClock.uptimeMillis() + Math.max(0L, delay);
        synchronized (handler) {
            Message pending = FREEZE_MESSAGES.get(appRecord);
            if (policy == QueuePolicy.EARLIEST || verificationRetry)
                due = Math.max(due, refreezeDeadline(appRecord));
            if (pending != null) {
                if (policy == QueuePolicy.KEEP || (policy == QueuePolicy.EARLIEST && pending.getWhen() <= due))
                    return false;
                handler.removeMessages(MSG_FREEZE, appRecord);
            }
            Message next = handler.obtainMessage(MSG_FREEZE, appRecord);
            if (verificationRetry) {
                next.arg1 = FREEZE_VERIFICATION_RETRY;
                next.arg2 = generation;
            }
            FREEZE_MESSAGES.put(appRecord, next);
            if (handler.sendMessageAtTime(next, due))
                return true;
            FREEZE_MESSAGES.remove(appRecord, next);
            return false;
        }
    }

    static boolean consumeFreezeMessage(AppRecord appRecord, Message message) {
        synchronized (handlerFor(appRecord)) {
            return FREEZE_MESSAGES.remove(appRecord, message);
        }
    }

    public static void sendIntervalUnfreezeMessage(AppRecord appRecord, long delay) {
        if (appRecord == null || delay < 1)
            return;

        removeIntervalUnfreezeMessage(appRecord);

        Handler handler = handlerFor(appRecord);
        Message obtain = handler.obtainMessage(MSG_INTERVAL_UNFREEZE, appRecord);
        handler.sendMessageDelayed(obtain, delay);
    }

    public static void sendVerifyFreezeMessage(AppRecord appRecord, long delay) {
        if (appRecord == null || delay < 1)
            return;

        removeVerifyFreezeMessage(appRecord);

        Handler handler = handlerFor(appRecord);
        Message obtain = handler.obtainMessage(MSG_VERIFY_FREEZE, appRecord);
        handler.sendMessageDelayed(obtain, delay);
    }

    public static void startFreezeVerification(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        FREEZE_VERIFICATION_COUNTS.put(appRecord, 0);
        scheduleNextFreezeVerification(appRecord, 0);
    }

    public static void completeFreezeVerificationCheck(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        int completed = FREEZE_VERIFICATION_COUNTS.merge(appRecord, 1, Integer::sum);
        scheduleNextFreezeVerification(appRecord, completed);
    }

    public static void clearFreezeVerification(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        removeVerifyFreezeMessage(appRecord);
        FREEZE_VERIFICATION_COUNTS.remove(appRecord);
    }

    private static void scheduleNextFreezeVerification(AppRecord appRecord, int completedChecks) {
        long delay = FreezeVerificationPolicy.nextDelayMs(completedChecks);
        if (delay <= 0L) {
            removeVerifyFreezeMessage(appRecord);
            FREEZE_VERIFICATION_COUNTS.remove(appRecord);
            return;
        }
        sendVerifyFreezeMessage(appRecord, delay);
    }

    public static void sendThawMessage(AppRecord appRecord, int source) {
        sendThawMessage(appRecord, source, null);
    }

    public static void sendConfigReloadThawMessage(AppRecord appRecord) {
        sendThawMessage(appRecord, THAW_FROM_CONFIG_RELOAD, null);
    }

    public static void sendAuthorizedThawMessage(AppRecord appRecord, UnfreezeTicket.Authorization basis) {
        sendThawMessage(appRecord, 0, UnfreezeTicket.authorize(appRecord, basis));
    }

    private static void sendThawMessage(AppRecord appRecord, int source, UnfreezeTicket authorization) {
        if (appRecord == null)
            return;
        removeAllAppMessages(appRecord);

        Handler handler = handlerFor(appRecord);
        Message obtain;
        if (authorization == null) {
            obtain = handler.obtainMessage(MSG_THAW, appRecord);
        } else {
            obtain = Message.obtain(handler, () -> {
                try {
                    CFreezerService.thawWithAuthorization(appRecord, authorization);
                } catch (Throwable failure) {
                    Log.e("CFreezer", failure);
                }
            });
            // Keep the existing queue and what/obj cancellation identity.
            obtain.what = MSG_THAW;
            obtain.obj = appRecord;
        }
        obtain.arg1 = source;
        handler.sendMessageAtFrontOfQueue(obtain);
    }

    /**
     * The platform promoted this uid to the top slot. Posted from the OOM adjuster, which runs on
     * the AMS thread: resolving the records and touching cgroups must stay off it.
     */
    /**
     * How long a promotion is left to settle before it is acted on.
     *
     * <p>AMS reports adj 0 for brief moments during a task switch even when the application never
     * becomes the user's window. Acting on that sample thawed a frozen application that then had no
     * event left to refreeze it (its activity was already stopped): it stayed unfrozen for hours.
     */
    static final long TOP_ADJ_SETTLE_MS = 1500L;

    public static void sendTopAdjThawMessage(int uid) {
        if (uid <= 0)
            return;
        Handler handler = handlerFor(uid);
        handler.sendMessageDelayed(handler.obtainMessage(MSG_TOP_ADJ_THAW, uid), TOP_ADJ_SETTLE_MS);
    }

    public static UnfreezeTicket sendFrameworkRecoveryMessage(AppRecord appRecord, int pid, int reason, String trigger) {
        return sendFrameworkRecoveryMessage(appRecord, appRecord.freezeGeneration(), pid, reason, trigger);
    }

    public static UnfreezeTicket sendFrameworkRecoveryMessage(AppRecord appRecord, int generation,
                                                               int pid, int reason, String trigger) {
        return sendFrameworkRecoveryMessage(appRecord, generation, pid, reason, trigger, null);
    }

    public static UnfreezeTicket sendFrameworkRecoveryMessage(AppRecord appRecord, int generation,
                                                               int pid, int reason, String trigger, String reasonFields) {
        return sendFrameworkRecoveryMessage(appRecord, generation, pid, reason, trigger, reasonFields,
                UnfreezeTicket.scoped(appRecord.getUid(), generation));
    }

    public static UnfreezeTicket sendFrameworkRecoveryMessage(AppRecord appRecord, int generation,
                                                               int pid, int reason, String trigger, String reasonFields,
                                                               UnfreezeTicket authorization) {
        UnfreezeTicket ticket = authorization == null
                ? UnfreezeTicket.issue(appRecord.getUid(), generation, UnfreezeTicket.Origin.AMS_HANDOFF) : authorization;
        ticket.log(authorization == null ? "issued" : "handoff",
                " pid=" + pid + " " + (reasonFields == null ? "amsReason=" + reason : reasonFields)
                + WakeLogContext.token("amsEntry", trigger));
        if (!handlerFor(appRecord).postAtFrontOfQueue(() -> {
            int currentGeneration = appRecord.freezeGeneration();
            if (currentGeneration == generation) {
                CFreezerService.recoverFromFramework(appRecord, pid, reason, trigger, ticket, reasonFields);
            } else {
                ticket.log("receipt", " result=stale_handoff currentGeneration=" + currentGeneration);
            }
        })) {
            ticket.log("receipt", " result=queue_rejected");
        }
        return ticket;
    }

    private static final Set<AppRecord> PENDING_SERVICE_RECOVERY = ConcurrentHashMap.newKeySet();

    public static void sendServiceRecovery(AppRecord record, WakeLogContext wake,
                                           java.util.function.Consumer<Boolean> onResult) {
        var authorization = UnfreezeTicket.scoped(record.getUid(), record.freezeGeneration());
        if (!PENDING_SERVICE_RECOVERY.add(record)) {
            if (onResult != null) onResult.accept(false);
            return;
        }
        Handler handler = handlerFor(record);
        if (!handler.postAtFrontOfQueue(() -> {
            PENDING_SERVICE_RECOVERY.remove(record);
            boolean tracedRecovery = false;
            try {
                if (record.isFrozen() && CFreezerService.hasExecutingService(record)) {
                    boolean matching = wake.matches(record.getUid(), record.freezeGeneration());
                    if (matching)
                        Log.i(record.getLogTarget() + " -> 服务解冻请求 -> uid=" + record.getUid() + wake.fields("request"));
                    tracedRecovery = CFreezerService.recoverWithAuthorization(
                            record, "服务派发解冻", wake, authorization) && matching;
                }
            } finally {
                if (onResult != null) onResult.accept(tracedRecovery);
            }
        })) {
            PENDING_SERVICE_RECOVERY.remove(record);
            if (onResult != null) onResult.accept(false);
        }
    }

    public static void sendAnrRecoveryMessage(AppRecord appRecord) {
        int generation = appRecord.freezeGeneration();
        var authorization = UnfreezeTicket.authorize(appRecord, UnfreezeTicket.Authorization.ANR_FALLBACK);
        LAUNCH_RECOVERY_HANDLER.postAtFrontOfQueue(() -> {
            if (appRecord.freezeGeneration() == generation)
                CFreezerService.recoverWithAuthorization(appRecord, "ANR 兜底恢复", null, authorization);
        });
    }

    public static boolean hasPendingFreeze(AppRecord appRecord) {
        return handlerFor(appRecord).hasMessages(MSG_FREEZE, appRecord);
    }

    public static void sendLaunchRecoveryMessage(AppRecord appRecord) {
        sendLaunchRecoveryMessage(appRecord, false);
    }

    public static void sendLaunchRecoveryMessage(AppRecord appRecord, boolean launcherInteraction) {
        sendLaunchRecoveryMessage(appRecord, launcherInteraction, null);
    }

    public static void sendLaunchRecoveryMessage(AppRecord appRecord, boolean launcherInteraction,
                                                 UnfreezeTicket authorization) {
        if (appRecord == null)
            return;

        // Deliberately not gated on isFrozen(): a uid cgroup can stay frozen after the ledger
        // forgot it (the process record is reset when the last process dies), and that start is
        // exactly the one that has to be recovered. recoverFrozenApp() stays silent when the
        // application really is not frozen.
        // ActivityStarter runs under the system-server launch lock. Only frozen applications
        // enter this lane; all cancellation and cgroup I/O remain off that lock.
        if (!PENDING_LAUNCH_RECOVERIES.add(appRecord))
            return;
        LAUNCH_RECOVERY_HANDLER.postAtFrontOfQueue(new Runnable() {
            private int attempts;

            @Override
            public void run() {
                boolean retryQueued = false;
                try {
                    if (CFreezerService.recoverWithAuthorization(
                            appRecord, launcherInteraction ? "主动启动" : "启动前解冻", null, authorization))
                        return;
                    boolean stillFrozen = CFreezerService.isFrozenNow(appRecord);
                    // Check once after process creation if the first pass preceded AMS registration.
                    if (attempts < LAUNCH_RETRY_DELAYS_MS.length
                            && (stillFrozen || (attempts == 0 && appRecord.getProcessRecords().isEmpty()))) {
                        long delay = LAUNCH_RETRY_DELAYS_MS[attempts++];
                        retryQueued = LAUNCH_RECOVERY_HANDLER.postDelayed(this, delay);
                        if (stillFrozen) {
                            Log.d("启动解冻重试 -> " + appRecord.getPackageNameWithUser() + " uid="
                                    + appRecord.getUid() + " 等待=" + delay + "ms");
                        }
                    } else if (stillFrozen) {
                        Log.w("启动解冻未确认 -> " + appRecord.getPackageNameWithUser()
                                + " uid=" + appRecord.getUid() + " 账本冻结=" + appRecord.isFrozen()
                                + " UID组冻结=" + FrozenRW.isUidScopeFrozen(appRecord.getUid()));
                    }
                } catch (Throwable throwable) {
                    Log.w("启动解冻失败 -> " + appRecord.getPackageNameWithUser(), throwable);
                } finally {
                    if (!retryQueued)
                        PENDING_LAUNCH_RECOVERIES.remove(appRecord);
                }
            }
        });
    }

    public static void sendUntrackedLaunchRecovery(String packageName, int userId, ApplicationInfo info, boolean launcherInteraction) {
        sendUntrackedLaunchRecovery(packageName, userId, info, launcherInteraction, null);
    }

    public static void sendUntrackedLaunchRecovery(String packageName, int userId, ApplicationInfo info,
                                                   boolean launcherInteraction, UnfreezeTicket.Authorization basis) {
        LAUNCH_RECOVERY_HANDLER.post(() -> {
            try {
                ApplicationInfo resolved = info != null && packageName.equals(info.packageName) ? info : null;
                AppRecord record = resolved == null
                        ? AppService.get(packageName, userId) : AppService.get(packageName, userId, resolved);
                if (record == null) {
                    Log.d("启动解冻兜底未找到应用记录 -> " + packageName + "#" + userId);
                    return;
                }
                if (resolved != null && resolved.uid != record.getUid()) return;
                sendLaunchRecoveryMessage(record, launcherInteraction, UnfreezeTicket.authorize(record, basis));
            } catch (Throwable throwable) {
                Log.w("启动解冻无法解析应用 -> " + packageName + "#" + userId, throwable);
            }
        });
    }

    public static void releaseFreezeForEmptyRecord(AppRecord appRecord) {
        handlerFor(appRecord).post(() -> CFreezerService.releaseFreezeForEmptyRecord(appRecord));
    }

    public static void retryEmptyFreezeRelease(AppRecord appRecord, Runnable retry, long delayMs) {
        handlerFor(appRecord).postDelayed(retry, delayMs);
    }

    public static boolean isLaunchRecoveryPending(AppRecord appRecord) {
        return appRecord != null && PENDING_LAUNCH_RECOVERIES.contains(appRecord);
    }

    public static void sendProcessThawMessage(ProcessRecord processRecord) {
        if (processRecord == null) {
            return;
        }
        Handler handler = handlerFor(processRecord.getRunningUid());
        Message obtain = handler.obtainMessage(MSG_PROCESS_THAW, new ProcessThawRequest(
                processRecord.getRunningUid(),
                processRecord.recordedPid(),
                processRecord.recordedStartTime(),
                processRecord.getFrozenMethod(),
                processRecord.getFrozenPath()
        ));
        handler.sendMessage(obtain);
    }

    public static void sendTemporaryUnfreezeMessage(AppRecord appRecord, String reason, long interval) {
        sendTemporaryUnfreezeMessage(appRecord, reason, interval, null);
    }

    /** An observed component callback only schedules recovery for the freeze it originally targeted. */
    public static void postAuthorizedComponentWake(AppRecord app, String reason, long interval, UnfreezeTicket ticket) {
        postOnAppQueue(app, () -> {
            if (AppService.getCached(app.getPackageName(), app.getUserId()) == app
                    && "matched".equals(ticket.authorizationCheck(app.getUid(), app.freezeGeneration()))) {
                CFreezerService.temporaryUnfreezeIfNeed(app, reason, interval, ticket);
            }
        });
    }

    public static void sendTemporaryUnfreezeMessage(AppRecord appRecord, String reason, long interval,
                                                    UnfreezeTicket authorization) {
        if (appRecord == null)
            return;
        UnfreezeRequest request = UnfreezeRequest.forApp(appRecord, reason, interval, authorization);
        if (authorization != null)
            authorization.log("temporary_requested", WakeLogContext.token("recoveryReason", reason));
        UnfreezeRequest pending = PENDING_TEMPORARY_REQUESTS.compute(appRecord, (app, queued) -> {
            if (queued == null)
                return request;
            queued.extend(reason, interval, authorization);
            return queued;
        });
        if (pending != request)
            return;
        Handler handler = handlerFor(appRecord);
        Message obtain = handler.obtainMessage(MSG_TEMPORARY_UNFREEZE, request);
        handler.sendMessageAtFrontOfQueue(obtain);
    }

    public static void sendTemporaryUnfreezeMessage(int uid, String reason, long interval) {
        UnfreezeRequest request = UnfreezeRequest.forUid(uid, reason, interval);
        UnfreezeRequest pending = PENDING_UID_TEMPORARY_REQUESTS.putIfAbsent(uid, request);
        if (pending != null) {
            pending.extend(reason, interval);
            return;
        }
        Handler handler = handlerFor(uid);
        Message obtain = handler.obtainMessage(MSG_TEMPORARY_UNFREEZE, request);
        handler.sendMessageAtFrontOfQueue(obtain);
    }

    public static void sendTemporaryBinderUnfreezeMessage(int uid, String reason, long interval) {
        Handler handler = handlerFor(uid);
        Message obtain = handler.obtainMessage(MSG_TEMPORARY_BINDER_UNFREEZE, UnfreezeRequest.forUid(uid, reason, interval));
        handler.sendMessageAtFrontOfQueue(obtain);
    }

    public static void sendPushUnfreezeMessage(AppRecord record, long interval) {
        var authorization = UnfreezeTicket.authorize(record, UnfreezeTicket.Authorization.TRUSTED_PUSH);
        postOnAppQueue(record, () -> {
            if (!FreezeEligibility.forRecord(record).eligible()) return;
            if (!record.getAppState().setWaitingNotification(true)) return;
            Handlers.activity.post(() -> CoreMonitorNotifier.notifyAppStateChanged(record, "waiting_push"));
            CFreezerService.temporaryUnfreezeIfNeed(record, "推送广播", interval, authorization);
        });
    }

    public static boolean finishPushWait(AppRecord appRecord) {
        if (!appRecord.getAppState().setWaitingNotification(false)) return false;
        if (PUSH_REFREEZE_DEADLINES.remove(appRecord) != null)
            scheduleBackgroundCheck(appRecord, 0L);
        return true;
    }

    public static void schedulePushRefreeze(AppRecord appRecord, long delay) {
        long now = SystemClock.uptimeMillis();
        PUSH_REFREEZE_DEADLINES.merge(appRecord, now + delay, Math::max);
        sendFreezeMessageIgnoreMessages(appRecord, Math.max(1L, refreezeDeadline(appRecord) - now));
    }

    private static long refreezeDeadline(AppRecord appRecord) {
        return Math.max(REFREEZE_DEADLINES.getOrDefault(appRecord, 0L),
                PUSH_REFREEZE_DEADLINES.getOrDefault(appRecord, 0L));
    }

    public static void scheduleRefreezeAtLeast(AppRecord appRecord, long delay) {
        if (appRecord == null)
            return;
        long now = SystemClock.uptimeMillis();
        long dueAt = now + Math.max(0L, delay);
        boolean[] replaced = new boolean[1];
        REFREEZE_DEADLINES.compute(appRecord, (key, existing) -> {
            if (existing != null && !RefreezeDeadlinePolicy.shouldReplace(existing, dueAt))
                return existing;
            replaced[0] = true;
            return dueAt;
        });
        if (replaced[0])
            sendFreezeMessageIgnoreMessages(appRecord, Math.max(1L, dueAt - now));
    }

    public static boolean shouldDeferFreezeUntilDeadline(AppRecord appRecord, boolean requeue) {
        if (appRecord == null)
            return false;
        long now = SystemClock.uptimeMillis();
        Long ordinary = REFREEZE_DEADLINES.get(appRecord);
        Long push = PUSH_REFREEZE_DEADLINES.get(appRecord);
        if (ordinary != null && !RefreezeDeadlinePolicy.shouldKeepScheduled(ordinary, now))
            REFREEZE_DEADLINES.remove(appRecord, ordinary);
        if (push != null && !RefreezeDeadlinePolicy.shouldKeepScheduled(push, now))
            PUSH_REFREEZE_DEADLINES.remove(appRecord, push);
        long dueAt = refreezeDeadline(appRecord);
        if (!RefreezeDeadlinePolicy.shouldKeepScheduled(dueAt, now)) return false;
        if (requeue)
            sendFreezeMessageIgnoreMessages(appRecord, dueAt - now);
        return true;
    }

    static boolean consumeTemporaryRequest(UnfreezeRequest request) {
        if (request == null || request.isCancelled())
            return false;
        if (request.appRecord != null)
            PENDING_TEMPORARY_REQUESTS.remove(request.appRecord, request);
        if (request.uid != null)
            PENDING_UID_TEMPORARY_REQUESTS.remove(request.uid, request);
        return !request.isCancelled();
    }

    public static final class ProcessThawRequest {
        public final int uid;
        public final int pid;
        public final FrozenRW.Method method;
        public final String path;

        public final long startTime;

        private ProcessThawRequest(int uid, int pid, long startTime, FrozenRW.Method method, String path) {
            this.startTime = startTime;
            this.uid = uid;
            this.pid = pid;
            this.method = method;
            this.path = path;
        }
    }

    public static final class UnfreezeRequest {
        public final AppRecord appRecord;
        public final Integer uid;
        public volatile String reason;
        volatile UnfreezeTicket authorization;
        private volatile long deadlineAt;
        private volatile boolean cancelled;

        private UnfreezeRequest(AppRecord appRecord, Integer uid, String reason, long interval) {
            this.appRecord = appRecord;
            this.uid = uid;
            this.reason = reason;
            this.deadlineAt = SystemClock.uptimeMillis() + Math.max(0L, interval);
        }

        private static UnfreezeRequest forApp(AppRecord appRecord, String reason, long interval,
                                              UnfreezeTicket authorization) {
            var request = new UnfreezeRequest(appRecord, null, reason, interval);
            request.authorization = authorization;
            return request;
        }

        private static UnfreezeRequest forUid(int uid, String reason, long interval) {
            return new UnfreezeRequest(null, uid, reason, interval);
        }

        public long remainingInterval() {
            return Math.max(0L, deadlineAt - SystemClock.uptimeMillis());
        }

        private void extend(String nextReason, long interval) {
            extend(nextReason, interval, null);
        }

        private void extend(String nextReason, long interval, UnfreezeTicket nextAuthorization) {
            long requestedDeadline = SystemClock.uptimeMillis() + Math.max(0L, interval);
            // The refreeze deadline and the provenance of this pending write are independent.
            if (appRecord != null) {
                authorization = UnfreezeTicket.forPendingRecovery(authorization, nextAuthorization,
                        appRecord.getUid(), appRecord.freezeGeneration(), SystemClock.uptimeMillis());
            }
            if (RefreezeDeadlinePolicy.shouldReplace(deadlineAt, requestedDeadline)) {
                deadlineAt = requestedDeadline;
                reason = nextReason;
            }
        }

        private boolean isCancelled() {
            return cancelled;
        }

        private void cancel() {
            cancelled = true;
        }
    }
}
