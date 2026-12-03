package nep.timeline.cfreezer.hook.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * uids the freeze path currently holds frozen, used by the OOM adjuster to react to a promotion.
 *
 * <p>Kept as a standalone index rather than inside the adjuster hook: the freeze path updates it on
 * every ledger flip, the hook only reads it on every OOM recalculation, and neither should pull the
 * other's dependencies into a hot path or a unit-test harness.
 */
public final class FrozenUidIndex {
    private static final Owner UNVERIFIED_OWNER = new Owner(null, 0, null);
    private static final Map<Integer, Owner> FROZEN_UIDS = new ConcurrentHashMap<>();
    private static volatile Runnable onOwnerReleased;

    public enum WakeSource {
        AMS, AMS_SKIPPED, AMS_LEGACY_VISIBILITY_SKIPPED, AMS_LEGACY_ACTIVITY_SKIPPED, AMS_LEGACY_IDLE_SKIPPED,
        ACTIVITY_SKIPPED,
        GREEZE_UID, GREEZE_BATCH, GREEZE_ASYNC, GREEZE_DISPATCH,
        GREEZE_BROADCAST_POLICY, GREEZE_SERVICE
    }
    private static final WakeSource[] WAKE_SOURCES = WakeSource.values();

    private record Owner(String packageName, int generation, AtomicReferenceArray<String> wakeSources) {
        boolean matches(String pkg, int epoch) {
            return generation == epoch && pkg.equals(packageName);
        }
    }

    private FrozenUidIndex() {
    }

    public static void mark(int uid) {
        if (uid > 0) {
            FROZEN_UIDS.put(uid, UNVERIFIED_OWNER);
        }
    }

    public static void markExclusiveOwner(int uid, String packageName, int generation) {
        if (uid > 0)
            FROZEN_UIDS.put(uid, new Owner(packageName, generation, new AtomicReferenceArray<>(WAKE_SOURCES.length)));
    }

    public static boolean matchesExclusiveOwner(int uid, String packageName, int generation) {
        Owner owner = FROZEN_UIDS.get(uid);
        return owner != null && owner.matches(packageName, generation);
    }

    public static String exclusivePackage(int uid) {
        Owner owner = FROZEN_UIDS.get(uid);
        return owner == null ? null : owner.packageName();
    }

    static int exclusiveGeneration(int uid) {
        Owner owner = FROZEN_UIDS.get(uid);
        return owner == null || owner.packageName() == null ? -1 : owner.generation();
    }

    /** Records one observation per path, scoped to the exact freeze that owns this UID. */
    public static String noteWake(int uid, String pkg, int generation, WakeSource source, String reason) {
        Owner owner = FROZEN_UIDS.get(uid);
        if (owner == null || owner.wakeSources() == null || (pkg != null && !owner.matches(pkg, generation))
                || owner.wakeSources().get(source.ordinal()) != null) return null;
        String detail = reason == null ? "未知" : reason.substring(0, Math.min(reason.length(), 160))
                .replace('\n', ' ').replace('\r', ' ');
        return owner.wakeSources().compareAndSet(source.ordinal(), null, detail)
                ? "wakeId=" + uid + "/" + owner.generation() + " 入口=" + source + " 原因=" + detail
                : null;
    }

    /** Read on the actual thaw path, before the owner is removed. Requests do not increment counters. */
    public static String wakeSummary(int uid, String pkg, int generation) {
        Owner owner = FROZEN_UIDS.get(uid);
        if (owner == null || owner.wakeSources() == null || !owner.matches(pkg, generation)) return "";
        java.util.StringJoiner result = new java.util.StringJoiner(", ");
        for (WakeSource source : WAKE_SOURCES) {
            String reason = owner.wakeSources().get(source.ordinal());
            if (reason != null) result.add(source + "(" + reason + ")");
        }
        return result.length() == 0 ? "" : " 相关入口=[" + result + "]";
    }

    public static void unmark(int uid) {
        if (uid <= 0 || FROZEN_UIDS.remove(uid) == null)
            return;
        notifyReleased();
    }

    public static boolean releaseExclusiveOwner(int uid, String pkg, int generation) {
        Owner owner = FROZEN_UIDS.get(uid);
        if (owner == null || !owner.matches(pkg, generation) || !FROZEN_UIDS.remove(uid, owner))
            return false;
        notifyReleased();
        return true;
    }

    private static void notifyReleased() {
        Runnable callback = onOwnerReleased;
        if (callback != null)
            callback.run();
    }

    public static void setOnOwnerReleased(Runnable callback) {
        onOwnerReleased = callback;
    }

    public static boolean contains(int uid) {
        return FROZEN_UIDS.containsKey(uid);
    }

    /** The OOM hook's cheapest guard: an empty index means the process is not ours. */
    public static boolean isEmpty() {
        return FROZEN_UIDS.isEmpty();
    }
}
