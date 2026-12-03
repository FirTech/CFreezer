package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;

public final class TaskRemovalPolicy {
    private TaskRemovalPolicy() {
    }

    public static boolean shouldBlockTaskRemoval(Object task) {
        return GlobalConfigs.disableClearTask() && packageNameFromTask(task) != null;
    }

    public static String packageNameFromTask(Object task) {
        if (task == null) {
            return null;
        }
        String packageName = packageNameFromComponent(readField(task, "realActivity"));
        if (packageName != null) {
            return packageName;
        }
        packageName = packageNameFromComponent(readField(task, "origActivity"));
        if (packageName != null) {
            return packageName;
        }
        Object intent = readField(task, "intent");
        Object component = callNoArgMethod(intent, "getComponent");
        packageName = packageNameFromComponent(component);
        if (packageName != null) {
            return packageName;
        }
        return null;
    }

    private static String packageNameFromComponent(Object value) {
        Object packageName = callNoArgMethod(value, "getPackageName");
        if (packageName instanceof String) {
            return (String) packageName;
        }
        return null;
    }

    private static Object callNoArgMethod(Object target, String methodName) {
        if (target == null) {
            return null;
        }
        try {
            Method method = findMethod(target.getClass(), methodName);
            if (method == null) {
                return null;
            }
            method.setAccessible(true);
            return method.invoke(target);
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

    private static Field findField(Class<?> type, String fieldName) {
        Class<?> current = type;
        while (current != null) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> type, String methodName) {
        Class<?> current = type;
        while (current != null) {
            try {
                return current.getDeclaredMethod(methodName);
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }
}
