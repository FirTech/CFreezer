package nep.timeline.cfreezer.hook.hooks.android.xiaomi;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Channel;
import nep.timeline.cfreezer.hook.utils.SystemChecker;

public class MilletMonitorHook extends MethodHook {

    public MilletMonitorHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return MilletBackendDiagnostics.SERVICE;
    }

    @Override
    public String getTargetMethod() {
        return "registerMonitor";
    }

    @Override
    public Object[] getTargetParam() {
        return MilletBackendDiagnostics.signature(classLoader, Channel.MONITOR);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                int mask = -1;
                try {
                    mask = XposedHelpers.getIntField(param.thisObject, "mRegisteredMonitor");
                } catch (Throwable ignored) {
                    // A missing private field does not negate receipt of the callback.
                }
                MilletBackendDiagnostics.monitorResult(param.getResult(), mask);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
