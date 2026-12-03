package nep.timeline.cfreezer.hook.hooks.android.network;

import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;

import java.lang.reflect.Method;
import java.util.function.IntPredicate;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;

/** Keeps Android's freeze callback from aborting TCP sockets protected by an app's settings. */
public final class FrozenSocketRetentionHook {
    private static final int UID_FROZEN = 1;
    private static final int UID_UNFROZEN = 2;

    private FrozenSocketRetentionHook() {
    }

    public static void install(ClassLoader classLoader) {
        try {
            // The Connectivity module can be loaded in its own APEX class loader.
            Class<?> serviceManager = XposedHelpers.findClass("android.os.ServiceManager", classLoader);
            IBinder binder = (IBinder) XposedHelpers.callStaticMethod(
                    serviceManager, "getService", Context.CONNECTIVITY_SERVICE);
            IInterface service = binder == null ? null : binder.queryLocalInterface(binder.getInterfaceDescriptor());
            if (service == null)
                return;

            for (Class<?> type = service.getClass(); type != null; type = type.getSuperclass()) {
                Method method = XposedHelpers.findMethodExactIfExists(
                        type, "handleDestroyFrozenSockets", int[].class, int[].class);
                if (method == null)
                    continue;

                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.args[1] = socketStates((int[]) param.args[0], (int[]) param.args[1],
                                CFreezerService::shouldKeepUidSockets);
                    }
                });
                Log.i("FrozenSocketRetentionHook: installed");
                return;
            }
        } catch (Throwable throwable) {
            Log.w("FrozenSocketRetentionHook: unavailable", throwable);
        }
    }

    static int[] socketStates(int[] uids, int[] states, IntPredicate keepSockets) {
        if (uids == null || states == null || uids.length != states.length)
            return states;
        int[] socketStates = states;
        for (int i = 0; i < uids.length; i++) {
            if (states[i] != UID_FROZEN || !keepSockets.test(uids[i]))
                continue;
            // Clear only the freeze-related reason for this UID. Other reasons, such as a network
            // firewall rule, still apply. The framework's other listeners get the original array.
            if (socketStates == states)
                socketStates = states.clone();
            socketStates[i] = UID_UNFROZEN;
        }
        return socketStates;
    }
}
