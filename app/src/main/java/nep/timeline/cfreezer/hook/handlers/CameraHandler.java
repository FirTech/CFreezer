package nep.timeline.cfreezer.hook.handlers;

import java.util.Set;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;

public class CameraHandler {
    public static void started(AppRecord appRecord, String cameraId) {
        if (appRecord == null || !CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
            return;

        Set<String> set = appRecord.getAppState().getCameraIds();
        set.add(cameraId);
        if (appRecord.getAppState().setCamera(true)) {
            Log.d("应用 " + appRecord.getPackageNameWithUser() + " 开始使用相机");
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "camera_start");
            CFreezerService.thawForActiveTask(appRecord);
        }
    }

    public static void stopped(AppRecord appRecord, String cameraId) {
        if (appRecord == null || !CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
            return;

        Set<String> set = appRecord.getAppState().getCameraIds();
        set.remove(cameraId);
        if (set.isEmpty() && appRecord.getAppState().setCamera(false)) {
            Log.d("应用 " + appRecord.getPackageNameWithUser() + " 停止使用相机");
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "camera_stop");
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, GlobalConfigs.freezeInterval());
        }
    }
}
