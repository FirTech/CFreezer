package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;

public class AdvancedRuntimePolicyTest {
    @Test
    public void plansDozeAndPowerSaveCommandsOnlyWhenEnabled() {
        GlobalSettings settings = new GlobalSettings();

        // Nothing enabled: power save is left alone, but a force left behind by disabling the switch
        // is released.
        assertEquals(List.of("cmd deviceidle unforce"), AdvancedRuntimePolicy.planPowerCommands(settings));

        settings.useDoze = true;
        settings.disablePowerSaveMode = true;

        // "使用 Freezer 的 Doze" means the device stays in Doze: enable it and force it, so turning the
        // switch on takes effect immediately instead of waiting for a screen event.
        assertEquals(
                List.of("cmd deviceidle enable", "cmd deviceidle force-idle"),
                AdvancedRuntimePolicy.planPowerCommands(settings)
        );
        assertTrue(AdvancedRuntimePolicy.planPowerCommands(settings).contains("cmd deviceidle force-idle"));
    }

    @Test
    public void plansStandbyCommandsForBatteryOptAndStandbyModes() {
        GlobalSettings settings = new GlobalSettings();
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.whiteApps.clear();
        appSettings.whiteApps.add("com.chat#0");
        appSettings.idleApps.clear();
        appSettings.idleApps.add("com.video#0");

        settings.superStandbyMode = false;
        settings.batteryOptControlMode = 1;
        assertEquals(
                List.of(
                        "cmd deviceidle whitelist +com.chat",
                        "cmd deviceidle whitelist -com.video",
                        "am set-inactive com.video true"
                ),
                AdvancedRuntimePolicy.planStandbyCommands(settings, appSettings)
        );

        settings.batteryOptControlMode = 3;
        assertEquals(
                List.of(
                        "cmd deviceidle whitelist +com.chat",
                        "cmd deviceidle whitelist +com.video"
                ),
                AdvancedRuntimePolicy.planStandbyCommands(settings, appSettings)
        );
    }

    @Test
    public void aNetworkWakeApplicationIsExemptFromDozeAndStandby() {
        GlobalSettings settings = new GlobalSettings();
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.whiteApps.clear();
        appSettings.idleApps.clear();
        // Same application in both lists: background network must win over the standby bucket.
        appSettings.idleApps.add("com.chat#0");
        appSettings.netReceiveApps.clear();
        appSettings.netReceiveApps.add("com.chat#0");

        settings.batteryOptControlMode = 2;
        settings.superStandbyMode = true;
        assertEquals("the standby bucket must not touch a network-wake application",
                List.of(),
                AdvancedRuntimePolicy.planStandbyCommands(settings, appSettings));
        assertEquals(
                List.of("cmd deviceidle whitelist +com.chat"),
                AdvancedRuntimePolicy.planDozeWhitelistRestore(settings, appSettings)
        );

        appSettings.idleApps.clear();
        settings.batteryOptControlMode = 0;
        settings.superStandbyMode = false;
        assertEquals(
                "the exemption must not depend on the battery-optimisation mode",
                List.of("cmd deviceidle whitelist +com.chat"),
                AdvancedRuntimePolicy.planDozeWhitelistRestore(settings, appSettings)
        );
    }

    @Test
    public void standbyModesEscalateIdlePolicy() {
        GlobalSettings settings = new GlobalSettings();
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.whiteApps.clear();
        appSettings.idleApps.clear();
        appSettings.idleApps.add("com.video#0");

        settings.superStandbyMode = true;
        settings.extremeStandbyMode = true;
        assertTrue(AdvancedRuntimePolicy.planStandbyCommands(settings, appSettings).isEmpty());
        assertTrue(StandbyTakeover.desired(0, appSettings).isEmpty());
        appSettings.idleApps.add("com.video#10");
        var entries = StandbyTakeover.desired(2, appSettings);
        assertEquals(7, entries.size()); // Three per profile and one device-wide whitelist.
        assertTrue(entries.contains(new StandbyTakeover.Entry("com.video", 10,
                StandbyTakeover.Field.RUN_ANY_IN_BACKGROUND)));
        appSettings.whiteApps.add("com.video#0");
        assertTrue(StandbyTakeover.desired(2, appSettings).isEmpty());
        appSettings.whiteApps.clear();
        appSettings.netReceiveApps.add("com.video#10");
        assertTrue(StandbyTakeover.desired(2, appSettings).isEmpty());
    }

