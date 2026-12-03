package nep.timeline.cfreezer.hook.configs;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;

public class ApplicationPolicyChangeDetectorTest {
    @Test
    public void detectsDisabledBackgroundPlaybackChangeForAffectedAppOnly() {
        ApplicationSettings before = new ApplicationSettings();
        ApplicationSettings after = new ApplicationSettings();
        after.disabledBackgroundPlayApps.add("com.example.player#0");

        assertTrue(ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                before, after, "com.example.player", 0));
        assertFalse(ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                before, after, "com.example.other", 0));
    }

    @Test
    public void detectsForceNoExemptChange() {
        ApplicationSettings before = new ApplicationSettings();
        ApplicationSettings after = new ApplicationSettings();
        after.forceNoExemptApps.add("com.example.player#10");

        assertTrue(ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                before, after, "com.example.player", 10));
    }

    @Test
    public void detectsBlacklistChangeForRelatedPackageInSameUid() {
        ApplicationSettings before = new ApplicationSettings();
        ApplicationSettings after = new ApplicationSettings();
        after.blackSystemApps.add("com.example.system.target#0");

        assertTrue(ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                before,
                after,
                "com.example.system.process",
                0,
                new String[] { "com.example.system.process", "com.example.system.target" }
        ));
    }

    @Test
    public void ignoresNonRuntimeSettings() {
        ApplicationSettings before = new ApplicationSettings();
        ApplicationSettings after = new ApplicationSettings();
        after.networkCheckApps.add("com.example.player#0");
        after.bluetoothCheckApps.add("com.example.player#0");

        assertFalse(ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                before, after, "com.example.player", 0));
    }

    @Test
    public void detectsProcessPolicyChangeForTheConfiguredProcessOnly() {
        ApplicationSettings before = new ApplicationSettings();
        ApplicationSettings after = new ApplicationSettings();
        after.whiteProcessList.add("com.example.player:worker#0");

        assertTrue(ApplicationPolicyChangeDetector.hasProcessPolicyChanged(
                before, after, "com.example.player:worker", 0));
        assertFalse(ApplicationPolicyChangeDetector.hasProcessPolicyChanged(
                before, after, "com.example.player:other", 0));
    }
}
