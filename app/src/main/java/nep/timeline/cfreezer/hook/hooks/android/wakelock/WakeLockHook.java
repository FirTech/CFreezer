package nep.timeline.cfreezer.hook.hooks.android.wakelock;

import android.os.Build;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.SystemChecker;
import nep.timeline.cfreezer.hook.utils.WakeLockSignaturePolicy;

public class WakeLockHook extends MethodHook {
    public WakeLockHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.power.PowerManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "acquireWakeLockInternal";
    }

    @Override
    public Object[] getTargetParam() {
        return WakeLockSignaturePolicy.parameterTypes(
                SystemChecker.isSamsung(classLoader),
                Build.VERSION.SDK_INT);
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(XC_MethodHook.MethodHookParam param) {
                if (param.args.length <= 7 || !(param.args[4] instanceof String packageName)
                        || !(param.args[7] instanceof Integer uid) || !FrozenUidIndex.contains(uid))
                    return;

                AppRecord appRecord = AppService.getCached(packageName, PKGUtils.getUserId(uid));
                if (appRecord != null && appRecord.getUid() == uid && appRecord.isFrozen())
                    param.setResult(null);
            }
        };
    }
}
