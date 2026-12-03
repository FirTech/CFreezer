package nep.timeline.cfreezer.hook.utils;

import java.util.ArrayList;
import java.util.List;

public final class FrozenPathPolicy {
    public static final String CGROUP_V2 = "/sys/fs/cgroup";
    public static final int PREFER_PROCESS_PATH = 0;
    public static final int PREFER_UID_PATH = 1;

    private FrozenPathPolicy() {
    }

    public static String cgroupV2Path(int uid, int pid, int preferV2Mode) {
        if (preferV2Mode == PREFER_UID_PATH && !isSystemSharedUid(uid)) {
            return CGROUP_V2 + "/uid_" + uid + "/cgroup.freeze";
        }
        return CGROUP_V2 + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze";
    }

    public static List<String> cgroupV2Candidates(int uid, int pid, int preferV2Mode) {
        List<String> paths = new ArrayList<>();
        addCgroupV2Candidates(paths, CGROUP_V2 + "/apps", uid, pid, preferV2Mode);
        addCgroupV2Candidates(paths, CGROUP_V2 + "/system", uid, pid, preferV2Mode);
        addCgroupV2Candidates(paths, CGROUP_V2, uid, pid, preferV2Mode);
        return paths;
    }

    public static List<String> cgroupV1Candidates(int uid) {
        List<String> paths = new ArrayList<>();
        paths.add("/sys/fs/cgroup/freezer/uid_" + uid + "/freezer.state");
        paths.add("/dev/freezer/uid_" + uid + "/freezer.state");
        paths.add("/acct/uid_" + uid + "/freezer.state");
        return paths;
    }

    /**
     * Membership cgroups: OPPO/vivo kernels expose two pre-made cgroups and freeze by moving a pid
     * into the FROZEN one. There is no per-uid {@code freezer.state} to write on those devices, so
     * the state-file candidates above never exist and the old code reported "unsupported".
     */
    public static final String V1_FROZEN_PROCS = "/dev/freezer/frozen/cgroup.procs";
    public static final String V1_THAW_PROCS = "/dev/freezer/thaw/cgroup.procs";

    public static List<String> cgroupV1MembershipCandidates() {
        return List.of(V1_FROZEN_PROCS, "/sys/fs/cgroup/freezer/frozen/cgroup.procs");
    }

    /** True for a path that freezes by membership rather than by a per-cgroup freezer.state. */
    public static boolean isV1MembershipPath(String path) {
        return path != null && path.endsWith("/cgroup.procs") && path.contains("/freezer/");
    }

    static String v1MembershipRoot(String frozenProcs) {
        return frozenProcs.substring(0, frozenProcs.length() - "/frozen/cgroup.procs".length());
    }

    static List<String> v1MembershipPathsForRecovery(String preferred) {
        List<String> paths = new ArrayList<>(cgroupV1MembershipCandidates());
        if (paths.remove(preferred)) paths.add(0, preferred);
        return paths;
    }

    /** The cgroup a membership freeze moved the pid into; "/frozen" on the devices seen so far. */
    public static boolean isFrozenMembership(String cgroupPath) {
        return cgroupPath != null && (cgroupPath.endsWith("/frozen") || cgroupPath.contains("/frozen/"));
    }

    /** Keep every fallback on the same freezer hierarchy as the recorded move. */
    static List<String> v1ThawGroups(String frozenProcs, String originalGroup) {
        if (!cgroupV1MembershipCandidates().contains(frozenProcs)) return List.of();
        String root = v1MembershipRoot(frozenProcs);
        List<String> groups = new ArrayList<>(3);
        if (originalGroup != null && originalGroup.startsWith("/") && !isFrozenMembership(originalGroup)
                && !originalGroup.contains("//") && !originalGroup.endsWith("/..") && !originalGroup.contains("/../")
                && !originalGroup.endsWith("/.") && !originalGroup.contains("/./")) {
            addUnique(groups, "/".equals(originalGroup) ? root : root + originalGroup);
        }
        addUnique(groups, root + "/thaw");
        addUnique(groups, root);
        return groups;
    }

    private static void addCgroupV2Candidates(List<String> paths, String root, int uid, int pid, int preferV2Mode) {
        String uidPath = root + "/uid_" + uid + "/cgroup.freeze";
        String processPath = root + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze";
        if (isSystemSharedUid(uid)) {
            addUnique(paths, processPath);
            return;
        }
        if (preferV2Mode == PREFER_UID_PATH) {
            addUnique(paths, uidPath);
            addUnique(paths, processPath);
            return;
        }
        addUnique(paths, processPath);
        addUnique(paths, uidPath);
    }

    private static void addUnique(List<String> paths, String path) {
        if (!paths.contains(path)) {
            paths.add(path);
        }
    }

    public static boolean isSystemSharedUid(int uid) {
        return uid > 0 && uid < android.os.Process.FIRST_APPLICATION_UID;
    }

    /**
     * The {@code cgroup.events} file of the cgroup whose control knob is {@code freezePath}.
     *
     * <p>Needed because {@code cgroup.freeze} is the request and {@code cgroup.events} is the truth:
     * its {@code frozen 1} line appears only once every task really stopped. Reading the knob and
     * calling it "frozen" is reading our own intent back, which is exactly the mistake the ledger
     * makes.
     */
    public static String cgroupEventsPath(String freezePath) {
        if (freezePath == null) {
            return null;
        }
        int slash = freezePath.lastIndexOf('/');
        return slash <= 0 ? null : freezePath.substring(0, slash) + "/cgroup.events";
    }

    /** True when a {@code cgroup.events} body says the cgroup is frozen ({@code frozen 1}). */
    public static boolean reportsFrozen(String eventsContent) {
        return Boolean.TRUE.equals(frozenEventState(eventsContent));
    }

    /** Null means that this kernel did not provide an effective state. */
    public static Boolean frozenEventState(String eventsContent) {
        if (eventsContent == null) return null;
        for (String line : eventsContent.split("\n")) {
            String value = line.trim();
            if ("frozen 1".equals(value)) return true;
            if ("frozen 0".equals(value)) return false;
        }
        return null;
    }
}
