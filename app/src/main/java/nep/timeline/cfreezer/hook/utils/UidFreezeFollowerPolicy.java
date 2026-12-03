package nep.timeline.cfreezer.hook.utils;

/**
 * Decides what to record for a process that was frozen by a uid-scoped write it did not issue
 * itself.
 *
 * <p>A V2/UID (or V1) freeze writes one cgroup that covers every process of the uid. The core writes
 * it once, for the first process, and marks the rest of the uid's processes as verified without a
 * second write. Those followers still need the method that write used: the application list renders
 * each frozen application's tag from the recorded method, and a follower marked frozen with no
 * method showed up as frozen without a tag (observed on multi-process applications: 京东, 拼多多).
 *
 * <p>Extracted from the freeze loop so the rule -- never invent a method, always carry the one that
 * was actually verified -- is covered without an Android runtime.
 */
public final class UidFreezeFollowerPolicy {
    private UidFreezeFollowerPolicy() {
    }

    /**
     * @param uidScopedVerified whether a verified uid-scoped write is in effect for this uid
     * @param operationUid      the uid that write covered
     * @param followerUid       the uid of the process being recorded
     * @param verifiedMethod    the method of that verified write, possibly null
     * @return true when the follower must take its tag from [verifiedMethod] instead of writing
     */
    public static boolean shouldCarryVerifiedMethod(
            boolean uidScopedVerified,
            int operationUid,
            int followerUid,
            FrozenRW.Method verifiedMethod
    ) {
        return uidScopedVerified && operationUid == followerUid && verifiedMethod != null;
    }
}
