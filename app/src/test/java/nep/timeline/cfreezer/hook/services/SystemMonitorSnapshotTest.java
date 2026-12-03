package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class SystemMonitorSnapshotTest {
    @Test
    public void rssSampleExpiresAndDoesNotCacheFailedReads() {
        var sample = new SystemMonitorSnapshot.RssSample();
        var reads = new AtomicInteger();
        assertEquals(100L, sample.read(42, 100, pid -> reads.incrementAndGet() * 100L));
        assertEquals(100L, sample.read(42, 2_599, pid -> reads.incrementAndGet() * 100L));
        assertEquals(0L, sample.read(42, 2_600, pid -> 0L));
        assertEquals(200L, sample.read(42, 2_601, pid -> reads.incrementAndGet() * 100L));
        assertEquals(2, reads.get());
    }

    @Test
    public void freezeStateUpdatesShareRssOnlyWithinTheSameProcessInstance() throws Exception {
        Class<?> entry = Class.forName(SystemMonitorSnapshot.class.getName() + "$Entry");
        Constructor<?> ctor = entry.getDeclaredConstructor(int.class, int.class, int.class,
                String.class, boolean.class, String.class, int.class, long.class, entry);
        ctor.setAccessible(true);
        Field rss = entry.getDeclaredField("rss");
        rss.setAccessible(true);
        Object running = ctor.newInstance(42, 10010, 0, "sample.app", false, "", 123, 77L, null);
        Object frozen = ctor.newInstance(42, 10010, 0, "sample.app", true, "V2", 123, 77L, running);
        Object recycled = ctor.newInstance(42, 10010, 0, "sample.app", false, "", 123, 78L, frozen);
        assertSame(rss.get(running), rss.get(frozen));
        assertNotSame(rss.get(frozen), rss.get(recycled));
    }
    @Test
    public void keepsOneVerifiedMethodAndMarksDifferentMethodsAsMixed() {
        assertEquals("V2", SystemMonitorSnapshot.mergeFrozenMethod("", "V2"));
        assertEquals("V2", SystemMonitorSnapshot.mergeFrozenMethod("V2", "V2"));
        assertEquals("MIXED", SystemMonitorSnapshot.mergeFrozenMethod("V2", "SIGSTOP"));
        assertEquals("MIXED", SystemMonitorSnapshot.mergeFrozenMethod("MIXED", "V1"));
    }
}
