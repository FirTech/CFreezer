package nep.timeline.cfreezer.hook.backend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class NetworkUnfreezeCapabilityTest {
    @Test
    public void onlyVerifiedPacketEventBackendsCanProvideNetworkUnfreeze() {
        assertTrue(NetworkUnfreezeCapability.supports(FreezeBackendType.REKERNEL_KERNEL));
        assertTrue(NetworkUnfreezeCapability.supports(FreezeBackendType.MILLET));
        assertTrue(NetworkUnfreezeCapability.supports(FreezeBackendType.HANS));
        assertTrue(NetworkUnfreezeCapability.supports(FreezeBackendType.VIVO));

        assertFalse(NetworkUnfreezeCapability.supports(FreezeBackendType.AUTO));
        assertFalse(NetworkUnfreezeCapability.supports(FreezeBackendType.REKERNEL_EBPF));
        assertFalse(NetworkUnfreezeCapability.supports(FreezeBackendType.NKBINDER));
    }

    @Test
    public void vivoCountsAsAnAvailableNetworkBackendOnceProbed() {
        Map<Integer, Boolean> availability = new HashMap<>();
        availability.put(FreezeBackendType.VIVO.persistedValue(), true);

        assertTrue(NetworkUnfreezeCapability.isAvailable(FreezeBackendType.VIVO, availability));
        assertTrue(NetworkUnfreezeCapability.hasAvailableBackend(availability));

        availability.put(FreezeBackendType.VIVO.persistedValue(), false);
        assertFalse(NetworkUnfreezeCapability.isAvailable(FreezeBackendType.VIVO, availability));
        assertFalse(NetworkUnfreezeCapability.hasAvailableBackend(availability));
    }

    @Test
    public void vivoUnavailabilityIsNamedAndSuggested() {
        Map<Integer, Boolean> none = new HashMap<>();

        assertEquals(
                "未检测到 vivo 网络事件后端",
                NetworkUnfreezeCapability.unavailableReason(true, FreezeBackendType.VIVO, none)
        );

        Map<Integer, Boolean> vivoOnly = new HashMap<>();
        vivoOnly.put(FreezeBackendType.VIVO.persistedValue(), true);

        assertTrue(
                NetworkUnfreezeCapability
                        .unavailableReason(true, FreezeBackendType.AUTO, vivoOnly)
                        .contains("Vivo")
        );
    }
}
