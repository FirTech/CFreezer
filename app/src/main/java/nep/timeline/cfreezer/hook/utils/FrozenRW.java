package nep.timeline.cfreezer.hook.utils;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.shared.util.FreezeCompletionPolicy;
import nep.timeline.cfreezer.shared.util.FreezeStopPolicy;

public class FrozenRW {
    private static final int FREEZE_METHOD_AUTO = 0;
    private static final int FREEZE_METHOD_API = 1;
    private static final int FREEZE_METHOD_V2 = 2;
    private static final int FREEZE_METHOD_V1 = 3;
    private static final int FREEZE_METHOD_SIGSTOP = 4;
    private static final int FREEZE_METHOD_SIGTSTP = 5;
    private static final int V2_RETRY_EVENT_TIMEOUT_MS = 180;
    public static final String cgroupV2 = FrozenPathPolicy.CGROUP_V2;
    private record V1Move(long startTime, String frozenProcs, String originalGroup) {}
    private static final ConcurrentHashMap<Integer, V1Move> V1_MOVES = new ConcurrentHashMap<>();
    private static final Object[] V2_THAW_LOCKS = new Object[32];

    static {
        java.util.Arrays.setAll(V2_THAW_LOCKS, index -> new Object());
    }

    enum V2ThawWrite {
        CLEARED, ALREADY_CLEAR, WRITTEN_UNOBSERVED, FAILED
    }

    public enum Method {
        V2,
        V1,
        SIGSTOP,
        UNVERIFIABLE
    }

    public static boolean frozen(int uid, int pid) {
        return freezeAndVerify(uid, pid).verified();
    }

    public static FreezeVerificationResult freezeAndVerify(int uid, int pid) {
        return freezeAndVerify(uid, pid, false);
    }

    public static FreezeVerificationResult freezeAndVerify(int uid, int pid, boolean systemApplication) {
        if (systemApplication || FrozenPathPolicy.isSystemSharedUid(uid)) {
            return freezeSystemApplicationAndVerify(uid, pid);
        }

        return switch (freezeMethod()) {
            case FREEZE_METHOD_V2 -> freezeAndVerify(writeV2(uid, pid, preferV2Mode()));
            case FREEZE_METHOD_V1 -> freezeAndVerify(writeV1(uid, pid));
            case FREEZE_METHOD_SIGSTOP -> freezeAndVerify(sendStop(pid));
            default -> freezeAutoAndVerify(uid, pid);
        };
    }

    /** A V2 verification retry must not fall through to another freezer backend. */
    public static FreezeVerificationResult freezeV2AndVerify(int uid, int pid, boolean systemApplication) {
        if (!supportsSystemApplicationFreezeMethod(freezeMethod()))
            return FreezeVerificationResult.unverifiable(Method.V2).withWriteSucceeded(false);
        int preference = systemApplication || FrozenPathPolicy.isSystemSharedUid(uid)
                ? FrozenPathPolicy.PREFER_PROCESS_PATH : preferV2Mode();
        return freezeAndVerify(writeV2(uid, pid, preference), true);
    }

    public static boolean thaw(int uid, int pid) {
        return thawAll(uid, pid);
    }

    /** Thaw the mechanism that verified the freeze; use the broad legacy fallback only if unknown. */
    public static boolean thaw(int uid, int pid, Method method, String path) {
        if (method == null) {
            return thawAll(uid, pid);
        }
        if (method == Method.V2) {
            return path != null
                    ? writeV2Thaw(path) != V2ThawWrite.FAILED
                    : thawV2(uid, pid);
        }
        if (method == Method.V1) {
            if (FrozenPathPolicy.isV1MembershipPath(path)) {
                return thawV1Membership(pid, path);
            }
            return path != null
                    ? RWUtils.writeValue(path, "THAWED", false)
                    : thawV1(uid);
        }
        if (method == Method.SIGSTOP) {
            return sendSignal(pid, OsConstants.SIGCONT);
        }
        return thawAll(uid, pid);
    }

