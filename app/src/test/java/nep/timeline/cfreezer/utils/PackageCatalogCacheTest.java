package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class PackageCatalogCacheTest {
    @Test
    public void reusesSnapshotForTheSameUserUntilInvalidated() {
        PackageCatalogCache<String> cache = new PackageCatalogCache<>();
        AtomicInteger loads = new AtomicInteger();

        List<String> first = cache.getOrLoad(0, userId -> {
            loads.incrementAndGet();
            return List.of("one", "two");
        });
        List<String> second = cache.getOrLoad(0, userId -> {
            loads.incrementAndGet();
            return List.of("changed");
        });

        assertEquals(List.of("one", "two"), first);
        assertEquals(first, second);
        assertEquals(1, loads.get());

        cache.invalidate();
        List<String> refreshed = cache.getOrLoad(0, userId -> {
            loads.incrementAndGet();
            return List.of("changed");
        });

        assertEquals(List.of("changed"), refreshed);
        assertEquals(2, loads.get());
        assertNotSame(first, refreshed);
    }

    @Test
    public void keepsAnIsolatedCopyOfTheLoadedSnapshot() {
        PackageCatalogCache<String> cache = new PackageCatalogCache<>();
        List<String> source = new ArrayList<>(List.of("one"));

        List<String> cached = cache.getOrLoad(0, userId -> source);
        source.add("two");

        assertEquals(List.of("one"), cached);
    }

    @Test
    public void retriesWhenTheCatalogLoaderTemporarilyFails() {
        PackageCatalogCache<String> cache = new PackageCatalogCache<>();
        AtomicInteger loads = new AtomicInteger();

        List<String> failed = cache.getOrLoad(0, userId -> {
            loads.incrementAndGet();
            return null;
        });
        List<String> recovered = cache.getOrLoad(0, userId -> {
            loads.incrementAndGet();
            return List.of("recovered");
        });

        assertEquals(List.of(), failed);
        assertEquals(List.of("recovered"), recovered);
        assertEquals(2, loads.get());
    }
}
