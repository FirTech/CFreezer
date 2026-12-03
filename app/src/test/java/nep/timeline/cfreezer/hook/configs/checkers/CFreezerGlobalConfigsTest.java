package nep.timeline.cfreezer.hook.configs.checkers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.backend.FreezeBackendType;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

public class CFreezerGlobalConfigsTest {
    @Before
    public void setUp() {
        GlobalVars.globalSettings = new GlobalSettings();
    }

    @Test
    public void returnsConfiguredIntervalsWhenPositive() {
        GlobalVars.globalSettings.freezeInterval = 4100;
        GlobalVars.globalSettings.temporaryInterval = 4200;
        GlobalVars.globalSettings.binderInterval = 4300;

        assertEquals(4100L, GlobalConfigs.freezeInterval());
        assertEquals(4200L, GlobalConfigs.temporaryInterval());
        assertEquals(4300L, GlobalConfigs.binderInterval());
    }

    @Test
    public void fallsBackToDefaultsForMissingOrInvalidConfig() {
        GlobalVars.globalSettings.freezeInterval = 0;
        GlobalVars.globalSettings.temporaryInterval = -1;
        GlobalVars.globalSettings.binderInterval = 0;

        assertEquals(5000L, GlobalConfigs.freezeInterval());
        assertEquals(3000L, GlobalConfigs.temporaryInterval());
        assertEquals(3000L, GlobalConfigs.binderInterval());

        GlobalVars.globalSettings = null;

        assertEquals(5000L, GlobalConfigs.freezeInterval());
        assertEquals(3000L, GlobalConfigs.temporaryInterval());
        assertEquals(3000L, GlobalConfigs.binderInterval());
        assertFalse(GlobalConfigs.ignorePushBroadcasts());
    }

    @Test
    public void readsPushBroadcastPolicy() {
        assertFalse(GlobalConfigs.ignorePushBroadcasts());

        GlobalVars.globalSettings.ignorePushBroadcasts = true;

        assertTrue(GlobalConfigs.ignorePushBroadcasts());
    }

    @Test
    public void readsForegroundServiceAndTaskRemovalPolicies() {
        assertFalse(GlobalConfigs.disableClearTask());
        assertFalse(GlobalConfigs.foregroundLastAppWhenScreenOff());
        assertEquals(0, GlobalConfigs.getProviderProcessingMode());

        GlobalVars.globalSettings.disableClearTask = true;
        GlobalVars.globalSettings.foregroundLastAppWhenScreenOff = true;
        GlobalVars.globalSettings.getProviderProcessingMode = 2;

        assertTrue(GlobalConfigs.disableClearTask());
        assertTrue(GlobalConfigs.foregroundLastAppWhenScreenOff());
        assertEquals(2, GlobalConfigs.getProviderProcessingMode());
    }

    @Test
    public void keepsLowAccuracyLocationOnlyWhenAllowed() {
        assertTrue(GlobalConfigs.shouldKeepLocationProvider("gps"));
        assertTrue(GlobalConfigs.shouldKeepLocationProvider("network"));
        assertTrue(GlobalConfigs.shouldKeepLocationProvider("passive"));

        GlobalVars.globalSettings.allowNonHighAccuracyLocation = false;

        assertTrue(GlobalConfigs.shouldKeepLocationProvider("gps"));
        assertFalse(GlobalConfigs.shouldKeepLocationProvider("network"));
        assertFalse(GlobalConfigs.shouldKeepLocationProvider("passive"));
        assertFalse(GlobalConfigs.shouldKeepLocationProvider(null));
    }

    @Test
    public void loadsOnlyTheExplicitProfessionalEventBackend() {
        assertFalse(GlobalConfigs.shouldStartAndroidBinderHooks());
        assertFalse(GlobalConfigs.shouldStartKernelBinderService());

        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.liteMode = false;
        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.MILLET.persistedValue();
        assertTrue(GlobalConfigs.shouldStartAndroidBinderHooks());
        assertFalse(GlobalConfigs.shouldStartKernelBinderService());
        assertTrue(GlobalConfigs.shouldHandleAndroidBinderEvent());
        assertFalse(GlobalConfigs.shouldHandleKernelBinderEvent());
        assertTrue(GlobalConfigs.shouldHandleMilletEvent());
        assertFalse(GlobalConfigs.shouldHandleHansEvent());

        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.REKERNEL_KERNEL.persistedValue();
        assertFalse(GlobalConfigs.shouldStartAndroidBinderHooks());
        assertTrue(GlobalConfigs.shouldStartKernelBinderService());
        assertFalse(GlobalConfigs.shouldHandleAndroidBinderEvent());
        assertTrue(GlobalConfigs.shouldHandleKernelBinderEvent());

        GlobalVars.globalSettings.fullyAutomatic = true;
        assertFalse(GlobalConfigs.shouldStartAndroidBinderHooks());
        assertFalse(GlobalConfigs.shouldStartKernelBinderService());
        assertFalse(GlobalConfigs.shouldHandleAndroidBinderEvent());
        assertFalse(GlobalConfigs.shouldHandleKernelBinderEvent());
    }

    @Test
    public void enablesOomAdjustmentOnlyInProfessionalMode() {
        GlobalVars.globalSettings.computeOOM = true;
        assertFalse(GlobalConfigs.shouldComputeOom());

        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.liteMode = false;
        assertTrue(GlobalConfigs.shouldComputeOom());

        GlobalVars.globalSettings.fullyAutomatic = true;
        assertFalse(GlobalConfigs.shouldComputeOom());
    }

    @Test
    public void vivoBackendIsExclusiveToItsOwnHooks() {
        assertFalse(GlobalConfigs.shouldHandleVivoEvent());
        assertFalse(GlobalConfigs.shouldHandleVivoNetworkEvent());

        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.liteMode = false;
        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.VIVO.persistedValue();

        assertTrue(GlobalConfigs.shouldHandleVivoEvent());
        assertFalse(GlobalConfigs.shouldHandleMilletEvent());
        assertFalse(GlobalConfigs.shouldHandleHansEvent());
        assertFalse(GlobalConfigs.shouldStartAndroidBinderHooks());
        assertFalse(GlobalConfigs.shouldStartKernelBinderService());
    }

    @Test
    public void vivoNetworkEventAlsoNeedsAPublishedProbeResult() {
        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.liteMode = false;
        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.VIVO.persistedValue();

        assertTrue(GlobalConfigs.shouldHandleVivoEvent());
        assertFalse(GlobalConfigs.shouldHandleVivoNetworkEvent());
    }

    @Test
    public void vivoEventsStayOffInLiteAndFullyAutomaticModes() {
        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.VIVO.persistedValue();

        GlobalVars.globalSettings.liteMode = true;
        assertFalse(GlobalConfigs.shouldHandleVivoEvent());

        GlobalVars.globalSettings.liteMode = false;
        GlobalVars.globalSettings.fullyAutomatic = true;
        assertFalse(GlobalConfigs.shouldHandleVivoEvent());
    }
}
