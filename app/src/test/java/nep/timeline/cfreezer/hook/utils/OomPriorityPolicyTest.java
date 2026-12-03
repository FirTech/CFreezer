package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OomPriorityPolicyTest {
    @Test
    public void onlyFrozenNonExemptUserTargetsWithAnExplicitValidAdjAreEligible() {
        assertTrue(OomPriorityPolicy.isEligible(false, true, false, 0));
        assertTrue(OomPriorityPolicy.isEligible(false, true, false, 500));
        assertTrue(OomPriorityPolicy.isEligible(false, true, false, 999));
        assertFalse(OomPriorityPolicy.isEligible(true, true, false, 500));
        assertFalse(OomPriorityPolicy.isEligible(false, false, false, 500));
        assertFalse(OomPriorityPolicy.isEligible(false, true, true, 500));
        assertFalse(OomPriorityPolicy.isEligible(false, true, false, OomPriorityPolicy.ADJ_DEFAULT));
        assertFalse(OomPriorityPolicy.isEligible(false, true, false, 1000));
    }

    @Test
    public void acceptsOnlyObservedAdjThatIsAtLeastAsProtectedAsRequested() {
        assertTrue(OomPriorityPolicy.isObservedAdjSatisfied(500, 500));
        assertTrue(OomPriorityPolicy.isObservedAdjSatisfied(500, 200));
        assertFalse(OomPriorityPolicy.isObservedAdjSatisfied(500, 930));
        assertFalse(OomPriorityPolicy.isObservedAdjSatisfied(500, -1));
    }

    @Test
    public void dispatchesOnlyAfterAConfiguredEligibleApplicationHasFrozen() {
        assertTrue(OomPriorityPolicy.shouldDispatchAfterFreeze(true, false, true, false, 699));
        assertFalse(OomPriorityPolicy.shouldDispatchAfterFreeze(false, false, true, false, 699));
        assertFalse(OomPriorityPolicy.shouldDispatchAfterFreeze(true, false, false, false, 699));
        assertFalse(OomPriorityPolicy.shouldDispatchAfterFreeze(true, true, true, false, 699));
        assertFalse(OomPriorityPolicy.shouldDispatchAfterFreeze(true, false, true, true, 699));
        assertFalse(OomPriorityPolicy.shouldDispatchAfterFreeze(true, false, true, false,
                OomPriorityPolicy.ADJ_DEFAULT));
    }

    @Test
    public void appPriorityOverridesGlobalAndDefaultInheritsGlobal() {
        assertEquals(800, OomPriorityPolicy.resolveEffectiveAdj(800, 500));
        assertEquals(500, OomPriorityPolicy.resolveEffectiveAdj(
                OomPriorityPolicy.ADJ_DEFAULT, 500));
        assertEquals(OomPriorityPolicy.ADJ_DEFAULT, OomPriorityPolicy.resolveEffectiveAdj(
                OomPriorityPolicy.ADJ_DEFAULT, OomPriorityPolicy.ADJ_DEFAULT));
        assertEquals(OomPriorityPolicy.ADJ_DEFAULT, OomPriorityPolicy.resolveEffectiveAdj(-1, 1000));
    }

    @Test
    public void hardProtectedAndExemptTargetsNeverParticipate() {
        assertFalse(OomPriorityPolicy.isEligible(false, true, false, true, 500));
        assertFalse(OomPriorityPolicy.isEligible(false, true, true, false, 500));
        assertTrue(OomPriorityPolicy.isEligible(false, true, false, false, 500));
    }
}
