package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MemoryMaintenanceSnapshotTest {
    @Test
    public void decodesPublishedPidReclaimCapability() {
        assertTrue(MemoryMaintenanceSnapshot.decodePidReclaimAvailability("1", false));
        assertFalse(MemoryMaintenanceSnapshot.decodePidReclaimAvailability("0", true));
    }

    @Test
    public void keepsFallbackBeforeSystemServerPublishesCapability() {
        assertTrue(MemoryMaintenanceSnapshot.decodePidReclaimAvailability(null, true));
        assertFalse(MemoryMaintenanceSnapshot.decodePidReclaimAvailability("", false));
    }

    @Test
    public void decodesUnifiedCompactionBackend() {
        assertEquals(MemoryCompactionPolicy.BACKEND_AMS,
                MemoryMaintenanceSnapshot.decodeCompactionBackend("ams"));
        assertEquals(MemoryCompactionPolicy.BACKEND_PROC,
                MemoryMaintenanceSnapshot.decodeCompactionBackend("proc"));
        assertEquals(MemoryCompactionPolicy.BACKEND_NONE,
                MemoryMaintenanceSnapshot.decodeCompactionBackend("unknown"));
    }
}
