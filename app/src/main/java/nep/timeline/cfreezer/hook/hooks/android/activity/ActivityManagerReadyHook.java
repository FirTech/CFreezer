package nep.timeline.cfreezer.hook.hooks.android.activity;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.CoreFreezeCommandReceiver;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;

/** Captures AMS after all startup variants have initialized it. */
public final class ActivityManagerReadyHook extends MethodHook {
    public ActivityManagerReadyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.ActivityManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "systemReady";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public boolean shouldHookAllMethods() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                ActivityManagerService.setInstance(param.thisObject);
                Handlers.config.post(() -> {
                    CoreMonitorNotifier.onSystemReady();
                    nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot.register(ActivityManagerService.getContext());
                    CoreFreezeCommandReceiver.register();
                    nep.timeline.cfreezer.hook.utils.DozeWhitelistKeeper.start();
                });
            }
        };
    }
}
