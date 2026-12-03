package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BroadcastReceiverState {
    private static final String[] DIRECT_FIELDS = {"curReceivers", "mCurReceivers"};
    // API 34+ BroadcastProcessQueue only maintains this counter (incrementCurReceivers /
    // decrementCurReceivers); the mCurReceivers set stays empty. Verified on API 36 services.jar.
    private static final String[] COUNTER_FIELDS = {"mCurReceiversSize"};
    private static final String[] HOLDER_FIELDS = {"mReceivers", "receivers"};

    private BroadcastReceiverState() {
    }

    /** Tri-state receiver read for AMS. An unreadable record is distinct from an idle one. */
    record ActivityReader(Field holder, Method count, Field receiving) {
        static ActivityReader resolve(Class<?> process) {
            Field holder = findField(process, "mReceivers");
            if (holder == null || Modifier.isStatic(holder.getModifiers())) return null;
            holder.setAccessible(true);
            Field receiving = receivingField(holder.getType());
            if (receiving != null) return new ActivityReader(holder, null, receiving);
            Method count = XposedHelpers.findMethodExactIfExists(holder.getType(), "numberOfCurReceivers");
            return count != null && count.getReturnType() == int.class && !Modifier.isStatic(count.getModifiers())
                    ? new ActivityReader(holder, count, null) : null;
        }

        int read(Object process) {
            try {
                Object receivers = holder.get(process);
                if (receivers == null) return -1;
                // The process state controller updates this field under AMS's existing lock.
                return receiving == null ? (int) count.invoke(receivers) : receiving.getBoolean(receivers) ? 1 : 0;
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return -1;
            }
        }
    }

    public static boolean hasActiveReceivers(Object processRecord) {
        if (processRecord == null)
            return false;

        if (hasActiveSignal(processRecord))
            return true;

        for (String holderName : HOLDER_FIELDS) {
            Object holder = readField(processRecord, holderName);
            if (holder != null && hasActiveSignal(holder))
                return true;
        }
        return false;
    }

    public static boolean hasAnyActiveReceivers(Iterable<?> processRecords) {
        if (processRecords == null)
            return false;

        for (Object processRecord : processRecords) {
            if (hasActiveReceivers(processRecord))
                return true;
        }
        return false;
    }

    /**
     * Diagnostic only: whether the record exposes any known receiver field shape.
     * If false on a real ProcessRecord, {@link #hasActiveReceivers} can never return true there.
     */
    public static boolean hasRecognizableReceiverFields(Object processRecord) {
        return !recognizedReceiverFieldPaths(processRecord).isEmpty();
    }

    /** Diagnostic only: dotted paths of every recognized receiver signal field, e.g. "mReceivers.mCurReceiversSize". */
    public static List<String> recognizedReceiverFieldPaths(Object processRecord) {
        List<String> paths = new ArrayList<>();
        if (processRecord == null)
            return paths;
        collectSignalFields(processRecord.getClass(), "", paths);
        for (String holderName : HOLDER_FIELDS) {
            Object holder = readField(processRecord, holderName);
            if (holder != null)
                collectSignalFields(holder.getClass(), holderName + ".", paths);
        }
        return paths;
    }

    /** Diagnostic only: field names containing "receiver" (case-insensitive) across the class hierarchy. */
    public static List<String> receiverLikeFieldNames(Object processRecord) {
        List<String> names = new ArrayList<>();
        if (processRecord == null)
            return names;
        Class<?> current = processRecord.getClass();
        while (current != null) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().toLowerCase(Locale.ROOT).contains("receiver"))
                    names.add(field.getName());
            }
            current = current.getSuperclass();
        }
        return names;
    }

    private static boolean hasActiveSignal(Object target) {
        Field receiving = receivingField(target.getClass());
        if (receiving != null) {
            try {
                if (receiving.getBoolean(target)) return true;
            } catch (IllegalAccessException | RuntimeException ignored) {
                // Other exact receiver signals remain available.
            }
        }
        for (String fieldName : DIRECT_FIELDS) {
            if (hasEntries(readField(target, fieldName)))
                return true;
        }
        for (String fieldName : COUNTER_FIELDS) {
            Object value = readField(target, fieldName);
            if (value instanceof Number && ((Number) value).intValue() > 0)
                return true;
        }
        return false;
    }

    private static Field receivingField(Class<?> type) {
        Field field = findField(type, "mIsReceivingBroadcast");
        if (field == null || field.getType() != boolean.class || Modifier.isStatic(field.getModifiers()))
            return null;
        try {
            field.setAccessible(true);
            return field;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static void collectSignalFields(Class<?> type, String prefix, List<String> paths) {
        Field receiving = receivingField(type);
        if (receiving != null) paths.add(prefix + receiving.getName());
        for (String fieldName : DIRECT_FIELDS) {
            if (findField(type, fieldName) != null)
                paths.add(prefix + fieldName);
        }
        for (String fieldName : COUNTER_FIELDS) {
            if (findField(type, fieldName) != null)
                paths.add(prefix + fieldName);
        }
    }

    private static boolean hasEntries(Object value) {
        if (value == null)
            return false;
        if (value instanceof Collection<?>)
            return !((Collection<?>) value).isEmpty();
        if (value instanceof Map<?, ?>)
            return !((Map<?, ?>) value).isEmpty();
        if (value.getClass().isArray())
            return java.lang.reflect.Array.getLength(value) > 0;
        return false;
    }

    private static Object readField(Object target, String fieldName) {
        try {
            Field field = findField(target.getClass(), fieldName);
            if (field == null)
                return null;
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String fieldName) {
        return ReflectionCache.findField(type, fieldName);
    }
}
