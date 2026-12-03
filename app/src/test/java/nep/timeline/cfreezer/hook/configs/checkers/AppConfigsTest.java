package nep.timeline.cfreezer.hook.configs.checkers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;

public class AppConfigsTest {
    @After
    public void tearDown() {
        GlobalVars.applicationSettings = null;
    }

    @Test
    public void intervalUnfreezeDisabledWhenPackageKeyMissing() {
        GlobalVars.applicationSettings = new ApplicationSettings();

        assertFalse(AppConfigs.isIntervalUnfreezeApp("bin.mt.plus", 0));
    }

    @Test
    public void intervalUnfreezeEnabledOnlyWhenDelayIsPositive() {
        GlobalVars.applicationSettings = new ApplicationSettings();

        GlobalVars.applicationSettings.intervalUnfreezeApps.put("bin.mt.plus#0", 10);
        assertTrue(AppConfigs.isIntervalUnfreezeApp("bin.mt.plus", 0));

        GlobalVars.applicationSettings.intervalUnfreezeApps.put("bin.mt.plus#0", 0);
        assertFalse(AppConfigs.isIntervalUnfreezeApp("bin.mt.plus", 0));
    }

    @Test
    public void networkReceiveEnabledOnlyForConfiguredApplication() {
        GlobalVars.applicationSettings = new ApplicationSettings();
        GlobalVars.applicationSettings.netReceiveApps.add("com.tencent.mm#0");

        assertTrue(AppConfigs.isNetworkReceiveApp("com.tencent.mm", 0));
        assertFalse(AppConfigs.isNetworkReceiveApp("com.tencent.mm", 10));
        assertFalse(AppConfigs.isNetworkReceiveApp("com.example.app", 0));
    }
}
