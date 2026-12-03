package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ResizeDragSessionTest {
    @Test
    public void smallDeltasAccumulateToGrowAWholeRow() {
        ResizeDragSession session = new ResizeDragSession();
        session.start(HomeCardLayout.ticksForRows(3), 8f);
        int result = 0;
        for (int i = 0; i < 32; i++) {
            result = session.dragBy(1f);
        }
        assertEquals(HomeCardLayout.ticksForRows(4), result);
    }

    @Test
    public void smallNegativeDeltasAccumulateToShrinkAWholeRow() {
        ResizeDragSession session = new ResizeDragSession();
        session.start(HomeCardLayout.ticksForRows(3), 8f);
        int result = 0;
        for (int i = 0; i < 32; i++) {
            result = session.dragBy(-1f);
        }
        assertEquals(HomeCardLayout.ticksForRows(2), result);
    }

    @Test
    public void reversalUsesTotalDisplacementFromCapturedStart() {
        ResizeDragSession session = new ResizeDragSession();
        int start = HomeCardLayout.ticksForRows(3);
        session.start(start, 8f);
        assertEquals(HomeCardLayout.ticksForRows(4), session.dragBy(32f));
        assertEquals(start, session.dragBy(-32f));
    }

    @Test
    public void newDragDiscardsThePreviousRemainder() {
        ResizeDragSession session = new ResizeDragSession();
        int start = HomeCardLayout.ticksForRows(3);
        session.start(start, 8f);
        session.dragBy(7f);
        session.end();
        session.start(start, 8f);
        assertEquals(start, session.dragBy(1f));
    }

    @Test
    public void totalDisplacementIsClampedAtBothBounds() {
        ResizeDragSession session = new ResizeDragSession();
        session.start(HomeCardLayout.ticksForRows(3), 8f);
        assertEquals(HomeCardLayout.MAX_TICKS, session.dragBy(10000f));
        assertEquals(HomeCardLayout.MIN_TICKS, session.dragBy(-20000f));
    }
}
