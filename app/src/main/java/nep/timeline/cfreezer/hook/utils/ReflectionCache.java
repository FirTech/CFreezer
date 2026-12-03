package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cached reflective lookups for the exemption probes (overlay UI, foreground service, active
 * broadcast receivers). Those probes run on every freeze attempt and on every state-change
 * notification, and each miss used to walk the whole class hierarchy through
 * {@code getDeclaredMethod}/{@code getDeclaredField}. The shapes they look for are fixed per
 * platform build, so the first resolution is cached -- including the misses, or an absent name
 * would be re-walked forever.
 */
public final class ReflectionCache {
    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();
    private static final java.util.Set<String> MISSING = ConcurrentHashMap.newKeySet();

    private ReflectionCache() {
    }

    /** A declared no-argument method walking up the hierarchy, or null (cached miss). */
    public static Method findMethod(Class<?> type, String methodName) {
        if (type == null || methodName == null) {
            return null;
        }
        String key = "M:" + type.getName() + "#" + methodName;
        Method cached = METHODS.get(key);
        if (cached != null) {
            return cached;
        }
        if (MISSING.contains(key)) {
            return null;
        }
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(methodName);
                METHODS.put(key, method);
                return method;
            } catch (NoSuchMethodException ignored) {
                // Continue through the superclass hierarchy.
            }
        }
        MISSING.add(key);
        return null;
    }

    /** A declared field walking up the hierarchy, or null (cached miss). */
    public static Field findField(Class<?> type, String fieldName) {
        if (type == null || fieldName == null) {
            return null;
        }
        String key = "F:" + type.getName() + "#" + fieldName;
        Field cached = FIELDS.get(key);
        if (cached != null) {
            return cached;
        }
        if (MISSING.contains(key)) {
            return null;
        }
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(fieldName);
                FIELDS.put(key, field);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue through the superclass hierarchy.
            }
        }
        MISSING.add(key);
        return null;
    }
}
