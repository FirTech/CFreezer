package nep.timeline.cfreezer.hook.master;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HookStartupPolicyTest {
    @Test
    public void usesSameDeferredDelayForAndroid12Through17() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            assertEquals(35_000L, HookStartupPolicy.deferredSystemHookDelayMs(sdk));
        }
    }

    @Test
    public void usesMoreConservativeDelayForFutureAndroidVersions() {
        assertTrue(HookStartupPolicy.deferredSystemHookDelayMs(38) > HookStartupPolicy.deferredSystemHookDelayMs(37));
    }
}
