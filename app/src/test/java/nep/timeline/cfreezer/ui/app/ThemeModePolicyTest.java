package nep.timeline.cfreezer.ui.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ThemeModePolicyTest {
    @Test
    public void normalizeAcceptsSystemLightAndDarkOnly() {
        assertEquals(0, ThemeModePolicy.normalize(0));
        assertEquals(1, ThemeModePolicy.normalize(1));
        assertEquals(2, ThemeModePolicy.normalize(2));
    }

    @Test
    public void normalizeFallsBackToSystemForInvalidValues() {
        assertEquals(0, ThemeModePolicy.normalize(-1));
        assertEquals(0, ThemeModePolicy.normalize(3));
    }
}
