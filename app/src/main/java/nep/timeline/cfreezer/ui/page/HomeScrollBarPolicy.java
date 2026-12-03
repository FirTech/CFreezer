package nep.timeline.cfreezer.ui.page;

/**
 * Geometry for the dashboard's scroll indicator.
 *
 * <p>The bundled scroll bar only accepts {@code LazyListState} and {@code LazyGridState}; the
 * dashboard uses a staggered grid so half-width cards pack tightly instead of leaving the empty row
 * a fixed grid reserves. The indicator therefore has to be drawn from the grid's own scroll
 * position, and that arithmetic is a pure function so it is pinned by tests rather than by eye.
 */
public final class HomeScrollBarPolicy {
    /** The thumb never shrinks below this, or a long list would render an unpickable sliver. */
    private static final float MIN_THUMB_FRACTION = 0.08f;

    private HomeScrollBarPolicy() {
    }

    /**
     * The visible portion of the content, as a 0..1 fraction, which is also the thumb's height.
     *
     * @param visiblePx the viewport height in pixels
     * @param contentPx the full content height in pixels
     * @return the fraction of the content that fits on screen, clamped to
     *         {@code [MIN_THUMB_FRACTION, 1]}
     */
    public static float thumbFraction(int visiblePx, int contentPx) {
        if (visiblePx <= 0 || contentPx <= 0) {
            return 1f;
        }
        if (contentPx <= visiblePx) {
            return 1f;
        }
        float fraction = (float) visiblePx / (float) contentPx;
        return Math.max(MIN_THUMB_FRACTION, Math.min(1f, fraction));
    }

    /**
     * The thumb's top offset as a 0..1 fraction of the track.
     *
     * @param scrolledPx  how far the content has scrolled
     * @param visiblePx   the viewport height
     * @param contentPx   the full content height
     * @param thumbHeightFraction the value from {@link #thumbFraction}
     */
    public static float thumbOffsetFraction(
            int scrolledPx,
            int visiblePx,
            int contentPx,
            float thumbHeightFraction
    ) {
        int scrollable = contentPx - visiblePx;
        if (scrollable <= 0) {
            return 0f;
        }
        float progress = Math.max(0f, Math.min(1f, (float) scrolledPx / (float) scrollable));
        float travel = Math.max(0f, 1f - thumbHeightFraction);
        return progress * travel;
    }

    /** Whether an indicator is worth drawing at all. */
    public static boolean isScrollable(int visiblePx, int contentPx) {
        return visiblePx > 0 && contentPx > visiblePx;
    }
}
