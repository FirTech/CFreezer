package nep.timeline.cfreezer.shared.util;

import java.lang.reflect.Field;

/**
 * Resolves the enclosing instance of a non-static inner class instance, and finds declared fields
 * by name.
 *
 * <p>system_server publishes its services as inner-class binders: the object returned by
 * {@code ServiceManager.getService("deviceidle")} is a {@code DeviceIdleController$BinderService}
 * holding the real state in its outer instance. The binder class name differs between ROMs, and on
 * this device the controller is not even in the package AOSP uses, so the outer reference is walked
 * instead of the class name being guessed.
 */
public final class OuterInstance {
    private static final String OUTER_FIELD = "this$0";

    private OuterInstance() {
    }

    /** The enclosing instance of {@code inner}, or null when it has none (a static nested class). */
    public static Object of(Object inner) {
        if (inner == null) {
            return null;
        }
        for (Class<?> type = inner.getClass(); type != null; type = type.getSuperclass()) {
            Field field = declaredField(type, OUTER_FIELD);
            if (field == null) {
                continue;
            }
            try {
                field.setAccessible(true);
                return field.get(inner);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    /** The field called {@code name} declared on {@code type} or one of its superclasses. */
    public static Field declaredField(Class<?> type, String name) {
        if (type == null || name == null) {
            return null;
        }
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // Hidden API lookups can also throw this way; both mean "not declared here".
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
