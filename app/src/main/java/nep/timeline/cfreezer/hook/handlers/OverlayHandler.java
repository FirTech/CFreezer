package nep.timeline.cfreezer.hook.handlers;

import android.os.IBinder;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;

/**
 * Keeps track of the overlay windows an application currently shows.
 *
 * <p>An overlay (chat head, floating player, screen recorder, PiP-style window) keeps the app on
 * screen while its activities are paused or stopped, so activity-based visibility misses it and the
 * freezer happily freezes an application the user is looking at. WindowManager knows better: a
 * window counts as visible only when it is both app-visible and app-op-visible, which is the pair
 * {@link nep.timeline.cfreezer.hook.entity.AppState} tracks here.
 *
 * <p>Ported from Cirno 8.2.32, where the same five WindowManager hooks were added for this exact
 * case.
 */
public final class OverlayHandler {
    /**
     * AppOps visibility changes arrive while {@code addWindow()} is still running. Keep the latest
     * value per token so a window that was denied is not registered as visible afterwards.
     */
    private static final ConcurrentMap<IBinder, Boolean> APP_WINDOW_VISIBILITY = new ConcurrentHashMap<>();
    private static final ConcurrentMap<IBinder, Boolean> APP_OP_VISIBILITY = new ConcurrentHashMap<>();

    private OverlayHandler() {
    }

    public static void onWindowAdded(String packageName, int userId, IBinder token) {
        if (packageName == null || packageName.isEmpty() || token == null) {
            return;
        }
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }
        boolean appVisible = APP_WINDOW_VISIBILITY.getOrDefault(token, false);
        // AppOps visibility is unknown until WindowState initialises it; never grant an exemption
        // before that state has been observed.
        boolean appOpVisible = APP_OP_VISIBILITY.getOrDefault(token, false);
        if (appRecord.getAppState().addWindowToken(token, appVisible, appOpVisible)) {
            Log.d(appRecord.getPackageNameWithUser() + " 显示悬浮窗");
            CFreezerService.thawForActiveTask(appRecord);
        }
        try {
            token.linkToDeath(() -> Handlers.overlay.post(
                    () -> onWindowRemoved(packageName, userId, token)), 0);
        } catch (Throwable throwable) {
            Log.e("OverlayHandler linkToDeath 失败", throwable);
        }
    }

    public static void onWindowAppVisibilityChanged(String packageName, int userId,
                                                    IBinder token, boolean visible) {
        if (packageName == null || packageName.isEmpty() || token == null) {
            return;
        }
        APP_WINDOW_VISIBILITY.put(token, visible);
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }
        boolean changed = appRecord.getAppState().setWindowAppVisibility(token, visible);
        onOverlayStateChanged(appRecord, visible, changed);
    }

    public static void onWindowAppOpVisibilityChanged(String packageName, int userId,
                                                      IBinder token, boolean visible) {
        if (packageName == null || packageName.isEmpty() || token == null) {
            return;
        }
        APP_OP_VISIBILITY.put(token, visible);
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }
        boolean changed = appRecord.getAppState().setWindowAppOpVisibility(token, visible);
        onOverlayStateChanged(appRecord, visible, changed);
    }

    private static void onOverlayStateChanged(AppRecord appRecord, boolean visible, boolean changed) {
        if (!changed) {
            return;
        }
        if (visible) {
            Log.d(appRecord.getPackageNameWithUser() + " 显示悬浮窗");
            CFreezerService.thawForActiveTask(appRecord);
        } else {
            Log.d(appRecord.getPackageNameWithUser() + " 悬浮窗不可见");
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord,
                    nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
        }
    }

    public static void onWindowRemoved(String packageName, int userId, IBinder token) {
        if (packageName == null || packageName.isEmpty() || token == null) {
            return;
        }
        APP_WINDOW_VISIBILITY.remove(token);
        APP_OP_VISIBILITY.remove(token);
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }
        if (appRecord.getAppState().removeWindowToken(token)) {
            Log.d(appRecord.getPackageNameWithUser() + " 关闭悬浮窗");
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord,
                    nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
        }
    }
}
