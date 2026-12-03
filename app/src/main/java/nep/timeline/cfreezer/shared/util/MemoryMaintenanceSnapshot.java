package nep.timeline.cfreezer.shared.util;

/** Boot-time capability bit for per-PID memory reclaim. */
public final class MemoryMaintenanceSnapshot {
    public static final String PID_RECLAIM_AVAILABLE_KEY = "freezer_pid_reclaim_available";
    public static final String COMPACTION_BACKEND_KEY = "freezer_memory_compaction_backend";

    private MemoryMaintenanceSnapshot() {
    }

    public static boolean decodePidReclaimAvailability(String value, boolean fallback) {
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        return "1".equals(value);
    }

    public static String decodeCompactionBackend(String value) {
        return MemoryCompactionPolicy.normalizeBackend(value);
    }
}
