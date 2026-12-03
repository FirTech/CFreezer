package nep.timeline.cfreezer.hook.services;

import android.content.Context;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

import java.util.Collections;
import java.util.List;

import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.shared.binders.ApplicationInterface;

/** system_server-owned monitor snapshot endpoint. */
public final class SystemMonitorBinder {
    private static final String MANAGER_PACKAGE = "nep.timeline.cfreezer";
    private static final Uri PROVIDER_URI = Uri.parse("content://nep.timeline.cfreezer.monitor");
    private static final String KEY_MONITOR_SERVICE = "monitor_service";
    /** Same spacing the manager process uses to retry its own registration. */
    private static final long[] REGISTER_RETRY_DELAYS_MS = {300L, 1000L, 2000L, 3000L};

    private static final ApplicationInterface.Stub SERVICE = new ApplicationInterface.Stub() {
        @Override
        public String getDashboardSnapshot() {
            return dashboardSnapshot();
        }

        @Override
        public List<String> getRunningApplication() {
            enforceManagerCaller();
            try {
                return SystemMonitorSnapshot.runningApplications();
            } catch (Throwable ignored) {
                return Collections.emptyList();
            }
        }

        @Override
        public List<String> getRunningApplicationState() {
            enforceManagerCaller();
            try {
                return SystemMonitorSnapshot.runningApplicationStates();
            } catch (Throwable ignored) {
                return Collections.emptyList();
            }
        }
    };

    static String dashboardSnapshot() {
        enforceManagerCaller();
        try {
            return nep.timeline.cfreezer.shared.util.DashboardSnapshot.encode(
                    nep.timeline.cfreezer.hook.utils.FreezeObservability.dashboardSnapshotInMemory().withRuntime(
                            SystemMonitorSnapshot.dashboardSummary(
                                    nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier.activeReasonsSnapshot())));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private SystemMonitorBinder() {
    }

    public static void publish() {
        Handlers.binder.post(() -> register());
    }

    /**
     * Re-registers the snapshot binder with the manager provider. Used when the manager process
     * starts: the provider may not be resolvable yet, and a single failed call at boot used to
     * leave the whole session without a binder (the UI then showed 内部错误 / empty dashboard).
     */
    public static void publishWithRetry(String reason) {
        Handlers.binder.post(() -> registerWithRetry(reason, 0));
    }

    private static void registerWithRetry(String reason, int attempt) {
        if (register())
            return;
        if (attempt >= REGISTER_RETRY_DELAYS_MS.length) {
            Log.w("Monitor Binder 注册失败，已用尽重试: " + reason);
            return;
        }
        Handlers.binder.postDelayed(
                () -> registerWithRetry(reason, attempt + 1),
                REGISTER_RETRY_DELAYS_MS[attempt]);
    }

    private static boolean register() {
        Context context = ActivityManagerService.getContext();
        if (context == null) {
            return false;
        }
        try {
            Bundle extras = new Bundle();
            extras.putBinder(KEY_MONITOR_SERVICE, SERVICE.asBinder());
            context.getContentResolver().call(PROVIDER_URI, "register", null, extras);
            return true;
        } catch (Throwable throwable) {
            // The UI provider may not be installed or ready yet. The caller retries; the UI keeps
            // the Settings.Global snapshot as its boot-time fallback until then.
            return false;
        }
    }

    private static void enforceManagerCaller() {
        String[] packages = ActivityManagerService.getPackagesForUid(Binder.getCallingUid());
        if (packages == null) {
            throw new SecurityException("unauthorized monitor caller");
        }
        for (String packageName : packages) {
            if (MANAGER_PACKAGE.equals(packageName)) {
                return;
            }
        }
        throw new SecurityException("unauthorized monitor caller");
    }
}
