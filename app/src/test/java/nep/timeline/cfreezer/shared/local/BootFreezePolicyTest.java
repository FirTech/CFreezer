package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Boot freeze idempotence and delay policy.
 *
 * <p>The 2026-10-13 work on this device showed the ROM re-broadcasts BOOT_COMPLETED after a
 * package install. The boot freeze used to run immediately for every delivery, so the same
 * target set was frozen again while the system was still settling. Two rules fix that:
 *
 * <ul>
 *   <li>the first run waits a settle delay before touching any target (the reference
 *       implementation uses 10 s);</li>
 *   <li>one boot performs at most one run, no matter how many broadcast deliveries arrive.</li>
 * </ul>
 */
public class BootFreezePolicyTest {
    @Test
    public void firstBootFreezeWaitsForTheSystemToSettle() {
        assertEquals(10_000L, BootFreezePolicy.delayForRun(0));
    }

    @Test
    public void bootFreezeRunsAtMostOncePerBoot() {
        assertTrue(BootFreezePolicy.shouldRun(0));
        assertFalse("a re-broadcast must not queue a second run",
                BootFreezePolicy.shouldRun(1));
        assertFalse(BootFreezePolicy.shouldRun(5));
    }
}
