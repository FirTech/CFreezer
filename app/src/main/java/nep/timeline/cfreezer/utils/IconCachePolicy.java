package nep.timeline.cfreezer.utils;

/**
 * Sizing rules for the app-icon cache.
 *
 * Icons are pre-rendered into fixed-size bitmaps so the list never draws an adaptive-icon
 * {@code Drawable} (which re-runs its layers on every frame) and never upscales a small icon.
 */
public final class IconCachePolicy {
    /** Row artwork size in dp, matching AppItemCompose. */
    private static final int ICON_SIZE_DP = 58;
    private static final int MAX_ENTRIES = 512;
    private static final float MAX_SCALE = 4f;
    private static final float MIN_SCALE = 1f;

    private IconCachePolicy() {
    }

    public static int maxEntries() {
        return MAX_ENTRIES;
    }

    public static float targetPixels(float density) {
        float clamped = Math.max(MIN_SCALE, Math.min(MAX_SCALE, density));
        return ICON_SIZE_DP * clamped;
    }

    public static boolean shouldResample(int width, int height, int target) {
        return width > target || height > target;
    }

    /**
     * True when the metadata object describes an older APK than the installed one.
     *
     * <p>Keyed on {@code lastUpdateTime}: a package name and user do not change across an update, so
     * this is the only field that tells a cached {@code ApplicationInfo} apart from the current APK.
     * Unknown (0) on either side means "cannot tell" and keeps the cached entry.
     */
    public static boolean isReplaced(long cachedLastUpdateTime, long currentLastUpdateTime) {
        return cachedLastUpdateTime > 0L
                && currentLastUpdateTime > 0L
                && currentLastUpdateTime != cachedLastUpdateTime;
    }
}
