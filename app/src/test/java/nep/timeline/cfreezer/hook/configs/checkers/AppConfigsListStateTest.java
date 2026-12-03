package nep.timeline.cfreezer.hook.configs.checkers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;

public class AppConfigsListStateTest {
    @After
    public void tearDown() {
        GlobalVars.applicationSettings = null;
    }

    @Test
    public void missingSettingsReportNoMembership() {
        GlobalVars.applicationSettings = null;

        AppConfigs.ListState lists = AppConfigs.listState("com.example.app", 0, null);

        assertFalse(lists.whitelisted);
        assertFalse(lists.blacklisted);
        assertFalse(lists.forceNoExempt);
    }

    @Test
    public void bothListsReportedFromTheSameRead() {
        ApplicationSettings settings = new ApplicationSettings();
        settings.whiteApps.add("com.example.app#0");
        settings.blackSystemApps.add("com.example.app#0");
        GlobalVars.applicationSettings = settings;

        AppConfigs.ListState lists = AppConfigs.listState("com.example.app", 0, null);

        assertTrue(lists.whitelisted);
        assertTrue(lists.blacklisted);
    }

    @Test
    public void sharedUidMemberCarriesTheBlacklistDeclaration() {
        ApplicationSettings settings = new ApplicationSettings();
        settings.blackSystemApps.add("com.example.shared#0");
        GlobalVars.applicationSettings = settings;

        AppConfigs.ListState lists = AppConfigs.listState(
                "com.example.app", 0, new String[]{"com.example.app", "com.example.shared"});

        assertTrue(lists.blacklisted);
    }

    @Test
    public void forceBackgroundLevelCountsAsNoExempt() {
        ApplicationSettings settings = new ApplicationSettings();
        settings.backgroundLevelApps.put("com.example.app#0", AppConfigs.BACKGROUND_LEVEL_FORCE);
        GlobalVars.applicationSettings = settings;

        assertTrue(AppConfigs.listState("com.example.app", 0, null).forceNoExempt);
    }

    @Test
    public void foregroundServiceLevelIsNotNoExempt() {
        ApplicationSettings settings = new ApplicationSettings();
        settings.backgroundLevelApps.put(
                "com.example.app#0", AppConfigs.BACKGROUND_LEVEL_FOREGROUND_SERVICE);
        GlobalVars.applicationSettings = settings;

        assertFalse(AppConfigs.listState("com.example.app", 0, null).forceNoExempt);
    }

    @Test
    public void otherUserDoesNotLeakIntoThisUserDecision() {
        ApplicationSettings settings = new ApplicationSettings();
        settings.blackSystemApps.add("com.example.app#10");
        GlobalVars.applicationSettings = settings;

        assertFalse(AppConfigs.listState("com.example.app", 0, null).blacklisted);
    }
}
