package nep.timeline.cfreezer.utils;

import static nep.timeline.cfreezer.GlobalVars.TAG;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import nep.timeline.cfreezer.shared.local.RootCommandExecutor;

public class EnvUtils {
    public static boolean isSystem() {
        return Process.myUid() == Process.SYSTEM_UID;
    }

    public static boolean checkRoot() {
        return RootCommandExecutor.isRootGrantedOrCached();
    }

    public static Handler makeHandler(String str) {
        return makeHandler(str, priorityFor(str));
    }

    /**
     * Background work must not compete with the render thread. The monitor refresh re-queries the
     * package catalog and reads process state roughly every second, so it runs at background
     * priority; UI helpers that post user-visible work keep the default priority.
     *
     * Note the Android/Linux convention: a larger priority constant means less scheduling
     * preference, so THREAD_PRIORITY_BACKGROUND (10) is below THREAD_PRIORITY_DEFAULT (0).
     */
    public static int priorityFor(String name) {
        if ("MonitorRefresh".equals(name) || "ConfigSave".equals(name)) {
            return Process.THREAD_PRIORITY_BACKGROUND;
        }
        return Process.THREAD_PRIORITY_DEFAULT;
    }

    public static Handler makeHandler(String str, int priority) {
        HandlerThread handlerThread = new HandlerThread(TAG + "-" + str, priority);
        handlerThread.start();
        return new Handler(handlerThread.getLooper());
    }
}
