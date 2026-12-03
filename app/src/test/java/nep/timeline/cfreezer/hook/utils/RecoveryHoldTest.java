package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RecoveryHoldTest {
    @Test public void policyManagedWakesDoNotCreateOrExtendARecoveryHold() {
        RecoveryHold hold = new RecoveryHold();
        assertTrue(hold.claimFrameworkWake(1));
        assertTrue(hold.claimFrameworkWake(2));
        assertFalse(hold.claimFrameworkWake(2));
        assertEquals(0L, hold.remainingMs(16_000L));
        assertFalse(hold.isRepeatedFrameworkWake(16_000L));
        assertEquals(0L, hold.onFrameworkWake(16_000L, 2));
        assertEquals(15_000L, hold.onFrameworkWake(25_000L, 4));
        assertTrue(hold.claimFrameworkWake(5));
        assertEquals(14_000L, hold.remainingMs(26_000L));
        hold.onRecoveredAnr(40_000L);
        assertTrue(hold.claimFrameworkWake(6));
        assertEquals(119_000L, hold.remainingMs(41_000L));
    }

    @Test public void duplicatePidWakesShareOneHoldAndRepeatedCyclesBackOff() {
        RecoveryHold hold = new RecoveryHold();
        assertEquals(15_000L, hold.onFrameworkWake(0L, 1));
        assertEquals(0L, hold.onFrameworkWake(500L, 1));
        assertEquals(14_500L, hold.remainingMs(500L));
        assertEquals(30_000L, hold.onFrameworkWake(15_000L, 2));
        assertTrue(hold.isRepeatedFrameworkWake(15_000L));
        assertEquals(60_000L, hold.onFrameworkWake(45_000L, 3));
        assertEquals(120_000L, hold.onFrameworkWake(105_000L, 4));
        assertEquals(120_000L, hold.onFrameworkWake(225_000L, 5));
        assertEquals(15_000L, hold.onFrameworkWake(406_000L, 6));
    }

    @Test public void broadcastsDeduplicateWithoutFeedingTheFrameworkBackoff() {
        RecoveryHold hold = new RecoveryHold();
        assertEquals(15_000L, hold.onFrameworkWake(1_000L, 0));
        assertTrue(hold.claimFrameworkWake(1));
        assertFalse(hold.claimFrameworkWake(1));
        assertEquals(0L, hold.remainingMs(16_000L));
        assertFalse(hold.isRepeatedFrameworkWake(16_000L));
        assertEquals(30_000L, hold.onFrameworkWake(31_000L, 2));
    }

    @Test public void anrGetsASeparateHoldAndRepeatedAnrsRemainVisibleToAndroid() {
        RecoveryHold hold = new RecoveryHold();
        assertTrue(hold.onRecoveredAnr(0L));
        assertEquals(120_000L, hold.remainingMs(0L));
        assertFalse(hold.onRecoveredAnr(121_000L));
        assertEquals(120_000L, hold.remainingMs(121_000L));
        assertTrue(hold.onRecoveredAnr(721_000L));
    }
}
