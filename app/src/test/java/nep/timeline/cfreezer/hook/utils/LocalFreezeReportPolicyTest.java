package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Field evidence for these rules (2026-10-12 BOOT_COMPLETED re-broadcast experiment):
 * the local path froze 星野Scene, the core exempted it for its foreground service, and the
 * orphan freeze left the device with cgroup=1 while the core book said not frozen.
 */
public class LocalFreezeReportPolicyTest {
    @Test
    public void unsanctionedLocalFreezeIsUndone() {
        assertTrue(LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(false, true));
    }

    @Test
    public void coreSanctionedFreezeIsKept() {
        assertFalse(LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(true, true));
    }

    @Test
    public void nothingFrozenIsLeftAlone() {
        assertFalse(LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(false, false));
        assertFalse(LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(true, false));
    }
}
