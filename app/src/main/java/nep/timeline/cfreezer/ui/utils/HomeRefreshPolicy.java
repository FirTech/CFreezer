package nep.timeline.cfreezer.ui.utils;

public final class HomeRefreshPolicy {
    public static final long INTERVAL_MS = 2000L;

    private HomeRefreshPolicy() { }

    public static boolean shouldRefresh(boolean foreground, boolean homeSettled,
                                        boolean interactive, boolean overlayVisible, boolean enabled) {
        return foreground && homeSettled && interactive && !overlayVisible && enabled;
    }
}
