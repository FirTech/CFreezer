package nep.timeline.cfreezer.hook.backend;

/**
 * Persisted advanced event-backend identifiers. V2/V1/SIGSTOP remain the actual freeze methods;
 * advanced values select an optional kernel/Binder thaw-event source and are never auto-enabled.
 */
public enum FreezeBackendType {
    AUTO(0, false),
    V2(2, false),
    V1(3, false),
    SIGSTOP(4, false),
    REKERNEL_KERNEL(100, true),
    REKERNEL_EBPF(101, true),
    MILLET(102, true),
    HANS(103, true),
    NKBINDER(104, true),
    VIVO(105, true);

    private final int persistedValue;
    private final boolean advanced;

    FreezeBackendType(int persistedValue, boolean advanced) {
        this.persistedValue = persistedValue;
        this.advanced = advanced;
    }

    public int persistedValue() {
        return persistedValue;
    }

    public boolean isAdvanced() {
        return advanced;
    }

    public boolean isSelectable(boolean professionalMode, boolean available) {
        return !advanced || (professionalMode && available);
    }

    public static FreezeBackendType fromPersisted(int persistedValue) {
        for (FreezeBackendType type : values()) {
            if (type.persistedValue == persistedValue) {
                return type;
            }
        }
        return AUTO;
    }

    public static FreezeBackendType fromAdvancedPersisted(int persistedValue) {
        FreezeBackendType type = fromPersisted(persistedValue);
        return type.isAdvanced() ? type : AUTO;
    }
}
