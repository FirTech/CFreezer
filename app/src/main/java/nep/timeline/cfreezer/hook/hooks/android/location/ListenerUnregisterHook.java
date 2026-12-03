package nep.timeline.cfreezer.hook.hooks.android.location;

import android.os.Binder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.AppState;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.LocationHandler;
import nep.timeline.cfreezer.hook.services.ProcessService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.virtuals.ILocationListener;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

public class ListenerUnregisterHook extends MethodHook {
    public ListenerUnregisterHook(ClassLoader classLoader) {
        super(classLoader);
   }

    @Override
    public String getTargetClass() {
        return "com.android.server.location.LocationManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "unregisterLocationListener";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { "android.location.ILocationListener" };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable())
                    return;
                ILocationListener listener = new ILocationListener(param.args[0]);
                int pid = Binder.getCallingPid();

                Handlers.location.post(() -> {
                    ProcessRecord processRecord = ProcessService.getProcessRecordByPid(pid);

                    if (processRecord == null)
                        return;

                    AppRecord appRecord = processRecord.getAppRecord();

                    if (appRecord == null)
                        return;

                    AppState appState = appRecord.getAppState();
                    if (appState.unregisterLocationListener(listener.asBinder())
                            && appRecord.getAppState() == appState)
                        LocationHandler.call(appRecord, appState.getLocationListeners());
                });
            }
        };
    }
}
