package nep.timeline.cfreezer.hook.hooks.android.process;

import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.ProcessService;

public class ProcessAddHook extends MethodHook {
    public ProcessAddHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return android.os.Build.VERSION.SDK_INT <= 28
                ? "com.android.server.am.ActivityManagerService" : "com.android.server.am.ProcessList";
    }

    @Override
    public String getTargetMethod() {
        return "addProcessNameLocked";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { "com.android.server.am.ProcessRecord" };
    }

    @Override
    public AbstractMethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                Object record = param.args[0];
                if (record == null)
                    return;
                // Runs under the AMS process lock; anything that can wait here (PackageManager,
                // procfs, a queued freeze) delays the application's own start.
                ProcessService.addProcessRecord(record);
            }
        };
    }
}