package nep.timeline.cfreezer.hook.hooks.android.binder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.BinderService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.SystemChecker;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Channel;

public class MilletBinderTransHook extends MethodHook {
    public MilletBinderTransHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return MilletBackendDiagnostics.SERVICE;
    }

    @Override
    public String getTargetMethod() {
        return "reportBinderTrans";
    }

    @Override
    public Object[] getTargetParam() {
        return MilletBackendDiagnostics.signature(classLoader, Channel.BINDER);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if ((boolean) param.args[5] || (int) param.args[0] <= 0)
                    return;
                if (!GlobalConfigs.shouldHandleMilletEvent() || BinderService.received)
                    return;

                int dstUid = (int) param.args[0];

                CFreezerHandler.sendTemporaryBinderUnfreezeMessage(dstUid, "Binder", GlobalConfigs.binderInterval());
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!param.hasThrowable() && !(boolean) param.args[5] && (int) param.args[0] > 0)
                    MilletBackendDiagnostics.received(Channel.BINDER);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
