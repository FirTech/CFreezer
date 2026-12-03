package nep.timeline.cfreezer.hook.hooks.android.location;

import android.os.Binder;
import android.os.IBinder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.AppState;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.handlers.LocationHandler;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.LocationModePolicy;
import nep.timeline.cfreezer.hook.virtuals.ILocationListener;

public class ListenerRegisterHook extends MethodHook {
    public ListenerRegisterHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.location.LocationManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "registerLocationListener";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { String.class, "android.location.LocationRequest", "android.location.ILocationListener", String.class, String.class, String.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable())
                    return;
                String provider = (String) param.args[0];
                if (!GlobalConfigs.shouldKeepLocationProvider(provider))
                    return;

                String packageName = (String) param.args[3];
                int uid = Binder.getCallingUid();

                ILocationListener listener = new ILocationListener(param.args[2]);

                Handlers.location.post(() -> {
                    int userId = PKGUtils.getUserId(uid);
                    // The per-application mode decides which accuracy keeps the app unfrozen; the
                    // core used to read only "on/off", which made the three enabled modes identical.
                    if (!LocationModePolicy.counts(
                            AppConfigs.locationCheckMode(packageName, userId), provider)) {
                        return;
                    }
                    AppRecord appRecord = AppService.get(packageName, userId);

                    if (appRecord == null)
                        return;

                    AppState appState = appRecord.getAppState();
                    IBinder binder = listener.asBinder();
                    boolean registered = appState.registerLocationListener(binder, () ->
                            Handlers.location.post(() -> {
                                if (appRecord.getAppState() != appState)
                                    return;
                                LocationHandler.call(appRecord, appState.getLocationListeners());
                            }));
                    if (!registered)
                        return;
                    if (appRecord.getAppState() != appState) {
                        appState.unregisterLocationListener(binder);
                        return;
                    }
                    LocationHandler.call(appRecord, appState.getLocationListeners());
                });
            }
        };
    }
}
