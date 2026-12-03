package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class ForegroundServiceState {
    private static final String[] SERVICE_HOLDER_FIELDS = {
            "mServices",
            "services"
    };
    private static final String[] FOREGROUND_METHODS = {
            "hasForegroundServices",
            "hasForegroundService",
            "isForegroundService"
    };
    private static final String[] FOREGROUND_FIELDS = {
            "mHasForegroundServices",
            "hasForegroundServices",
            "hasForegroundService",
            "foregroundServices",
            "foregroundService"
    };

    private ForegroundServiceState() {
    }

    public static boolean hasForegroundServices(Object processRecord) {
        return Boolean.TRUE.equals(probe(processRecord));
    }

    public static Boolean probe(Object processRecord) {
        if (processRecord == null)
            return null;
        Boolean known = readForegroundFlag(processRecord);
        if (Boolean.TRUE.equals(known))
            return true;
        for (String fieldName : SERVICE_HOLDER_FIELDS) {
            Object holder = readField(processRecord, fieldName);
            if (holder == null)
                continue;
            Boolean flag = readForegroundFlag(holder);
            if (Boolean.TRUE.equals(flag))
                return true;
            if (flag != null)
                known = flag;
        }
        return known;
    }

    private static Boolean readForegroundFlag(Object target) {
        for (String methodName : FOREGROUND_METHODS) {
            Boolean value = invokeBoolean(target, methodName);
            if (value != null) {
                return value;
            }
        }
        for (String fieldName : FOREGROUND_FIELDS) {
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
