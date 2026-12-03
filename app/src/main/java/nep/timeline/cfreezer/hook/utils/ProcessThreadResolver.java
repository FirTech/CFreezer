package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the application-thread handle of an ActivityManager {@code ProcessRecord} across the
 * platform field renames: {@code thread} (Android 11 and older), {@code mThread} (Android 12+,
 * an {@code ApplicationThreadDeferred} on Android 16) and {@code mOnewayThread} (Android 14+,
 * always typed as {@code IApplicationThread}).
 *
 * <p>Reading the legacy name directly made every callback that needs the thread a silent no-op
 * on Android 12 and newer: the field lookup throws, callers swallow it, and the operation
 * reports "not needed". The pre-freeze memory trim was lost exactly this way on the test device.
 *
 * <p>Candidate order is the call preference order, not only a lookup order: Android 16 wraps the
 * binder in a deferred handle, so callers should walk the candidates and keep the first one that
 * accepts the call.
 */
public final class ProcessThreadResolver {
    static final String[] THREAD_FIELDS = {"mThread", "mOnewayThread", "thread"};

    private ProcessThreadResolver() {
    }

    /** All non-null thread candidates in preference order; empty when the record has none. */
    public static List<Object> resolveCandidates(Object processRecord) {
        List<Object> candidates = new ArrayList<>();
        if (processRecord == null) {
            return candidates;
        }
        for (String fieldName : THREAD_FIELDS) {
            Object value = readField(processRecord, fieldName);
            if (value != null) {
                candidates.add(value);
            }
        }
        return candidates;
    }

    private static Object readField(Object instance, String name) {
        for (Class<?> current = instance.getClass(); current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(instance);
            } catch (NoSuchFieldException ignored) {
                // Continue through the class hierarchy and the remaining candidate names.
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
