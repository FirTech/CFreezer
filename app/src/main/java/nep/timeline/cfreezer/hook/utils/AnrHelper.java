package nep.timeline.cfreezer.hook.utils;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.services.ProcessService;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

public class AnrHelper {
    public static void processingAnr(Object app) {
        if (app == null)
            return;
        ProcessRecord processRecord = ProcessService.getProcessRecord(app);
        if (processRecord == null) {
            Handlers.log.post(() -> Log.d("ANR 兜底跳过 -> 原因=无法解析进程"));
            return;
        }
        AppRecord appRecord = processRecord.getAppRecord();
        if (appRecord == null) {
            Handlers.log.post(() -> Log.d("ANR 兜底跳过 -> 原因=无法解析应用"));
            return;
        }
        // Android still owns the ANR decision while recovery is queued.
        if (processRecord.isFrozen() || FrozenUidIndex.contains(appRecord.getUid()))
            CFreezerHandler.sendAnrRecoveryMessage(appRecord);
    }
}
