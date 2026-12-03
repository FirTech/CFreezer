package nep.timeline.cfreezer.hook.utils;

import java.util.Objects;

public final class ScreenOffForegroundPolicy {
    public static final long SCREEN_OFF_GRACE_MS = 8_000L;

    private static volatile ScreenState screen = new ScreenState(true, false, 0L, null);
    private static volatile AppKey lastForegroundApp;

    private record ScreenState(boolean interactive, boolean externalDisplayOn, long unavailableSince,
                               AppKey keptApp) {}

    private ScreenOffForegroundPolicy() {
    }

    public static void recordForegroundApp(String packageName, int userId) {
        if (packageName != null && !packageName.isEmpty())
            lastForegroundApp = new AppKey(packageName, userId);
    }

    public static AppKey lastForegroundApp() {
        return lastForegroundApp;
    }

    /** Updated on the screen event handler. Preference state only affects which app is retained. */
    public static AppKey update(boolean interactive, boolean externalDisplayOn, boolean retainLast, long now) {
        ScreenState previous = screen;
        boolean wasAvailable = previous.interactive() || previous.externalDisplayOn();
        boolean available = interactive || externalDisplayOn;
        AppKey kept = available || !retainLast ? null : wasAvailable ? lastForegroundApp : previous.keptApp();
        long unavailableSince = available ? 0L : wasAvailable ? now : previous.unavailableSince();
        screen = new ScreenState(interactive, externalDisplayOn, unavailableSince, kept);
        return available ? previous.keptApp() : lastForegroundApp;
    }

    /** True when the device is interactive or an external display can still show an activity. */
    public static boolean isScreenOn() {
        ScreenState current = screen;
        return current.interactive() || current.externalDisplayOn();
    }

    public static long remainingGraceMs(long now) {
        ScreenState current = screen;
        if (current.interactive() || current.externalDisplayOn())
            return 0L;
        return Math.max(0L, current.unavailableSince() + SCREEN_OFF_GRACE_MS - now);
    }

    public static boolean shouldKeepForeground(String packageName, int userId) {
        AppKey kept = screen.keptApp();
        return kept != null && kept.userId == userId && kept.packageName.equals(packageName);
    }

    public static void resetForTests() {
        screen = new ScreenState(true, false, 0L, null);
        lastForegroundApp = null;
    }

    public static final class AppKey {
        public final String packageName;
        public final int userId;

        public AppKey(String packageName, int userId) {
            this.packageName = packageName;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj)
                return true;
            if (!(obj instanceof AppKey appKey))
                return false;
            return userId == appKey.userId && packageName.equals(appKey.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(packageName, userId);
        }
    }
}
