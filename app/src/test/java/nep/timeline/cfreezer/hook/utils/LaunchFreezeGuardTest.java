package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Method;

import org.junit.Test;

public class LaunchFreezeGuardTest {
    @Test
    public void launchProtectionKeepsPendingFreezeBlockedUntilDeadline() throws Exception {
        Class<?> guard = guardClass();
        Method protect = guard.getMethod("protect", String.class, long.class, long.class);
        Method isProtected = guard.getMethod("isProtected", String.class, long.class);
        Method clear = guard.getMethod("clear", String.class);

        String key = "com.coolapk.market#0";
        protect.invoke(null, key, 1_000L, 8_000L);

        assertTrue((Boolean) isProtected.invoke(null, key, 8_999L));
        assertFalse((Boolean) isProtected.invoke(null, key, 9_000L));

        protect.invoke(null, key, 10_000L, 8_000L);
        clear.invoke(null, key);
        assertFalse((Boolean) isProtected.invoke(null, key, 10_001L));
    }

    private static Class<?> guardClass() {
        try {
            return Class.forName("nep.timeline.cfreezer.hook.utils.LaunchFreezeGuard");
        } catch (ClassNotFoundException exception) {
            fail("LaunchFreezeGuard must protect a launched app from stale freeze work");
            throw new AssertionError(exception);
        }
    }
}
