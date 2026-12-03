package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LocationModePolicyTest {
    @Test
    public void offCountsNothing() {
        assertFalse(LocationModePolicy.counts(0, "gps"));
        assertFalse(LocationModePolicy.counts(0, "network"));
    }

    @Test
    public void fineModeOnlyCountsGps() {
        assertTrue(LocationModePolicy.counts(1, "gps"));
        assertFalse(LocationModePolicy.counts(1, "network"));
        assertFalse(LocationModePolicy.counts(1, "passive"));
    }

    @Test
    public void coarseModeOnlyCountsNonGps() {
        assertFalse(LocationModePolicy.counts(2, "gps"));
        assertTrue(LocationModePolicy.counts(2, "network"));
    }

    @Test
    public void allModeCountsEveryProvider() {
        assertTrue(LocationModePolicy.counts(3, "gps"));
        assertTrue(LocationModePolicy.counts(3, "network"));
        assertTrue(LocationModePolicy.counts(3, "fused"));
    }

    @Test
    public void aNullProviderNeverCounts() {
        assertFalse(LocationModePolicy.counts(3, null));
    }
}
