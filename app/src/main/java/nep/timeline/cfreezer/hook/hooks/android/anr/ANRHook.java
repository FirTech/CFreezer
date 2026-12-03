package nep.timeline.cfreezer.hook.hooks.android.anr;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.utils.AnrHelper;

public class ANRHook extends MethodHook {
    public ANRHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.AnrHelper$AnrRecord";
    }

    @Override
    public String getTargetMethod() {
        return "appNotResponding";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { boolean.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Object app = XposedHelpers.getObjectField(param.thisObject, "mApp");
                if (app == null)
                    return;
                AnrHelper.processingAnr(app);
            }
        };
    }
}
