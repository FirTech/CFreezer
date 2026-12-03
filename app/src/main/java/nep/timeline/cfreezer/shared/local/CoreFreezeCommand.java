package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.Intent;
import android.os.ResultReceiver;

/** Sends an explicit manual state request to the system-server freezer core. */
public final class CoreFreezeCommand {
    static final String ACTION = "nep.timeline.cfreezer.action.CORE_FREEZE_COMMAND";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_USER_ID = "user_id";
    static final String EXTRA_FROZEN = "frozen";
    public static final String EXTRA_REQUEST_ONLY = "request_only";
    static final String EXTRA_OPERATION = "operation";
    static final String OPERATION_PUBLISH_MONITOR_BINDER = "publish_monitor_binder";
    static final String OPERATION_MEMORY_RECLAIM = "memory_reclaim";

    private CoreFreezeCommand() {
    }

    static void request(Context context, String packageName, int userId, boolean frozen) {
        if (context == null || packageName == null || packageName.isEmpty()) {
            return;
        }
        Intent intent = new Intent(ACTION)
                .setPackage("android")
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_USER_ID, userId)
                .putExtra(EXTRA_REQUEST_ONLY, true)
                .putExtra(EXTRA_FROZEN, frozen);
        context.sendBroadcast(intent);
    }

    /** Re-publishes the system-server monitor binder after the manager process restarts. */
    public static void requestMonitorBinder(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(ACTION)
                .setPackage("android")
                .putExtra(EXTRA_OPERATION, OPERATION_PUBLISH_MONITOR_BINDER);
        context.sendBroadcast(intent);
    }

    /**
     * Asks the core to sweep frozen processes when the memory-usage threshold is crossed. The
     * sweep runs entirely in system_server and compacts verified-frozen PIDs only, so this
     * request cannot disturb an active application the way a UID-wide pass would.
     *
     * @return whether the request was handed to the broadcast channel
     */
    public static boolean requestMemoryReclaim(Context context) {
        return requestMemoryReclaim(context, null);
    }

    public static final String EXTRA_RECLAIM_RESULT = "memory_reclaim_result";
    public static final int RECLAIM_FAILED = -1;

    public static boolean requestMemoryReclaim(Context context, ResultReceiver result) {
        if (context == null) {
            return false;
        }
        Intent intent = new Intent(ACTION)
                .setPackage("android")
                .putExtra(EXTRA_OPERATION, OPERATION_MEMORY_RECLAIM);
        if (result != null) {
            intent.putExtra(EXTRA_RECLAIM_RESULT, result);
        }
        context.sendBroadcast(intent);
        return true;
    }
}
