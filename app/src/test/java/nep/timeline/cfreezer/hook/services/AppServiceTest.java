package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class AppServiceTest {
    @Test
    public void firstCacheLookupReturnsCreatedRecordAndLaterLookupsReuseIt() {
        ConcurrentHashMap<String, Object> records = new ConcurrentHashMap<>();
        Object created = new Object();
        Object first = AppService.cacheEntry(records, "com.example.firstprocess", created);
        Object second = AppService.cacheEntry(records, "com.example.firstprocess", new Object());

        assertNotNull(first);
        assertSame(first, second);
    }

    @Test
    public void cachedEntryWithSameUidIsReused() {
        ConcurrentHashMap<String, Entry> records = new ConcurrentHashMap<>();
        Entry cached = new Entry(10159);
        records.put("dev.example", cached);
        AtomicInteger staleUid = new AtomicInteger(-1);

        Entry resolved = AppService.resolveForUid(records, "dev.example", 10159,
                entry -> entry.uid, () -> new Entry(10159), staleUid::set);

        assertSame(cached, resolved);
        assertEquals(-1, staleUid.get());
    }

    @Test
    public void reinstalledPackageWithNewUidReplacesStaleEntry() {
        ConcurrentHashMap<String, Entry> records = new ConcurrentHashMap<>();
        Entry stale = new Entry(10159);
        records.put("dev.example", stale);
        AtomicInteger staleUid = new AtomicInteger(-1);

        Entry resolved = AppService.resolveForUid(records, "dev.example", 10160,
                entry -> entry.uid, () -> new Entry(10160), staleUid::set);

        assertNotSame(stale, resolved);
        assertEquals(10160, resolved.uid);
        assertSame(resolved, records.get("dev.example"));
        assertEquals(10159, staleUid.get());
    }

    @Test
    public void missingEntryIsCreatedWithoutStaleCallback() {
        ConcurrentHashMap<String, Entry> records = new ConcurrentHashMap<>();
        AtomicInteger staleUid = new AtomicInteger(-1);

        Entry resolved = AppService.resolveForUid(records, "dev.example", 10160,
                entry -> entry.uid, () -> new Entry(10160), staleUid::set);

        assertEquals(10160, resolved.uid);
        assertSame(resolved, records.get("dev.example"));
        assertEquals(-1, staleUid.get());
    }

    private static final class Entry {
        final int uid;

        Entry(int uid) {
            this.uid = uid;
        }
    }
}
