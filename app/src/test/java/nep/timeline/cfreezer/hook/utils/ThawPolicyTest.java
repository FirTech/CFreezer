package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@code shouldAttemptThaw} used to return true unconditionally. Every high-frequency event
 * path (PendingIntent sends, broadcast unfreezes, network packet unfreezes) called it
 * optimistically, so even an application with nothing frozen paid for the per-process cgroup
 * write sweep and the OOM override revoke on every event.
 *
 * <p>The contract is now: the caller resolves the ledger flag against the real cgroup state
 * first (a read-only pass), and only a positive resolution runs the expensive half. The old
 * test asserted the always-true behaviour; it was updated with the contract, because keeping
 * it would have pinned the waste in place.
 */
public class ThawPolicyTest {
    @Test
    public void thawWorkRunsWhenSomethingIsFrozen() {
        assertTrue(ThawPolicy.shouldAttemptThaw(true));
    }

    @Test
    public void thawWorkIsSkippedWhenNothingIsFrozen() {
        assertFalse("the caller already resolved the ledger flag against reality; a negative "
                        + "resolution means the write sweep would be pure waste",
                ThawPolicy.shouldAttemptThaw(false));
    }
}
