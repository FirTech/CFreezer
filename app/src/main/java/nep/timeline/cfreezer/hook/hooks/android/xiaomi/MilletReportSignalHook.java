package nep.timeline.cfreezer.hook.hooks.android.xiaomi;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.utils.SystemChecker;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Channel;

/** A signal report is not evidence that this PID's current process has exited. */
public class MilletReportSignalHook extends MethodHook {
    public MilletReportSignalHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return MilletBackendDiagnostics.SERVICE;
    }

    @Override
    public String getTargetMethod() {
        return "reportSignal";
    }

    @Override
    public Object[] getTargetParam() {
        return MilletBackendDiagnostics.signature(classLoader, Channel.SIGNAL);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!param.hasThrowable() && (int) param.args[1] > 0)
                    MilletBackendDiagnostics.received(Channel.SIGNAL);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
