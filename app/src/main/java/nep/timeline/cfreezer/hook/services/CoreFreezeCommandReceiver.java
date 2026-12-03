package nep.timeline.cfreezer.hook.services;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.ResultReceiver;

import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.shared.local.CoreFreezeCommand;
/** Receives manual freezer actions from the control application in system_server. */
public final class CoreFreezeCommandReceiver extends BroadcastReceiver {
    private static final String ACTION = "nep.timeline.cfreezer.action.CORE_FREEZE_COMMAND";
    private static final String EXTRA_PACKAGE = "package";
    private static final String EXTRA_USER_ID = "user_id";
    private static final String EXTRA_FROZEN = "frozen";
    private static final String EXTRA_OPERATION = "operation";
    private static final String OPERATION_PUBLISH_MONITOR_BINDER = "publish_monitor_binder";
    private static final String OPERATION_MEMORY_RECLAIM = "memory_reclaim";
    private static final String CORE_COMMAND_PERMISSION = "nep.timeline.cfreezer.permission.CORE_COMMAND";
    private static volatile boolean registered;
    private static volatile boolean retryScheduled;
    private static volatile int registerAttempts;

    // API 33+ explicitly exports the receiver to the manager UID; both paths require
    // the same signature permission, including the legacy overload on API 28–32.
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    public static void register() {
        if (!CoreCommandRegistrationPolicy.shouldRegister(
                ActivityManagerService.isReady(), registered, retryScheduled)) {
            if (!registered && !retryScheduled) {
                scheduleRegistrationRetry();
            }
            return;
        }
        Context context = ActivityManagerService.getContext();
        if (context == null) {
            scheduleRegistrationRetry();
            return;
        }
        try {
            IntentFilter filter = new IntentFilter(ACTION);
            CoreFreezeCommandReceiver receiver = new CoreFreezeCommandReceiver();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, CORE_COMMAND_PERMISSION, null, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter, CORE_COMMAND_PERMISSION, null);
            }
            registered = true;
            Log.i("核心命令通道已注册");
        } catch (Throwable throwable) {
            Log.w("核心命令通道注册失败: " + throwable.getClass().getSimpleName());
            scheduleRegistrationRetry();
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) {
            return;
        }
        if (OPERATION_PUBLISH_MONITOR_BINDER.equals(intent.getStringExtra(EXTRA_OPERATION))) {
            SystemMonitorBinder.publish();
            return;
        }
        if (OPERATION_MEMORY_RECLAIM.equals(intent.getStringExtra(EXTRA_OPERATION))) {
            // The sweep is capped: it only ever visits ledger-frozen processes, re-verifies the
            // cgroup state and applies the shared per-PID cooldown plus the global limiter, so a
            // repeated request cannot become a busy loop over active applications.
            ResultReceiver result = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? intent.getParcelableExtra(CoreFreezeCommand.EXTRA_RECLAIM_RESULT, ResultReceiver.class)
                    : intent.getParcelableExtra(CoreFreezeCommand.EXTRA_RECLAIM_RESULT);
            Handlers.config.post(() -> {
                int compacted = CoreFreezeCommand.RECLAIM_FAILED;
                try {
                    compacted = PostFreezeMemoryMaintenance.reclaimFrozenProcesses();
                } catch (RuntimeException failure) {
                    Log.w("内存回收请求失败", failure);
                }
                if (result != null) {
                    result.send(compacted, null);
                }
            });
            return;
        }
        String packageName = intent.getStringExtra(EXTRA_PACKAGE);
        int userId = intent.getIntExtra(EXTRA_USER_ID, 0);
        boolean frozen = intent.getBooleanExtra(EXTRA_FROZEN, true);
        if (packageName == null || packageName.isEmpty() || userId < 0) {
            return;
        }
        Log.i("核心命令 -> " + packageName + " -> " + (frozen ? "冻结" : "解冻"));
        Handlers.config.post(() -> {
            if (frozen) {
                ProcessService.requestImmediateFreeze(packageName, userId);
                // A local freeze the core declined (an exemption applies) must not stay in the
                // cgroup: the core's launch-recovery hook only serves sanctioned freezes, so an
                // orphan would hang the application on its splash screen. The reconciliation
                // waits for the freeze attempt to settle. See LocalFreezeReportPolicy.
                if (!intent.getBooleanExtra(CoreFreezeCommand.EXTRA_REQUEST_ONLY, false))
                    ProcessService.reconcileLocallyReportedFreeze(packageName, userId);
            } else {
                ProcessService.requestImmediateThaw(packageName, userId);
            }
        });
    }

    private static void scheduleRegistrationRetry() {
        if (registered || retryScheduled || registerAttempts >= 20) {
            return;
        }
        retryScheduled = true;
        registerAttempts++;
        Handlers.config.postDelayed(() -> {
            retryScheduled = false;
            register();
        }, 1_000L);
    }

}
