package nep.timeline.cfreezer.hook.utils;

/**
 * Gate for the expensive half of a thaw: the per-process cgroup write sweep and the OOM
 * override revoke.
 *
 * <p>The ledger flag alone cannot decide, because local freezer writes reach the core
 * asynchronously and the flag can lag reality. The caller therefore resolves the ledger flag
 * against the actual cgroup state first (a read-only pass) and passes the combined result here.
 * {@code false} means neither source saw a frozen process, so the write sweep would be pure
 * waste -- which the old always-true implementation paid on every high-frequency event
 * (PendingIntent sends, broadcast unfreezes, network packet unfreezes).
 */
public final class ThawPolicy {
    private ThawPolicy() {
    }

    /** Whether the thaw work should run, given the ledger-or-reality resolution made by the caller. */
    public static boolean shouldAttemptThaw(boolean appOrProcessFrozen) {
        return appOrProcessFrozen;
    }
}
