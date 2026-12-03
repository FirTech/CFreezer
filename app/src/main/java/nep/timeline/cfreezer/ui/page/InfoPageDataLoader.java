package nep.timeline.cfreezer.ui.page;

import nep.timeline.cfreezer.shared.binders.DataInterface;

/** Reads the home-page diagnostics away from the Compose main thread. */
public final class InfoPageDataLoader {
    private static volatile Snapshot lastSuccessfulSnapshot;

    private InfoPageDataLoader() {
    }

    public static Snapshot load(DataInterface dataBinder) {
        if (dataBinder == null) {
            return loading();
        }

        ReadState readState = new ReadState();

        String version = read(dataBinder, "Version", "Unknown", readState);
        String rekernelStatus = read(dataBinder, "Re_Kernel_Status", "IDLE", readState);
        String nkbinderStatus = read(dataBinder, "Nk_Binder_Status", "IDLE", readState);
        int warningCount = readInt(dataBinder, "WARNING_COUNT", readState);
        int errorCount = readInt(dataBinder, "ERROR_COUNT", readState);
        TombstoneStatus tombstone = new TombstoneStatus(
                read(dataBinder, "Tombstone_Xposed_Status", "Not active", readState),
                read(dataBinder, "Tombstone_Root_Status", "Unavailable", readState),
                read(dataBinder, "Tombstone_Config_Status", "Missing", readState),
                read(dataBinder, "Tombstone_ReKernel_Status", "Unavailable", readState),
                read(dataBinder, "Tombstone_Cgroup_Freeze_Status", "Unavailable", readState),
                read(dataBinder, "Tombstone_Last_Error", "None", readState)
        );
        Snapshot snapshot = new Snapshot(version, rekernelStatus, nkbinderStatus, warningCount, errorCount, tombstone);
        snapshot.availableKeys = java.util.Set.copyOf(readState.keys);
        snapshot.updatedAtWallMs = readState.hasValue ? System.currentTimeMillis() : -1L;
        if (readState.hasValue) {
            lastSuccessfulSnapshot = snapshot;
        }
        return snapshot;
    }

    public static Snapshot loading() {
        return new Snapshot(
                "Unknown",
                "IDLE",
                "IDLE",
                0,
                0,
                new TombstoneStatus("Not active", "Unavailable", "Missing", "Unavailable", "Unavailable", "None")
        );
    }

    static Snapshot cached() {
        return lastSuccessfulSnapshot;
    }

    static void resetCacheForTests() {
        lastSuccessfulSnapshot = null;
    }

    private static String read(DataInterface dataBinder, String key, String fallback, ReadState readState) {
        try {
            String value = dataBinder.get(key);
            if (value == null || value.isEmpty()) return fallback;
            readState.hasValue = true;
            readState.keys.add(key);
            return value;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int readInt(DataInterface dataBinder, String key, ReadState readState) {
        try {
            int value = Integer.parseInt(read(dataBinder, key, "0", readState));
            if (value < 0) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException ignored) {
            readState.keys.remove(key);
            return 0;
        }
    }

    private static final class ReadState {
        private boolean hasValue;
        private final java.util.Set<String> keys = new java.util.HashSet<>();
    }

    public static final class Snapshot {
        private final String version;
        private final String rekernelStatus;
        private final String nkbinderStatus;
        private final int warningCount;
        private final int errorCount;
        private final TombstoneStatus tombstone;
        private java.util.Set<String> availableKeys = java.util.Set.of();
        private long updatedAtWallMs = -1L;

        public boolean hasKey(String key) { return availableKeys.contains(key); }
        public long getUpdatedAtWallMs() { return updatedAtWallMs; }
        public boolean isComplete() { return availableKeys.size() == 11; }

        Snapshot(String version, String rekernelStatus, String nkbinderStatus,
                 int warningCount, int errorCount, TombstoneStatus tombstone) {
            this.version = version;
            this.rekernelStatus = rekernelStatus;
            this.nkbinderStatus = nkbinderStatus;
            this.warningCount = warningCount;
            this.errorCount = errorCount;
            this.tombstone = tombstone;
        }

        public String getVersion() {
            return version;
        }

        public String getRekernelStatus() {
            return rekernelStatus;
        }

        public String getNkbinderStatus() {
            return nkbinderStatus;
        }

        public int getWarningCount() {
            return warningCount;
        }

        public int getErrorCount() {
            return errorCount;
        }

        public TombstoneStatus getTombstone() {
            return tombstone;
        }
    }

    public static final class TombstoneStatus {
        private final String xposedStatus;
        private final String rootStatus;
        private final String configStatus;
        private final String rekernelStatus;
        private final String cgroupStatus;
        private final String lastError;

        TombstoneStatus(String xposedStatus, String rootStatus, String configStatus,
                        String rekernelStatus, String cgroupStatus, String lastError) {
            this.xposedStatus = xposedStatus;
            this.rootStatus = rootStatus;
            this.configStatus = configStatus;
            this.rekernelStatus = rekernelStatus;
            this.cgroupStatus = cgroupStatus;
            this.lastError = lastError;
        }

        public String getXposedStatus() {
            return xposedStatus;
        }

        public String getRootStatus() {
            return rootStatus;
        }

        public String getConfigStatus() {
            return configStatus;
        }

        public String getRekernelStatus() {
            return rekernelStatus;
        }

        public String getCgroupStatus() {
            return cgroupStatus;
        }

        public String getLastError() {
            return lastError;
        }
    }
}
