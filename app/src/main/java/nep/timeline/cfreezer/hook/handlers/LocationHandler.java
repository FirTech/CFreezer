package nep.timeline.cfreezer.hook.handlers;

import android.os.IBinder;

import java.util.Set;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;

public class LocationHandler {
    public static void call(AppRecord appRecord, Set<IBinder> set) {
        if (appRecord == null
                || appRecord.protectedReason() != null
                || !CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
            return;

        if (set.isEmpty()) {
            if (appRecord.getAppState().setLocation(false)) {
                Log.d("应用 " + appRecord.getPackageNameWithUser() + " 结束定位");
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "location_stop");
                CFreezerHandler.sendFreezeMessage(appRecord,
                        nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
            }
        } else if (appRecord.getAppState().setLocation(true)) {
            Log.d("应用 " + appRecord.getPackageNameWithUser() + " 开始定位");
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "location_start");
            CFreezerService.thawForActiveTask(appRecord);
        }
    }
}
