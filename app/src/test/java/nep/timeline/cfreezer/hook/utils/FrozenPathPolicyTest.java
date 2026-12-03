package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class FrozenPathPolicyTest {
    @Test
    public void v1MembershipThawPrefersTheOriginalGroupAndStaysOnItsHierarchy() {
        assertEquals(List.of("/dev/freezer", "/dev/freezer/thaw"),
                FrozenPathPolicy.v1ThawGroups(FrozenPathPolicy.V1_FROZEN_PROCS, "/"));
        assertEquals(List.of("/sys/fs/cgroup/freezer/background", "/sys/fs/cgroup/freezer/thaw",
                        "/sys/fs/cgroup/freezer"),
                FrozenPathPolicy.v1ThawGroups("/sys/fs/cgroup/freezer/frozen/cgroup.procs", "/background"));
        assertEquals(List.of("/dev/freezer/thaw", "/dev/freezer"),
                FrozenPathPolicy.v1ThawGroups(FrozenPathPolicy.V1_FROZEN_PROCS, "/../../acct"));
        assertEquals(List.of("/dev/freezer/thaw", "/dev/freezer"),
                FrozenPathPolicy.v1ThawGroups(FrozenPathPolicy.V1_FROZEN_PROCS, "/frozen/child"));
        String alternate = "/sys/fs/cgroup/freezer/frozen/cgroup.procs";
        assertEquals(List.of(alternate, FrozenPathPolicy.V1_FROZEN_PROCS),
                FrozenPathPolicy.v1MembershipPathsForRecovery(alternate));
    }

    @Test
    public void usesProcessPathByDefault() {
        assertEquals(
                "/sys/fs/cgroup/uid_10045/pid_1234/cgroup.freeze",
                FrozenPathPolicy.cgroupV2Path(10045, 1234, 0)
        );
    }

    @Test
    public void usesUidPathWhenPreferred() {
        assertEquals(
                "/sys/fs/cgroup/uid_10045/cgroup.freeze",
                FrozenPathPolicy.cgroupV2Path(10045, 1234, 1)
        );
    }

    @Test
    public void invalidPreferenceFallsBackToProcessPath() {
        assertEquals(
                "/sys/fs/cgroup/uid_10045/pid_1234/cgroup.freeze",
                FrozenPathPolicy.cgroupV2Path(10045, 1234, 9)
        );
    }

    @Test
    public void includesAndroid16AppCgroupCandidates() {
        List<String> paths = FrozenPathPolicy.cgroupV2Candidates(10045, 1234, FrozenPathPolicy.PREFER_UID_PATH);

        assertEquals("/sys/fs/cgroup/apps/uid_10045/cgroup.freeze", paths.get(0));
        assertTrue(paths.contains("/sys/fs/cgroup/apps/uid_10045/pid_1234/cgroup.freeze"));
        assertTrue(paths.contains("/sys/fs/cgroup/uid_10045/cgroup.freeze"));
    }

    @Test
    public void systemSharedUidV2CandidatesNeverIncludeUidFreezePath() {
        List<String> paths = FrozenPathPolicy.cgroupV2Candidates(1000, 1591, FrozenPathPolicy.PREFER_UID_PATH);

        assertFalse(paths.contains("/sys/fs/cgroup/apps/uid_1000/cgroup.freeze"));
        assertFalse(paths.contains("/sys/fs/cgroup/system/uid_1000/cgroup.freeze"));
        assertFalse(paths.contains("/sys/fs/cgroup/uid_1000/cgroup.freeze"));
        assertTrue(paths.contains("/sys/fs/cgroup/apps/uid_1000/pid_1591/cgroup.freeze"));
        assertTrue(paths.contains("/sys/fs/cgroup/system/uid_1000/pid_1591/cgroup.freeze"));
        assertTrue(paths.contains("/sys/fs/cgroup/uid_1000/pid_1591/cgroup.freeze"));
    }

    @Test
    public void derivesTheEventsFileBesideTheControlKnob() {
        assertEquals(
                "/sys/fs/cgroup/apps/uid_10045/cgroup.events",
                FrozenPathPolicy.cgroupEventsPath("/sys/fs/cgroup/apps/uid_10045/cgroup.freeze")
        );
    }

    @Test
    public void eventsPathIsNullSafe() {
        assertEquals(null, FrozenPathPolicy.cgroupEventsPath(null));
        assertEquals(null, FrozenPathPolicy.cgroupEventsPath("cgroup.freeze"));
    }

    @Test
    public void readsTheKernelsCompletionSignalFromEventsContent() {
        assertTrue(FrozenPathPolicy.reportsFrozen("populated 0\nfrozen 1\n"));
        assertFalse(FrozenPathPolicy.reportsFrozen("populated 1\nfrozen 0\n"));
        assertFalse(FrozenPathPolicy.reportsFrozen("frozen 10"));
        assertFalse(FrozenPathPolicy.reportsFrozen(null));
        assertFalse(FrozenPathPolicy.reportsFrozen(""));
    }
}