    public static boolean isUidScoped(Method method, String path) {
        if (method == Method.V1) {
            // Membership V1 moves one pid at a time, so it does not cover the uid's other processes.
            return !FrozenPathPolicy.isV1MembershipPath(path);
        }
        return method == Method.V2 && path != null && path.contains("/uid_") && !path.contains("/pid_");
    }

    public static boolean isActuallyFrozen(int uid, int pid) {
        return observeFrozen(uid, pid).frozen();
    }

    /** A missing or unreadable kernel state never proves that a live process was released. */
    public static boolean isRecordedThawConfirmed(int uid, int pid, Method method, String path) {
        if (method == Method.V2 && path != null) {
            return "0".equals(RWUtils.readFirstLine(path)) && !isV2CgroupFrozen(path);
        }
        if (method == Method.V1 && path != null) {
            if (FrozenPathPolicy.isV1MembershipPath(path)) {
                String group = readProcessFreezerGroup(pid);
                return group != null && !FrozenPathPolicy.isFrozenMembership(group);
            }
            return "THAWED".equals(RWUtils.readFirstLine(path));
        }
        String state = readProcessState(pid);
        if (state == null || (!state.startsWith("State:") && !state.contains("\nState:")))
            return false;
        if (method == Method.SIGSTOP)
            return !isStopped(state);
        return !isStopped(state) && !isActuallyFrozen(uid, pid);
    }

