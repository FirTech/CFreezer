package nep.timeline.cfreezer.configs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;

public class ConfigSafetyMigrationTest {
    @Test
    public void doesNotForceWechatBackIntoWhitelistAfterUserRemovesIt() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;
        applicationSettings.whiteApps.clear();

        assertFalse(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertFalse(applicationSettings.whiteApps.contains("com.tencent.mm#0"));
        assertFalse(applicationSettings.whiteApps.contains("com.tencent.mm#999"));
    }

    @Test
    public void removesLegacyHardProtectedTelephonyTargetsFromBlacklist() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.blackSystemApps.add("com.android.phone#0");

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertFalse(applicationSettings.blackSystemApps.contains("com.android.phone#0"));
    }

    @Test
    public void upgradesLegacyOomLevelsToTheNearestFixedPriorityTier() {
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomPriorityApps.put("com.example.medium#0", 1);
        applicationSettings.oomPriorityApps.put("com.example.high#0", 2);

        assertTrue(ConfigSafetyMigration.migrate(new GlobalSettings(), applicationSettings));
        assertEquals(ApplicationSettings.OOM_ADJ_SCHEMA_VERSION, applicationSettings.oomAdjSchemaVersion);
        assertEquals(Integer.valueOf(800), applicationSettings.oomPriorityApps.get("com.example.medium#0"));
        assertEquals(Integer.valueOf(800), applicationSettings.oomPriorityApps.get("com.example.high#0"));
    }

    @Test
    public void requiresFreshOptInWhenCompactionBecomesAvailable() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompact = true;

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, new ApplicationSettings()));
        assertFalse(globalSettings.memoryCompact);
        assertEquals(1, globalSettings.memoryCompactionCapabilityVersion);
    }

    @Test
    public void upgradesFrameworkLogModeToTheSingleFileSinkOnce() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = 2;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        globalSettings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_FRAMEWORK;
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertEquals(GlobalSettings.LOG_PRINT_MODE_FILE, globalSettings.logPrintMode);
        assertEquals(ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION, globalSettings.bootSafeMigrationVersion);

        // Only once: a user who goes back to framework mode afterwards keeps that choice.
        globalSettings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_FRAMEWORK;
        assertFalse(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertEquals(GlobalSettings.LOG_PRINT_MODE_FRAMEWORK, globalSettings.logPrintMode);
    }

    @Test
    public void preservesCloseModeDuringTheLogSinkUpgrade() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = 2;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        globalSettings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_CLOSE;
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertEquals("logging switched off stays off",
                GlobalSettings.LOG_PRINT_MODE_CLOSE, globalSettings.logPrintMode);
    }

    @Test
    public void migratesLegacyNoExemptPolicyAndRemovesPerAppBinderFreeze() {
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.forceNoExemptApps.add("com.example.force#0");
        applicationSettings.binderFreezeApps.add("com.example.binder#0");

        assertTrue(ConfigSafetyMigration.migrate(new GlobalSettings(), applicationSettings));

        assertEquals(Integer.valueOf(1), applicationSettings.backgroundLevelApps.get("com.example.force#0"));
        assertTrue(applicationSettings.forceNoExemptApps.isEmpty());
        assertTrue(applicationSettings.binderFreezeApps.isEmpty());
    }
}
