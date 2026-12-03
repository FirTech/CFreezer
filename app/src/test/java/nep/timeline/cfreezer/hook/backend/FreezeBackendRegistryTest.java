package nep.timeline.cfreezer.hook.backend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.EnumMap;
import java.util.Map;

import org.junit.Test;

public class FreezeBackendRegistryTest {
    @Test
    public void autoNeverSelectsAnAdvancedBackend() {
        assertEquals(
                FreezeBackendType.AUTO,
                FreezeBackendRegistry.select(
                        FreezeBackendType.AUTO,
                        false,
                        capabilities(FreezeBackendType.REKERNEL_KERNEL)
                )
        );
    }

    @Test
    public void advancedBackendNeedsProfessionalModeAndProbeSuccess() {
        assertEquals(
                FreezeBackendType.AUTO,
                FreezeBackendRegistry.select(
                        FreezeBackendType.HANS,
                        false,
                        capabilities(FreezeBackendType.HANS)
                )
        );
        assertEquals(
                FreezeBackendType.HANS,
                FreezeBackendRegistry.select(
                        FreezeBackendType.HANS,
                        true,
                        capabilities(FreezeBackendType.HANS)
                )
        );
    }

    @Test
    public void missingProbeResultIsReportedAsUnavailable() {
        BackendCapability capability = FreezeBackendRegistry.capabilityOf(
                FreezeBackendType.NKBINDER,
                new EnumMap<>(FreezeBackendType.class)
        );

        assertFalse(capability.available());
        assertTrue(capability.reason().contains("未检测到"));
    }

    private static Map<FreezeBackendType, BackendCapability> capabilities(FreezeBackendType available) {
        Map<FreezeBackendType, BackendCapability> result =
                new EnumMap<>(FreezeBackendType.class);
        result.put(available, BackendCapability.available(available));
        return result;
    }
}
