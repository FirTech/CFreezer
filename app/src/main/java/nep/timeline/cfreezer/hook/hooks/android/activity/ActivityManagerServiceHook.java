package nep.timeline.cfreezer.hook.hooks.android.activity;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.CoreFreezeCommandReceiver;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.InputMethodTracker;
import nep.timeline.cfreezer.hook.utils.ScreenStateReceiverRegistrar;

public class ActivityManagerServiceHook extends MethodHook {
    public ActivityManagerServiceHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.ActivityManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "setSystemProcess";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                ActivityManagerService.setInstance(param.thisObject);
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                ActivityManagerService.setInstance(param.thisObject);
                Handlers.config.post(() -> {
                    CoreMonitorNotifier.clearDynamicReasons();
                    ScreenStateReceiverRegistrar.register(ActivityManagerService.getContext());
                    nep.timeline.cfreezer.hook.utils.DozeController.onScreenStateChanged();
                    CoreFreezeCommandReceiver.register();
                    InputMethodTracker.refreshCurrentInputMethod();
                });
            }
        };
    }
}
