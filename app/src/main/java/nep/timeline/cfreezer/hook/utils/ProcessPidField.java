package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** AOSP used pid through R, then mPid. Cache unsupported layouts as well. */
public final class ProcessPidField {
    private static final ConcurrentHashMap<Class<?>, Optional<Field>> FIELDS = new ConcurrentHashMap<>();

    private ProcessPidField() {}

    public static Field resolve(Class<?> type) {
        return FIELDS.computeIfAbsent(type, ProcessPidField::find).orElse(null);
    }

    private static Optional<Field> find(Class<?> type) {
        for (String name : new String[] {"mPid", "pid"}) {
            for (Class<?> owner = type; owner != null; owner = owner.getSuperclass()) {
                try {
                    Field field = owner.getDeclaredField(name);
                    if (field.getType() == int.class && !Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        return Optional.of(field);
                    }
                } catch (NoSuchFieldException | SecurityException ignored) {
                    // Try the parent or legacy spelling.
                }
            }
        }
        return Optional.empty();
    }

    public static int read(Object record) {
        if (record == null) return 0;
        Field field = resolve(record.getClass());
        if (field != null) {
            try {
                return field.getInt(record);
            } catch (IllegalAccessException ignored) {
                // Unknown identity cannot authorize a process operation.
            }
        }
        return 0;
    }
}
