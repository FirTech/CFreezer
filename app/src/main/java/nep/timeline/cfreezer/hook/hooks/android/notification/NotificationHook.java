package nep.timeline.cfreezer.hook.hooks.android.notification;

import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.AppState;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.TaskNotificationEvidence;

/**
 * Observes posted tasks and ends the push wait when a notification is posted.
 */
public class NotificationHook {
    private static final String SERVICE = "com.android.server.notification.NotificationManagerService";
    private static final AtomicInteger PENDING_EVENTS = new AtomicInteger();
    private static final int MAX_PENDING_EVENTS = 128;

    public NotificationHook(ClassLoader classLoader) {
        if (!installTaskLifecycle(classLoader))
            Log.i("推送通知回执未接入，保留通知等待上限");
    }

    private static boolean installTaskLifecycle(ClassLoader loader) {
        try {
            Class<?> listeners = XposedHelpers.findClass(SERVICE + "$NotificationListeners", loader);
            Class<?> record = XposedHelpers.findClass("com.android.server.notification.NotificationRecord", loader);
            // The enqueue entry can return before a notification passes platform validation.
            // Newer AOSP branches call prepare directly when posting. The old notify method
            // still exists on those branches, but only some notification updates go through it.
            String postEntry = "prepareNotifyPostedLocked";
            List<Method> posted = notificationMethods(listeners, record, postEntry, List.class);
            if (posted.isEmpty()) {
                postEntry = "notifyPostedLocked";
                posted = notificationMethods(listeners, record, postEntry, void.class);
            }
            List<Method> removed = notificationMethods(listeners, record, "notifyRemovedLocked", void.class);
            if (posted.isEmpty() || removed.isEmpty()) {
                Log.d("后台任务通知降级 -> 发布或移除入口未匹配");
                return false;
            }
            Method getSbn = record.getDeclaredMethod("getSbn");
            if (getSbn.getReturnType() != StatusBarNotification.class) return false;
            getSbn.setAccessible(true);
            for (Method method : posted) XposedBridge.hookMethod(method, new Lifecycle(getSbn, false));
            for (Method method : removed) XposedBridge.hookMethod(method, new Lifecycle(getSbn, true));
            Log.i("后台任务通知 → 发布=" + postEntry + " 数量=" + posted.size() + " 移除=" + removed.size());
            return true;
        } catch (Throwable failure) {
            Log.d("后台任务通知降级 -> " + failure.getClass().getSimpleName());
            return false;
        }
    }

    private static List<Method> notificationMethods(Class<?> listeners, Class<?> record, String name,
                                                    Class<?> resultType) {
        List<Method> matches = new ArrayList<>();
        for (Method method : listeners.getDeclaredMethods()) {
            if (name.equals(method.getName()) && resultType.isAssignableFrom(method.getReturnType())
                    && method.getParameterCount() > 0
                    && method.getParameterTypes()[0] == record)
                matches.add(method);
        }
        return matches;
    }

    private static final class Lifecycle extends AbstractMethodHook {
        private final Method getSbn;
        private final boolean removed;
        private final Handler worker;

        private Lifecycle(Method getSbn, boolean removed) {
            this.getSbn = getSbn;
            this.removed = removed;
            this.worker = Handlers.config;
        }

        @Override
        protected void beforeMethod(MethodHookParam param) throws Throwable {
            StatusBarNotification notice = (StatusBarNotification) getSbn.invoke(param.args[0]);
            if (notice == null) return;
            int userId = notice.getUser().hashCode();
            if (userId < 0) return;
            AppRecord app = AppService.getCached(notice.getPackageName(), userId);
            if (app == null || (Build.VERSION.SDK_INT >= 29 && app.getUid() != notice.getUid())) return;

            // NotificationManager owns its lock here. Bundle decoding and scheduling work run
            // outside the lock, in the same order as the published notification events.
            if (PENDING_EVENTS.incrementAndGet() > MAX_PENDING_EVENTS) {
                PENDING_EVENTS.decrementAndGet();
                return;
            }
            AppState state = app.getAppState();
            if (!worker.post(() -> {
                try {
                    if (state != app.getAppState()) return;
                    applyEvent(app, state, notice, removed);
                } catch (RuntimeException | LinkageError invalidNotice) {
                    // Bad parcelable extras must not break future notification events.
                } finally {
                    PENDING_EVENTS.decrementAndGet();
                }
            })) PENDING_EVENTS.decrementAndGet();
        }
    }

    private static void applyEvent(AppRecord app, AppState state, StatusBarNotification notice, boolean removed) {
        var evidence = removed ? null : TaskNotificationEvidence.from(notice.getNotification());
        boolean changed = state.getTaskNotifications().update(notice.getKey(), evidence, SystemClock.elapsedRealtime());
        if (!removed && state.isWaitingNotification()) {
            CFreezerHandler.postOnAppQueue(app, () -> {
                if (state == app.getAppState() && CFreezerHandler.finishPushWait(app)) {
                    Log.i(app.getLogTarget() + " -> 推送通知回执 -> 处理=结束推送等待");
                    CoreMonitorNotifier.notifyAppStateChanged(app, "push_notified");
                }
            });
        }
        if (changed) {
            CoreMonitorNotifier.notifyAppStateChanged(app, "task_notification");
            CFreezerHandler.scheduleBackgroundCheck(app, Math.max(250L, state.taskProtectionRemainingMs()));
        }
    }
}
