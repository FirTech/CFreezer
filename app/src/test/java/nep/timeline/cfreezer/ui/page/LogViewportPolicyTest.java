package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LogViewportPolicyTest {
    @Test
    public void keepsTheLogViewportWidthWhenEveryLineFits() {
        assertEquals(360, LogViewportPolicy.contentWidthPx(360, 12, 10f));
    }

    @Test
    public void createsOneContentWidthThatCoversTheLongestLine() {
        assertEquals(720, LogViewportPolicy.contentWidthPx(360, 72, 10f));
    }
}
