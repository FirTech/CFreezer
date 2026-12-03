package nep.timeline.cfreezer.hook.utils;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

/**
 * Authoritative "what is on screen right now" lookup, read from the window manager's own resumed
 * activity instead of the asynchronous UsageStats stream.
 *
 * <p>UsageStats delivers {@code ACTIVITY_RESUMED} on a background queue and can lag by seconds. Any
 * freeze decision taken in that gap saw a foreground application as background and froze it while
 * the user was looking at it. The resumed activity in the root window container is synchronous
 * state, so a freeze can be vetoed reliably.
 */
public final class ForegroundAppResolver {
    private static volatile Object activityTaskManagerService;
    private static volatile boolean resolutionFailedLogged;
    private static final AtomicBoolean processVisibilityWarning = new AtomicBoolean();

    private ForegroundAppResolver() {
    }

    /** Called from the ATMS hook: the service object is the stable handle to the window state. */
    public static void capture(Object service) {
        if (service != null) {
            activityTaskManagerService = service;
        }
    }

    /** True when this package owns the activity the window manager currently considers resumed. */
    public static boolean isTopResumed(String packageName, int userId) {
        Boolean state = resumedStateOf(packageName, userId);
        return state != null && state;
    }

    /**
     * Whether this package owns the resumed activity, or {@code null} when the window manager cannot
     * answer.
     *
     * <p>A boolean alone cannot express the difference between "another application is on top" and
     * "there is nothing to read", and callers must not treat them the same: the first is evidence
     * that an application's own {@code visible} claim is stale, the second means the claim has to be
     * trusted. Hence three states.
     */
    public static Boolean resumedStateOf(String packageName, int userId) {
        if (packageName == null) {
            return null;
        }
        Object record = topResumedRecord();
        if (record == null) {
            return null;
        }
        String recordPackage = stringField(record, "packageName");
        if (recordPackage == null) {
            recordPackage = stringField(record, "mPackageName");
        }
        if (recordPackage == null) {
            return null;
        }
        if (!packageName.equals(recordPackage)) {
            return Boolean.FALSE;
        }
        int recordUserId = intField(record, "mUserId", intField(record, "userId", -1));
        if (recordUserId >= 0 && recordUserId != userId) {
            return Boolean.FALSE;
        }
        // "Resumed" is not the same as "has a window on screen": a media application can keep a
        // resumed activity while the user sees nothing (the activity is stopped/hidden, or the ROM
        // left it resumed after the task moved back). The freeze strategy is chose by the user
        // ("无可见窗口"), so the window state of the record is what decides here.
        return hasVisibleWindow(record) ? Boolean.TRUE : Boolean.FALSE;
    }

    /**
     * Whether an activity record owns a window the user can see, or {@code true} when the ROM does
     * not expose the field (never turn an unreadable answer into "hide the application").
     */
    private static boolean hasVisibleWindow(Object record) {
        for (String method : new String[]{"isVisible", "isVisibleRequested"}) {
            try {
                return Boolean.TRUE.equals(XposedHelpers.callMethod(record, method));
            } catch (Throwable ignored) {
                // Try the next known shape.
            }
        }
        for (String field : new String[]{"mVisible", "mVisibleRequested"}) {
            try {
                return XposedHelpers.getBooleanField(record, field);
            } catch (Throwable ignored) {
                // Try the next known shape.
            }
        }
        return true;
    }

    /** Includes other on-screen activities, such as the second window in split-screen. */
    public static Boolean visibleActivityState(List<ProcessRecord> processes) {
        if (processes == null)
            return null;
        boolean readAny = false;
        boolean unread = false;
        for (ProcessRecord process : processes) {
            if (process == null || process.isDeathProcess())
                continue;
            Object record = process.getSystemInstance();
            if (record == null) {
                unread = true;
                continue;
            }
            try {
                Object controller = XposedHelpers.callMethod(record, "getWindowProcessController");
                Object visible = controller == null ? null : XposedHelpers.callMethod(controller, "hasVisibleActivities");
                if (Boolean.TRUE.equals(visible))
                    return true;
                if (Boolean.FALSE.equals(visible))
                    readAny = true;
                else
                    unread = true;
            } catch (Throwable failure) {
                unread = true;
                if (processVisibilityWarning.compareAndSet(false, true))
                    Log.d("前台检测降级 -> 进程窗口状态不可用 " + failure.getClass().getSimpleName());
            }
        }
        return readAny && !unread ? Boolean.FALSE : null;
    }

    private static Object topResumedRecord() {
        Object root = rootWindowContainer();
        if (root == null) {
            return null;
        }
        for (String method : new String[]{"getTopResumedActivity", "getTopActivity", "topRunningActivity"}) {
            try {
                Object record = XposedHelpers.callMethod(root, method);
                if (record != null) {
                    return record;
                }
            } catch (Throwable ignored) {
            }
        }
        for (String field : new String[]{"mResumedActivity", "mTopResumedActivity"}) {
            try {
                Object record = XposedHelpers.getObjectField(root, field);
                if (record != null) {
                    return record;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!resolutionFailedLogged) {
            resolutionFailedLogged = true;
            Log.d("前台权威源不可用：无法从 RootWindowContainer 读取 resumed activity");
        }
        return null;
    }

    private static Object rootWindowContainer() {
        Object service = activityTaskManagerService;
        if (service == null) {
            return null;
        }
        try {
            return XposedHelpers.getObjectField(service, "mRootWindowContainer");
        } catch (Throwable throwable) {
            return null;
        }
    }

    private static String stringField(Object target, String name) {
        try {
            Object value = XposedHelpers.getObjectField(target, name);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int intField(Object target, String name, int fallback) {
        try {
            return XposedHelpers.getIntField(target, name);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
