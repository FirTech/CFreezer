package nep.timeline.cfreezer.ui.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MainPageSessionStateTest {
    @Test
    public void coldStartUsesMainPage() {
        MainPageSessionState.resetForTest();

        assertEquals(0, MainPageSessionState.resolveInitialPage(3));
    }

    @Test
    public void warmStartUsesLastSelectedPage() {
        MainPageSessionState.resetForTest();
        MainPageSessionState.recordSelectedPage(1, 3);

        assertEquals(1, MainPageSessionState.resolveInitialPage(3));
    }

    @Test
    public void warmStartClampsLastPageToAvailablePages() {
        MainPageSessionState.resetForTest();
        MainPageSessionState.recordSelectedPage(2, 3);

        assertEquals(1, MainPageSessionState.resolveInitialPage(2));
    }
}
