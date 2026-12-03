package nep.timeline.cfreezer.hook.utils;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class InputMethodDataTest {
    @After
    public void clearActiveInputMethod() {
        InputMethodData.updateCurrentInputMethod(null, 0);
    }

    @Test
    public void derivesThePackageFromTheDefaultInputMethodComponent() {
        assertEquals(
                "com.example.keyboard",
                InputMethodData.packageFromInputMethodId("com.example.keyboard/.KeyboardService")
        );
        assertNull(InputMethodData.packageFromInputMethodId("not-a-component"));
    }

    @Test
    public void treatsOnlyTheSelectedImeForTheSameUserAsCurrent() {
        InputMethodData.updateCurrentInputMethod("com.example.keyboard/.KeyboardService", 10);

        assertTrue(InputMethodData.isCurrentInputMethod("com.example.keyboard", 10));
        assertFalse(InputMethodData.isCurrentInputMethod("com.example.keyboard", 0));
        assertFalse(InputMethodData.isCurrentInputMethod("com.other.keyboard", 10));
    }
}
