package nep.timeline.cfreezer.ui.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PageMotionPolicyTest {
    @Test
    public void skipsOffscreenCompositionWhenTheDashboardSettles() {
        assertEquals(0, PageMotionPolicy.adjacentPageCache(true));
        assertEquals(1, PageMotionPolicy.adjacentPageCache(false));
    }

    @Test
    public void usesMaterialDurationForPageTransitions() {
        assertEquals(300, PageMotionPolicy.PAGE_TRANSITION_DURATION_MILLIS);
    }

    @Test
    public void floatingLiquidBarRecordsContentOnlyWhenBlurIsActive() {
        assertTrue(PageMotionPolicy.shouldRecordFloatingBarBackdrop(2, true, true));
        assertFalse(PageMotionPolicy.shouldRecordFloatingBarBackdrop(2, false, true));
    }

    @Test
    public void otherBarsOrUnsupportedRenderEffectNeverRecordTheFloatingBackdrop() {
        assertFalse(PageMotionPolicy.shouldRecordFloatingBarBackdrop(0, true, true));
        assertFalse(PageMotionPolicy.shouldRecordFloatingBarBackdrop(1, true, true));
        assertFalse(PageMotionPolicy.shouldRecordFloatingBarBackdrop(2, true, false));
    }

    @Test
    public void keepsStableBackdropDuringVerticalContentScrolling() {
        assertTrue(PageMotionPolicy.shouldRenderExpensiveEffects(false, false));
        assertFalse(PageMotionPolicy.shouldRenderExpensiveEffects(true, false));
        assertTrue(PageMotionPolicy.shouldRenderExpensiveEffects(false, true));
    }
}
