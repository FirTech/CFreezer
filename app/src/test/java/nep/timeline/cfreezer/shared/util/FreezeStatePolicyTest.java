package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FreezeStatePolicyTest {
    @Test
    public void ledgerAloneIsEnough() {
        assertTrue(FreezeStatePolicy.shouldTreatAsFrozen(true, false));
    }

    @Test
    public void orphanKernelFreezeIsEnoughEvenWhenTheLedgerForgot() {
        assertTrue(FreezeStatePolicy.shouldTreatAsFrozen(false, true));
    }

    @Test
    public void bothSourcesAgreeOnNothingFrozen() {
        assertFalse(FreezeStatePolicy.shouldTreatAsFrozen(false, false));
    }

    @Test
    public void bothSourcesFrozenIsFrozen() {
        assertTrue(FreezeStatePolicy.shouldTreatAsFrozen(true, true));
    }

    @Test
    public void aStaleLedgerAloneStillOwesTheKernelAThaw() {
        assertTrue(FreezeStatePolicy.shouldReleaseOnEmptyRecord(true, false));
    }

    @Test
    public void anOrphanCgroupFreezeOwesTheKernelAThaw() {
        assertTrue(FreezeStatePolicy.shouldReleaseOnEmptyRecord(false, true));
    }

    @Test
    public void nothingToReleaseWhenNeitherSourceHoldsAFreeze() {
        assertFalse(FreezeStatePolicy.shouldReleaseOnEmptyRecord(false, false));
    }
}
