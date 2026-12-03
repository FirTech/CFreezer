package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.os.Build;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.SystemChecker;

public class BroadcastDeliveryHook extends MethodHook {
    public BroadcastDeliveryHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return (Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU) ? "com.android.server.am.BroadcastQueueImpl" : "com.android.server.am.BroadcastQueue";
    }

    @Override
    public String getTargetMethod() {
        return "deliverToRegisteredReceiverLocked";
    }

    @Override
    public Object[] getTargetParam() {
        if (SystemChecker.isHuawei(classLoader))
            return new Object[] { "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.BroadcastRecordEx" };

        return new Object[] { "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(XC_MethodHook.MethodHookParam param) {
                if (param.args == null || param.args.length < 2)
                    return;
                BroadcastReceiverTarget.Identity target = BroadcastReceiverTarget.registeredReceiverIdentity(param.args[1]);
                if (target != null) {
                    FrozenWakePolicy.observe(AppService.getCached(target.packageName, PKGUtils.getUserId(target.uid)),
                            "广播", false);
                }
            }
        };
    }
}
