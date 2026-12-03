package nep.timeline.cfreezer.hook.utils;

/** Decides whether a replaced process record still owns a verified freeze operation. */
public final class StalePidRecovery {
    private StalePidRecovery() {
    }

    public static boolean shouldThaw(
            int oldPid,
            int replacementPid,
            FrozenRW.Method method,
            String path
    ) {
        if (oldPid <= 0 || oldPid == replacementPid || method == null) {
            return false;
        }
        // A uid-scoped freeze covers the replacement process too (verified on device: a process
        // moved into a frozen uid cgroup stops accumulating CPU time). Thawing that path for one
        // stale pid would unfreeze every process of the application while the ledger still says
        // frozen -- which then produced a "记录为已冻结但实际未冻结" correction and another counted
        // freeze on every helper-process replacement.
        if (FrozenRW.isUidScoped(method, path)) {
            return false;
        }
        return switch (method) {
            case V2, V1 -> path != null && !path.isEmpty();
            case SIGSTOP -> true;
            case UNVERIFIABLE -> false;
        };
    }
}
