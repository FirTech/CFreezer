package nep.timeline.cfreezer.hook.hooks.android.activity;

import android.app.usage.UsageEvents;
import android.os.IBinder;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.ForegroundAppResolver;
import nep.timeline.cfreezer.hook.utils.LaunchFreezeGuard;
import nep.timeline.cfreezer.hook.utils.ScreenOffForegroundPolicy;

public class ActivityStatsHook extends MethodHook {
    private final Map<IBinder, AppRecord> activityRecords = new ConcurrentHashMap<>();
    private final List<Integer> events = List.of(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED, UsageEvents.Event.ACTIVITY_STOPPED + 1);

    public ActivityStatsHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return android.os.Build.VERSION.SDK_INT <= 28 ? "com.android.server.am.ActivityManagerService" : "com.android.server.wm.ActivityTaskManagerService";
    }

    @Override
    public String getTargetMethod() {
        return android.os.Build.VERSION.SDK_INT <= 28 ? "updateUsageStats" : "updateActivityUsageStats";
    }

    @Override
    public Object[] getTargetParam() {
        return android.os.Build.VERSION.SDK_INT <= 28 ? new Object[] {"com.android.server.am.ActivityRecord", boolean.class}
                : new Object[] { "com.android.server.wm.ActivityRecord", int.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                // The service object is our handle to the window manager's synchronous state.
                boolean legacy = android.os.Build.VERSION.SDK_INT <= 28;
                if (!legacy) ForegroundAppResolver.capture(param.thisObject);
                int event = legacy
                        ? ((boolean) param.args[1] ? UsageEvents.Event.ACTIVITY_RESUMED : UsageEvents.Event.ACTIVITY_STOPPED)
                        : (int) param.args[1];

                if (!events.contains(event))
                    return;

                Object activityObject = param.args[0];
                if (activityObject == null)
                    return;

                IBinder token = (IBinder) de.robv.android.xposed.XposedHelpers.getObjectField(activityObject, android.os.Build.VERSION.SDK_INT <= 29 ? "appToken" : "token");
                if (token == null)
                    return;
                String packageName = (String) de.robv.android.xposed.XposedHelpers.getObjectField(activityObject, "packageName");
                if (packageName == null)
                    return;
                if (CFreezerService.isControlApplication(packageName))
                    return;
                int userId = de.robv.android.xposed.XposedHelpers.getIntField(activityObject, legacy ? "userId" : "mUserId");

                Handlers.activity.post(() -> updateActivity(token, packageName, userId, event));
            }
        };
    }

    private void updateActivity(IBinder token, String packageName, int userId, int event) {
        AppRecord appRecord = (event == UsageEvents.Event.ACTIVITY_RESUMED || event == UsageEvents.Event.ACTIVITY_PAUSED)
                ? activityRecords.computeIfAbsent(token, ignored -> AppService.getCached(packageName, userId))
                : activityRecords.remove(token);

        if (appRecord == null)
            return;

        if (event == UsageEvents.Event.ACTIVITY_RESUMED) {
            appRecord.getAppState().getActivities().add(token);
            nep.timeline.cfreezer.hook.utils.LaunchWatch.markResumed(appRecord.getPackageName(),
                    appRecord.getUserId());
        } else
            appRecord.getAppState().getActivities().remove(token);

        if (event == UsageEvents.Event.ACTIVITY_RESUMED)
            ScreenOffForegroundPolicy.recordForegroundApp(appRecord.getPackageName(), appRecord.getUserId());

        if (event == UsageEvents.Event.ACTIVITY_RESUMED)
            LaunchFreezeGuard.clear(appRecord.getPackageNameWithUser());

        if (appRecord.getAppState().getActivities().isEmpty()) {
            if (GlobalConfigs.foregroundLastAppWhenScreenOff()
                    && ScreenOffForegroundPolicy.shouldKeepForeground(appRecord.getPackageName(), appRecord.getUserId())) {
                appRecord.getAppState().setVisible(true);
                return;
            }
            if (appRecord.getAppState().setVisible(false)) {
                Log.d(appRecord.getPackageNameWithUser() + " 进入后台");
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "background");
                CoreMonitorNotifier.notifyApplicationSwitch();
            }
            // A window-state check can clear visible before the pause callback arrives.
            // The background event still needs a freeze request when the flag was already false.
            CFreezerHandler.scheduleBackgroundCheck(appRecord,
                    nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
        } else if (appRecord.getAppState().setVisible(true)) {
            nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot.cached(appRecord);
            Log.d(appRecord.getPackageNameWithUser() + " 进入前台");
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "foreground");
            CoreMonitorNotifier.notifyApplicationSwitch();
            // Always ask for the thaw. It used to be skipped while a launch recovery was
            // pending, but that recovery bails out when it runs before the freeze has
            // flipped the ledger -- and the skip then left the application frozen in front
            // of the user. thaw() itself is a no-op when nothing is frozen.
            if (CFreezerService.isFrozenNow(appRecord))
                CFreezerHandler.sendAuthorizedThawMessage(appRecord,
                        nep.timeline.cfreezer.hook.utils.UnfreezeTicket.Authorization.VISIBLE_WINDOW);
        }
    }

}
