package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

public class StartupFreezeGuardTest {
    @After
    public void tearDown() {
        StartupFreezeGuard.resetForTests();
    }

    @Test
    public void freezingIsBlockedUntilStartupProtectionExpires() {
        StartupFreezeGuard.setClockForTests(() -> 1_000L);
        StartupFreezeGuard.blockFreezingFor(45_000L);

        assertTrue(StartupFreezeGuard.isFreezeBlocked());
        assertEquals(45_000L, StartupFreezeGuard.remainingBlockMs());

        StartupFreezeGuard.setClockForTests(() -> 45_999L);
        assertTrue(StartupFreezeGuard.isFreezeBlocked());
        assertEquals(1L, StartupFreezeGuard.remainingBlockMs());

        StartupFreezeGuard.setClockForTests(() -> 46_000L);
        assertFalse(StartupFreezeGuard.isFreezeBlocked());
        assertEquals(0L, StartupFreezeGuard.remainingBlockMs());
    }

    @Test
    public void shorterProtectionDoesNotReduceExistingWindow() {
        StartupFreezeGuard.setClockForTests(() -> 1_000L);
        StartupFreezeGuard.blockFreezingFor(45_000L);
        StartupFreezeGuard.blockFreezingFor(10_000L);

        assertEquals(45_000L, StartupFreezeGuard.remainingBlockMs());
    }
}
