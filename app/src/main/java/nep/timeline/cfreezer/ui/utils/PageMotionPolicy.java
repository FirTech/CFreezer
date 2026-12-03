package nep.timeline.cfreezer.ui.utils;

/** Keeps motion-critical frames free from optional backdrop effects. */
public final class PageMotionPolicy {
    public static final int PAGE_TRANSITION_DURATION_MILLIS = 300;

    private PageMotionPolicy() {
    }

    public static int adjacentPageCache(boolean dashboardSettled) {
        // The dashboard's first measure must not also compose the offscreen monitor.
        // Pager still prefetches in the direction of a swipe.
        return dashboardSettled ? 0 : 1;
    }

    /**
     * The floating liquid bar (navigation style 2) samples the page through a layer backdrop.
     * Recording that layer makes every content frame (each scroll step) be drawn twice, so it is
     * only worth paying when the bar actually renders blur; with blur off the bar is an opaque
     * capsule and an empty backdrop gives an identical result.
     */
    public static boolean shouldRecordFloatingBarBackdrop(int navigationStyle, boolean blurEnabled, boolean renderEffectSupported) {
        return navigationStyle == 2 && blurEnabled && renderEffectSupported;
    }

    public static boolean shouldRenderExpensiveEffects(boolean pageMoving, boolean contentScrolling) {
        return !pageMoving;
    }
}
