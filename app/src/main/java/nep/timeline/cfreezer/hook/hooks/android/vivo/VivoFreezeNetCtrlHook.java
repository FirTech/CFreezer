package nep.timeline.cfreezer.hook.hooks.android.vivo;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.VivoFreezeNetCtrlWrapper;
import nep.timeline.cfreezer.hook.utils.SystemChecker;

public class VivoFreezeNetCtrlHook extends MethodHook {
    public VivoFreezeNetCtrlHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.frozen.policy.FreezeNetCtrl2";
    }

    /** 构造函数 hook：基类以 method == null 区分。 */
    @Override
    public String getTargetMethod() {
        return null;
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[]{
                XposedHelpers.findClassIfExists("com.android.server.am.frozen.policy.FrozenImApp", classLoader),
                XposedHelpers.findClassIfExists("com.vivo.vpsnh.IVpsnhService", classLoader)
        };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                VivoFreezeNetCtrlWrapper.setInstance(param.thisObject);
                Log.i("FreezeNetCtrl2 实例已捕获");
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isVivo(classLoader);
    }
}
