package nep.timeline.cfreezer.hook.hooks.android.window;

import android.os.IBinder;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.OverlayHandler;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/** Overlay windows become "app visible" when the view is set to VISIBLE. */
public class WindowViewVisibilityHook extends MethodHook {
    public WindowViewVisibilityHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.wm.WindowState";
    }

    @Override
    public String getTargetMethod() {
        return "setViewVisibility";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { int.class };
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
                if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) {
                    return;
                }
                Object windowState = param.thisObject;
                Object attrs = WindowHookSupport.windowStateField(windowState, "mAttrs");
                if (!WindowHookSupport.isOverlayWindow(attrs)) {
                    return;
                }
                Object session = WindowHookSupport.windowStateField(windowState, "mSession");
                Object client = WindowHookSupport.windowStateField(windowState, "mClient");
                if (session == null || client == null) {
                    return;
                }
                String packageName = WindowHookSupport.packageName(attrs, session);
                IBinder token = WindowHookSupport.clientToken(client);
                int uid = WindowHookSupport.uid(session);
                if (packageName == null || packageName.isEmpty() || token == null || uid < 0) {
                    return;
                }
                boolean visible = (int) param.args[0] == View.VISIBLE;
                int userId = PKGUtils.getUserId(uid);
                Handlers.overlay.post(() -> {
                    try {
                        OverlayHandler.onWindowAppVisibilityChanged(packageName, userId, token, visible);
                    } catch (Throwable throwable) {
                        Log.e("WindowViewVisibilityHook 处理异常", throwable);
                    }
                });
            }
        };
    }
}
