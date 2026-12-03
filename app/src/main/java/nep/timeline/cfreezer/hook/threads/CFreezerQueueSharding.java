package nep.timeline.cfreezer.hook.threads;

/**
 * Routes freezer operations to a small set of worker queues.
 *
 * <p>The single Freezer queue serialized every application's freeze/thaw/verify work together:
 * one long multi-process freeze (WeChat: 5 settled PIDs) delayed an unrelated app's thaw by the
 * whole operation. The reference implementation avoids that by locking per application and
 * running on the caller's thread; this module keeps all cgroup I/O off system-server callers,
 * so the equivalent is a fixed set of queues -- messages route by UID, which keeps every
 * operation of one application on exactly one queue (ordering, cancellation and dedup all
 * stay correct) while distinct applications proceed in parallel.
 */
public final class CFreezerQueueSharding {
    /** Bounded so the thread budget stays small; enough to decouple typical app churn. */
    public static final int SHARD_COUNT = 4;

    private CFreezerQueueSharding() {
    }

    /** The queue index for one application's messages. Stable for a given UID. */
    public static int shardIndex(int uid) {
        return Math.floorMod(uid, SHARD_COUNT);
    }
}
