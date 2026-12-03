package nep.timeline.cfreezer.hook.configs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

public class ConfigSafetyMigrationTest {
    @Test
    public void migratesOldBootSensitiveConfigToSafeDefaultsOnce() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.fullyAutomatic = true;
        globalSettings.bootFreeze = true;
        globalSettings.binderMode = 0;
        globalSettings.getProviderProcessingMode = 2;
        globalSettings.foregroundLastAppWhenScreenOff = true;
        globalSettings.disableClearTask = true;
        globalSettings.memoryManagement = true;
        globalSettings.useDoze = true;
        globalSettings.superStandbyMode = true;
        globalSettings.extremeStandbyMode = true;

        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.blackSystemApps.add("android#0");
        applicationSettings.blackSystemApps.add("com.example.system#0");
        applicationSettings.killProcessList.add("com.android.systemui#0:systemui");

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));

        assertEquals(ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION, globalSettings.bootSafeMigrationVersion);
        assertFalse(globalSettings.fullyAutomatic);
        assertFalse(globalSettings.bootFreeze);
        assertEquals(5, globalSettings.binderMode);
        assertEquals(0, globalSettings.getProviderProcessingMode);
        assertFalse(globalSettings.foregroundLastAppWhenScreenOff);
        assertFalse(globalSettings.disableClearTask);
        assertFalse(globalSettings.memoryManagement);
        assertFalse(globalSettings.useDoze);
        assertFalse(globalSettings.superStandbyMode);
        assertFalse(globalSettings.extremeStandbyMode);
        assertFalse(applicationSettings.blackSystemApps.contains("android#0"));
        assertTrue(applicationSettings.blackSystemApps.contains("com.example.system#0"));
        assertFalse(applicationSettings.killProcessList.contains("com.android.systemui#0:systemui"));
    }

    @Test
    public void doesNotOverrideUserConfigAfterMigrationVersionIsCurrent() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        globalSettings.fullyAutomatic = true;
        globalSettings.bootFreeze = true;
        globalSettings.binderMode = 2;
        globalSettings.getProviderProcessingMode = 4;

        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;
        applicationSettings.whiteApps.clear();

        assertFalse(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));

        assertTrue(globalSettings.fullyAutomatic);
        assertTrue(globalSettings.bootFreeze);
        assertEquals(2, globalSettings.binderMode);
        assertEquals(4, globalSettings.getProviderProcessingMode);
        assertFalse(applicationSettings.whiteApps.contains("com.tencent.mm#0"));
        assertFalse(applicationSettings.whiteApps.contains("com.tencent.mm#999"));
    }

    @Test
    public void normalizesInvalidValuesEvenAfterMigration() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompactionCapabilityVersion = 1;
        globalSettings.binderMode = 4;
        globalSettings.getProviderProcessingMode = 9;
        globalSettings.freezeInterval = -1;
        globalSettings.temporaryInterval = 120_000L;

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, new ApplicationSettings()));

        assertEquals(5, globalSettings.binderMode);
        assertEquals(0, globalSettings.getProviderProcessingMode);
        assertEquals(5000L, globalSettings.freezeInterval);
        assertEquals(60_000L, globalSettings.temporaryInterval);
    }

    @Test
    public void requiresFreshOptInWhenCompactionBecomesAvailable() {
        GlobalSettings globalSettings = new GlobalSettings();
        globalSettings.bootSafeMigrationVersion = ConfigSafetyMigration.CURRENT_BOOT_SAFE_VERSION;
        globalSettings.memoryCompact = true;
        ApplicationSettings applicationSettings = new ApplicationSettings();
        applicationSettings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;

        assertTrue(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertFalse(globalSettings.memoryCompact);
        assertEquals(1, globalSettings.memoryCompactionCapabilityVersion);

        globalSettings.memoryCompact = true;
        assertFalse(ConfigSafetyMigration.migrate(globalSettings, applicationSettings));
        assertTrue(globalSettings.memoryCompact);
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
