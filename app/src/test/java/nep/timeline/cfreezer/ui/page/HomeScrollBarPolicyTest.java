package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HomeScrollBarPolicyTest {
    private static final float EPSILON = 0.0001f;

    @Test
    public void thumbFillsTheTrackWhenEverythingFits() {
        assertEquals(1f, HomeScrollBarPolicy.thumbFraction(1000, 800), EPSILON);
        assertEquals(1f, HomeScrollBarPolicy.thumbFraction(1000, 1000), EPSILON);
        assertFalse(HomeScrollBarPolicy.isScrollable(1000, 1000));
    }

    @Test
    public void thumbShrinksWithMoreContent() {
        float half = HomeScrollBarPolicy.thumbFraction(1000, 2000);
        float quarter = HomeScrollBarPolicy.thumbFraction(1000, 4000);

        assertEquals(0.5f, half, EPSILON);
        assertEquals(0.25f, quarter, EPSILON);
        assertTrue(quarter < half);
    }

    @Test
    public void thumbNeverShrinksBelowTheMinimumPickableSize() {
        // A ten-thousand-row content would otherwise render a sub-pixel thumb.
        assertEquals(0.08f, HomeScrollBarPolicy.thumbFraction(1000, 10_000_000), EPSILON);
    }

    @Test
    public void degenerateSizesDoNotProduceNaNOrNegativeValues() {
        assertEquals(1f, HomeScrollBarPolicy.thumbFraction(0, 0), EPSILON);
        assertEquals(1f, HomeScrollBarPolicy.thumbFraction(-5, 100), EPSILON);
        assertEquals(1f, HomeScrollBarPolicy.thumbFraction(500, 0), EPSILON);
        assertEquals(0f, HomeScrollBarPolicy.thumbOffsetFraction(0, 0, 0, 0.5f), EPSILON);
    }

    @Test
    public void offsetRunsFromTopToBottomOfTheTrack() {
        float thumb = HomeScrollBarPolicy.thumbFraction(1000, 4000);

        assertEquals(0f, HomeScrollBarPolicy.thumbOffsetFraction(0, 1000, 4000, thumb), EPSILON);
        // Scrolled all the way: the thumb's bottom edge meets the track's bottom edge.
        assertEquals(0.75f, HomeScrollBarPolicy.thumbOffsetFraction(3000, 1000, 4000, thumb), EPSILON);
        assertEquals(0.375f, HomeScrollBarPolicy.thumbOffsetFraction(1500, 1000, 4000, thumb), EPSILON);
    }

    @Test
    public void offsetIsClampedWhenScrollPositionOvershoots() {
        float thumb = 0.5f;

        assertEquals(0f, HomeScrollBarPolicy.thumbOffsetFraction(-999, 1000, 2000, thumb), EPSILON);
        assertEquals(0.5f, HomeScrollBarPolicy.thumbOffsetFraction(99999, 1000, 2000, thumb), EPSILON);
    }

    @Test
    public void isScrollableRequiresRealOverflow() {
        assertTrue(HomeScrollBarPolicy.isScrollable(1000, 1001));
        assertFalse(HomeScrollBarPolicy.isScrollable(1000, 1000));
        assertFalse(HomeScrollBarPolicy.isScrollable(0, 5000));
    }
}
