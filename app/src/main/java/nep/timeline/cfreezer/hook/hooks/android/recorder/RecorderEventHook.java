package nep.timeline.cfreezer.hook.hooks.android.recorder;

import android.os.Binder;

import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.RecordingHandler;
import nep.timeline.cfreezer.hook.services.AppService;

public class RecorderEventHook extends MethodHook {
    public RecorderEventHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.audio.RecordingActivityMonitor";
    }

    @Override
    public String getTargetMethod() {
        return "recorderEvent";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { int.class, int.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                int uid = Binder.getCallingUid();
                int riid = (int) param.args[0];
                int event = (int) param.args[1];

                if (riid == RecordingHandler.RECORD_RIID_INVALID)
                    return;

                List<AppRecord> appRecords = AppService.getByUid(uid);

                if (appRecords == null || appRecords.isEmpty())
                    return;

                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;

                    RecordingHandler.call(appRecord, event, riid);
                }
            }
        };
    }
}
