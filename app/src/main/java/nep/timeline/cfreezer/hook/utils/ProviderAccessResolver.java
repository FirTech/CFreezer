package nep.timeline.cfreezer.hook.utils;

import android.content.pm.ProviderInfo;

import java.lang.reflect.Field;

public final class ProviderAccessResolver {
    private static final String[] PROVIDER_INFO_FIELDS = {
            "info",
            "mInfo",
            "providerInfo",
            "mProviderInfo"
    };

    private ProviderAccessResolver() {
    }

    public static ProviderInfo providerInfoFromResult(Object result) {
        if (result instanceof ProviderInfo providerInfo)
            return providerInfo;

        if (result == null)
            return null;

        for (String fieldName : PROVIDER_INFO_FIELDS) {
            Object value = readField(result, fieldName);
            if (value instanceof ProviderInfo providerInfo)
                return providerInfo;
        }
        return null;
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
}
