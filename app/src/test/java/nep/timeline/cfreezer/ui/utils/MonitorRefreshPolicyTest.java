package nep.timeline.cfreezer.ui.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MonitorRefreshPolicyTest {
    @Test
    public void refreshesOnlyForAVisibleIdleMonitorList() {
        assertTrue(MonitorRefreshPolicy.shouldRefresh(true, 2, false, false));
        assertFalse(MonitorRefreshPolicy.shouldRefresh(false, 2, false, false));
        assertFalse(MonitorRefreshPolicy.shouldRefresh(true, 0, false, false));
        assertFalse(MonitorRefreshPolicy.shouldRefresh(true, 1, false, false));
        assertFalse(MonitorRefreshPolicy.shouldRefresh(true, 2, true, false));
        assertFalse(MonitorRefreshPolicy.shouldRefresh(true, 2, false, true));
    }
}
