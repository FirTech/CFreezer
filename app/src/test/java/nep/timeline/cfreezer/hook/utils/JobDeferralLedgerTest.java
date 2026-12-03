package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static org.junit.Assert.*;

public class JobDeferralLedgerTest {
    @Test public void repeatedReadinessChecksCannotExtendOrRepeatAHold() {
        JobDeferralLedger ledger = new JobDeferralLedger();
        Object job = new Object();
        JobDeferralLedger.Admission first = ledger.admit(job, 1_000L);
        assertTrue(first.first());
        assertTrue(first.hold().blocksDispatch());
        JobDeferralLedger.Admission again = ledger.admit(job, 90_001L);
        assertFalse(again.first());
        assertSame(first.hold(), again.hold());
        assertTrue(again.hold().blocksDispatch());
    }

    @Test public void releaseIsFinalForThisJobInstance() {
        JobDeferralLedger ledger = new JobDeferralLedger();
        Object job = new Object();
        JobDeferralLedger.Hold hold = ledger.admit(job, 500L).hold();
        assertTrue(hold.release());
        assertFalse(hold.release());
        assertFalse(ledger.admit(job, 1_000L).hold().blocksDispatch());
        assertTrue(ledger.admit(new Object(), 1_000L).first());
    }

    @Test public void reportsEachGateAndStartAcknowledgmentOnceForTheSameScheduledJob() {
        JobDeferralLedger ledger = new JobDeferralLedger();
        Object job = new Object();
        JobDeferralLedger.Hold hold = ledger.admit(job, 1_500L).hold();
        assertNull(ledger.find(new Object()));
        assertTrue(hold.firstReadinessDecision(true));
        assertTrue(hold.firstReadinessDecision(false));
        assertFalse(hold.firstReadinessDecision(true));
        assertFalse(hold.firstReadinessDecision(false));
        assertTrue(hold.release());
        assertSame(hold, ledger.find(job));
        assertEquals(1_500L, hold.admittedAt);
        assertTrue(hold.firstStartAcknowledgment());
        assertFalse(hold.firstStartAcknowledgment());
    }

    @Test public void conditionChangesCanReinstateHoldBeforeDispatch() {
        JobDeferralLedger ledger = new JobDeferralLedger();
        Object job = new Object();
        JobDeferralLedger.Hold hold = ledger.admit(job, 500L).hold();
        assertTrue(hold.blocksDispatch());
        assertTrue(hold.beginHandoff());
        assertFalse(hold.beginHandoff());
        assertTrue(hold.isHandingOff());
        assertTrue(hold.blocksDispatch());
        hold.resumeDeferral();
        assertTrue(hold.isDeferred());
        assertTrue(hold.beginHandoff());
        assertTrue(hold.release());
        assertFalse(hold.blocksDispatch());
        assertFalse(ledger.admit(job, 3_000L).first());
    }
}
