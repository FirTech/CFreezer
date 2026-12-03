package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HardProtectionPolicyTest {
    @Test
    public void protectsTheControlAndCriticalTelephonyProcesses() {
        assertTrue(HardProtectionPolicy.isHardProtectedPackage("nep.timeline.cfreezer"));
        assertTrue(HardProtectionPolicy.isHardProtectedPackage("com.android.phone"));
        assertTrue(HardProtectionPolicy.isHardProtectedPackage("com.android.server.telecom"));
    }

    @Test
    public void doesNotTurnAnOrdinarySystemApplicationIntoHardProtection() {
        assertFalse(HardProtectionPolicy.isHardProtectedPackage("com.android.providers.calendar"));
    }
}
