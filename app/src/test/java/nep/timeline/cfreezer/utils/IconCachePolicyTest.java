package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class IconCachePolicyTest {
    @Test
    public void keepsEnoughIconsForABusyDevice() {
        assertTrue(IconCachePolicy.maxEntries() >= 512);
    }

    @Test
    public void iconSizeMatchesTheListRowArtwork() {
        // AppItemCompose draws the icon at 58dp; 3x covers the densest current displays.
        assertEquals(58 * 3f, IconCachePolicy.targetPixels(3f), 0.01f);
        assertEquals(58 * 1f, IconCachePolicy.targetPixels(1f), 0.01f);
    }

    @Test
    public void aReplacedApkInvalidatesTheCachedIcon() {
        assertTrue(IconCachePolicy.isReplaced(1_700_000_000_000L, 1_700_000_100_000L));
        assertFalse(IconCachePolicy.isReplaced(1_700_000_000_000L, 1_700_000_000_000L));
    }

    @Test
    public void unknownTimestampsNeverInvalidate() {
        // A package the platform does not report a stamp for must not lose its icon on every frame.
        assertFalse(IconCachePolicy.isReplaced(0L, 1_700_000_000_000L));
        assertFalse(IconCachePolicy.isReplaced(1_700_000_000_000L, 0L));
        assertFalse(IconCachePolicy.isReplaced(0L, 0L));
    }

    @Test
    public void targetPixelsStayWithinSaneBoundsForExtremeDensities() {
        assertEquals(58 * 4f, IconCachePolicy.targetPixels(9f), 0.01f);
        assertEquals(58 * 1f, IconCachePolicy.targetPixels(0f), 0.01f);
    }

    @Test
    public void oversizedIconsAreShrunkButSmallOnesAreNotUpscaled() {
        assertTrue(IconCachePolicy.shouldResample(232, 174, 174));
        assertTrue(IconCachePolicy.shouldResample(175, 232, 174));
        assertFalse(IconCachePolicy.shouldResample(174, 174, 174));
        assertFalse(IconCachePolicy.shouldResample(96, 96, 174));
    }
}
