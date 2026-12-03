package nep.timeline.cfreezer.hook.configs.checkers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.entity.AppRecord;

public class CFreezerAppConfigsTest {
    @Before
    public void setUp() {
        GlobalVars.globalSettings = new GlobalSettings();
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @Test
    public void readsApplicationPolicyKeysWithUserId() {        GlobalVars.applicationSettings.blackSystemApps.add("com.example.system#10");
        GlobalVars.applicationSettings.ignoreRecordingApps.add("com.example.recorder#10");
        GlobalVars.applicationSettings.ignoreBinderApps.add("com.example.binder#10");
        GlobalVars.applicationSettings.socketApps.add("com.example.socket#10");
        GlobalVars.applicationSettings.networkSentinelApps.add("com.example.sentinel#10");
        GlobalVars.applicationSettings.forceNoExemptApps.add("com.example.force#10");
        GlobalVars.applicationSettings.locationCheckApps.put("com.example.location#10", 3);
        GlobalVars.applicationSettings.backgroundLevelApps.put("com.example.force#10", 1);
        GlobalVars.applicationSettings.intervalUnfreezeApps.put("com.example.interval#10", 2);

        assertTrue(AppConfigs.isBlackSystemApp("com.example.system", 10));
        assertTrue(AppConfigs.isIgnoreRecordingApp("com.example.recorder", 10));
        assertTrue(AppConfigs.isIgnoreBinderApp("com.example.binder", 10));
        assertTrue(AppConfigs.isSocketApp("com.example.socket", 10));
        assertTrue(AppConfigs.isNetworkSentinelApp("com.example.sentinel", 10));
        assertTrue(AppConfigs.isForceNoExemptApp("com.example.force", 10));
        assertTrue(AppConfigs.shouldRespectLocation("com.example.location", 10));
        assertTrue(AppConfigs.isForceFreezeBackgroundLevel("com.example.force", 10));
        assertTrue(AppConfigs.intervalUnfreezeDelayMs("com.example.interval", 10) == 120000L);
        assertFalse(AppConfigs.isBlackSystemApp("com.example.system", 0));
        assertFalse(AppConfigs.isNetworkSentinelApp("com.example.sentinel", 0));
        assertFalse(AppConfigs.isForceNoExemptApp("com.example.force", 0));
    }

    @Test
    public void pushBroadcastUsesGlobalDefaultAndPerUserOverrides() {
        String pkg = "com.example.push";
        assertFalse(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));
        GlobalVars.applicationSettings.pushBroadcastOverrides.put(pkg + "#10", true);
        assertTrue(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 10));
        assertFalse(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));

        GlobalVars.globalSettings.pushBroadcastUnfreeze = true;
        GlobalVars.applicationSettings.pushBroadcastOverrides.put(pkg + "#10", false);
        assertTrue(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));
        assertFalse(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 10));
        GlobalVars.applicationSettings.pushBroadcastOverrides.remove(pkg + "#10");
        assertTrue(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 10));
    }

    @Test
    public void oldPushSettingsPreserveTheExistingEffectivePermission() {
        String pkg = "com.example.legacy";
        GlobalVars.applicationSettings.networkSentinelApps.add(pkg + "#0");
        assertTrue(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));
        GlobalVars.globalSettings.ignorePushBroadcasts = true;
        assertFalse(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));
        GlobalVars.applicationSettings.pushBroadcastOverrides.put(pkg + "#0", true);
        assertTrue(AppConfigs.isPushBroadcastUnfreezeApp(pkg, 0));
    }

    @Test
    public void readsProcessPolicyKeysWithUserId() {
        GlobalVars.applicationSettings.whiteProcessList.add("com.example.app:remote#10");
        GlobalVars.applicationSettings.killProcessList.add("com.example.app:push#10");

        assertTrue(AppConfigs.isWhiteProcess("com.example.app:remote", 10));
        assertTrue(AppConfigs.isKillProcess("com.example.app:push", 10));
        assertFalse(AppConfigs.isWhiteProcess("com.example.app:remote", 0));
        assertFalse(AppConfigs.isKillProcess("com.example.app:push", 0));
    }

    @Test
    public void binderFreezeCanBeGlobalOrPerApplication() {
        assertFalse(AppConfigs.isBinderFreezeApp("com.example.app", 0));

        GlobalVars.applicationSettings.binderFreezeApps.add("com.example.app#0");
        assertTrue(AppConfigs.isBinderFreezeApp("com.example.app", 0));
        assertFalse(AppConfigs.isBinderFreezeApp("com.other.app", 0));

        GlobalVars.globalSettings.binderFreeze = true;
        assertTrue(AppConfigs.isBinderFreezeApp("com.other.app", 0));
    }

    @Test
    public void readsExactPerApplicationBackgroundOomAdj() {
        GlobalVars.applicationSettings.oomPriorityApps.put("com.example.oom#0", 500);

        assertEquals(500, AppConfigs.backgroundOomAdj("com.example.oom", 0));
        assertEquals(AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT, AppConfigs.backgroundOomAdj("com.example.other", 0));
    }

    @Test
    public void explicitIntentUnfreezeUsesGlobalDefaultWithPerAppOverride() {
        assertFalse(AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("com.example.app", 0));

        GlobalVars.applicationSettings.backgroundIntentApps.add("com.example.app#0");
        assertTrue(AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("com.example.app", 0));
        assertFalse(AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("com.example.app", 10));

        GlobalVars.globalSettings.backgroundIntent = true;
        assertFalse(AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("com.example.app", 0));
        assertTrue(AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("com.example.other", 0));
    }

    @Test
    public void backgroundAudioIsOnlyRespectedForBackgroundPlayApps() {
        assertTrue(AppConfigs.shouldRespectBackgroundAudio("com.example.video", 0));

        GlobalVars.applicationSettings.backgroundPlayApps.add("com.example.video#0");

        assertTrue(AppConfigs.shouldRespectBackgroundAudio("com.example.video", 0));
        assertTrue(AppConfigs.shouldRespectBackgroundAudio("com.example.video", 10));
    }

    @Test
    public void disabledBackgroundPlayOverridesAudioExemption() {
        GlobalVars.applicationSettings.backgroundPlayApps.add("com.example.video#0");
        GlobalVars.applicationSettings.disabledBackgroundPlayApps.add("com.example.video#0");

        assertTrue(AppConfigs.isBackgroundPlayDisabled("com.example.video", 0));
        assertFalse(AppConfigs.shouldRespectBackgroundAudio("com.example.video", 0));
    }

    @Test
    public void forceFreezeStrategyDisablesAllDynamicExemptions() {
        GlobalVars.applicationSettings.backgroundLevelApps.put("com.example.force#0", 1);

        assertTrue(AppConfigs.isForceFreezeBackgroundLevel("com.example.force", 0));
        assertTrue(AppConfigs.isForceNoExemptApp("com.example.force", 0));
    }

    @Test
    public void missingApplicationSettingsDoNotCrash() {
        GlobalVars.applicationSettings = null;

        assertFalse(AppConfigs.isWhiteApp("com.example.app", 0));
        assertFalse(AppConfigs.isBlackSystemApp("com.example.app", 0));
        assertFalse(AppConfigs.isIgnoreRecordingApp("com.example.app", 0));
        assertFalse(AppConfigs.isIgnoreBinderApp("com.example.app", 0));
        assertFalse(AppConfigs.isBinderFreezeApp("com.example.app", 0));
        assertFalse(AppConfigs.isSocketApp("com.example.app", 0));
        assertFalse(AppConfigs.isNetworkSentinelApp("com.example.app", 0));
        assertFalse(AppConfigs.isBackgroundPlayDisabled("com.example.app", 0));
        assertFalse(AppConfigs.isForceNoExemptApp("com.example.app", 0));
        assertFalse(AppConfigs.shouldRespectBackgroundAudio("com.example.app", 0));
        assertFalse(AppConfigs.isWhiteProcess("com.example.app", 0));
        assertFalse(AppConfigs.isKillProcess("com.example.app", 0));
        assertFalse(AppConfigs.shouldRespectLocation("com.example.app", 0));
        assertFalse(AppConfigs.isForceFreezeBackgroundLevel("com.example.app", 0));
        assertFalse(AppConfigs.intervalUnfreezeDelayMs("com.example.app", 0) > 0L);
    }

    @Test
    public void blacklistedSystemAppIsManagedLikeUserApp() {
        GlobalVars.applicationSettings.blackSystemApps.add("com.example.system#0");

        assertFalse(AppRecord.isProtectedFromFreezer("com.example.system", 0, true, false));
    }

    @Test
    public void blacklistedSystemSiblingUidIsManagedLikeUserApp() {
        GlobalVars.applicationSettings.blackSystemApps.add("com.example.black#0");

        assertTrue(AppRecord.protectedReason(
                "com.example.owner",
                0,
                10296,
                true,
                false,
                null,
                new String[]{"com.example.owner", "com.example.black"}
        ) == null);
    }

    @Test
    public void hardProtectedAppsStaySystemEvenWhenBlacklisted() {
        GlobalVars.applicationSettings.blackSystemApps.add("android#0");

        assertTrue(AppRecord.isProtectedFromFreezer("android", 0, true, false));
    }

    @Test
    public void nonSystemCommonWhitelistPackageStaysProtected() {
        assertTrue(AppRecord.isProtectedFromFreezer("io.heckel.ntfy", 0, false, false));
    }

    @Test
    public void reportsInputMethodProtectionReason() {
        assertTrue(AppRecord.isProtectedFromFreezer("com.example.ime", 0, false, true));
        assertTrue("输入法".equals(AppRecord.protectedReason("com.example.ime", 0, false, true)));
    }

    @Test
    public void reportsActiveAccessibilityProtectionReason() {
        assertTrue("无障碍".equals(AppRecord.protectedReason("com.example.accessibility", 0, false, false, "无障碍")));
    }

    @Test
    public void forceNoExemptDisablesActiveAccessibilityProtection() {
        GlobalVars.applicationSettings.forceNoExemptApps.add("com.example.accessibility#0");

        assertTrue(AppRecord.protectedReason("com.example.accessibility", 0, false, false, "无障碍") == null);
    }

    @Test
    public void forceNoExemptSiblingUidDisablesActiveAccessibilityProtection() {
        GlobalVars.applicationSettings.blackSystemApps.add("com.example.black#0");
        GlobalVars.applicationSettings.forceNoExemptApps.add("com.example.black#0");

        assertTrue(AppRecord.protectedReason(
                "com.example.owner",
                0,
                10296,
                true,
                false,
                "无障碍",
                new String[]{"com.example.owner", "com.example.black"}
        ) == null);
    }

    // Network detection is a global switch plus a per-application opt-in. Both must be present,
    // and with the global switch off the detector must skip all work (the poll loop relies on
    // hasAnyNetworkSpeedApps to idle itself).
    @Test
    public void networkDetectionNeedsBothTheGlobalSwitchAndThePerAppOptIn() {
        GlobalVars.applicationSettings.networkCheckApps.add("com.example.net#0");

        GlobalVars.globalSettings.networkSpeedCheck = false;
        assertTrue(AppConfigs.isSocketApp("com.example.net", 0));
        assertFalse(AppConfigs.isNetworkSpeedAllowed("com.example.net", 0));
        assertFalse(AppConfigs.hasAnyNetworkSpeedApps());

        GlobalVars.globalSettings.networkSpeedCheck = true;
        assertTrue(AppConfigs.isNetworkSpeedAllowed("com.example.net", 0));
        assertTrue(AppConfigs.hasAnyNetworkSpeedApps());

        assertFalse("an application that never opted in is not watched",
                AppConfigs.isNetworkSpeedAllowed("com.example.other", 0));
    }

    @Test
    public void legacySocketOnlyOptInAlsoEnablesDetectionWhenGlobalSwitchIsOn() {
        GlobalVars.applicationSettings.socketApps.add("com.example.net#10");

        GlobalVars.globalSettings.networkSpeedCheck = false;
        assertTrue(AppConfigs.isSocketApp("com.example.net", 10));
        assertFalse(AppConfigs.isNetworkSpeedAllowed("com.example.net", 10));
        assertFalse(AppConfigs.hasAnyNetworkSpeedApps());

        GlobalVars.globalSettings.networkSpeedCheck = true;
        assertTrue(AppConfigs.isNetworkSpeedAllowed("com.example.net", 10));
        assertTrue(AppConfigs.hasAnyNetworkSpeedApps());
        assertFalse(AppConfigs.isSocketApp("com.example.net", 0));
        assertFalse(AppConfigs.isNetworkSpeedAllowed("com.example.net", 0));
    }

    @Test
    public void networkDetectionIsIdleWithoutAnyOptIn() {
        GlobalVars.globalSettings.networkSpeedCheck = true;
        GlobalVars.applicationSettings.networkCheckApps.clear();
        assertFalse(AppConfigs.hasAnyNetworkSpeedApps());
    }
}
