package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CoreCommandRegistrationPolicyTest {
    @Test
    public void waitsForActivityManagerBeforeAttemptingRegistration() {
        assertFalse(CoreCommandRegistrationPolicy.shouldRegister(false, false, false));
        assertTrue(CoreCommandRegistrationPolicy.shouldRegister(true, false, false));
    }

    @Test
    public void neverRegistersTwiceOrWhileRetryIsPending() {
        assertFalse(CoreCommandRegistrationPolicy.shouldRegister(true, true, false));
        assertFalse(CoreCommandRegistrationPolicy.shouldRegister(true, false, true));
    }
}
