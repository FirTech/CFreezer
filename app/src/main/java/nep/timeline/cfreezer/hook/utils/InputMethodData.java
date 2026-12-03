package nep.timeline.cfreezer.hook.utils;

import android.view.inputmethod.InputMethodInfo;

import java.util.HashMap;
import java.util.Map;

import nep.timeline.cfreezer.hook.entity.AppRecord;

public class InputMethodData {
    public static volatile Object instance;
    public static Map<String, InputMethodInfo> inputMethods = new HashMap<>();
    public static InputMethodInfo currentInputMethodInfo;
    public static AppRecord currentInputMethodApp;
    private static volatile String currentInputMethodPackage;
    private static volatile int currentInputMethodUserId = -1;

    public static synchronized boolean updateCurrentInputMethod(String inputMethodId, int userId) {
        String packageName = packageFromInputMethodId(inputMethodId);
        boolean changed = currentInputMethodUserId != userId
                || packageName == null
                || !packageName.equals(currentInputMethodPackage);
        currentInputMethodPackage = packageName;
        currentInputMethodUserId = packageName == null ? -1 : userId;
        if (packageName == null) {
            currentInputMethodInfo = null;
            currentInputMethodApp = null;
        }
        return changed;
    }

    public static String packageFromInputMethodId(String inputMethodId) {
        if (inputMethodId == null)
            return null;
        int separator = inputMethodId.indexOf('/');
        if (separator <= 0 || separator == inputMethodId.length() - 1)
            return null;
        return inputMethodId.substring(0, separator);
    }

    public static boolean isCurrentInputMethod(String packageName, int userId) {
        return packageName != null
                && userId == currentInputMethodUserId
                && packageName.equals(currentInputMethodPackage);
    }
}
