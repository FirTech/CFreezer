package nep.timeline.cfreezer.hook.hooks.android.xiaomi;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.NetworkEventUnfreeze;
import nep.timeline.cfreezer.hook.utils.SystemChecker;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Channel;

/** MIUI Millet reports an inbound network event directly with the destination UID. */
public final class MilletNetworkReceiveHook extends MethodHook {
    public MilletNetworkReceiveHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return MilletBackendDiagnostics.SERVICE;
    }

    @Override
    public String getTargetMethod() {
        return "reportNet";
    }

    @Override
    public Object[] getTargetParam() {
        return MilletBackendDiagnostics.signature(classLoader, Channel.NETWORK);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!(param.args[0] instanceof Integer uid) || uid <= 0) return;
                if (GlobalConfigs.shouldHandleMilletNetworkEvent())
                    NetworkEventUnfreeze.onPacketForUid(uid, "Millet \u7f51\u7edc\u5305");
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!param.hasThrowable() && (int) param.args[0] > 0)
                    MilletBackendDiagnostics.received(Channel.NETWORK);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
