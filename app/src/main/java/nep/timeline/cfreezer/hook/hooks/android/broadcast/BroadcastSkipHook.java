package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.os.Build;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import java.lang.reflect.Method;

/** Extends the platform's per-receiver skip decision, including after an enqueue/freeze race. */
public class BroadcastSkipHook extends MethodHook {
    public BroadcastSkipHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override public String getTargetClass() { return "com.android.server.am.BroadcastSkipPolicy"; }
    @Override public String getTargetMethod() { return "shouldSkipMessage"; }
    @Override public Object[] getTargetParam() { return new Object[0]; }
    @Override public boolean shouldHookAllMethods() { return true; }
    @Override public int getMinVersion() { return Build.VERSION_CODES.UPSIDE_DOWN_CAKE; }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable() || param.getResult() != null || FrozenUidIndex.isEmpty()
                        || !(param.method instanceof Method method) || method.getReturnType() != String.class
                        || (param.args.length != 2 && !(param.args.length == 3
                                && method.getParameterTypes()[2] == boolean.class)) || param.args[0] == null
                        || !"com.android.server.am.BroadcastRecord".equals(param.args[0].getClass().getName()))
                    return;
                Object receiver = param.args[1];
                BroadcastReceiverTarget.Identity identity = BroadcastReceiverTarget.registeredReceiverIdentity(receiver);
                boolean registered = identity != null;
                if (identity == null)
                    identity = BroadcastReceiverTarget.manifestReceiverIdentity(receiver);
                if (identity == null || !FrozenUidIndex.contains(identity.uid)) return;
                var target = AppService.getCached(identity.packageName, PKGUtils.getUserId(identity.uid));
                if (target == null || target.getUid() != identity.uid) return;
                String reason = FrozenBroadcastDeferralHook.queueSkipReason(param.args[0], identity, registered, target);
                if (reason == null) {
                    FrozenWakePolicy.observe(target, "广播", false);
                    return;
                }
                param.setResult("CFreezer: " + reason);
                int recordId = System.identityHashCode(param.args[0]);
                Object payload = BroadcastReceiverTarget.readField(param.args[0], "intent");
                String action = payload instanceof android.content.Intent intent ? intent.getAction() : "?";
                int generation = target.freezeGeneration();
                Handlers.log.post(() -> Log.i("后台唤醒 -> " + target.getPackageNameWithUser()
                        + " 来源=广播队列 action=" + action + " 处理=跳过接收者 原因=" + reason
                        + " broadcastId=" + Integer.toHexString(recordId)
                        + " wakeId=" + target.getUid() + "/" + generation));
            }
        };
    }
}
