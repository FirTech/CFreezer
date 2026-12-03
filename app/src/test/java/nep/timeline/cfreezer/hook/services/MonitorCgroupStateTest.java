package nep.timeline.cfreezer.hook.services;

import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class MonitorCgroupStateTest {
    private static final String UID = "/apps/uid_10353";
    private static final String EVENTS = "/sys/fs/cgroup" + UID;
    private final Map<String, String> files = new HashMap<>();
    private final Map<String, Integer> reads = new HashMap<>();
    private final MonitorCgroupState snapshot = new MonitorCgroupState(path -> {
        reads.merge(path, 1, Integer::sum);
        return files.get(path);
    });

    @Test public void inheritedFreezeIsSharedAcrossMainAndSandboxProcesses() {
        files.put("/proc/41/cgroup", "0::" + UID + "/pid_41");
        files.put("/proc/42/cgroup", "0::" + UID + "/pid_42");
        files.put(EVENTS + "/cgroup.events", "populated 1\nfrozen 1");
        assertEquals(Boolean.TRUE, snapshot.frozen(10353, 41));
        assertEquals(Boolean.TRUE, snapshot.frozen(10353, 42));
        assertEquals(Integer.valueOf(1), reads.get(EVENTS + "/cgroup.events"));
    }

    @Test public void aRunningUidCanHaveOneFrozenProcessAndAnUnreadableSibling() {
        files.put(EVENTS + "/cgroup.events", "frozen 0");
        for (int pid = 41; pid <= 43; pid++)
            files.put("/proc/" + pid + "/cgroup", "0::" + UID + "/pid_" + pid);
        files.put(EVENTS + "/pid_41/cgroup.events", "frozen 1");
        files.put(EVENTS + "/pid_42/cgroup.events", "frozen 0");
        assertEquals(Boolean.TRUE, snapshot.frozen(10353, 41));
        assertEquals(Boolean.FALSE, snapshot.frozen(10353, 42));
        assertNull(snapshot.frozen(10353, 43));
    }
}
