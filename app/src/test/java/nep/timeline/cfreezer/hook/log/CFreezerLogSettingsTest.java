package nep.timeline.cfreezer.hook.log;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

public class CFreezerLogSettingsTest {
    @Before
    public void setUp() {
        GlobalVars.globalSettings = new GlobalSettings();
    }

    @Test
    public void closesAllLogsWhenPrintModeIsClose() {
        GlobalVars.globalSettings.logPrintMode = 2;

        assertFalse(Log.shouldWrite("信息"));
        assertFalse(Log.shouldWrite("调试"));
        assertFalse(Log.shouldWrite("错误"));
    }

    @Test
    public void hidesDebugLogsUnlessDebugLevelIsEnabled() {
        GlobalVars.globalSettings.logPrintMode = 1;
        GlobalVars.globalSettings.logLevelMode = 0;

        assertTrue(Log.shouldWrite("信息"));
        assertFalse(Log.shouldWrite("调试"));

        GlobalVars.globalSettings.logLevelMode = 1;

        assertTrue(Log.shouldWrite("调试"));
    }

    @Test
    public void singleSinkPerPrintMode() {
        GlobalVars.globalSettings.logPrintMode = 0;
        assertTrue(Log.shouldWriteToXposed());
        assertFalse(Log.shouldWriteToFile());

        GlobalVars.globalSettings.logPrintMode = 1;
        assertFalse(Log.shouldWriteToXposed());
        assertTrue(Log.shouldWriteToFile());

        GlobalVars.globalSettings.logPrintMode = 2;
        assertFalse(Log.shouldWriteToXposed());
        assertFalse(Log.shouldWriteToFile());
    }
}
