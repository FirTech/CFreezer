package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.EnumMap;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.backend.BackendCapability;
import nep.timeline.cfreezer.hook.backend.FreezeBackendRegistry;
import nep.timeline.cfreezer.hook.backend.FreezeBackendType;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.utils.FreezeVerificationResult;
import nep.timeline.cfreezer.hook.utils.FrozenRW;

public class CFreezerServiceTest {
    @Before
    public void setUp() {
        GlobalVars.globalSettings = new GlobalSettings();
        GlobalVars.applicationSettings = new ApplicationSettings();
        FreezeBackendRegistry.publishCapabilities(new EnumMap<>(FreezeBackendType.class));
    }

    @Test
    public void onlyRolledBackV2VerificationFailuresCanBeRetried() {
        var notFrozen = new FreezeVerificationResult(
                FrozenRW.Method.V2, FreezeVerificationResult.Status.NOT_FROZEN, true, "/cgroup.freeze");
        assertTrue(CFreezerService.canRetryV2Verification(notFrozen, true));
        assertFalse(CFreezerService.canRetryV2Verification(notFrozen, false));
        var unreadable = new FreezeVerificationResult(
                FrozenRW.Method.V2, FreezeVerificationResult.Status.UNVERIFIABLE, true, "/cgroup.freeze");
        assertTrue(CFreezerService.canRetryV2Verification(unreadable, true));
        var cancelFailed = new FreezeVerificationResult(
                FrozenRW.Method.V2, FreezeVerificationResult.Status.CANCEL_FAILED, true, "/cgroup.freeze");
        assertFalse(CFreezerService.canRetryV2Verification(cancelFailed, true));
        var writeFailed = new FreezeVerificationResult(
                FrozenRW.Method.V2, FreezeVerificationResult.Status.WRITE_FAILED, false, null);
        assertFalse(CFreezerService.canRetryV2Verification(writeFailed, true));
        var stopUnconfirmed = new FreezeVerificationResult(
                FrozenRW.Method.SIGSTOP, FreezeVerificationResult.Status.NOT_FROZEN, true, null);
        assertFalse(CFreezerService.canRetryV2Verification(stopUnconfirmed, true));
    }

    @Test
    public void unavailableNetworkSentinelDoesNotKeepSocketsAlive() {
        GlobalVars.applicationSettings.networkSentinelApps.add("com.tencent.mm#0");

        assertTrue(CFreezerService.shouldDestroyNetworkSockets("com.tencent.mm", 0));
    }

    @Test
    public void ordinaryFrozenAppsDestroySockets() {
        assertTrue(CFreezerService.shouldDestroyNetworkSockets("com.example.app", 0));
    }

    @Test
    public void networkReceiveAppsKeepExistingSocketsAlive() {
        GlobalVars.applicationSettings.netReceiveApps.add("com.tencent.mm#0");
        GlobalVars.globalSettings.proMode = true;
        GlobalVars.globalSettings.liteMode = false;
        GlobalVars.globalSettings.advancedFreezeBackend = FreezeBackendType.REKERNEL_KERNEL.persistedValue();
        EnumMap<FreezeBackendType, BackendCapability> capabilities =
                new EnumMap<>(FreezeBackendType.class);
        capabilities.put(
                FreezeBackendType.REKERNEL_KERNEL,
                BackendCapability.available(FreezeBackendType.REKERNEL_KERNEL)
        );
        FreezeBackendRegistry.publishCapabilities(capabilities);

        assertFalse(CFreezerService.shouldDestroyNetworkSockets("com.tencent.mm", 0));
        assertTrue(CFreezerService.shouldDestroyNetworkSockets("com.tencent.mm", 10));
    }

    @Test
    public void unavailableNetworkReceiveBackendDoesNotKeepSocketsAlive() {
        GlobalVars.applicationSettings.netReceiveApps.add("com.tencent.mm#0");

        assertTrue(CFreezerService.shouldDestroyNetworkSockets("com.tencent.mm", 0));
    }

    @Test
    public void controlApplicationIsAlwaysRecognizedAsHardProtected() {
        assertTrue(CFreezerService.isControlApplication("nep.timeline.cfreezer"));
        assertFalse(CFreezerService.isControlApplication("com.example.app"));
    }

    @Test
    public void forceNoExemptDisablesDynamicExemptionReasons() {
        GlobalVars.applicationSettings.forceNoExemptApps.add("com.example.player#0");

        assertFalse(CFreezerService.shouldHonorDynamicExemptions("com.example.player", 0));
        assertTrue(CFreezerService.shouldHonorDynamicExemptions("com.example.other", 0));
    }

    @Test
    public void forceNoExemptStillKeepsTheCurrentUiVisible() {
        assertTrue(CFreezerService.shouldKeepThawedByPolicy(null, false, false, null, true));
        assertFalse(CFreezerService.shouldKeepThawedByPolicy(null, false, false, null, false));
    }

