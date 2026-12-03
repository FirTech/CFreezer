package nep.timeline.cfreezer.hook.backend;

/**
 * Pure decision for an optional event backend. The configured backend preserves startup/Hook
 * semantics; the active backend additionally requires a successful capability probe.
 */
public final class BackendSelectionDecision {
    public enum Status {
        AUTO_SELECTED,
        PROFESSIONAL_MODE_REQUIRED,
        LITE_MODE_ENABLED,
        FULLY_AUTOMATIC_ENABLED,
        BACKEND_UNAVAILABLE,
        ACTIVE
    }

    private final FreezeBackendType requested;
    private final FreezeBackendType configured;
    private final FreezeBackendType active;
    private final Status status;

    private BackendSelectionDecision(
            FreezeBackendType requested,
            FreezeBackendType configured,
            FreezeBackendType active,
            Status status
    ) {
        this.requested = requested;
        this.configured = configured;
        this.active = active;
        this.status = status;
    }

    public static BackendSelectionDecision resolve(
            int persistedBackend,
            boolean professionalMode,
            boolean liteMode,
            boolean fullyAutomaticMode,
            boolean selectedBackendAvailable
    ) {
        FreezeBackendType requested = FreezeBackendType.fromAdvancedPersisted(persistedBackend);
        if (requested == FreezeBackendType.AUTO) {
            return disabled(requested, Status.AUTO_SELECTED);
        }
        if (!professionalMode) {
            return disabled(requested, Status.PROFESSIONAL_MODE_REQUIRED);
        }
        if (liteMode) {
            return disabled(requested, Status.LITE_MODE_ENABLED);
        }
        if (fullyAutomaticMode) {
            return disabled(requested, Status.FULLY_AUTOMATIC_ENABLED);
        }
        if (!selectedBackendAvailable) {
            return new BackendSelectionDecision(
                    requested,
                    requested,
                    FreezeBackendType.AUTO,
                    Status.BACKEND_UNAVAILABLE
            );
        }
        return new BackendSelectionDecision(requested, requested, requested, Status.ACTIVE);
    }

    private static BackendSelectionDecision disabled(
            FreezeBackendType requested,
            Status status
    ) {
        return new BackendSelectionDecision(
                requested,
                FreezeBackendType.AUTO,
                FreezeBackendType.AUTO,
                status
        );
    }

    public FreezeBackendType requested() {
        return requested;
    }

    public FreezeBackendType configured() {
        return configured;
    }

    public FreezeBackendType active() {
        return active;
    }

    public Status status() {
        return status;
    }
}
