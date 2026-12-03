package nep.timeline.cfreezer.hook.backend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FreezeBackendTypeTest {
    @Test
    public void advancedBackendsRequireProfessionalModeAndAvailability() {
        assertFalse(FreezeBackendType.REKERNEL_KERNEL.isSelectable(false, true));
        assertFalse(FreezeBackendType.REKERNEL_KERNEL.isSelectable(true, false));
        assertTrue(FreezeBackendType.REKERNEL_KERNEL.isSelectable(true, true));
    }

    @Test
    public void unknownPersistedValueFallsBackToAuto() {
        assertEquals(FreezeBackendType.AUTO, FreezeBackendType.fromPersisted(999));
    }

    @Test
    public void standardBackendDoesNotNeedProfessionalMode() {
        assertTrue(FreezeBackendType.V2.isSelectable(false, true));
    }

    @Test
    public void standardFreezeMethodCannotBecomeEventBackend() {
        assertEquals(FreezeBackendType.AUTO, FreezeBackendType.fromAdvancedPersisted(2));
    }

    @Test
    public void vivoIsAProfessionalEventBackendWithItsOwnPersistedValue() {
        assertEquals(105, FreezeBackendType.VIVO.persistedValue());
        assertTrue(FreezeBackendType.VIVO.isAdvanced());

        assertFalse(FreezeBackendType.VIVO.isSelectable(false, true));
        assertFalse(FreezeBackendType.VIVO.isSelectable(true, false));
        assertTrue(FreezeBackendType.VIVO.isSelectable(true, true));
    }

    @Test
    public void vivoPersistedValueRoundTripsAsAnEventBackend() {
        assertEquals(FreezeBackendType.VIVO, FreezeBackendType.fromPersisted(105));
        assertEquals(FreezeBackendType.VIVO, FreezeBackendType.fromAdvancedPersisted(105));
    }
}
