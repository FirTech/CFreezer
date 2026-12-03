package nep.timeline.cfreezer.hook.backend;

/** Immutable availability result shown by the professional settings page. */
public final class BackendCapability {
    private final FreezeBackendType backend;
    private final boolean available;
    private final String reason;

    private BackendCapability(FreezeBackendType backend, boolean available, String reason) {
        this.backend = backend;
        this.available = available;
        this.reason = reason == null ? "" : reason;
    }

    public static BackendCapability available(FreezeBackendType backend) {
        return new BackendCapability(backend, true, "");
    }

    public static BackendCapability unavailable(FreezeBackendType backend, String reason) {
        return new BackendCapability(backend, false, reason);
    }

    public FreezeBackendType backend() {
        return backend;
    }

    public boolean available() {
        return available;
    }

    public String reason() {
        return reason;
    }
}
