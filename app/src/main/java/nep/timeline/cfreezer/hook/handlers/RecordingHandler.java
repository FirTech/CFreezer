package nep.timeline.cfreezer.hook.handlers;

import java.util.Set;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;

public class RecordingHandler {
    public static final int RECORD_RIID_INVALID = -1;
    public static final int RECORDER_STATE_STARTED = 0;
    public static final int RECORDER_STATE_STOPPED = 1;

    public static void call(AppRecord appRecord, int event, int riid) {
        if (AppConfigs.isIgnoreRecordingApp(appRecord.getPackageName(), appRecord.getUserId())
                || !CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
            return;

        Set<Integer> set = appRecord.getAppState().getRecodingIds();
        if (event == RECORDER_STATE_STARTED)
            set.add(riid);
        else
            set.remove(riid);

        if (set.isEmpty()) {
            if (appRecord.getAppState().setRecording(false)) {
                Log.d("应用 " + appRecord.getPackageNameWithUser() + " 停止录音");
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "recording_stop");
                CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, GlobalConfigs.freezeInterval());
            }
        } else if (appRecord.getAppState().setRecording(true)) {
            Log.d("应用 " + appRecord.getPackageNameWithUser() + " 开始录音");
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "recording_start");
            CFreezerService.thawForActiveTask(appRecord);
        }
    }
}
