package nep.timeline.cfreezer.ui.app;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class AppStateDefaultsTest {
    @Test
    public void defaultStateAllowsHorizontalPageSwipe() {
        AppState state = new AppState();

        assertTrue(state.getEnablePageUserScroll());
    }
}
