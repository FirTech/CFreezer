package nep.timeline.cfreezer.ui.utils;

import org.junit.Test;
import static org.junit.Assert.*;

public class HomeRefreshPolicyTest {
    @Test public void allFiveGatesMustPermitRefresh() throws Exception {
        Class<?> policy;
        try {
            policy = Class.forName("nep.timeline.cfreezer.ui.utils.HomeRefreshPolicy");
        } catch (ClassNotFoundException e) {
            throw new AssertionError("Home refresh gates not implemented", e);
        }
        for (int mask = 0; mask < 32; mask++) {
            boolean foreground = (mask & 1) != 0;
            boolean home = (mask & 2) != 0;
            boolean interactive = (mask & 4) != 0;
            boolean overlay = (mask & 8) != 0;
            boolean enabled = (mask & 16) != 0;
            assertEquals("gate mask " + mask, mask == 23,
                    policy.getMethod("shouldRefresh", boolean.class, boolean.class, boolean.class,
                            boolean.class, boolean.class)
                            .invoke(null, foreground, home, interactive, overlay, enabled));
        }
        assertEquals(2000L, policy.getField("INTERVAL_MS").getLong(null));
    }
}
