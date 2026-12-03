package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import nep.timeline.cfreezer.shared.util.MonitorReasonSnapshot;

public class MonitorReasonSnapshotTest {
    @Test
    public void serializesAndParsesPackageUserReasonEntries() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("com.example.music#0", "AUDIO");
        reasons.put("com.example.vpn#10", "VPN");
        reasons.put("com.example.keyboard#0", "INPUT");

        String encoded = MonitorReasonSnapshot.encode(reasons);

        assertEquals("AUDIO", MonitorReasonSnapshot.decode(encoded).get("com.example.music#0"));
        assertEquals("VPN", MonitorReasonSnapshot.decode(encoded).get("com.example.vpn#10"));
        assertEquals("INPUT", MonitorReasonSnapshot.decode(encoded).get("com.example.keyboard#0"));
    }

    @Test
    public void ignoresMalformedOrUnknownReasonEntries() {
        Map<String, String> reasons = MonitorReasonSnapshot.decode(
                "com.example.music#0=AUDIO;bad;com.example.other#0=UNKNOWN;=VPN");

        assertEquals(1, reasons.size());
        assertEquals("AUDIO", reasons.get("com.example.music#0"));
    }

    @Test
    public void emptySnapshotHasNoEntries() {
        assertTrue(MonitorReasonSnapshot.decode("").isEmpty());
        assertFalse(MonitorReasonSnapshot.encode(new LinkedHashMap<>()).contains("="));
    }
}