    /**
     * True when a uid-scoped cgroup still holds a freeze.
     *
     * <p>The uid cgroup outlives the process records that created the freeze: when the last tracked
     * process dies the record is reset, the ledger forgets the freeze, and the next start of the
     * application happens inside a cgroup that is still frozen -- a white screen that a force stop
     * cannot clear, because the freeze is not a process state. Only uid-scoped paths are read here;
     * a per-process freeze of a dead pid is irrelevant.
     */
    public static boolean isUidScopeFrozen(int uid) {
        if (uid <= 0) {
            return false;
        }
        for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, 0, preferV2Mode())) {
            if (path.contains("/pid_")) {
                continue;
            }
            if (isV2CgroupFrozen(path)) {
                return true;
            }
        }
        for (String path : FrozenPathPolicy.cgroupV1Candidates(uid)) {
            if ("FROZEN".equals(RWUtils.readFirstLine(path))) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a cgroup v2 node holds a freeze, using the kernel's own completion signal first.
     *
     * <p>{@code cgroup.events} line {@code frozen 1} appears once every task stopped; the control
     * knob {@code cgroup.freeze} only mirrors the last write. The knob is kept as a fallback so a
     * kernel without the events file still answers, and so a freeze that is still in flight counts
     * as frozen -- the fail-open direction for every caller of this method.
     */
    public static boolean isV2CgroupFrozen(String freezePath) {
        String eventsPath = FrozenPathPolicy.cgroupEventsPath(freezePath);
        if (eventsPath != null
                && FrozenPathPolicy.reportsFrozen(RWUtils.readFirstLine(eventsPath))) {
            return true;
        }
        return "1".equals(RWUtils.readFirstLine(freezePath));
    }

    /** Clears a uid-scoped freeze without needing a live pid; see {@link #isUidScopeFrozen(int)}. */
    public static boolean thawUidScope(int uid) {
        return thawUidScope(uid, false);
    }

    /** Reports whether this operation cleared a V2 freeze request or wrote a V1 thaw. */
    public static boolean thawUidScopeForObservation(int uid) {
        return thawUidScope(uid, true);
    }

    private static boolean thawUidScope(int uid, boolean trackWrite) {
        if (uid <= 0) {
            return false;
        }
        boolean success = false;
        for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, 0, preferV2Mode())) {
            if (path.contains("/pid_")) {
                continue;
            }
            var outcome = writeV2Thaw(path);
            success |= trackWrite ? outcome == V2ThawWrite.CLEARED : outcome != V2ThawWrite.FAILED;
        }
        success |= thawV1(uid);
        return success;
    }

    /**
     * The cgroup actually holding a frozen process, or {@code null} when it is not frozen by one.
     *
     * <p>Needed because a freeze can exist without the core having a verification result for it: the
     * tracked {@code ProcessRecord} is recreated when a process is replaced (the manual freeze/thaw
     * path rebuilds the application's process set), which loses the recorded method while the
     * cgroup stays frozen. Re-deriving the method from the live cgroup keeps the recorded state
     * truthful; the UI renders the freeze tag from that method.
     */
    public static ObservedFrozen observeFrozen(int uid, int pid) {
        return resolveFrozen(uid, pid, RWUtils::readFirstLine, FrozenRW::readProcessState);
    }

    /**
     * The same resolution against injected readers. The cgroup files and {@code /proc/<pid>/status}
     * are not available in a JVM test, so the decision is what the test pins.
     */
    static ObservedFrozen resolveFrozen(
            int uid,
            int pid,
            Function<String, String> pathReader,
            IntFunction<String> processStateReader
    ) {
        for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, pid, preferV2Mode())) {
            String eventsPath = FrozenPathPolicy.cgroupEventsPath(path);
            if (eventsPath != null
                    && FrozenPathPolicy.reportsFrozen(pathReader.apply(eventsPath)))
                return new ObservedFrozen(Method.V2, path);
        }
        // Membership V1 leaves no per-uid state file behind: the pid's own cgroup says it.
        if (FrozenPathPolicy.isFrozenMembership(freezerGroupOf(pathReader.apply("/proc/" + pid + "/cgroup")))) {
            return new ObservedFrozen(Method.V1, FrozenPathPolicy.V1_FROZEN_PROCS);
        }
        for (String path : FrozenPathPolicy.cgroupV1Candidates(uid)) {
            if ("FROZEN".equals(pathReader.apply(path)))
                return new ObservedFrozen(Method.V1, path);
        }
        if (isStopped(processStateReader.apply(pid))) {
            return new ObservedFrozen(Method.SIGSTOP, "/proc/" + pid + "/status");
        }
        return new ObservedFrozen(null, null);
    }

    /** The method and path that were observed to hold a process frozen. */
    public static final class ObservedFrozen {
        private final Method method;
        private final String path;

        ObservedFrozen(Method method, String path) {
            this.method = method;
            this.path = path;
        }

        public boolean frozen() {
            return method != null;
        }

        public Method method() {
            return method;
        }

        public String path() {
            return path;
        }
    }

    public static FreezeVerificationResult verifyForMethod(
            Method method,
            int uid,
            int pid,
            Function<String, String> pathReader,
            IntFunction<String> processStateReader
    ) {
        if (method == Method.V2) {
            for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, pid, preferV2Mode())) {
                String eventsPath = FrozenPathPolicy.cgroupEventsPath(path);
                if (eventsPath != null && FrozenPathPolicy.reportsFrozen(pathReader.apply(eventsPath)))
                    return FreezeVerificationResult.verified(method, path);
            }
            return FreezeVerificationResult.notFrozen(method, null);
        }
        if (method == Method.V1) {
            if (FrozenPathPolicy.isFrozenMembership(
                    freezerGroupOf(pathReader.apply("/proc/" + pid + "/cgroup")))) {
                return FreezeVerificationResult.verified(method, FrozenPathPolicy.V1_FROZEN_PROCS);
            }
            for (String path : FrozenPathPolicy.cgroupV1Candidates(uid)) {
                if ("FROZEN".equals(pathReader.apply(path)))
                    return FreezeVerificationResult.verified(method, path);
            }
            return FreezeVerificationResult.notFrozen(method, null);
        }
        if (method == Method.SIGSTOP) {
            return isStopped(processStateReader.apply(pid))
                    ? FreezeVerificationResult.verified(method, "/proc/" + pid + "/status")
                    : FreezeVerificationResult.notFrozen(method, "/proc/" + pid + "/status");
        }
        return FreezeVerificationResult.unverifiable(method);
    }

    private static FreezeVerificationResult freezeAutoAndVerify(int uid, int pid) {
        FreezeVerificationResult result = freezeAndVerify(writeV2(uid, pid, preferV2Mode()));
        if (result.writeSucceeded())
            return result;

        result = freezeAndVerify(writeV1(uid, pid));
        if (result.writeSucceeded())
            return result;

        return freezeAndVerify(sendStop(pid));
    }

    private static FreezeVerificationResult freezeAndVerify(Operation operation) {
        return freezeAndVerify(operation, false);
    }

    private static FreezeVerificationResult freezeAndVerify(Operation operation, boolean verificationRetry) {
        if (!operation.writeSucceeded)
            return FreezeVerificationResult.unverifiable(operation.method).withWriteSucceeded(false);
        FreezeVerificationResult result = verifyOperation(operation, verificationRetry).withWriteSucceeded(true);
        if (!result.verified() && operation.method == Method.V1) {
            boolean cancelled = thaw(0, operation.pid, operation.method, operation.path);
            Log.w("V1 冻结未确认 -> pid=" + operation.pid + " 撤销请求=" + cancelled);
        }
        return result;
    }

    private static FreezeVerificationResult verifyOperation(Operation operation, boolean verificationRetry) {
        if (operation.method == Method.V2) {
            // cgroup.freeze is the request, cgroup.events' "frozen 1" is the completion. Reading the
            // knob immediately after the write reported success while the tasks were still running.
            String eventsPath = FrozenPathPolicy.cgroupEventsPath(operation.path);
            if (FreezeCompletionPolicy.awaitFrozen(() ->
                    FrozenPathPolicy.reportsFrozen(RWUtils.readFirstLine(eventsPath)))) {
                return FreezeVerificationResult.verified(Method.V2, operation.path);
            }
            // Cancel our exact request even if the event never became readable. Never stack
            // another backend on an unconfirmed write or publish it in the AMS ledger.
            Boolean state = FrozenPathPolicy.frozenEventState(RWUtils.readFirstLine(eventsPath));
            if (Boolean.TRUE.equals(state))
                return FreezeVerificationResult.verified(Method.V2, operation.path);
            String requested = RWUtils.readFirstLine(operation.path);
            if (verificationRetry && Boolean.FALSE.equals(state) && "1".equals(requested)) {
                long started = SystemClock.elapsedRealtime();
                state = awaitV2RetryEvent(eventsPath);
                Log.i("V2 重试等待内核事件 -> pid=" + operation.pid + " events=" + state
                        + " cost=" + (SystemClock.elapsedRealtime() - started) + "ms");
                if (Boolean.TRUE.equals(state))
                    return FreezeVerificationResult.verified(Method.V2, operation.path);
                requested = RWUtils.readFirstLine(operation.path);
            }
            boolean cancelled = RWUtils.writeFrozen(operation.path, 0, false);
            Log.w("V2 冻结未确认 -> pid=" + operation.pid + " path=" + operation.path
                    + " events=" + state + " 冻结请求读回=" + requested + " 撤销请求=" + cancelled);
            FreezeVerificationResult.Status status = state == null
                    ? FreezeVerificationResult.Status.UNVERIFIABLE : FreezeVerificationResult.Status.NOT_FROZEN;
            return new FreezeVerificationResult(Method.V2,
                    cancelled ? status : FreezeVerificationResult.Status.CANCEL_FAILED, true, operation.path);
        }
        if (operation.method == Method.V1) {
            if (FrozenPathPolicy.isV1MembershipPath(operation.path)) {
                // The write only queues the move; read the pid's own cgroup to see where it landed.
                return FrozenPathPolicy.isFrozenMembership(readProcessFreezerGroup(operation.pid))
                        ? FreezeVerificationResult.verified(Method.V1, operation.path)
                        : FreezeVerificationResult.notFrozen(Method.V1, operation.path);
            }
            return "FROZEN".equals(RWUtils.readFirstLine(operation.path))
                    ? FreezeVerificationResult.verified(Method.V1, operation.path)
                    : FreezeVerificationResult.notFrozen(Method.V1, operation.path);
        }
        if (operation.method == Method.SIGSTOP) {
            String path = "/proc/" + operation.pid + "/status";
            // kill() only queues the signal. Reading the state once made a successfully stopped
            // process look unfrozen when the read won the race, which then triggered a rollback that
            // skipped it (see FreezeStopPolicy).
            return FreezeStopPolicy.awaitStopped(() -> isStopped(readProcessState(operation.pid)))
                    ? FreezeVerificationResult.verified(Method.SIGSTOP, path)
                    : FreezeVerificationResult.notFrozen(Method.SIGSTOP, path);
        }
        return FreezeVerificationResult.unverifiable(Method.UNVERIFIABLE);
    }

    private static Boolean awaitV2RetryEvent(String eventsPath) {
        // Runs only in the existing freeze worker's single retry. Read the same descriptor
        // before and after the notification so a transition before the wait is also observed.
        try (FileInputStream events = new FileInputStream(eventsPath)) {
            byte[] buffer = new byte[256];
            Boolean state = readV2Event(events, buffer);
            if (!Boolean.FALSE.equals(state)) return state;

            StructPollfd notification = new StructPollfd();
            notification.fd = events.getFD();
            notification.events = (short) OsConstants.POLLPRI;
            Os.poll(new StructPollfd[]{notification}, V2_RETRY_EVENT_TIMEOUT_MS);
            Os.lseek(notification.fd, 0, OsConstants.SEEK_SET);
            return readV2Event(events, buffer);
        } catch (IOException | ErrnoException | SecurityException unavailable) {
            return FrozenPathPolicy.frozenEventState(RWUtils.readFirstLine(eventsPath));
        }
    }

    private static Boolean readV2Event(FileInputStream events, byte[] buffer) throws IOException {
        int count = events.read(buffer);
        return count <= 0 ? null
                : FrozenPathPolicy.frozenEventState(new String(buffer, 0, count, StandardCharsets.UTF_8));
    }

    private static FreezeVerificationResult freezeSystemApplicationAndVerify(int uid, int pid) {
        int method = freezeMethod();
        if (supportsSystemApplicationFreezeMethod(method)) {
            return freezeAndVerify(writeV2(uid, pid, FrozenPathPolicy.PREFER_PROCESS_PATH));
        }
        // Signal/V1 freezing system services can block unrelated framework Binder work.
        return FreezeVerificationResult.unverifiable(Method.UNVERIFIABLE).withWriteSucceeded(false);
    }

    static boolean supportsSystemSharedUidFreezeMethod(int method) {
        return supportsSystemApplicationFreezeMethod(method);
    }

    static boolean supportsSystemApplicationFreezeMethod(int method) {
        if (method == FREEZE_METHOD_API || method == FREEZE_METHOD_SIGTSTP) {
            method = FREEZE_METHOD_AUTO;
        }
        return method == FREEZE_METHOD_AUTO || method == FREEZE_METHOD_V2;
    }

    public static boolean isSystemApplicationFreezeSupported() {
        return supportsSystemApplicationFreezeMethod(freezeMethod());
    }

    /** A white-listed process can only remain thawed when the selected method is process-scoped. */
    public static boolean supportsProcessScopedWhiteList() {
        int method = freezeMethod();
        return method == FREEZE_METHOD_SIGSTOP
                || (method == FREEZE_METHOD_V2 && preferV2Mode() == FrozenPathPolicy.PREFER_PROCESS_PATH);
    }

    /** V1 and explicitly selected V2/UID operate on a cgroup shared by all app processes. */
    public static boolean usesUidScopedFreeze() {
        return freezeMethod() == FREEZE_METHOD_V1
                || (freezeMethod() == FREEZE_METHOD_V2
                && preferV2Mode() == FrozenPathPolicy.PREFER_UID_PATH);
    }

    /** True when the user selected the cgroup v1 freezer. */
    public static boolean isV1Selected() {
        return freezeMethod() == FREEZE_METHOD_V1;
    }

    /**
     * The pids currently held by the membership freeze cgroup.
     *
     * <p>Used by the sweeper that releases processes the kernel killed while they were frozen.
     */
    public static List<Integer> membershipFrozenPids() {
        return parsePids(RWUtils.readFirstLine(FrozenPathPolicy.V1_FROZEN_PROCS));
    }

    /** Parses a {@code cgroup.procs} listing; anything that is not a pid is ignored. */
    static List<Integer> parsePids(String content) {
        List<Integer> pids = new ArrayList<>();
        if (content == null) {
            return pids;
        }
        for (String line : content.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                pids.add(Integer.parseInt(trimmed));
            } catch (NumberFormatException ignored) {
                // A cgroup file can only contain pids; anything else means the read raced a write.
            }
        }
        return pids;
    }

    /** Moves one pid out of the membership freeze cgroup; used by the kill sweeper. */
    public static boolean thawMembershipPid(int pid) {
        return thawV1Membership(pid, null);
    }

    public static void forgetV1Move(int pid, long startTime) {
        V1Move move = V1_MOVES.get(pid);
        if (move != null && move.startTime() == startTime)
            V1_MOVES.remove(pid, move);
    }

    /**
     * Whether SIGKILL is already queued for this process.
     *
     * <p>cgroup v1 will not let a frozen task die: the signal sits in the pending set until someone
     * thaws the cgroup. That is what makes a "killed" frozen application keep its memory — lmkd
     * kills, the process does not exit, and the memory is never reclaimed.
     */
    public static boolean killPending(int pid) {
        if (pid <= 0) {
            return false;
        }
        String[] threads = new java.io.File("/proc/" + pid + "/task").list();
        if (threads != null) {
            for (String thread : threads) {
                if (pendingKillInStatus(RWUtils.readFirstLine("/proc/" + pid + "/task/" + thread + "/status"))) {
                    return true;
                }
            }
        }
        return pendingKillInStatus(RWUtils.readFirstLine("/proc/" + pid + "/status"));
    }

    /** SIGKILL is signal 9, so its bit in SigPnd/ShdPnd is 1 << 8. */
    private static final long SIGKILL_MASK = 1L << 8;

    static boolean pendingKillInStatus(String status) {
        if (status == null) {
            return false;
        }
        for (String line : status.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("SigPnd:") && !trimmed.startsWith("ShdPnd:")) {
                continue;
            }
            String hex = trimmed.substring(trimmed.indexOf(':') + 1).trim();
            try {
                if ((Long.parseUnsignedLong(hex, 16) & SIGKILL_MASK) != 0) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return false;
    }

    private static Operation writeV2(int uid, int pid, int preferV2Mode) {
        for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, pid, preferV2Mode)) {
            if (FrozenPathPolicy.frozenEventState(RWUtils.readFirstLine(FrozenPathPolicy.cgroupEventsPath(path))) != null
                    && RWUtils.writeFrozen(path, 1, false))
                return new Operation(Method.V2, true, path, pid);
        }
        return new Operation(Method.V2, false, null, pid);
    }

    private static Operation writeV1(int uid, int pid) {
        // Membership first: OPPO/vivo kernels freeze by moving the pid into the FROZEN cgroup and
        // expose no per-uid freezer.state at all. Writing the state file is kept as a fallback for
        // kernels that do expose it.
        if (pid > 0) {
            if (!processAlive(pid)) {
                return new Operation(Method.V1, false, null, pid);
            }
            long startTime = ProcessIdentity.startTime(pid);
            String group = readProcessFreezerGroup(pid);
            if (startTime != ProcessIdentity.UNKNOWN && group != null && !FrozenPathPolicy.isFrozenMembership(group)) {
                for (String path : FrozenPathPolicy.cgroupV1MembershipCandidates()) {
                    if (!ProcessIdentity.matches(pid, startTime)) return new Operation(Method.V1, false, null, pid);
                    V1Move move = new V1Move(startTime, path, group);
                    V1_MOVES.put(pid, move);
                    if (RWUtils.writeValue(path, Integer.toString(pid), false))
                        return new Operation(Method.V1, true, path, pid);
                    V1_MOVES.remove(pid, move);
                }
            }
        }
        for (String path : FrozenPathPolicy.cgroupV1Candidates(uid)) {
            if (RWUtils.writeValue(path, "FROZEN", false))
                return new Operation(Method.V1, true, path, pid);
        }
        return new Operation(Method.V1, false, null, pid);
    }

    /**
     * Moves a pid back into the thawed cgroup; the counterpart of a membership freeze.
     *
     * <p>A process that died while frozen needs no thaw: the kernel removed it from the frozen
     * cgroup the moment it exited, so {@code cgroup.procs} never lists a dead pid. The early return
     * also keeps a recycled pid out of the write — the death hook still asks for a thaw, and by then
     * the number may already belong to an unrelated process.
     */
    private static boolean thawV1Membership(int pid, String recordedPath) {
        if (pid <= 0) return false;
        V1Move move = V1_MOVES.get(pid);
        long startTime = ProcessIdentity.startTime(pid);
        if (move != null && startTime != move.startTime()) {
            if (startTime != ProcessIdentity.UNKNOWN || !processAlive(pid)) V1_MOVES.remove(pid, move);
            return !processAlive(pid);
        }
        if (startTime == ProcessIdentity.UNKNOWN) return !processAlive(pid);
        String group = readProcessFreezerGroup(pid);
        if (group == null) return !processAlive(pid);
        if (!FrozenPathPolicy.isFrozenMembership(group)) {
            forgetV1Move(pid, startTime);
            return true;
        }
        // Reconstructed records only have the conventional path. Probe the other mount alias
        // when no move was recorded, while always checking the real process membership.
        List<String> paths = move != null ? List.of(move.frozenProcs())
                : FrozenPathPolicy.v1MembershipPathsForRecovery(recordedPath);
        for (String path : paths) {
            String hierarchy = FrozenPathPolicy.v1MembershipRoot(path);
            List<String> candidates = FrozenPathPolicy.v1ThawGroups(path, move == null ? null : move.originalGroup());
            for (String destination : candidates) {
                String state = RWUtils.readFirstLine(destination + "/freezer.state");
                // The controller root on some kernels (including AOSP R) has no freezer.state.
                if (!"THAWED".equals(state) && !(state == null && hierarchy.equals(destination))) continue;
                if (!ProcessIdentity.matches(pid, startTime)) return !processAlive(pid);
                if (!RWUtils.writeValue(destination + "/cgroup.procs", Integer.toString(pid), false)) continue;
                group = readProcessFreezerGroup(pid);
                if (group != null && !FrozenPathPolicy.isFrozenMembership(group)) {
                    forgetV1Move(pid, startTime);
                    return true;
                }
                if (group == null) return !processAlive(pid);
            }
        }
        Log.w("V1 解冻未确认 -> pid=" + pid + " freezer=" + group);
        return false;
    }

    private static boolean processAlive(int pid) {
        return pid > 0 && new java.io.File("/proc/" + pid).exists();
    }

    private static Operation sendStop(int pid) {
        return new Operation(Method.SIGSTOP, sendSignal(pid, OsConstants.SIGSTOP), null, pid);
    }

    /**
     * Resumes a process whose SIGSTOP may already be queued.
     *
     * <p>Used by the rollback for processes that were never counted as verified: the signal can
     * still land after the failed verification, and nothing else would ever send SIGCONT.
     */
    public static boolean resumeStopped(int pid) {
        return sendSignal(pid, OsConstants.SIGCONT);
    }

    private static boolean thawAll(int uid, int pid) {
        return thawV2(uid, pid) | thawV1Membership(pid, null) | thawV1(uid)
                | sendSignal(pid, OsConstants.SIGCONT);
    }

    private static boolean thawV2(int uid, int pid) {
        boolean success = false;
        for (String path : FrozenPathPolicy.cgroupV2Candidates(uid, pid, preferV2Mode())) {
            success |= writeV2Thaw(path) != V2ThawWrite.FAILED;
        }
        return success;
    }

    /** Attributes a release only when this call cleared an observed V2 freeze request. */
    public static boolean thawV2ForObservation(String path) {
        return writeV2Thaw(path) == V2ThawWrite.CLEARED;
    }

    private static V2ThawWrite writeV2Thaw(String path) {
        return writeV2Thaw(path, RWUtils::readFirstLine, name -> RWUtils.writeFrozen(name, 0, false));
    }

    static V2ThawWrite writeV2Thaw(String path, Function<String, String> reader, Predicate<String> writer) {
        // Only cgroup I/O is serialized here. No AMS, callbacks, or completion waits under this lock.
        Object lock = V2_THAW_LOCKS[path.hashCode() & (V2_THAW_LOCKS.length - 1)];
        synchronized (lock) {
            String requestedState = reader.apply(path);
            if ("0".equals(requestedState))
                return V2ThawWrite.ALREADY_CLEAR;
            if (!writer.test(path))
                return V2ThawWrite.FAILED;
            return "1".equals(requestedState) ? V2ThawWrite.CLEARED : V2ThawWrite.WRITTEN_UNOBSERVED;
        }
    }

    private static boolean thawV1(int uid) {
        boolean success = false;
        for (String path : FrozenPathPolicy.cgroupV1Candidates(uid)) {
            success |= RWUtils.writeValue(path, "THAWED", false);
        }
        return success;
    }

    private static boolean sendSignal(int pid, int signal) {
        try {
            android.os.Process.sendSignal(pid, signal);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readProcessState(int pid) {
        return RWUtils.readFirstLine("/proc/" + pid + "/status");
    }

    /** The pid's current cgroup inside the freezer hierarchy, e.g. {@code /frozen}. */
    private static String readProcessFreezerGroup(int pid) {
        return freezerGroupOf(RWUtils.readFirstLine("/proc/" + pid + "/cgroup"));
    }

    /**
     * Picks the freezer line out of {@code /proc/<pid>/cgroup}.
     *
     * <p>The file mixes every hierarchy ({@code 4:memory:/apps/uid_…}), and the controller number
     * differs between kernels, so the line is identified by its controller name.
     */
    static String freezerGroupOf(String cgroupFile) {
        if (cgroupFile == null) {
            return null;
        }
        for (String line : cgroupFile.split("\\n")) {
            String[] parts = line.split(":", 3);
            if (parts.length == 3 && "freezer".equals(parts[1].trim())) {
                return parts[2].trim();
            }
        }
        return null;
    }

    private static boolean isStopped(String state) {
        if (state == null)
            return false;
        if ("T".equals(state) || "t".equals(state))
            return true;
        for (String line : state.split("\\n")) {
            if (line.startsWith("State:")) {
                String[] parts = line.trim().split("\\s+");
                return parts.length > 1 && ("T".equals(parts[1]) || "t".equals(parts[1]));
            }
        }
        return false;
    }

    private static int freezeMethod() {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null)
            return FREEZE_METHOD_AUTO;
        int method = settings.freezeMethod;
        if (method == FREEZE_METHOD_API || method == FREEZE_METHOD_SIGTSTP)
            return FREEZE_METHOD_AUTO;
        if (method >= FREEZE_METHOD_AUTO && method <= FREEZE_METHOD_SIGSTOP)
            return method;
        return FREEZE_METHOD_AUTO;
    }

    private static int preferV2Mode() {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null)
            return FrozenPathPolicy.PREFER_PROCESS_PATH;
        return settings.preferV2Mode == FrozenPathPolicy.PREFER_UID_PATH
                ? FrozenPathPolicy.PREFER_UID_PATH
                : FrozenPathPolicy.PREFER_PROCESS_PATH;
    }

    private static final class Operation {
        private final Method method;
        private final boolean writeSucceeded;
        private final String path;
        private final int pid;

        private Operation(Method method, boolean writeSucceeded, String path, int pid) {
            this.method = method;
            this.writeSucceeded = writeSucceeded;
            this.path = path;
            this.pid = pid;
        }
    }
}
