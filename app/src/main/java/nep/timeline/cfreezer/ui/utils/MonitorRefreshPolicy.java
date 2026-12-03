package nep.timeline.cfreezer.ui.utils;

/** Defines when the monitor may spend work on a fresh process snapshot. */
public final class MonitorRefreshPolicy {
    /** Monitor of third-party (freezable) applications. */
    public static final int MONITOR_LIST_TYPE = 2;
    /** Monitor of every running application, system ones included. */
    public static final int ALL_MONITOR_LIST_TYPE = 3;

    public static boolean isMonitorListType(int listType) {
        return listType == MONITOR_LIST_TYPE || listType == ALL_MONITOR_LIST_TYPE;
    }

    private MonitorRefreshPolicy() {
    }

    public static boolean shouldRefresh(
            boolean appPageVisible,
            int listType,
            boolean detailVisible,
            boolean listScrolling
    ) {
        return appPageVisible
                && isMonitorListType(listType)
                && !detailVisible
                && !listScrolling;
    }
}
