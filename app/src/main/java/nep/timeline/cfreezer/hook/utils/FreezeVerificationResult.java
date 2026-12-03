package nep.timeline.cfreezer.hook.utils;

/** Result of one freeze operation and its method-specific observation. */
public final class FreezeVerificationResult {
    private final FrozenRW.Method method;
    private final Status status;
    private final boolean writeSucceeded;
    private final String path;
    public enum Status {
        VERIFIED,
        NOT_FROZEN,
        WRITE_FAILED,
        UNVERIFIABLE,
        CANCEL_FAILED
    }

    public FreezeVerificationResult(FrozenRW.Method method, Status status, boolean writeSucceeded, String path) {
        this.method = method;
        this.status = status;
        this.writeSucceeded = writeSucceeded;
        this.path = path;
    }

    public FrozenRW.Method method() { return method; }
    public Status status() { return status; }
    public boolean writeSucceeded() { return writeSucceeded; }
    public String path() { return path; }

    public boolean verified() {
        return writeSucceeded && status == Status.VERIFIED;
    }

    public FreezeVerificationResult withWriteSucceeded(boolean succeeded) {
        if (succeeded)
            return this;
        return new FreezeVerificationResult(method, Status.WRITE_FAILED, false, path);
    }

    static FreezeVerificationResult verified(FrozenRW.Method method, String path) {
        return new FreezeVerificationResult(method, Status.VERIFIED, true, path);
    }

    static FreezeVerificationResult notFrozen(FrozenRW.Method method, String path) {
        return new FreezeVerificationResult(method, Status.NOT_FROZEN, true, path);
    }

    static FreezeVerificationResult unverifiable(FrozenRW.Method method) {
        return new FreezeVerificationResult(method, Status.UNVERIFIABLE, false, null);
    }
}
