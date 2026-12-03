package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FreezeVerificationPolicyTest {
    @Test
    public void performsOnlyTwoPostFreezeChecks() {
        assertEquals(30_000L, FreezeVerificationPolicy.nextDelayMs(0));
        assertEquals(120_000L, FreezeVerificationPolicy.nextDelayMs(1));
        assertEquals(0L, FreezeVerificationPolicy.nextDelayMs(2));
    }

    @Test
    public void firstCheckNeverRunsBeforeThirtySeconds() {
        assertEquals(30_000L, FreezeVerificationPolicy.nextDelayMs(0));
    }
}
