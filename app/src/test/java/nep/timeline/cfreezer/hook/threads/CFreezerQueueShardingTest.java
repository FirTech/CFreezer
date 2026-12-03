package nep.timeline.cfreezer.hook.threads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/**
 * The single Freezer queue serialized every application's freeze/thaw/verify work together: a
 * long multi-process freeze delayed an unrelated app's thaw for the whole operation. The
 * reference implementation avoids that by locking per application and running on the caller's
 * thread; this module keeps all cgroup I/O off system-server callers, so the equivalent is a
 * fixed set of queues routed by UID -- one application's messages always ride one queue.
 */
public class CFreezerQueueShardingTest {
    @Test
    public void routesOneUidToTheSameShardEveryTime() {
        for (int uid = 10000; uid < 10600; uid++) {
            int first = CFreezerQueueSharding.shardIndex(uid);
            assertEquals("a UID must always ride the same queue, or per-app ordering breaks",
                    first, CFreezerQueueSharding.shardIndex(uid));
        }
    }

    @Test
    public void spreadsNearbyUidsAcrossShards() {
        Set<Integer> shards = new HashSet<>();
        for (int uid = 10300; uid < 10300 + CFreezerQueueSharding.SHARD_COUNT; uid++) {
            shards.add(CFreezerQueueSharding.shardIndex(uid));
        }
        assertEquals("consecutive application UIDs must land on different queues, otherwise "
                        + "neighbouring apps still serialize",
                CFreezerQueueSharding.SHARD_COUNT, shards.size());
    }

    @Test
    public void handlesEveryIntegerSafely() {
        for (int uid : new int[]{0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            int index = CFreezerQueueSharding.shardIndex(uid);
            assertTrue("index in range for uid=" + uid,
                    index >= 0 && index < CFreezerQueueSharding.SHARD_COUNT);
        }
    }
}
