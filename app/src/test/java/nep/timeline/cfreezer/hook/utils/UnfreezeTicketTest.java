package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UnfreezeTicketTest {
    @Test
    public void checksTheTargetUidAndFreezeGeneration() {
        var ticket = UnfreezeTicket.issue(99910331, 12, UnfreezeTicket.Origin.AMS_HANDOFF);

        assertEquals("matched", ticket.verification(99910331, 12));
        assertEquals("uid_mismatch", ticket.verification(10331, 12));
        assertEquals("generation_mismatch", ticket.verification(99910331, 13));
    }

    @Test
    public void twoRequestsForTheSameFreezeHaveIndependentIds() {
        var first = UnfreezeTicket.issue(10331, 12, UnfreezeTicket.Origin.AMS_HANDOFF);
        var second = UnfreezeTicket.issue(10331, 12, UnfreezeTicket.Origin.AMS_HANDOFF);

        assertNotEquals(first.requestId(), second.requestId());
    }

    @Test
    public void pendingRecoveryRetainsItsBusinessTicketWhenAnUnattributedRequestCoalesces() {
        var foreground = new UnfreezeTicket("foreground", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.FOREGROUND_PROVIDER, 100);
        var bookkeeping = UnfreezeTicket.issue(10331, 12, UnfreezeTicket.Origin.EXECUTOR);
        var push = new UnfreezeTicket("push", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.TRUSTED_PUSH, 100);

        assertEquals(foreground, UnfreezeTicket.forPendingRecovery(foreground, null, 10331, 12, 1));
        assertEquals(foreground, UnfreezeTicket.forPendingRecovery(foreground, bookkeeping, 10331, 12, 1));
        assertEquals(foreground, UnfreezeTicket.forPendingRecovery(bookkeeping, foreground, 10331, 12, 1));
        assertEquals(foreground, UnfreezeTicket.forPendingRecovery(foreground, push, 10331, 12, 1));
        assertNull(UnfreezeTicket.forPendingRecovery(foreground, null, 10331, 13, 1));
        assertNull(UnfreezeTicket.forPendingRecovery(null, foreground, 99910331, 12, 1));
        assertNull(UnfreezeTicket.forPendingRecovery(foreground, push, 10331, 12, 100));
    }

    @Test
    public void syncTransactionCanJoinOnlyAnActiveProviderRecoveryForItsFreeze() {
        var provider = new UnfreezeTicket("query", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.FOREGROUND_PROVIDER, 100);
        var normal = new UnfreezeTicket("launch", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.USER_ACTIVITY, 100);

        assertTrue(provider.coversInFlightProviderThaw(10331, 13, 1));
        assertFalse(provider.coversInFlightProviderThaw(10331, 12, 1));
        assertFalse(provider.coversInFlightProviderThaw(10331, 14, 1));
        assertFalse(provider.coversInFlightProviderThaw(99910331, 13, 1));
        assertFalse(provider.coversInFlightProviderThaw(10331, 13, 100));
        assertFalse(normal.coversInFlightProviderThaw(10331, 13, 1));
    }

    @Test
    public void linksOnlyTheConfirmedThawForTheJobsOriginalFreeze() {
        var ticket = UnfreezeTicket.issue(10331, 12, UnfreezeTicket.Origin.EXECUTOR);
        var thaw = new UnfreezeTicket.ConfirmedThaw(ticket, UnfreezeTicket.KernelThawSource.CONFIG_RELOAD);

        assertTrue(thaw.matchesGeneration(10331, 12, 13));
        assertFalse(thaw.matchesGeneration(99910331, 12, 13));
        assertFalse(thaw.matchesGeneration(10331, 13, 14));
        assertFalse(thaw.matchesGeneration(10331, 12, 14));

        var hold = new JobDeferralLedger().admit(new Object(), 1L).hold();
        hold.linkConfirmedThaw(269, thaw);
        assertTrue(hold.release());
        assertEquals(269, hold.jobThaw().jobId());
        assertEquals(ticket.requestId(), hold.jobThaw().thaw().ticket().requestId());
        assertEquals(UnfreezeTicket.KernelThawSource.CONFIG_RELOAD, hold.jobThaw().thaw().source());
    }

    @Test
    public void ledgerIdentityDoesNotAuthorizeAndScopedAuthorizationDoesNotLeak() {
        var bookkeeping = UnfreezeTicket.issue(10331, 12, UnfreezeTicket.Origin.AMS_HANDOFF);
        assertEquals("matched", bookkeeping.verification(10331, 12));
        assertEquals("none", bookkeeping.authorizationCheck(10331, 12));

        var outer = new UnfreezeTicket("launch", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.USER_ACTIVITY, Long.MAX_VALUE);
        var inner = new UnfreezeTicket("provider", 10332, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.FOREGROUND_PROVIDER, Long.MAX_VALUE);
        var expired = new UnfreezeTicket("expired", 10331, 12, UnfreezeTicket.Origin.UPSTREAM,
                UnfreezeTicket.Authorization.USER_ACTIVITY, 0);
        assertEquals("expired", expired.authorizationCheck(10331, 12, 1));

        var launchScope = UnfreezeTicket.enter(outer);
        try {
            assertEquals(outer, UnfreezeTicket.scoped(10331, 12, 1));
            assertNull(UnfreezeTicket.scoped(10331, 13, 1));
            var providerScope = UnfreezeTicket.enter(inner);
            try {
                assertNull(UnfreezeTicket.scoped(10331, 12, 1));
                assertEquals(inner, UnfreezeTicket.scoped(10332, 12, 1));
            } finally {
                providerScope.close();
            }
            assertEquals(outer, UnfreezeTicket.scoped(10331, 12, 1));
        } finally {
            launchScope.close();
        }
        assertNull(UnfreezeTicket.scoped(10331, 12, 1));
    }
}
