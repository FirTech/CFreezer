package nep.timeline.cfreezer.ui;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ApplicationDetailFeatureGateTest {
    @Test
    public void cirnoCoreMenusDoNotDependOnFreezerUiProOrLiteModes() {
        boolean proMode = false;
        boolean liteMode = true;
        boolean fullyAutomatic = false;

        assertTrue(ApplicationDetailFeatureGate.showLocationAndRecording(fullyAutomatic, proMode));
        assertTrue(ApplicationDetailFeatureGate.showBackgroundLevel(fullyAutomatic, proMode));
        assertTrue(ApplicationDetailFeatureGate.showProcessPolicy(fullyAutomatic, liteMode));
    }

    @Test
    public void binderMenusOnlyDependOnRealBinderConstraints() {
        boolean fullyAutomatic = false;
        boolean globalBinderFreeze = false;
        boolean socketEnabled = false;
        boolean hasWhiteProcess = false;
        boolean binderModeDisabled = false;
        int androidR = 30;

        assertTrue(ApplicationDetailFeatureGate.showBinderFreeze(
                fullyAutomatic,
                globalBinderFreeze,
                socketEnabled,
                hasWhiteProcess,
                androidR
        ));
        assertTrue(ApplicationDetailFeatureGate.showIgnoreBinder(fullyAutomatic, binderModeDisabled));
    }

    @Test
    public void binderControlsRequireReKernelRuntime() {
        assertTrue(ApplicationDetailFeatureGate.isBinderControlEnabled(true));
        org.junit.Assert.assertFalse(ApplicationDetailFeatureGate.isBinderControlEnabled(false));
    }
}
