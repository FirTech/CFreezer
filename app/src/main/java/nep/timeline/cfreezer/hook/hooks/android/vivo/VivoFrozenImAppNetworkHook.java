package nep.timeline.cfreezer.hook.hooks.android.vivo;

import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.utils.SystemChecker;

public class VivoFrozenImAppNetworkHook extends MethodHook {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public VivoFrozenImAppNetworkHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.frozen.policy.FrozenImApp";
    }

    @Override
    public String getTargetMethod() {
        return "onTcpPacketInputCallback";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[]{int.class};
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!GlobalConfigs.shouldHandleVivoNetworkEvent())
                    return;

                int uid = (int) param.args[0];

                List<AppRecord> appRecords = AppService.getByUid(uid);
                if (appRecords == null || appRecords.isEmpty())
                    return;

                // 有意偏离 Cirno：原版在没有「允许联网」的应用时会 returnAndSkip(null) 阻断 vivo 的
                // 原回调。本项目改为只做解冻、不干预原方法 —— B 的厂商事件接收类 hook
                // （MilletNetworkReceiveHook / HansKernelUnfreezeHook）同样不阻断；且「vivo 原方法
                // 返回值被置 null 是否安全」无真机无法验证。
                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;
                    Log.d("onTcpPacketInput pkg: " + appRecord.getPackageName());
                    if (!AppConfigs.isNetworkReceiveApp(appRecord.getPackageName(), appRecord.getUserId()))
                        continue;
                    CFreezerService.temporaryUnfreezeIfNeed(appRecord, "Vivo Network", TEMP_UNFREEZE_INTERVAL_MS);
                }
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isVivo(classLoader);
    }
}
