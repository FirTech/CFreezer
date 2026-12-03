package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RefreezeDeadlinePolicyTest {
    @Test
    public void laterTemporaryThawExtendsExistingRefreezeDeadline() {
        assertTrue(RefreezeDeadlinePolicy.shouldReplace(3_000L, 8_000L));
    }

    @Test
    public void shorterTemporaryThawDoesNotReduceExistingDeadline() {
        assertFalse(RefreezeDeadlinePolicy.shouldReplace(8_000L, 3_000L));
    }

    @Test
    public void dueDeadlineDoesNotRemainScheduled() {
        assertFalse(RefreezeDeadlinePolicy.shouldKeepScheduled(8_000L, 8_000L));
        assertTrue(RefreezeDeadlinePolicy.shouldKeepScheduled(8_001L, 8_000L));
    }
}
