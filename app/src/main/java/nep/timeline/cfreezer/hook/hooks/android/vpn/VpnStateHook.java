package nep.timeline.cfreezer.hook.hooks.android.vpn;

import android.net.NetworkInfo;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

public class VpnStateHook extends MethodHook {
    public VpnStateHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.connectivity.Vpn";
    }

    @Override
    public String getTargetMethod() {
        return "updateState";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public boolean shouldHookAllMethods() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(XC_MethodHook.MethodHookParam param) {
                if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof NetworkInfo.DetailedState))
                    return;
                String state = ((NetworkInfo.DetailedState) param.args[0]).name();
                int uid = XposedHelpers.getIntField(param.thisObject, "mOwnerUID");
                String packageName = (String) XposedHelpers.getObjectField(param.thisObject, "mPackage");

                AppRecord appRecord = AppService.get(packageName, PKGUtils.getUserId(uid));
                if (appRecord != null) {
                    if (appRecord.protectedReason() != null || !nep.timeline.cfreezer.hook.services.CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId()))
                        return;

                    if ("CONNECTED".equals(state) && appRecord.getAppState().setVpn(true)) {
                        Log.d(appRecord.getPackageNameWithUser() + " 连接至VPN");
                        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "vpn_connected");
                        CFreezerHandler.sendAuthorizedThawMessage(appRecord,
                                nep.timeline.cfreezer.hook.utils.UnfreezeTicket.Authorization.ACTIVE_TASK);
                    }

                    if (("DISCONNECTED".equals(state) || "FAILED".equals(state)) && appRecord.getAppState().setVpn(false)) {
                        Log.d(appRecord.getPackageNameWithUser() + " 从VPN断开连接");
                        CoreMonitorNotifier.notifyAppStateChanged(appRecord, "vpn_disconnected");
                        CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord,
                                nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
                    }
                }
            }
        };
    }
}
