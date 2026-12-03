package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.hook.utils.FrozenPathPolicy;
import nep.timeline.cfreezer.hook.utils.FrozenRW;

public class ProcessServiceUidFreezeTest {
    private static final String UID_PATH = "/sys/fs/cgroup/apps/uid_10325/cgroup.freeze";

    @Test
    public void aNewProcessIsAlreadyFrozenUnderAUidScopedFreeze() {
        assertTrue(ProcessService.shouldCarryUidFreeze(true, true, FrozenRW.Method.V2, UID_PATH));
    }

    @Test
    public void anUnfrozenApplicationNeverCarriesAFreeze() {
        // Nothing was frozen, so the new record must stay as it is and the normal pass decides.
        assertFalse(ProcessService.shouldCarryUidFreeze(false, true, FrozenRW.Method.V2, UID_PATH));
    }

    @Test
    public void aProcessOutsideTheApplicationUidIsNotCovered() {
        // Isolated sandbox processes have their own uid and therefore their own cgroup.
        assertFalse(ProcessService.shouldCarryUidFreeze(true, false, FrozenRW.Method.V2, UID_PATH));
    }

    @Test
    public void aProcessScopedFreezeDoesNotCoverSiblings() {
        String pidPath = "/sys/fs/cgroup/apps/uid_10325/pid_1234/cgroup.freeze";
        assertFalse(ProcessService.shouldCarryUidFreeze(true, true, FrozenRW.Method.V2, pidPath));
        assertFalse(ProcessService.shouldCarryUidFreeze(true, true, FrozenRW.Method.SIGSTOP, null));
    }

    @Test
    public void v1MembershipIsProcessScopedToo() {
        assertFalse(ProcessService.shouldCarryUidFreeze(
                true, true, FrozenRW.Method.V1, FrozenPathPolicy.V1_FROZEN_PROCS));
    }
}
