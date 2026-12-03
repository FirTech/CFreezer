package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FrozenAppRecoveryTest {
    @Test
    public void suppressesAnrOnlyAfterSuccessfulFrozenProcessRecovery() {
        assertTrue(FrozenAppRecovery.isRecoveryConfirmed(true, true));
    }

    @Test
    public void doesNotSuppressAnrForAnUnfrozenProcess() {
        assertFalse(FrozenAppRecovery.isRecoveryConfirmed(false, true));
    }

    @Test
    public void doesNotSuppressAnrWhenThawFails() {
        assertFalse(FrozenAppRecovery.isRecoveryConfirmed(true, false));
    }

    @Test
    public void recoveredBackgroundApplicationIsEligibleForDelayedRefreeze() {
        assertTrue(FrozenAppRecovery.shouldScheduleDelayedRefreeze(true, false));
        assertFalse(FrozenAppRecovery.shouldScheduleDelayedRefreeze(true, true));
        assertFalse(FrozenAppRecovery.shouldScheduleDelayedRefreeze(false, false));
    }
}
