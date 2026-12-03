package nep.timeline.cfreezer.hook.hooks.android.binder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.BinderService;
import nep.timeline.cfreezer.hook.services.NetworkEventUnfreeze;
import nep.timeline.cfreezer.hook.services.ProcessService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.HansSignalPolicy;
import nep.timeline.cfreezer.hook.utils.SystemChecker;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

public class HansKernelUnfreezeHook extends MethodHook {
    private static final int BINDER_SYNC_TYPE = 1;
    private static final int SIGNAL_TYPE = 3;
    private static final int PACKET_TYPE = 4;
    public HansKernelUnfreezeHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.OplusHansManager";
    }

    @Override
    public String getTargetMethod() {
        return "unfreezeForKernel";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { int.class, int.class, int.class, int.class, int.class, String.class, int.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!GlobalConfigs.shouldHandleHansEvent())
                    return;

                if (BinderService.received) {
                    unhook();
                    return;
                }

                int type = (int) param.args[0];
                int target = (int) param.args[4];
                if (type == BINDER_SYNC_TYPE) {
                    CFreezerHandler.sendTemporaryBinderUnfreezeMessage(target, "Binder", GlobalConfigs.binderInterval());
                } else if (type == SIGNAL_TYPE) {
                    // 进程已被致命信号杀掉：只做进程记录清理，不做临时解冻。
                    int code = (int) param.args[6];
                    if (!HansSignalPolicy.isHandledKillSignal(code))
                        return;

                    ProcessRecord processRecord = ProcessService.getProcessRecordByPid((int) param.args[3]);
                    if (processRecord == null || processRecord.isDeathProcess())
                        return;

                    // Cirno 此处用 removeProcessRecordWithoutThaw + MonitorBinderHub.onProcessRemoved。
                    // B 没有 MonitorBinderHub，而等价的 SystemMonitorSnapshot.onProcessRemoved 已由
                    // ProcessService.removeProcessRecord 内部完成；且其 thaw 走的是精确的
                    // FrozenRW.thaw(uid, pid, method, path)，正是 Cirno 那个「不派发应用层解冻」的语义。
                    ProcessService.removeProcessRecord(processRecord);
                } else if (type == PACKET_TYPE && GlobalConfigs.shouldHandleHansNetworkEvent()) {
                    NetworkEventUnfreeze.onPacketForUid(target, "Hans \u7f51\u7edc\u5305");
                }
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isOplus(classLoader);
    }
}
