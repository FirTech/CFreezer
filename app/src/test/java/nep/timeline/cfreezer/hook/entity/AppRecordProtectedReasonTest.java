package nep.timeline.cfreezer.hook.entity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;

public class AppRecordProtectedReasonTest {
    private static final String PACKAGE = "com.example.app";

    @Before
    public void setUp() {
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @After
    public void tearDown() {
        GlobalVars.applicationSettings = null;
    }

    private static String reason(boolean systemApp, boolean currentInputMethod, String specialReason) {
        return AppRecord.protectedReason(
                PACKAGE, 0, 10123, systemApp, currentInputMethod, specialReason, new String[]{PACKAGE});
    }

    @Test
    public void plainApplicationIsFreezable() {
        assertNull(reason(false, false, null));
    }

    @Test
    public void whitelistedApplicationIsExempt() {
        GlobalVars.applicationSettings.whiteApps.add(PACKAGE + "#0");

        assertEquals("白名单", reason(false, false, null));
    }

    @Test
    public void blacklistOutranksWhitelist() {
        GlobalVars.applicationSettings.whiteApps.add(PACKAGE + "#0");
        GlobalVars.applicationSettings.blackSystemApps.add(PACKAGE + "#0");

        assertNull(reason(false, false, null));
    }

    @Test
    public void blacklistOutranksInputMethod() {
        GlobalVars.applicationSettings.blackSystemApps.add(PACKAGE + "#0");

        assertNull(reason(false, true, null));
    }

    @Test
    public void hardProtectedPackageIsNeverFrozenEvenWhenBlacklisted() {
        GlobalVars.applicationSettings.blackSystemApps.add("com.android.phone#0");

        String reason = AppRecord.protectedReason(
                "com.android.phone", 0, 1001, true, false, null, new String[]{"com.android.phone"});

        assertEquals("内置保护", reason);
    }

    @Test
    public void inputMethodIsExemptUnlessNoExemptIsRequested() {
        assertEquals("输入法", reason(false, true, null));

        GlobalVars.applicationSettings.forceNoExemptApps.add(PACKAGE + "#0");
        assertNull(reason(false, true, null));
    }

    @Test
    public void specialServiceReasonIsReported() {
        assertEquals("无障碍", reason(false, false, "无障碍"));
    }

    @Test
    public void forceNoExemptSuppressesTheSpecialServiceReason() {
        GlobalVars.applicationSettings.forceNoExemptApps.add(PACKAGE + "#0");

        assertNull(reason(false, false, "无障碍"));
    }

    @Test
    public void systemApplicationIsExemptUnlessBlacklisted() {
        assertEquals("系统应用", reason(true, false, null));

        GlobalVars.applicationSettings.blackSystemApps.add(PACKAGE + "#0");
        assertNull(reason(true, false, null));
    }

    @Test
    public void forceBackgroundLevelCountsAsNoExempt() {
        GlobalVars.applicationSettings
                .backgroundLevelApps.put(PACKAGE + "#0", AppConfigs.BACKGROUND_LEVEL_FORCE);

        assertNull(reason(false, true, null));
    }
}
