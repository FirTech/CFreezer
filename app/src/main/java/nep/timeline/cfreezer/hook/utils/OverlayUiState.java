package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class OverlayUiState {
    private static final String[] HOLDER_FIELDS = {
            "mState",
            "state",
            "mWindowProcessController",
            "windowProcessController",
            "mWpc",
            "wpc"
    };
    private static final String[] OVERLAY_METHODS = {
            "hasOverlayUi",
            "hasOverlayUI",
            "hasOverlayWindow",
            "hasVisibleOverlayUi",
            "isShowingOverlayUi",
            "isShowingOverlay"
    };
    private static final String[] OVERLAY_FIELDS = {
            "mHasOverlayUi",
            "mHasOverlayUI",
            "hasOverlayUi",
            "hasOverlayUI",
            "mHasOverlayWindow",
            "hasOverlayWindow",
            "mOverlayUi",
            "overlayUi"
    };

    private OverlayUiState() {
    }

    public static boolean hasOverlayUi(Object processRecord) {
        return hasOverlayUi(processRecord, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static boolean hasOverlayUi(Object target, int depth, Set<Object> visited) {
        if (target == null || depth > 2 || !visited.add(target)) {
            return false;
        }

        Boolean value = readOverlayFlag(target);
        if (value != null) {
            return value;
        }

        for (String fieldName : HOLDER_FIELDS) {
            Object holder = readField(target, fieldName);
            if (holder != null && hasOverlayUi(holder, depth + 1, visited)) {
                return true;
            }
        }

        return false;
    }

    private static Boolean readOverlayFlag(Object target) {
        for (String methodName : OVERLAY_METHODS) {
            Boolean value = invokeBoolean(target, methodName);
            if (value != null) {
                return value;
            }
        }
        for (String fieldName : OVERLAY_FIELDS) {
            Boolean value = readBooleanField(target, fieldName);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Boolean invokeBoolean(Object target, String methodName) {
        try {
            Method method = findMethod(target.getClass(), methodName);
            if (method == null) {
                return null;
            }
            method.setAccessible(true);
            Object value = method.invoke(target);
            return value instanceof Boolean ? (Boolean) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Boolean readBooleanField(Object target, String fieldName) {
        try {
            Object value = readField(target, fieldName);
            return value instanceof Boolean ? (Boolean) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object readField(Object target, String fieldName) {
        try {
            Field field = findField(target.getClass(), fieldName);
            if (field == null) {
                return null;
            }
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String methodName) {
        return ReflectionCache.findMethod(type, methodName);
    }

    private static Field findField(Class<?> type, String fieldName) {
        return ReflectionCache.findField(type, fieldName);
    }
}
