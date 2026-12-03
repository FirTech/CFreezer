package nep.timeline.cfreezer.hook.backend;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BackendSelectionDecisionTest {
    @Test
    public void unknownPersistedValueSelectsAuto() {
        BackendSelectionDecision decision =
                BackendSelectionDecision.resolve(999, true, false, false, true);

        assertEquals(FreezeBackendType.AUTO, decision.requested());
        assertEquals(FreezeBackendType.AUTO, decision.configured());
        assertEquals(FreezeBackendType.AUTO, decision.active());
        assertEquals(BackendSelectionDecision.Status.AUTO_SELECTED, decision.status());
    }

    @Test
    public void advancedBackendRequiresProfessionalMode() {
        BackendSelectionDecision decision = BackendSelectionDecision.resolve(
                FreezeBackendType.HANS.persistedValue(),
                false,
                false,
                false,
                true
        );

        assertEquals(FreezeBackendType.HANS, decision.requested());
        assertEquals(FreezeBackendType.AUTO, decision.configured());
        assertEquals(FreezeBackendType.AUTO, decision.active());
        assertEquals(
                BackendSelectionDecision.Status.PROFESSIONAL_MODE_REQUIRED,
                decision.status()
        );
    }

    @Test
    public void liteModeDisablesConfiguredBackend() {
        BackendSelectionDecision decision = BackendSelectionDecision.resolve(
                FreezeBackendType.MILLET.persistedValue(),
                true,
                true,
                false,
                true
        );

        assertEquals(FreezeBackendType.AUTO, decision.configured());
        assertEquals(FreezeBackendType.AUTO, decision.active());
        assertEquals(BackendSelectionDecision.Status.LITE_MODE_ENABLED, decision.status());
    }

    @Test
    public void fullyAutomaticModeDisablesConfiguredBackend() {
        BackendSelectionDecision decision = BackendSelectionDecision.resolve(
                FreezeBackendType.VIVO.persistedValue(),
                true,
                false,
                true,
                true
        );

        assertEquals(FreezeBackendType.AUTO, decision.configured());
        assertEquals(FreezeBackendType.AUTO, decision.active());
        assertEquals(
                BackendSelectionDecision.Status.FULLY_AUTOMATIC_ENABLED,
                decision.status()
        );
    }

    @Test
    public void unavailableBackendStaysConfiguredButIsNotActive() {
        BackendSelectionDecision decision = BackendSelectionDecision.resolve(
                FreezeBackendType.REKERNEL_KERNEL.persistedValue(),
                true,
                false,
                false,
                false
        );

        assertEquals(FreezeBackendType.REKERNEL_KERNEL, decision.requested());
        assertEquals(FreezeBackendType.REKERNEL_KERNEL, decision.configured());
        assertEquals(FreezeBackendType.AUTO, decision.active());
        assertEquals(BackendSelectionDecision.Status.BACKEND_UNAVAILABLE, decision.status());
    }

    @Test
    public void availableBackendIsConfiguredAndActive() {
        BackendSelectionDecision decision = BackendSelectionDecision.resolve(
                FreezeBackendType.VIVO.persistedValue(),
                true,
                false,
                false,
                true
        );

        assertEquals(FreezeBackendType.VIVO, decision.requested());
        assertEquals(FreezeBackendType.VIVO, decision.configured());
        assertEquals(FreezeBackendType.VIVO, decision.active());
        assertEquals(BackendSelectionDecision.Status.ACTIVE, decision.status());
    }
}
