package nep.timeline.cfreezer.hook.configs.checkers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

/**
 * The "使用 Freezer 的 Doze" switch is the single statement of intent behind the module's Doze force:
 * when it is on, the device is held in Doze; when it is off, no force is issued and any existing one
 * is released.
 */
public class GlobalConfigsDozeTest {
    @After public void tearDown() {
        GlobalVars.globalSettings = null;
    }

    @Test public void noSettingsMeansNoForce() {
        GlobalVars.globalSettings = null;
        assertFalse(GlobalConfigs.dozeForcedWhileScreenOff());
    }

    @Test public void theSwitchAloneDecidesTheForce() {
        GlobalVars.globalSettings = new GlobalSettings();
        assertFalse(GlobalConfigs.dozeForcedWhileScreenOff());

        GlobalVars.globalSettings.useDoze = true;
        assertTrue(GlobalConfigs.dozeForcedWhileScreenOff());

        GlobalVars.globalSettings.useDoze = false;
        assertFalse(GlobalConfigs.dozeForcedWhileScreenOff());
    }
}
