package nep.timeline.cfreezer.hook.hooks.android.window;

import android.os.IBinder;

import de.robv.android.xposed.XposedHelpers;

/** Shared reflection helpers for the WindowManager overlay hooks. */
final class WindowHookSupport {
    static final int TYPE_APPLICATION_OVERLAY = 2038;

    private WindowHookSupport() {
    }

    static Object findLayoutParams(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg != null && arg.getClass().getName().contains("WindowManager$LayoutParams")) {
                return arg;
            }
        }
        return null;
    }

    static boolean isOverlayWindow(Object attrs) {
        if (attrs == null) {
            return false;
        }
        try {
            return XposedHelpers.getIntField(attrs, "type") == TYPE_APPLICATION_OVERLAY;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String packageName(Object attrs, Object session) {
        try {
            String fromAttrs = (String) XposedHelpers.getObjectField(attrs, "packageName");
            if (fromAttrs != null && !fromAttrs.isEmpty()) {
                return fromAttrs;
            }
        } catch (Throwable ignored) {
        }
        try {
            return (String) XposedHelpers.getObjectField(session, "mPackageName");
        } catch (Throwable ignored) {
            return null;
        }
    }

    static int uid(Object session) {
        try {
            return XposedHelpers.getIntField(session, "mUid");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static IBinder clientToken(Object client) {
        if (client == null) {
            return null;
        }
        try {
            return (IBinder) XposedHelpers.callMethod(client, "asBinder");
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Object windowStateField(Object windowState, String name) {
        try {
            return XposedHelpers.getObjectField(windowState, name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean windowStateBoolean(Object windowState, String name) {
        try {
            return XposedHelpers.getBooleanField(windowState, name);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
