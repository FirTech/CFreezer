package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MemoryCompactionPolicyTest {
    @Test
    public void amsBackendIsAvailableAndAlwaysUsesFullCompaction() {
        assertTrue(MemoryCompactionPolicy.isAvailable(MemoryCompactionPolicy.BACKEND_AMS));
        assertEquals(3, MemoryCompactionPolicy.effectiveMode(MemoryCompactionPolicy.BACKEND_AMS, 1));
    }

    @Test
    public void procBackendKeepsItsSupportedMode() {
        assertTrue(MemoryCompactionPolicy.isAvailable(MemoryCompactionPolicy.BACKEND_PROC));
        assertEquals(1, MemoryCompactionPolicy.effectiveMode(MemoryCompactionPolicy.BACKEND_PROC, 1));
        assertEquals(2, MemoryCompactionPolicy.effectiveMode(MemoryCompactionPolicy.BACKEND_PROC, 2));
    }

    @Test
    public void unavailableBackendCannotScheduleCompaction() {
        assertFalse(MemoryCompactionPolicy.isAvailable(MemoryCompactionPolicy.BACKEND_NONE));
        assertEquals(0, MemoryCompactionPolicy.effectiveMode(MemoryCompactionPolicy.BACKEND_NONE, 3));
    }

    @Test
    public void amsCompactionHonoursThePlatformFlag() {
        assertTrue(MemoryCompactionPolicy.amsCompactionEnabled(true));
        assertFalse(MemoryCompactionPolicy.amsCompactionEnabled(false));
        assertTrue("an unreadable flag (null) must not disable the backend",
                MemoryCompactionPolicy.amsCompactionEnabled(null));
    }
}
