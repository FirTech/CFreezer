package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Base64;
import java.util.Locale;

import org.junit.Test;

public class DashboardSnapshotBoundsTest {
    private final DashboardSnapshot.Clock clock = new DashboardSnapshot.Clock() {
        public long wallTimeMs() { return 1700000000123L; }
        public long elapsedRealtimeMs() { return 42L; }
    };

    @Test public void wakeCountersRoundTripWithoutCountingRetriesOrFirstFreezeAsRefreeze() {
        var ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        ledger.observeTransition("com.a", 0, true, true, false, 1);
        ledger.observeTransition("com.a", 0, false, true, true, 2);
        ledger.observeTransition("com.a", 0, false, true, true, 3);
        ledger.observeTransition("com.a", 0, true, false, false, 1000);
        ledger.observeTransition("com.a", 0, false, false, true, 11000);
        ledger.observeTransition("com.a", 0, true, false, false, 12000);
        ledger.observeTransition("com.a", 0, false, true, false, 22001);
        var app = DashboardSnapshot.decode(DashboardSnapshot.encode(ledger.snapshot())).applications.get("com.a#0");
        assertEquals(2, app.screenOffWakes);
        assertEquals(1, app.quickWakes);
    }

    @Test public void oversizedAndMalformedEventsAreRejectedWithoutChangingSessionState() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        for (String pkg : new String[]{"a".repeat(256), "a".repeat(2000), "com..a", "com.a#0", "com.a\n", "com.1a", "应用", ""}) {
            ledger.recordDecision(pkg, 0, "freeze", "ok", 7L, 42L);
        }
        ledger.recordDecision("com.a", -1, "freeze", "ok", 7L, 42L);
        ledger.recordDecision("com.a", 0, "freeze", "ok", -7L, 42L);
        ledger.recordDecision("com.a", 0, "freeze", "ok", 7L, -1L);
        ledger.recordFreezeDuration(-1L);
        ledger.recordThawDuration(-1L);
        DashboardSnapshot.Snapshot empty = ledger.snapshot();
        assertEquals(0L, empty.freezes);
        assertTrue(empty.applications.isEmpty());
        assertTrue(empty.timeline.isEmpty());
        assertEquals(0, empty.freezeDuration.count);
        assertEquals(0, empty.thawDuration.count);
        ledger.recordDecision("android", 0, "freeze", "ok", 7L, 42L);
        assertEquals(1L, ledger.snapshot().freezes);
        assertEquals(1L, ledger.snapshot().timeline.get(0).sequence);
    }

    @Test public void maximumAcceptedStringsAndLedgersAlwaysPublishRoundTrippableBoundedPayload() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("b".repeat(128), "s".repeat(128), clock);
        for (int i = 0; i < 128; i++) {
            String pkg = "com." + "a".repeat(248) + String.format(Locale.ROOT, "%03d", i);
            ledger.recordDecision(pkg, Integer.MAX_VALUE, "freeze", "control_application", Long.MAX_VALUE, Long.MAX_VALUE);
        }
        String encoded = DashboardSnapshot.encode(ledger.snapshot());
        assertNotNull(encoded);
        assertTrue(encoded.length() <= 98304);
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(encoded);
        assertNotNull(decoded);
        assertEquals(128L, decoded.freezes);
        assertEquals(128, decoded.applications.size());
        assertEquals(40, decoded.timeline.size());
        assertEquals(255, decoded.timeline.get(0).packageName.length());
        assertEquals(Long.MAX_VALUE, decoded.timeline.get(0).costMs);
        assertEquals(Integer.MAX_VALUE, decoded.timeline.get(0).userId);
        assertEquals(encoded, DashboardSnapshot.encode(decoded));
    }

    @Test public void rejectedLongDetailsCannotPoisonLaterPublicationOrChangeValidTotals() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        for (int i = 0; i < 128; i++) {
            ledger.recordDecision("com." + "a".repeat(2000) + i, 0, "freeze", "ok", 7L, 42L);
        }
        for (int i = 0; i < 40; i++) ledger.recordDecision("com.short", 0, "exempt", "ok", 0L, 42L);
        ledger.recordDecision("com.valid", 10, "freeze", "ok", 7L, 42L);
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(DashboardSnapshot.encode(ledger.snapshot()));
        assertNotNull(decoded);
        assertEquals(1L, decoded.freezes);
        assertEquals(1, decoded.applications.size());
        assertEquals(40, decoded.timeline.size());
        assertEquals(41L, decoded.timeline.get(39).sequence);
    }

    @Test public void invalidIdentitiesAreRejectedAtEveryPublicSnapshotEntry() throws Exception {
        for (String id : new String[]{"a".repeat(129), "a".repeat(65536), "界".repeat(64), "bad\nid", "bad|id", "#", " "}) {
            assertThrows(IllegalArgumentException.class, () -> new DashboardSnapshot.Ledger(id, "session", clock));
            assertThrows(IllegalArgumentException.class, () -> new DashboardSnapshot.Ledger("boot", id, clock));
            DashboardSnapshot.Snapshot snapshot = new DashboardSnapshot.Ledger("boot", "session", clock).snapshot();
            assertThrows(IllegalArgumentException.class, () -> snapshot.withBootId(id));
            if (id.length() < 65536) {
                assertNull(DashboardSnapshot.decode(wire(id, "session", "com.a#0", "")));
                assertNull(DashboardSnapshot.decode(wire("boot", id, "com.a#0", "")));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new DashboardSnapshot.Ledger("boot", "", clock));
        assertNull(DashboardSnapshot.encode(null));
    }

    @Test public void dashRejectsBadRawTimelineValuesInsteadOfNormalizingThem() throws Exception {
        for (String row : new String[]{
                "v2|1|1700000000000|com.a|0|freeze|ok|-7",
                "v2|1|1700000000000|com.a|-1|freeze|ok|7",
                "v2|1|1700000000000|com..a|0|freeze|ok|7",
                "v2|1|1700000000000|com.a|+1|freeze|ok|7",
                "v2|1|1700000000000|com.a|0|freeze|ok|7\n",
                "v2|1|1700000000000|com.a\r|0|freeze|ok|7",
                "v2|1|1700000000000|" + "a".repeat(256) + "|0|freeze|ok|7"}) {
            assertNull(row, DashboardSnapshot.decode(wire("boot", "session", "com.a#0", row)));
        }
    }

    @Test public void dashRejectsInvalidApplicationIdentitiesAndOversizedWire() throws Exception {
        for (String key : new String[]{"#", "com.a#not-a-user", "com.a#-1", "com.a#+1", "com.a#01", "com.a#2147483648", "com.a#0#1", "com..a#0", "com.a\n#0", "a".repeat(256) + "#0"}) {
            assertNull(key, DashboardSnapshot.decode(wire("boot", "session", key, "")));
        }
        assertNull(DashboardSnapshot.decode("DASH1:" + "A".repeat(98304)));
        assertNotNull(DashboardSnapshot.decode(wire("boot", "session", "com.a#2147483647",
                "v2|1|1700000000000|com.a|2147483647|freeze|ok|7")));
    }

    @Test public void rejectedEncodingIsNotWrittenOrAcknowledged() {
        DashboardSnapshot.Publication publication = new DashboardSnapshot.Publication();
        assertNull(publication.changed("dashboard", DashboardSnapshot.encode(null)));
        assertFalse(publication.writeIfChanged("dashboard", null, (key, value) -> {
            fail("invalid snapshot was written"); return true;
        }));
        assertEquals("valid", publication.changed("dashboard", "valid"));
    }

    @Test public void publicRowsRejectNegativeCostAndOversizedStringsWithoutNormalization() {
        assertThrows(IllegalArgumentException.class,
                () -> new DecisionTimeline.Row(1L, 1700000000000L, "com.a", 0, "freeze", "ok", -7L));
        assertThrows(IllegalArgumentException.class,
                () -> new DecisionTimeline.Row(1700000000L, "com.a", 0, "freeze", "ok", -7L));
        assertThrows(IllegalArgumentException.class,
                () -> new DecisionTimeline.Row(1700000000L, "a".repeat(256), 0, "freeze", "ok", 7L));
        assertTrue(DecisionTimeline.decode("1700000000|com.a|0|freeze|ok|-7").isEmpty());
    }

    private static String wire(String boot, String session, String appKey, String timeline) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(1);
        out.writeUTF(boot);
        out.writeUTF(session);
        for (long value : new long[]{1700000000123L, 42L, 42L, 1L, 0L, 0L, 0L}) out.writeLong(value);
        out.writeInt(1);
        out.writeUTF(appKey);
        for (long value : new long[]{1L, 0L, 0L, 0L, 7L, 42L}) out.writeLong(value);
        out.writeUTF(timeline);
        for (int i = 0; i < 2; i++) {
            out.writeInt(0);
            for (int j = 0; j < 5; j++) out.writeLong(0L);
        }
        return "DASH1:" + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
}