    @Test
    public void interactiveStartupDoesNotApplyStandbyCommands() {
        GlobalSettings settings = new GlobalSettings();
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.idleApps.clear();
        appSettings.idleApps.add("com.video#0");

        settings.superStandbyMode = true;
        settings.extremeStandbyMode = true;
        settings.batteryOptControlMode = 2;

        assertTrue(AdvancedRuntimePolicy.planInteractiveStartupStandbyCommands(settings, appSettings).isEmpty());
    }

    @Test
    public void mapsCompactModesToKernelReclaimNames() {
        assertEquals("anon", AdvancedRuntimePolicy.compactReclaimName(1));
        assertEquals("file", AdvancedRuntimePolicy.compactReclaimName(2));
        assertEquals("all", AdvancedRuntimePolicy.compactReclaimName(3));
        assertEquals("all", AdvancedRuntimePolicy.compactReclaimName(99));
    }

    @Test
    public void normalizesEnabledMemoryCompactToAnEffectiveMode() {
        assertEquals(3, AdvancedRuntimePolicy.normalizeEnabledCompactMode(0));
        assertEquals(1, AdvancedRuntimePolicy.normalizeEnabledCompactMode(1));
        assertEquals(2, AdvancedRuntimePolicy.normalizeEnabledCompactMode(2));
        assertEquals(3, AdvancedRuntimePolicy.normalizeEnabledCompactMode(3));
        assertEquals(3, AdvancedRuntimePolicy.normalizeEnabledCompactMode(99));
    }

    @Test
    public void detectsPackagesThatShouldFreezeOnBoot() {
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.whiteApps.clear();
        appSettings.blackSystemApps.clear();
        appSettings.whiteApps.add("com.chat#0");
        appSettings.blackSystemApps.add("com.system.target#0");

        assertFalse(AdvancedRuntimePolicy.shouldFreezeOnBoot("com.chat#0", false, appSettings));
        assertTrue(AdvancedRuntimePolicy.shouldFreezeOnBoot("com.video#0", false, appSettings));
        assertTrue(AdvancedRuntimePolicy.shouldFreezeOnBoot("com.system.target#0", true, appSettings));
        assertFalse(AdvancedRuntimePolicy.shouldFreezeOnBoot("com.android.settings#0", true, appSettings));
    }

    @Test
    public void manualFreezePolicyMatchesWhitelistAndSystemBlacklistState() {
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.whiteApps.clear();
        appSettings.blackSystemApps.clear();
        appSettings.whiteApps.add("com.chat#0");
        appSettings.blackSystemApps.add("com.system.target#0");

        assertFalse(AdvancedRuntimePolicy.shouldFreezeTarget("com.chat#0", false, appSettings));
        assertTrue(AdvancedRuntimePolicy.shouldFreezeTarget("com.video#0", false, appSettings));
        assertTrue(AdvancedRuntimePolicy.shouldFreezeTarget("com.system.target#0", true, appSettings));

        appSettings.blackSystemApps.remove("com.system.target#0");

        assertFalse(AdvancedRuntimePolicy.shouldFreezeTarget("com.system.target#0", true, appSettings));
    }

    @Test
    public void keepsOnlyUserConfiguredFreezeTargets() {
        assertTrue(AdvancedRuntimePolicy.isConfiguredFreezeTarget("com.video#0", Set.of("com.video#0")));
        assertFalse(AdvancedRuntimePolicy.isConfiguredFreezeTarget("com.video#0", Set.of("com.other#0")));
    }

