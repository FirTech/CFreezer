package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FrozenRWVerificationTest {
    @Test
    public void concurrentV2ReleasesAttributeTheSameKnobOnlyOnce() throws Exception {
        String path = "/sys/fs/cgroup/apps/uid_10123/cgroup.freeze";
        var knob = new java.util.concurrent.atomic.AtomicReference<>("1");
        var writes = new java.util.concurrent.atomic.AtomicInteger();
        var start = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<FrozenRW.V2ThawWrite> release = () -> {
            start.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return FrozenRW.writeV2Thaw(path, ignored -> knob.get(), ignored -> {
                writes.incrementAndGet();
                knob.set("0");
                return true;
            });
        };
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(release);
            var second = executor.submit(release);
            assertEquals(java.util.Set.of(FrozenRW.V2ThawWrite.CLEARED, FrozenRW.V2ThawWrite.ALREADY_CLEAR),
                    java.util.Set.of(first.get(5, java.util.concurrent.TimeUnit.SECONDS),
                            second.get(5, java.util.concurrent.TimeUnit.SECONDS)));
            assertEquals(1, writes.get());
        }
    }

    @Test
    public void unreadableV2KnobStillAttemptsReleaseWithoutClaimingAChange() {
        String path = "/sys/fs/cgroup/apps/uid_10123/cgroup.freeze";
        var attempted = new java.util.concurrent.atomic.AtomicBoolean();
        assertEquals(FrozenRW.V2ThawWrite.WRITTEN_UNOBSERVED, FrozenRW.writeV2Thaw(path, ignored -> null, ignored -> {
            attempted.set(true);
            return true;
        }));
        assertTrue(attempted.get());
        assertEquals(FrozenRW.V2ThawWrite.FAILED, FrozenRW.writeV2Thaw(path, ignored -> "1", ignored -> false));
    }

    @Test
    public void v2VerificationRejectsStoppedProcessWhenNoCgroupPathIsFrozen() {
        FreezeVerificationResult result = FrozenRW.verifyForMethod(
                FrozenRW.Method.V2, 10123, 4567,
                path -> "0", pid -> "T");

        assertFalse(result.verified());
        assertEquals(FreezeVerificationResult.Status.NOT_FROZEN, result.status());
    }

    @Test
    public void sigstopVerificationRequiresStoppedProcessState() {
        FreezeVerificationResult result = FrozenRW.verifyForMethod(
                FrozenRW.Method.SIGSTOP, 10123, 4567,
                path -> null, pid -> "S");

        assertFalse(result.verified());
        assertEquals(FreezeVerificationResult.Status.NOT_FROZEN, result.status());
    }

    @Test
    public void v1VerificationAcceptsFrozenFreezerState() {
        FreezeVerificationResult result = FrozenRW.verifyForMethod(
                FrozenRW.Method.V1, 10123, 4567,
                path -> "FROZEN", pid -> "S");

        assertTrue(result.verified());
        assertEquals(FreezeVerificationResult.Status.VERIFIED, result.status());
    }

    @Test
    public void v1MembershipVerificationReadsTheProcessCgroup() {
        // OPPO/vivo shape: no per-uid freezer.state, the pid's own cgroup says where it is.
        FreezeVerificationResult result = FrozenRW.verifyForMethod(
                FrozenRW.Method.V1, 10123, 4567,
                path -> path.equals("/proc/4567/cgroup")
                        ? "5:freezer:/frozen\n4:memory:/apps/uid_10123\n0::/apps/uid_10123/pid_4567"
                        : null,
                pid -> "S");

        assertTrue(result.verified());
        assertEquals(FrozenPathPolicy.V1_FROZEN_PROCS, result.path());
    }

    @Test
    public void v1MembershipInTheThawedCgroupIsNotVerified() {
        FreezeVerificationResult result = FrozenRW.verifyForMethod(
                FrozenRW.Method.V1, 10123, 4567,
                path -> path.equals("/proc/4567/cgroup") ? "5:freezer:/thaw" : null,
                pid -> "S");

        assertFalse(result.verified());
    }

    @Test
    public void membershipV1IsProcessScopedWhileStateFileV1IsUidScoped() {
        assertFalse(FrozenRW.isUidScoped(FrozenRW.Method.V1, FrozenPathPolicy.V1_FROZEN_PROCS));
        assertTrue(FrozenRW.isUidScoped(
                FrozenRW.Method.V1, "/sys/fs/cgroup/freezer/uid_10123/freezer.state"));
    }

    @Test
    public void freezerGroupIsPickedByControllerNameNotIndex() {
        assertEquals("/frozen", FrozenRW.freezerGroupOf("4:memory:/apps/uid_1\n5:freezer:/frozen"));
        assertEquals("/thaw", FrozenRW.freezerGroupOf("5:freezer:/thaw"));
        assertEquals(null, FrozenRW.freezerGroupOf("4:memory:/apps/uid_1"));
        assertEquals(null, FrozenRW.freezerGroupOf(null));
    }

    @Test
    public void aPendingSigkillIsDetectedFromEitherPendingWord() {
        assertTrue(FrozenRW.pendingKillInStatus(
                "Name:\tsleep\nState:\tD (disk sleep)\nSigPnd:\t0000000000000100\nShdPnd:\t0000000000000000"));
        assertTrue(FrozenRW.pendingKillInStatus("ShdPnd:\t0000000000000100"));
        assertFalse(FrozenRW.pendingKillInStatus(
                "SigPnd:\t0000000000000002\nShdPnd:\t0000000000000000"));
        assertFalse(FrozenRW.pendingKillInStatus("Name:\tx"));
        assertFalse(FrozenRW.pendingKillInStatus(null));
    }

    @Test
    public void cgroupProcsListingIsParsedAsPidsOnly() {
        assertEquals(java.util.List.of(12, 345), FrozenRW.parsePids("12\n345\n"));
        assertEquals(java.util.List.of(), FrozenRW.parsePids(""));
        assertEquals(java.util.List.of(), FrozenRW.parsePids(null));
        assertEquals(java.util.List.of(7), FrozenRW.parsePids("7\nnot-a-pid\n"));
    }

    @Test
    public void sharedSystemUidAllowsOnlyV2PathInAutomaticMode() {
        assertTrue(FrozenRW.supportsSystemSharedUidFreezeMethod(0));
        assertTrue(FrozenRW.supportsSystemSharedUidFreezeMethod(2));
        assertFalse(FrozenRW.supportsSystemSharedUidFreezeMethod(3));
        assertFalse(FrozenRW.supportsSystemSharedUidFreezeMethod(4));
    }

    @Test
    public void systemApplicationAllowsOnlyAutomaticOrV2Freezing() {
        assertTrue(FrozenRW.supportsSystemApplicationFreezeMethod(0));
        assertTrue(FrozenRW.supportsSystemApplicationFreezeMethod(1));
        assertTrue(FrozenRW.supportsSystemApplicationFreezeMethod(2));
        assertFalse(FrozenRW.supportsSystemApplicationFreezeMethod(3));
        assertFalse(FrozenRW.supportsSystemApplicationFreezeMethod(4));
    }
}
