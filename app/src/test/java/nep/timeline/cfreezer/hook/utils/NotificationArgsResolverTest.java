package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import android.app.Notification;

import org.junit.Test;

public class NotificationArgsResolverTest {
    @Test
    public void resolvesTheAospThirteenToSixteenLayout() {
        Class<?>[] types = {
                String.class, String.class, int.class, int.class,
                String.class, int.class, Notification.class, int.class
        };

        assertEquals(0, NotificationArgsResolver.packageIndex(types));
        assertEquals(7, NotificationArgsResolver.userIdIndex(types));
    }

    @Test
    public void resolvesALayoutWithTrailingParameters() {
        Class<?>[] types = {
                String.class, String.class, int.class, int.class,
                String.class, int.class, Notification.class, int.class, int.class
        };

        assertEquals(7, NotificationArgsResolver.userIdIndex(types));
    }

    @Test
    public void rejectsALayoutWithoutANotification() {
        Class<?>[] types = {String.class, int.class};

        assertEquals(0, NotificationArgsResolver.packageIndex(types));
        assertEquals(-1, NotificationArgsResolver.userIdIndex(types));
    }

    @Test
    public void rejectsALayoutWithoutAPackageName() {
        Class<?>[] types = {int.class, Notification.class, int.class};

        assertEquals(-1, NotificationArgsResolver.packageIndex(types));
        assertEquals(2, NotificationArgsResolver.userIdIndex(types));
    }

    @Test
    public void nullSignatureIsRejected() {
        assertEquals(-1, NotificationArgsResolver.packageIndex(null));
        assertEquals(-1, NotificationArgsResolver.userIdIndex(null));
    }
}
