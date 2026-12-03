package nep.timeline.cfreezer.hook.hooks.android.oom;

import java.lang.reflect.Field;

final class MaxAdjAccessor {
    private static final String[] MAX_ADJ_FIELDS = {"mMaxAdj", "maxAdj"};
    private static final String[] STATE_FIELDS = {"mState", "state"};

    private MaxAdjAccessor() {
    }

    static Access resolve(Object processRecord) {
        if (processRecord == null) {
            return Access.noOp();
        }

        Access direct = resolve(processRecord, MAX_ADJ_FIELDS);
        if (direct.isAvailable()) {
            return direct;
        }

        for (String stateFieldName : STATE_FIELDS) {
            Object state = readField(processRecord, stateFieldName);
            Access nested = resolve(state, MAX_ADJ_FIELDS);
            if (nested.isAvailable()) {
                return nested;
            }
        }
        return Access.noOp();
    }

    private static Access resolve(Object target, String[] fieldNames) {
        if (target == null) {
            return Access.noOp();
        }
        for (String fieldName : fieldNames) {
            Field field = findField(target.getClass(), fieldName);
            if (field == null || field.getType() != int.class) {
                continue;
            }
            try {
                return new Access(target, field, field.getInt(target));
            } catch (IllegalAccessException ignored) {
                // Try another known layout.
            }
        }
        return Access.noOp();
    }

    private static Object readField(Object target, String fieldName) {
        Field field = findField(target.getClass(), fieldName);
        if (field == null) {
            return null;
        }
        try {
            return field.get(target);
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue through the hierarchy.
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    static final class Access {
        private static final Access NO_OP = new Access(null, null, 0);

        private Object target;
        private Field field;
        private final int originalAdj;

        private Access(Object target, Field field, int originalAdj) {
            this.target = target;
            this.field = field;
            this.originalAdj = originalAdj;
        }

        static Access noOp() {
            return NO_OP;
        }

        boolean isAvailable() {
            return target != null && field != null;
        }

        boolean apply(int adj) {
            if (!isAvailable() || adj < 0 || adj > 999) {
                return false;
            }
            try {
                field.setInt(target, adj);
                return true;
            } catch (IllegalAccessException ignored) {
                return false;
            }
        }

        boolean restore() {
            if (!isAvailable()) {
                return false;
            }
            try {
                field.setInt(target, originalAdj);
                target = null;
                field = null;
                return true;
            } catch (IllegalAccessException ignored) {
                return false;
            }
        }
    }
}
