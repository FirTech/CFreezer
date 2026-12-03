package nep.timeline.cfreezer.shared.local;

import android.content.Context;

import java.util.Map;

import nep.timeline.cfreezer.binder.BinderService;

public final class LocalBinderRegistry {
    private LocalBinderRegistry() {
    }

    public static void install(Context context) {
        Context appContext = context.getApplicationContext();
        synchronized (BinderService.binders) {
            Map<String, android.os.IBinder> binders = BinderService.binders;
            // Preserve the system_server snapshot binder when the Xposed core has published it.
            binders.putIfAbsent("Application", new LocalApplicationBinder(appContext));
            binders.putIfAbsent("Data", new LocalDataBinder(appContext));
            binders.putIfAbsent("File", new LocalFileBinder(appContext));
            binders.putIfAbsent("Frozen", new LocalFrozenBinder(appContext));
            binders.putIfAbsent("FrozenState", new LocalFrozenStateBinder(appContext));
            binders.putIfAbsent("Log", new LocalLogBinder());
            binders.putIfAbsent("Package", new LocalPackageBinder(appContext));
            binders.putIfAbsent("Prop", new LocalPropBinder());
        }
    }
}