    @Test
    public void backgroundOverrideOnlyAppliesAfterTheApplicationLeavesTheUi() {
        GlobalVars.applicationSettings.disabledBackgroundPlayApps.add("com.example.player#0");
        assertEquals("禁止后台播放", CFreezerService.backgroundFreezeOverrideReason("com.example.player", 0, false));
        assertNull(CFreezerService.backgroundFreezeOverrideReason("com.example.player", 0, true));

        GlobalVars.applicationSettings.forceNoExemptApps.add("com.example.player#0");
        assertEquals("禁止豁免", CFreezerService.backgroundFreezeOverrideReason("com.example.player", 0, false));
    }

    @Test
    public void disabledBackgroundPlaybackStopsKeepingActiveAudioThawed() {
        assertFalse(CFreezerService.shouldKeepThawedByPolicy(null, false, true, null));
    }

    @Test
    public void activeAudioKeepsOrdinaryApplicationThawed() {
        assertTrue(CFreezerService.shouldKeepThawedByPolicy(null, false, true, "AUDIO"));
    }

    @Test
    public void registeredBroadcastReceiverDoesNotKeepApplicationThawed() {
        assertFalse(CFreezerService.shouldKeepThawedByPolicy(null, false, true, "BROADCASTING"));
    }

    @Test
    public void activeBroadcastReceiverIsReportedAsBroadcasting() {
        assertEquals("BROADCASTING", CFreezerService.receiverExemptionReason(true));
        assertNull(CFreezerService.receiverExemptionReason(false));
        // The reported code must stay outside the set that holds an application thawed, otherwise
        // the receiver exemption would turn into a permanent exemption.
        assertFalse(CFreezerService.shouldKeepThawedByPolicy(
                null, false, true, CFreezerService.receiverExemptionReason(true)));
    }

    @Test
    public void theDefaultLevelDoesNotLetAServiceBlockTheFreeze() {
        // "无可见窗口" is the condition the label names: an application that is not visible is
        // frozen even while it holds a foreground service (百度网盘 kept running invisible because
        // this used to defer).
        assertFalse(CFreezerService.shouldDeferForegroundServiceForFreeze(true, false, false));
    }

    // Level 2 ("无前台服务") is the conservative level: freeze only while no service runs.
    // Level 1 ("禁止豁免") keeps its own meaning -- every dynamic exemption is ignored.
    @Test
    public void backgroundLevelForegroundServiceRuleIsDistinctFromForceFreeze() {
        assertEquals(
                CFreezerService.ForegroundServiceRule.IGNORE_SERVICE,
                CFreezerService.foregroundServiceRule(false, false));
        assertEquals(
                CFreezerService.ForegroundServiceRule.IGNORE_SERVICE,
                CFreezerService.foregroundServiceRule(true, false));
        assertEquals(
                CFreezerService.ForegroundServiceRule.DEFER_WHEN_PRESENT,
                CFreezerService.foregroundServiceRule(false, true));
    }

    @Test
    public void theNoForegroundServiceLevelDefersOnlyWhileAServiceRuns() {
        assertTrue(CFreezerService.shouldDeferForegroundServiceForFreeze(true, false, true));
        assertFalse(CFreezerService.shouldDeferForegroundServiceForFreeze(false, false, true));
    }

    @Test
    public void forceFreezeIgnoresTheForegroundService() {
        assertFalse(CFreezerService.shouldDeferForegroundServiceForFreeze(true, true, false));
        assertFalse(CFreezerService.shouldDeferForegroundServiceForFreeze(false, true, false));
    }

    @Test
    public void ignoredRecordingDoesNotKeepApplicationThawed() {
        assertFalse(CFreezerService.shouldKeepThawedByPolicy(null, false, true, null));
    }

    @Test
    public void partialFreezeVerificationFailureRequiresRollback() {
        assertFalse(CFreezerService.shouldPublishFrozenState(2, 1));
        assertTrue(CFreezerService.shouldRollbackVerifiedProcesses(2, 1));
    }

    @Test
    public void fullyVerifiedFreezeCanPublishFrozenState() {
        assertTrue(CFreezerService.shouldPublishFrozenState(2, 2));
        assertFalse(CFreezerService.shouldRollbackVerifiedProcesses(2, 2));
    }

    @Test
    public void privilegedHelperProcessDoesNotJoinApplicationFreezeTransaction() {
        assertTrue(CFreezerService.shouldManageProcessUid(10043, 10043));
        assertFalse(CFreezerService.shouldManageProcessUid(10043, 0));
        assertFalse(CFreezerService.shouldManageProcessUid(10043, 10044));
    }

    // On a live device 80 of 120 "解冻成功" lines had no matching freeze in the previous two
    // minutes. Every exemption hook calls thaw() optimistically; the success line must only be
    // written when the application really was frozen, otherwise the journal reads as a loop.
    @Test
    public void thawSuccessIsOnlyLoggedWhenSomethingWasFrozen() {
        assertTrue(CFreezerService.shouldLogThaw(true));
        assertFalse(CFreezerService.shouldLogThaw(false));
    }
}
