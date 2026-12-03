package nep.timeline.cfreezer.shared.util;

import org.junit.Test;
import java.util.*;
import java.io.*;
import static org.junit.Assert.*;

public class DashboardRuntimeTest {
    private DashboardSnapshot.Snapshot base() {
        return new DashboardSnapshot.Ledger("boot", "session", new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return 1000; }
            public long elapsedRealtimeMs() { return 10; }
        }).snapshot();
    }

    @Test public void runtimeRejectsInvalidCountsKeysReasonsAndExcessRows() {
        assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(-1, 0, 0, 0, Map.of()))));
        assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(1, 2, 2, 0, Map.of()))));
        assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(1, 0, 1, 2, Map.of()))));
        for (String reason : List.of("", "broken", "AUDIO;android#0=VPN", "AUDIO=VPN"))
            assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(1, 0, 1, 0, Map.of("com.app#0", reason)))));
        assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(1, 0, 1, 0, Map.of("com.app#01", "UNKNOWN")))));
        Map<String, String> reasons = new LinkedHashMap<>();
        for (int i = 0; i <= DashboardSnapshot.MAX_ACTIVE_REASONS; i++) reasons.put("com.app#" + i, "UNKNOWN");
        assertNull(DashboardSnapshot.encode(base().withRuntime(new DashboardSnapshot.RuntimeSummary(100, 0, 100, 0, reasons))));
    }

    @Test public void maximumTaskOneDetailAndRuntimeShareTheOriginalPayloadBudget() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("b".repeat(128), "s".repeat(128), new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return Long.MAX_VALUE; }
            public long elapsedRealtimeMs() { return Long.MAX_VALUE; }
        });
        String pkg = "com." + "a".repeat(251);
        Map<String, String> reasons = new LinkedHashMap<>();
        for (int i = 0; i < 128; i++) {
            ledger.recordDecision(pkg, Integer.MAX_VALUE - i, "freeze", "ok", Long.MAX_VALUE, Long.MAX_VALUE);
            if (i < 32) reasons.put(pkg + "#" + (Integer.MAX_VALUE - i), "FORE_GROUND");
        }
        String encoded = DashboardSnapshot.encode(ledger.snapshot().withRuntime(
                new DashboardSnapshot.RuntimeSummary(128, 0, 256, 128, reasons)));
        assertNotNull(encoded);
        assertTrue(encoded.length() <= DashboardSnapshot.MAX_ENCODED_CHARS);
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(encoded);
        assertNotNull(decoded);
        assertEquals(128, decoded.freezes);
        assertEquals(128, decoded.applications.size());
        assertEquals(40, decoded.timeline.size());
        assertEquals(Long.MAX_VALUE, decoded.timeline.get(39).costMs);
        assertEquals(32, decoded.runtime.activeReasons.size());
    }

    @Test public void boundedImmutableExtensionPreservesBaseBytesAndRejectsCorruptTrailer() throws Exception {
        String legacy = DashboardSnapshot.encode(base());
        assertNull(DashboardSnapshot.decode(legacy).runtime);
        Map<String, String> reasons = new LinkedHashMap<>();
        for (int i = 0; i < DashboardSnapshot.MAX_ACTIVE_REASONS; i++) reasons.put("com." + "a".repeat(251) + "#" + i, "WHITELIST");
        DashboardSnapshot.RuntimeSummary runtime = new DashboardSnapshot.RuntimeSummary(100, 0, 101, 1, reasons);
        reasons.clear();
        String encoded = DashboardSnapshot.encode(base().withRuntime(runtime).withBootId("newboot"));
        assertNotNull(encoded);
        assertTrue(encoded.length() <= DashboardSnapshot.MAX_ENCODED_CHARS);
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(encoded);
        assertEquals(32, decoded.runtime.activeReasons.size());
        assertEquals("newboot", decoded.bootId);
        assertEquals(encoded, DashboardSnapshot.encode(decoded));
        try { decoded.runtime.activeReasons.clear(); fail(); } catch (UnsupportedOperationException expected) { }
        byte[] bytes = Base64.getDecoder().decode(encoded.substring(6));
        assertNull(DashboardSnapshot.decode("DASH1:" + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, bytes.length - 1))));
        assertNull(DashboardSnapshot.decode("DASH1:" + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, bytes.length + 1))));
        byte[] old = Base64.getDecoder().decode(legacy.substring(6));
        byte[] bad = Arrays.copyOf(old, old.length + 4);
        assertNull(DashboardSnapshot.decode("DASH1:" + Base64.getEncoder().encodeToString(bad)));
    }
}
