package nep.timeline.cfreezer.hook.utils;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Resolves the two receiver object shapes used by API 35 BroadcastSkipPolicy. */
public final class BroadcastReceiverTarget {
    private static final Map<Class<?>, Map<String, Optional<Field>>> FIELDS = new ConcurrentHashMap<>();

    private BroadcastReceiverTarget() {
    }

    public static final class Identity {
        public final String packageName;
        public final int uid;

        public Identity(String packageName, int uid) {
            this.packageName = packageName;
            this.uid = uid;
        }
    }

    /** Returns BroadcastFilter.receiverList.app, or null for other receiver shapes. */
    public static Object registeredReceiverApp(Object receiver) {
        Object receiverList = readField(receiver, "receiverList");
        return readField(receiverList, "app");
    }

    public static Identity registeredReceiverIdentity(Object receiver) {
        Object packageName = readField(receiver, "packageName");
        Object uid = readField(receiver, "owningUid");
        if (!(packageName instanceof String name) || name.isEmpty() || !(uid instanceof Number number))
            return null;
        return new Identity(name, number.intValue());
    }

    /** Returns ResolveInfo.activityInfo.applicationInfo identity, or null when unavailable. */
    public static Identity manifestReceiverIdentity(Object receiver) {
        Object activityInfo = readField(receiver, "activityInfo");
        Object applicationInfo = readField(activityInfo, "applicationInfo");
        Object packageName = readField(applicationInfo, "packageName");
        Object uid = readField(applicationInfo, "uid");
        if (!(packageName instanceof String) || ((String) packageName).isEmpty())
            return null;
        if (!(uid instanceof Number) || ((Number) uid).intValue() <= 0)
            return null;
        return new Identity((String) packageName, ((Number) uid).intValue());
    }

    public static Object readField(Object target, String fieldName) {
        if (target == null)
            return null;
        Class<?> type = target.getClass();
        Field field = FIELDS.computeIfAbsent(type, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(fieldName, name -> Optional.ofNullable(findField(type, name))).orElse(null);
        if (field == null)
            return null;
        try {
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String fieldName) {
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            } catch (RuntimeException unavailable) {
                return null;
            }
        }
        return null;
    }
}
