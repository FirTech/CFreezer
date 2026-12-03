package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SystemMonitorSnapshotIsolatedTest {
    @Test
    public void isolatedProcessesAreNotCountedInApplicationProcessTotals() {
        assertTrue(SystemMonitorSnapshot.isIsolatedUid(99000));
        assertTrue(SystemMonitorSnapshot.isIsolatedUid(90000));
        assertTrue(SystemMonitorSnapshot.isIsolatedUid(99999));
        assertFalse(SystemMonitorSnapshot.isIsolatedUid(89999));
        assertFalse(SystemMonitorSnapshot.isIsolatedUid(100000));
        assertFalse("normal app uid", SystemMonitorSnapshot.isIsolatedUid(10329));
        assertFalse("system uid", SystemMonitorSnapshot.isIsolatedUid(1000));
    }
}
