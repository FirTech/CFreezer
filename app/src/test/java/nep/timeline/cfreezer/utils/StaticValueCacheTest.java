package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class StaticValueCacheTest {
    @Test
    public void computesEachMetadataValueOnlyOnceUntilInvalidated() {
        StaticValueCache<Boolean> cache = new StaticValueCache<>();
        AtomicInteger loads = new AtomicInteger();

        boolean first = cache.getOrLoad("pkg", key -> {
            loads.incrementAndGet();
            return true;
        });
        boolean second = cache.getOrLoad("pkg", key -> {
            loads.incrementAndGet();
            return false;
        });

        assertEquals(true, first);
        assertEquals(true, second);
        assertEquals(1, loads.get());

        cache.invalidate();
        boolean refreshed = cache.getOrLoad("pkg", key -> {
            loads.incrementAndGet();
            return false;
        });

        assertEquals(false, refreshed);
        assertEquals(2, loads.get());
    }
}
