package nep.timeline.cfreezer.hook.hooks.android.window;

import android.os.Build;
import android.os.IBinder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.OverlayHandler;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/**
 * Drops the token when an overlay window goes away.
 *
 * <p>Android 15 renamed the entry point: {@code removeClientToken(Session, IBinder)} replaced
 * {@code removeWindow(Session, IWindow)}. Both shapes are handled, and a death recipient in
 * {@link OverlayHandler} covers windows whose client dies without a removal call.
 */
public class WindowRemoveHook extends MethodHook {
    public WindowRemoveHook(ClassLoader classLoader) {
        super(classLoader);
    }

    private static boolean modern() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM;
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.wm.WindowManagerService";
    }

    @Override
    public String getTargetMethod() {
        return modern() ? "removeClientToken" : "removeWindow";
    }

    @Override
    public Object[] getTargetParam() {
        return modern()
                ? new Object[] { "com.android.server.wm.Session", IBinder.class }
                : new Object[] { "com.android.server.wm.Session", "android.view.IWindow" };
    }

    @Override
    public boolean isIgnoreError() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 2 || param.args[0] == null) {
                    return;
                }
                IBinder token = modern()
                        ? (IBinder) param.args[1]
                        : WindowHookSupport.clientToken(param.args[1]);
                if (token == null) {
                    return;
                }
                Object session = param.args[0];
                String packageName = WindowHookSupport.packageName(null, session);
                int uid = WindowHookSupport.uid(session);
                if (packageName == null || packageName.isEmpty() || uid < 0) {
                    return;
                }
                int userId = PKGUtils.getUserId(uid);
                Handlers.overlay.post(() -> {
                    try {
                        OverlayHandler.onWindowRemoved(packageName, userId, token);
                    } catch (Throwable throwable) {
                        Log.e("WindowRemoveHook 处理异常", throwable);
                    }
                });
            }
        };
    }
}
