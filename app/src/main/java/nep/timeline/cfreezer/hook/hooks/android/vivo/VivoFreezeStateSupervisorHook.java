package nep.timeline.cfreezer.hook.hooks.android.vivo;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.utils.SystemChecker;

public class VivoFreezeStateSupervisorHook extends MethodHook {
    private static final String CMD_BBL = "BBL";  // Binder Blocked
    private static final String CMD_BFL = "BFL";  // Binder Full
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public VivoFreezeStateSupervisorHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.vivo.services.freezer.FreezeStateSupervisor";
    }

    @Override
    public String getTargetMethod() {
        return "onEvent";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[]{String.class, int.class, int.class, String[].class};
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!GlobalConfigs.shouldHandleVivoEvent())
                    return;

                String cmd = (String) param.args[0];
                String[] args = (String[]) param.args[3];

                if (args == null || args.length < 4)
                    return;

                try {
                    if (CMD_BBL.equals(cmd)) {
                        // Binder 同步调用被阻塞
                        int targetUid = Integer.parseInt(args[2]);
                        CFreezerService.temporaryUnfreezeIfNeed(targetUid, "Vivo Binder", TEMP_UNFREEZE_INTERVAL_MS);
                    } else if (CMD_BFL.equals(cmd)) {
                        // Binder 缓冲区满
                        int targetUid = Integer.parseInt(args[2]);
                        CFreezerService.temporaryUnfreezeIfNeed(targetUid, "Vivo BinderFull", TEMP_UNFREEZE_INTERVAL_MS);
                    }
                } catch (NumberFormatException e) {
                    // 忽略参数解析错误
                }
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isVivo(classLoader);
    }
}
