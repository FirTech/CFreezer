package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class SettingsFeatureGateTest {
    @Test
    public void cirnoCoreControlsAreEnabledWhenModuleIsActive() {
        assertTrue(SettingsFeatureGate.areCirnoCoreControlsEnabled(true));
    }

    @Test
    public void cirnoCoreControlsStayDisabledWhenModuleIsInactive() {
        assertFalse(SettingsFeatureGate.areCirnoCoreControlsEnabled(false));
    }

    @Test
    public void kernelBinderModeIsHiddenWithoutReKernel() {
        assertArrayEquals(new int[] {0, 2, 5}, SettingsFeatureGate.availableBinderModes(false));
        assertArrayEquals(new int[] {0, 2, 3, 5}, SettingsFeatureGate.availableBinderModes(true));
    }

    @Test
    public void onlyEventBackedIntentControlIsEnabled() {
        assertTrue(SettingsFeatureGate.isExplicitIntentControlEnabled());
        assertFalse(SettingsFeatureGate.isNetworkReceiveControlEnabled());
    }
}
