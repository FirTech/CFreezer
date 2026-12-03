package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StalePidRecoveryTest {
    @Test
    public void differentPidWithTrackedFreezeOperationNeedsQuietThaw() {
        assertTrue(StalePidRecovery.shouldThaw(
                101,
                102,
                FrozenRW.Method.V2,
                "/sys/fs/cgroup/uid_10001/pid_101/cgroup.freeze"
        ));
    }

    @Test
    public void identicalPidNeverThaws() {
        assertFalse(StalePidRecovery.shouldThaw(
                101,
                101,
                FrozenRW.Method.V2,
                "/sys/fs/cgroup/uid_10001/pid_101/cgroup.freeze"
        ));
    }

    @Test
    public void uidScopedFreezeIsNotThawedForAReplacedPid() {
        // The uid cgroup covers the replacement process too, so thawing it for one stale pid would
        // unfreeze every process of the application while the ledger still said frozen.
        assertFalse(StalePidRecovery.shouldThaw(
                101,
                102,
                FrozenRW.Method.V2,
                "/sys/fs/cgroup/apps/uid_10001/cgroup.freeze"
        ));
        assertFalse(StalePidRecovery.shouldThaw(
                101,
                102,
                FrozenRW.Method.V1,
                "/sys/fs/cgroup/freezer/uid_10001/freezer.state"
        ));
    }

    @Test
    public void missingVerifiedMethodNeverThawsBlindly() {
        assertFalse(StalePidRecovery.shouldThaw(101, 102, null, null));
    }
}
