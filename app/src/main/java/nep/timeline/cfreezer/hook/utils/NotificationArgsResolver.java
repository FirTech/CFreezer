package nep.timeline.cfreezer.hook.utils;

import android.app.Notification;

/** Locates the package name and user id in {@code NotificationManagerService.enqueueNotificationInternal}. */
public final class NotificationArgsResolver {
    private NotificationArgsResolver() {
    }

    /** The package name is always the first String parameter. Returns -1 when absent. */
    public static int packageIndex(Class<?>[] parameterTypes) {
        if (parameterTypes == null) {
            return -1;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            if (parameterTypes[index] == String.class) {
                return index;
            }
        }
        return -1;
    }

    /**
     * The user id is the int that follows the {@link Notification} parameter, which is the layout
     * every AOSP release between 13 and 16 declares. Returns -1 when the shape is unexpected, so the
     * overload is skipped instead of attributing notifications to the wrong user.
     */
    public static int userIdIndex(Class<?>[] parameterTypes) {
        if (parameterTypes == null) {
            return -1;
        }
        int notificationIndex = -1;
        for (int index = 0; index < parameterTypes.length; index++) {
            if (parameterTypes[index] == Notification.class) {
                notificationIndex = index;
                break;
            }
        }
        if (notificationIndex < 0) {
            return -1;
        }
        for (int index = notificationIndex + 1; index < parameterTypes.length; index++) {
            if (parameterTypes[index] == int.class) {
                return index;
            }
        }
        return -1;
    }
}