    @Test
    public void evaluatesMemoryReclaimPolicy() {
        GlobalSettings settings = new GlobalSettings();
        assertFalse(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 90));

        settings.memoryManagement = true;
        settings.memoryThreshold = 75;

        assertFalse(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 74));
        assertTrue(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 75));
        assertTrue(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 90));

        settings.memoryThreshold = 0;
        assertTrue(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 75));
    }

    @Test
    public void appliesMemoryReclaimCooldownAfterASuccessfulRun() {
        GlobalSettings settings = new GlobalSettings();
        settings.memoryManagement = true;
        settings.memoryThreshold = 75;

        assertTrue(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 80, 0L, 300_000L));
        assertFalse(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 80, 1L, 300_000L));
        assertTrue(AdvancedRuntimePolicy.shouldRunMemoryReclaim(settings, 80, 1L, 300_001L));
    }

    @Test
    public void detectsMemoryReclaimWhitelist() {
        GlobalSettings settings = new GlobalSettings();
        settings.memoryThresholdWhitelistApp.clear();
        settings.memoryThresholdWhitelistApp.add("com.chat");

        assertTrue(AdvancedRuntimePolicy.isMemoryReclaimWhitelisted("com.chat", settings));
        assertFalse(AdvancedRuntimePolicy.isMemoryReclaimWhitelisted("com.video", settings));
        assertFalse(AdvancedRuntimePolicy.isMemoryReclaimWhitelisted(null, settings));
    }

    @Test
    public void keepsFreezerUiFreezeModesAndFallsBackInvalidModesToAuto() {
        assertEquals(0, AdvancedRuntimePolicy.normalizeFreezeMethod(-1));
        assertEquals(0, AdvancedRuntimePolicy.normalizeFreezeMethod(0));
        assertEquals(0, AdvancedRuntimePolicy.normalizeFreezeMethod(1));
        assertEquals(2, AdvancedRuntimePolicy.normalizeFreezeMethod(2));
        assertEquals(3, AdvancedRuntimePolicy.normalizeFreezeMethod(3));
        assertEquals(4, AdvancedRuntimePolicy.normalizeFreezeMethod(4));
        assertEquals(0, AdvancedRuntimePolicy.normalizeFreezeMethod(5));
        assertEquals(0, AdvancedRuntimePolicy.normalizeFreezeMethod(6));
    }

    @Test
    public void showsV2PreferenceOnlyForV2FreezeMode() {
        assertFalse(AdvancedRuntimePolicy.isV2FreezeMethod(0));
        assertFalse(AdvancedRuntimePolicy.isV2FreezeMethod(1));
        assertTrue(AdvancedRuntimePolicy.isV2FreezeMethod(2));
        assertFalse(AdvancedRuntimePolicy.isV2FreezeMethod(3));
        assertFalse(AdvancedRuntimePolicy.isV2FreezeMethod(4));
        assertFalse(AdvancedRuntimePolicy.isV2FreezeMethod(5));
    }

    @Test
    public void keepsOnlySupportedV2PreferenceModes() {
        assertEquals(0, AdvancedRuntimePolicy.normalizePreferV2Mode(-1));
        assertEquals(0, AdvancedRuntimePolicy.normalizePreferV2Mode(0));
        assertEquals(1, AdvancedRuntimePolicy.normalizePreferV2Mode(1));
        assertEquals(0, AdvancedRuntimePolicy.normalizePreferV2Mode(2));
    }

    @Test
    public void migratesAPersistedV1SelectionWhenTheDeviceCannotFreezeThatWay() {
        // This device: no cgroup v1 freezer.state file, so a persisted V1 freezes nothing.
        assertEquals(0, AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(3, false));
        // A device that does support it keeps the user's choice.
        assertEquals(3, AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(3, true));
        // Other methods are never touched.
        assertEquals(2, AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(2, false));
        assertEquals(4, AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(4, false));
        assertEquals(0, AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(0, false));
    }

    @Test
    public void repairsThePlatformCompactionFlagOnlyWhenNeeded() {
        GlobalSettings settings = new GlobalSettings();

        assertFalse("nothing to repair while the compaction switch is off",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, "false"));

        settings.memoryCompact = true;
        assertTrue("a disabled platform flag with compaction requested must be repaired",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, "false"));
        assertFalse("an already-enabled flag must not be rewritten",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, "true"));
        assertFalse("an unreadable flag must not trigger a write",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, ""));
        assertFalse("a missing read must not trigger a write",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, null));
        assertTrue("surrounding whitespace from the shell read is not a value",
                AdvancedRuntimePolicy.shouldEnablePlatformCompaction(settings, " false "));
    }

    @Test
    public void platformCompactionCommandsTargetTheLiveActivityManagerFlag() {
        assertTrue(AdvancedRuntimePolicy.platformCompactionEnableCommand()
                .contains("device_config put activity_manager use_compaction true"));
        assertTrue("the read must inspect the live value, not only the stored flag",
                AdvancedRuntimePolicy.platformCompactionReadCommand().contains("use_compaction="));
    }

    @Test
    public void migratesLegacyTombstoneV2MethodToFreezerUiIndex() {
        assertEquals(2, AdvancedRuntimePolicy.migrateFreezeMethod(1, 0));
        assertEquals(0, AdvancedRuntimePolicy.migrateFreezeMethod(1, 1));
        assertEquals(3, AdvancedRuntimePolicy.migrateFreezeMethod(3, 0));
    }

    @Test
    public void mapsOnlyExecutableFreezeMethodsToUiSelections() {
        assertEquals(0, AdvancedRuntimePolicy.freezeMethodToUiSelection(0));
        assertEquals(1, AdvancedRuntimePolicy.freezeMethodToUiSelection(2));
        assertEquals(2, AdvancedRuntimePolicy.freezeMethodToUiSelection(3));
        assertEquals(3, AdvancedRuntimePolicy.freezeMethodToUiSelection(4));
        assertEquals(0, AdvancedRuntimePolicy.freezeMethodToUiSelection(1));

        assertEquals(0, AdvancedRuntimePolicy.uiSelectionToFreezeMethod(0));
        assertEquals(2, AdvancedRuntimePolicy.uiSelectionToFreezeMethod(1));
        assertEquals(3, AdvancedRuntimePolicy.uiSelectionToFreezeMethod(2));
        assertEquals(4, AdvancedRuntimePolicy.uiSelectionToFreezeMethod(3));
        assertEquals(0, AdvancedRuntimePolicy.uiSelectionToFreezeMethod(99));
    }

    @Test
    public void theDozeWhitelistRestoreCoversOnlyTheNetworkWakeList() {
        GlobalSettings settings = new GlobalSettings();
        ApplicationSettings appSettings = new ApplicationSettings();
        appSettings.netReceiveApps.clear();
        assertTrue("nothing configured: nothing must be written back",
                AdvancedRuntimePolicy.planDozeWhitelistRestore(settings, appSettings).isEmpty());

        appSettings.netReceiveApps.add("com.tencent.mm#0");
        assertEquals(
                List.of("cmd deviceidle whitelist +com.tencent.mm"),
                AdvancedRuntimePolicy.planDozeWhitelistRestore(settings, appSettings)
        );

        // The package name is the boundary to a root shell argument, so anything that is not a
        // package name must be dropped instead of executed. The user-edited "开机保持" list was
        // removed; only this derived set is restored now.
        appSettings.netReceiveApps.add("com.example; reboot#0");
        assertEquals(
                List.of("cmd deviceidle whitelist +com.tencent.mm"),
                AdvancedRuntimePolicy.planDozeWhitelistRestore(settings, appSettings)
        );
    }
}
