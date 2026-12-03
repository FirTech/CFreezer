package nep.timeline.cfreezer.hook.utils;

import android.content.Context;
import android.provider.Settings;

import java.lang.reflect.Method;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;

/** Maintains the active input method from system events without polling. */
public final class InputMethodTracker {
    private InputMethodTracker() {
    }

    public static void refreshCurrentInputMethod() {
        Handlers.config.post(() -> {
            try {
                int userId = ActivityManagerService.getCurrentOrTargetUserId();
                Context context = ActivityManagerService.getContext();
                if (context != null) {
                    updateCurrentInputMethod(readDefaultInputMethod(context, userId), userId);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    public static void onInputMethodChanged(String inputMethodId, int userId) {
        Handlers.config.post(() -> updateCurrentInputMethod(inputMethodId, userId));
    }

    private static void updateCurrentInputMethod(String inputMethodId, int userId) {
        String packageName = InputMethodData.packageFromInputMethodId(inputMethodId);
        AppRecord previous = InputMethodData.currentInputMethodApp;
        boolean changed = InputMethodData.updateCurrentInputMethod(inputMethodId, userId);
        AppRecord current = packageName == null ? null : AppService.get(packageName, userId);
        InputMethodData.currentInputMethodApp = current;

        if (current != null && CFreezerService.shouldHonorDynamicExemptions(
                current.getPackageName(), current.getUserId()) && (changed || current != previous)) {
            CoreMonitorNotifier.notifyAppStateChanged(current, "input_method_active");
            CFreezerHandler.sendThawMessage(current, CFreezerHandler.THAW_FROM_INPUT_METHOD);
        }

        if (previous != null && previous != current) {
            CoreMonitorNotifier.notifyAppStateChanged(previous, "input_method_inactive");
            CFreezerHandler.sendFreezeMessageIgnoreMessages(previous, 0L);
        }
    }

    private static String readDefaultInputMethod(Context context, int userId) {
        try {
            Method method = Settings.Secure.class.getDeclaredMethod(
                    "getStringForUser",
                    android.content.ContentResolver.class,
                    String.class,
                    int.class
            );
            Object value = method.invoke(null, context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD, userId);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            try {
                return Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            } catch (Throwable ignoredAgain) {
                return null;
            }
        }
    }
}
