package nep.timeline.cfreezer.shared.util;

/** Stable capability and mode rules shared by the system core and the settings UI. */
public final class MemoryCompactionPolicy {
    public static final String BACKEND_NONE = "none";
    public static final String BACKEND_AMS = "ams";
    public static final String BACKEND_PROC = "proc";

    public static final int MODE_DISABLED = 0;
    public static final int MODE_ANON = 1;
    public static final int MODE_FILE = 2;
    public static final int MODE_FULL = 3;

    private MemoryCompactionPolicy() {
    }

    public static String normalizeBackend(String backend) {
        if (BACKEND_AMS.equals(backend) || BACKEND_PROC.equals(backend)) {
            return backend;
        }
        return BACKEND_NONE;
    }

    public static boolean isAvailable(String backend) {
        return !BACKEND_NONE.equals(normalizeBackend(backend));
    }

    /** CachedAppOptimizer exposes a full-profile request only; proc reclaim supports all modes. */
    public static int effectiveMode(String backend, int requestedMode) {
        String normalized = normalizeBackend(backend);
        if (BACKEND_AMS.equals(normalized)) {
            return MODE_FULL;
        }
        if (BACKEND_PROC.equals(normalized)) {
            return requestedMode >= MODE_ANON && requestedMode <= MODE_FULL
                    ? requestedMode : MODE_FULL;
        }
        return MODE_DISABLED;
    }

    /**
     * Whether the platform's CachedAppOptimizer is permitted to compact. OEM builds may ship
     * {@code use_compaction=false} (the AOSP default is true); when disabled,
     * {@code CachedAppOptimizer.compactApp} throws inside its null stats manager and every
     * request is silently lost. Callers use this to decide between repairing the flag and
     * disabling the feature. A {@code null} report means the flag could not be read: keep the
     * legacy optimistic behaviour rather than acting on unknown builds.
     */
    public static boolean amsCompactionEnabled(Boolean reportedEnabled) {
        return reportedEnabled == null || reportedEnabled;
    }
}
