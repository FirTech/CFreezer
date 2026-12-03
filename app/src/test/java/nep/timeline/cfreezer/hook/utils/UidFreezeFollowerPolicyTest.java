package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UidFreezeFollowerPolicyTest {

    @Test
    public void followerOfAVerifiedUidWriteCarriesItsMethod() {
        assertTrue(UidFreezeFollowerPolicy.shouldCarryVerifiedMethod(
                true, 10304, 10304, FrozenRW.Method.V2));
    }

    @Test
    public void aDifferentUidDoesNotInheritTheMethod() {
        assertFalse(UidFreezeFollowerPolicy.shouldCarryVerifiedMethod(
                true, 10304, 10318, FrozenRW.Method.V2));
    }

    @Test
    public void withoutAVerifiedWriteThereIsNoMethodToCarry() {
        assertFalse(UidFreezeFollowerPolicy.shouldCarryVerifiedMethod(
                false, 10304, 10304, FrozenRW.Method.V2));
    }

    @Test
    public void aMissingMethodIsNeverInvented() {
        assertFalse(UidFreezeFollowerPolicy.shouldCarryVerifiedMethod(
                true, 10304, 10304, null));
    }
}
