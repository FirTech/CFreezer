package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;

public class CoreActivationTest {
    @Test public void managerInjectionDoesNotActivateTheSystemCore() {
        int version = GlobalVars.XposedVersion;
        try {
            GlobalVars.XposedVersion = 42;
            assertFalse(CoreActivation.isActive(null));
        } finally {
            GlobalVars.XposedVersion = version;
        }
    }

    @Test public void theMarkerIsOnlyUsedForItsVersionField() {
        String marker = "bootId=abc version=102 process=android";
        assertEquals("102", CoreActivation.parseXposedMarkerValue(marker, "version"));
        assertEquals("", CoreActivation.parseXposedMarkerValue(marker, "missing"));
    }
}
