package nep.timeline.cfreezer.hook.threads;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import androidx.annotation.NonNull;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.ProcessIdentity;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;

public class CFreezerMessageHandler extends Handler {
    /** How long a scheduled keepalive wake keeps the application running. */
    static final long INTERVAL_UNFREEZE_HOLD_MS = 2_000L;
    private static final long NETWORK_INTERVAL_UNFREEZE_HOLD_MS = 10_000L;

    public CFreezerMessageHandler(Looper looper) {
        super(looper);
    }

    @Override
    public void handleMessage(@NonNull Message message) {
        super.handleMessage(message);
        try {
            if (message.what == CFreezerHandler.MSG_PROCESS_THAW) {
                CFreezerHandler.ProcessThawRequest request = (CFreezerHandler.ProcessThawRequest) message.obj;
                // Defense in depth: a uid-scoped path belongs to the whole application, so a
                // single-pid thaw must never write it (that silently unfreezes every process).
                if (FrozenRW.isUidScoped(request.method, request.path)) {
                    Log.d("跳过单进程解冻: uid 级路径 -> " + request.path);
                    return;
                }
                if (request.method != null && ProcessIdentity.matches(request.pid, request.startTime)) {
                    FrozenRW.thaw(request.uid, request.pid, request.method, request.path);
                } else {
                    FrozenRW.forgetV1Move(request.pid, request.startTime);
                    Log.d("跳过旧进程解冻 -> pid=" + request.pid + " 身份已变化或未知");
                }
                return;
            }
            if (message.what == CFreezerHandler.MSG_TEMPORARY_UNFREEZE) {
                CFreezerHandler.UnfreezeRequest request = (CFreezerHandler.UnfreezeRequest) message.obj;
                if (!CFreezerHandler.consumeTemporaryRequest(request))
                    return;
                if (request.appRecord != null) {
                    if (request.authorization != null)
                        request.authorization.log("temporary_dispatched",
                                WakeLogContext.token("recoveryReason", request.reason));
                    CFreezerService.temporaryUnfreezeIfNeed(request.appRecord, request.reason,
                            request.remainingInterval(), request.authorization);
                } else if (request.uid != null)
                    CFreezerService.temporaryUnfreezeIfNeed(request.uid, request.reason, request.remainingInterval());
                return;
            }
            if (message.what == CFreezerHandler.MSG_TEMPORARY_BINDER_UNFREEZE) {
                CFreezerHandler.UnfreezeRequest request = (CFreezerHandler.UnfreezeRequest) message.obj;
                if (request.appRecord != null)
                    CFreezerService.temporaryUnfreezeForBinderIfNeed(request.appRecord, request.reason, request.remainingInterval());
                else if (request.uid != null)
                    CFreezerService.temporaryUnfreezeForBinderIfNeed(request.uid, request.reason, request.remainingInterval());
                return;
            }

            if (message.what == CFreezerHandler.MSG_TOP_ADJ_THAW) {
                CFreezerService.thawUidIfFrozen((Integer) message.obj);
                return;
            }

            AppRecord appRecord = (AppRecord) message.obj;
            if (message.what == CFreezerHandler.MSG_LAUNCH_RECOVERY) {
                CFreezerService.recoverFrozenApp(appRecord, "启动前解冻");
            } else if (message.what == CFreezerHandler.MSG_INTERVAL_UNFREEZE) {
                if (!AppConfigs.isIntervalUnfreezeApp(appRecord.getPackageName(), appRecord.getUserId()))
                    return;
                long hold = AppConfigs.isNetworkReceiveApp(appRecord.getPackageName(), appRecord.getUserId())
                        ? NETWORK_INTERVAL_UNFREEZE_HOLD_MS : INTERVAL_UNFREEZE_HOLD_MS;
                var authorization = UnfreezeTicket.authorize(appRecord, UnfreezeTicket.Authorization.CONFIGURED_INTERVAL);
                CFreezerService.temporaryUnfreezeIfNeed(appRecord, "定时解冻", hold, authorization);
            } else if (message.what == CFreezerHandler.MSG_THAW) {
                if (message.arg1 == CFreezerHandler.THAW_FROM_CONFIG_RELOAD) {
                    CFreezerService.thawAfterConfigReload(appRecord);
                } else {
                    var source = switch (message.arg1) {
                        case CFreezerHandler.THAW_FROM_AUTOFILL -> UnfreezeTicket.KernelThawSource.AUTOFILL;
                        case CFreezerHandler.THAW_FROM_INPUT_METHOD -> UnfreezeTicket.KernelThawSource.INPUT_METHOD;
                        default -> UnfreezeTicket.KernelThawSource.QUEUED_THAW;
                    };
                    CFreezerService.thaw(appRecord, source);
                }
            } else if (message.what == CFreezerHandler.MSG_VERIFY_FREEZE) {
                CFreezerService.verifyFrozenOrRefreeze(appRecord);
            } else {
                if (!CFreezerHandler.consumeFreezeMessage(appRecord, message))
                    return;
                if (message.arg1 == CFreezerHandler.FREEZE_VERIFICATION_RETRY) {
                    CFreezerService.retryV2Verification(appRecord, message.arg2);
                } else if (!CFreezerHandler.shouldDeferFreezeUntilDeadline(appRecord, true)) {
                    CFreezerService.freezer(appRecord);
                }
            }
        } catch (Throwable th) {
            Log.e("CFreezer", th);
        }
    }
}
