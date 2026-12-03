package nep.timeline.cfreezer.hook.hooks.android.window;

import android.os.IBinder;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.OverlayHandler;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/**
 * Watches {@code WindowManagerService.addWindow} for overlay windows.
 *
 * <p>The method has gained parameters across releases, so every overload with that name is hooked
 * and the LayoutParams is located among the arguments instead of being pinned to an index.
 */
public class WindowAddHook extends MethodHook {
    public WindowAddHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.wm.WindowManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "addWindow";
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
    public boolean isIgnoreError() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                // addWindow returns ADD_OKAY (0) combined with positive state flags; only negative
                // values are errors.
                if (param.getThrowable() != null || !(param.getResult() instanceof Integer)
                        || (int) param.getResult() < 0) {
                    return;
                }
                Object[] args = param.args;
                if (args == null || args.length < 2) {
                    return;
                }
                Object attrs = WindowHookSupport.findLayoutParams(args);
                if (!WindowHookSupport.isOverlayWindow(attrs)) {
                    return;
                }
                Object session = args[0];
                String packageName = WindowHookSupport.packageName(attrs, session);
                IBinder token = WindowHookSupport.clientToken(args[1]);
                int uid = WindowHookSupport.uid(session);
                if (packageName == null || packageName.isEmpty() || token == null || uid < 0) {
                    return;
                }
                int userId = PKGUtils.getUserId(uid);
                Handlers.overlay.post(() -> {
                    try {
                        // addWindow only creates the WindowState; the window is not drawn until
                        // setViewVisibility(VISIBLE) is observed, so this registers it as hidden.
                        OverlayHandler.onWindowAdded(packageName, userId, token);
                    } catch (Throwable throwable) {
                        Log.e("WindowAddHook 处理异常", throwable);
                    }
                });
            }
        };
    }
}
