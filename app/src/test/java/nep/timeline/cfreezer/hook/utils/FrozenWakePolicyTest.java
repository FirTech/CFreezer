package nep.timeline.cfreezer.hook.utils;

import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Process;
import android.os.PowerManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FrozenWakePolicyTest {
    @Test
    public void globalAutostartPreservesPrivilegedBroadcastContracts() {
        String appAction = "dev.cfreezer.qa.GLOBAL_AUTOSTART";
        assertTrue(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, 0, false, false, false, false));
        assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, 0, true, false, false, false));
        assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, 0, false, true, false, false));
        assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, 0, false, false, true, false));
        assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, 0, false, false, false, true));
        for (int flag : new int[]{Intent.FLAG_RECEIVER_FOREGROUND, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION, Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION}) {
            assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(appAction, flag, false, false, false, false));
        }
        for (String protectedAction : new String[]{Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT,
                Intent.ACTION_MEDIA_BUTTON, BroadcastUnfreezePolicy.MI_PUSH_MESSAGE_ARRIVED,
                "com.google.android.c2dm.intent.RECEIVE", "com.heytap.mcs.action.RECEIVE_MCS_MESSAGE"}) {
            assertFalse(FrozenWakePolicy.isGlobalAutostartBroadcast(protectedAction, 0, false, false, false, false));
        }
    }

    @Test
    public void globalAutostartDefaultsOffAndCrossesTheSettingsBoundary() {
        var gson = new com.google.gson.Gson();
        var legacy = gson.fromJson("{}", nep.timeline.cfreezer.hook.configs.settings.GlobalSettings.class);
        assertFalse(legacy.blockBackgroundAutostart);
        var ui = new nep.timeline.cfreezer.configs.settings.GlobalSettings();
        assertFalse(ui.blockBackgroundAutostart);
        ui.blockBackgroundAutostart = true;
        var core = gson.fromJson(gson.toJson(ui), nep.timeline.cfreezer.hook.configs.settings.GlobalSettings.class);
        assertTrue(core.blockBackgroundAutostart);
        ui.blockBackgroundAutostart = false;
        core = gson.fromJson(gson.toJson(ui), nep.timeline.cfreezer.hook.configs.settings.GlobalSettings.class);
        assertFalse(core.blockBackgroundAutostart);
    }

    @Test
    public void liveSystemUpdatesAllowRecipientFilteringWithoutChangingSenderContracts() {
        int system = Process.SYSTEM_UID;
        int registered = Intent.FLAG_RECEIVER_REGISTERED_ONLY;
        assertEquals("电量快照仅跳过已冻结后台接收者", FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_BATTERY_CHANGED, null, system, registered, false, true, false, false));
        assertEquals("打盹状态更新", FrozenWakePolicy.frozenSystemUpdateReason(
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED, "android", system,
                registered | Intent.FLAG_RECEIVER_FOREGROUND, false, false, false, false));
        assertEquals("无线网络扫描结果更新", FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, "android", system, 0, false, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_BATTERY_CHANGED, null, system, registered, false, true, true, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_BATTERY_CHANGED, "android", system, registered, false, true, false, true));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED, "android", system, registered, true, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, "android", 10001, 0, false, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, "android", system, 0, false, true, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, "vendor.example", system, 0, false, false, false, false));
    }

    @Test
    public void backgroundStateChangesAcceptOnlyVerifiedSystemAttribution() {
        int registered = Intent.FLAG_RECEIVER_REGISTERED_ONLY;
        int system = Process.SYSTEM_UID;
        assertEquals("打盹状态更新", FrozenWakePolicy.frozenSystemUpdateReason(
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED, null, system, registered, false, false, false, false));
        assertEquals("无线信号强度更新", FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.RSSI_CHANGED_ACTION, "android", system, registered, false, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.RSSI_CHANGED_ACTION, "android", 10339, registered, false, false, false, false));
        assertEquals("无线信号强度更新", FrozenWakePolicy.frozenSystemUpdateReason(
                WifiManager.RSSI_CHANGED_ACTION, "android", system, 0x04000010, false, false, false, false));
        assertEquals("无关应用停止不唤醒后台接收者", FrozenWakePolicy.frozenPackageRestartReason(
                Intent.ACTION_PACKAGE_RESTARTED, null, system, false, false, false));
        assertNull(FrozenWakePolicy.frozenPackageRestartReason(
                Intent.ACTION_PACKAGE_RESTARTED, null, system, true, false, false));
        assertNull(FrozenWakePolicy.frozenPackageRestartReason(
                Intent.ACTION_PACKAGE_RESTARTED, null, system, false, false, true));
        assertNull(FrozenWakePolicy.frozenPackageRestartReason(
                Intent.ACTION_PACKAGE_RESTARTED, "android", 10339, false, false, false));
    }

    @Test
    public void dozeMaintenanceResultMustBeAnUnattributedLocalSystemControllerCallback() {
        var action = PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED;
        var callback = "com.android.server.DeviceIdleController$5";
        int system = Process.SYSTEM_UID;
        assertTrue(FrozenWakePolicy.isDozeMaintenanceResult(action, null, system, true, callback));
        assertFalse(FrozenWakePolicy.isDozeMaintenanceResult(action, null, system, false, callback));
        assertFalse(FrozenWakePolicy.isDozeMaintenanceResult(action, "android", system, true, callback));
        assertFalse(FrozenWakePolicy.isDozeMaintenanceResult(action, null, 10200, true, callback));
        assertFalse(FrozenWakePolicy.isDozeMaintenanceResult(action, null, system, true, "com.example.Callback"));
        assertFalse(FrozenWakePolicy.isDozeMaintenanceResult(Intent.ACTION_BATTERY_CHANGED, null, system, true, callback));
    }

    @Test public void legacyOrderedDozeFiltersOnlyTheVerifiedSystemMaintenanceContract() {
        int flags = Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND;
        String doze = PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED;
        String callback = "com.android.server.DeviceIdleController$5";
        int system = Process.SYSTEM_UID;
        assertNotNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(doze, "android", system, flags,
                false, true, callback));
        assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(doze, "android", system, flags,
                false, true, null));
        assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(doze, "android", system, flags,
                false, true, "android.app.LoadedApk$ReceiverDispatcher$InnerReceiver"));
        assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(doze, "android", 10123, flags,
                false, true, callback));
        assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(doze, "android", system, flags,
                true, true, callback));
    }

    @Test public void legacyOrderedScreenUpdatesKeepOnlyTheRecognizedSystemCompletion() {
        int flags = Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND;
        int system = Process.SYSTEM_UID;
        for (String action : new String[]{Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF}) {
            assertNotNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "android", system, flags,
                    false, false, null));
            assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "android", system, flags,
                    false, true, null));
            assertNotNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "android", system, flags,
                    false, true, "com.android.server.power.Notifier$4"));
            assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "android", system, flags,
                    false, true, "com.example.PowerService$4"));
            assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "android", system, 0,
                    false, false, null));
            assertNull(FrozenWakePolicy.frozenLegacyOrderedStateReason(action, "com.example", system, flags,
                    false, false, null));
        }
    }

    @Test
    public void trustedNetworkSnapshotsPreserveStickyReplayAndResultContracts() {
        int system = Process.SYSTEM_UID;
        for (String action : new String[]{WifiManager.WIFI_STATE_CHANGED_ACTION,
                WifiManager.NETWORK_STATE_CHANGED_ACTION, "android.net.conn.CONNECTIVITY_CHANGE"}) {
            assertNotNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0x04000010, false, true, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0x04000010, false, true, true, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0x04000010, false, true, false, true));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", 10200, 0x04000010, false, true, false, false));
        }
    }

    @Test
    public void balancedSystemBroadcastRulesPreserveUrgentAndOwnPackageEvents() {
        assertTrue(FrozenWakePolicy.defaultSystemBroadcastReason(Intent.ACTION_PACKAGE_ADDED, true, true) != null);
        assertEquals(null, FrozenWakePolicy.defaultSystemBroadcastReason(Intent.ACTION_PACKAGE_ADDED, true, false));
        assertEquals(null, FrozenWakePolicy.defaultSystemBroadcastReason(Intent.ACTION_MY_PACKAGE_REPLACED, false, true));
        assertTrue(FrozenWakePolicy.defaultSystemBroadcastReason("android.net.wifi.STATE_CHANGE", false, false) != null);
        assertEquals(null, FrozenWakePolicy.defaultSystemBroadcastReason("android.net.wifi.STATE_CHANGE", true, false));
        assertFalse(FrozenWakePolicy.isOrdinaryWakeBroadcast(Intent.ACTION_USER_UNLOCKED));
        assertFalse(FrozenWakePolicy.isOrdinaryWakeBroadcast(Intent.ACTION_MEDIA_EJECT));
        assertFalse(FrozenWakePolicy.isOrdinaryWakeBroadcast(Intent.ACTION_POWER_CONNECTED));
    }

    @Test
    public void oomReconfigurationRequiresUnprotectedUnboundCachedState() {
        String source = "OOM_ADJ_RECONFIGURATION";
        assertTrue(FrozenWakePolicy.maySkipUnprotectedReconfiguration(source, 16, 900, false, true));
        assertFalse(FrozenWakePolicy.maySkipUnprotectedReconfiguration(source, 16, 900, true, true));
        assertFalse(FrozenWakePolicy.maySkipUnprotectedReconfiguration(source, 16, 900, false, false));
        assertFalse(FrozenWakePolicy.maySkipUnprotectedReconfiguration(source, 10, 500, false, true));
        assertFalse(FrozenWakePolicy.maySkipUnprotectedReconfiguration("ALLOWLIST", 16, 900, false, true));
    }
    private static final int FLAGS = Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_REPLACE_PENDING;

    @Test public void onlyTrustedReplaceableStateBroadcastsCanUseTheSystemDeferralOption() {
        assertTrue(FrozenWakePolicy.mayDeferStateBroadcast(Intent.ACTION_BATTERY_CHANGED, Process.SYSTEM_UID,
                FLAGS, false, false, false, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(Intent.ACTION_TIME_TICK, Process.SYSTEM_UID,
                FLAGS, false, false, false, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(Intent.ACTION_BATTERY_CHANGED, 10001,
                FLAGS, false, false, false, false, false));
        assertTrue(FrozenWakePolicy.mayDeferStateBroadcast(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                Process.SYSTEM_UID, FLAGS, false, false, false, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(Intent.ACTION_POWER_CONNECTED, Process.SYSTEM_UID,
                FLAGS, false, false, false, false, false));
    }

    @Test public void defaultReceiverSkipIsNarrowAndPreservesSenderContracts() {
        int registered = Intent.FLAG_RECEIVER_REGISTERED_ONLY;
        int system = Process.SYSTEM_UID;
        // AOSP's screen notifier uses foreground delivery with a completion callback.
        int screenFlags = registered | Intent.FLAG_RECEIVER_FOREGROUND;
        assertTrue(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_SCREEN_ON, system,
                screenFlags, false, false, true, true));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_SCREEN_ON, system,
                screenFlags, false, false, true, false));
        assertTrue(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_SCREEN_OFF, system,
                screenFlags, false, false, false, true));
        assertTrue(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_TIME_TICK, system,
                registered, false, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_SCREEN_ON, 10001,
                screenFlags, false, false, false, true));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_SCREEN_ON, system,
                screenFlags, true, false, false, true));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_TIME_TICK, system,
                registered, false, true, false, true));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_TIME_TICK, system,
                registered, false, false, true, true));
        assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(Intent.ACTION_TIME_TICK, system,
                0, false, false, false, true));
        for (String action : new String[]{Intent.ACTION_USER_PRESENT, Intent.ACTION_BATTERY_LOW,
                Intent.ACTION_BATTERY_CHANGED, "ALARM_ACTION", "com.google.android.c2dm.intent.RECEIVE"}) {
            assertFalse(FrozenWakePolicy.maySkipRegisteredStateBroadcast(action, system,
                    registered, false, false, false, true));
        }
    }

    @Test public void strongBroadcastRestrictionPreservesOrderedAndCriticalEvents() {
        assertTrue(FrozenWakePolicy.maySkipRestrictedBroadcast("example.ACTION", false, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast("example.ACTION", true, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast("example.ACTION", false, true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast("example.ACTION", false, false, true, false));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast("example.ACTION", false, false, false, true));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast(Intent.ACTION_USER_PRESENT,
                false, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipRestrictedBroadcast(Intent.ACTION_BATTERY_LOW,
                false, false, false, false));
    }

    @Test public void screenOptionsBlockOnlyTheStrictRuleAndExposeBothReasons() {
        String action = Intent.ACTION_SCREEN_ON;
        assertEquals("广播带系统派发选项",
                FrozenWakePolicy.restrictedBroadcastBlock(action, false, false, false, true));
        assertNull(FrozenWakePolicy.registeredStateBroadcastBlock(
                action, Process.SYSTEM_UID, FLAGS, false, false, false, true));
        assertEquals("旧广播队列需要完成回调", FrozenWakePolicy.registeredStateBroadcastBlock(
                action, Process.SYSTEM_UID, FLAGS, false, false, true, false));
        assertEquals("目标应用记录不可用", FrozenWakePolicy.registeredStateReceiverBlock(null, action));
    }

    @Test public void screenBroadcastsCanIgnoreOnlyTheHostsOwnProfileIsolatedProcesses() {
        assertTrue(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 10352, 99003));
        assertTrue(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 99910331, 99999000));
        assertFalse(FrozenWakePolicy.mayIgnoreIsolatedProcess(false, 10352, 99003));
        assertFalse(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 10352, 10352));
        assertFalse(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 10352, 10353));
        assertFalse(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 10352, 99999000));
        assertFalse(FrozenWakePolicy.mayIgnoreIsolatedProcess(true, 10352, -1));
    }

    @Test public void onlyAnUnprotectedCachedActivityStateCanSuppressAnOomThaw() {
        assertTrue(FrozenWakePolicy.maySkipBackgroundOomWake("ACTIVITY", 16, 900, false));
        assertTrue(FrozenWakePolicy.maySkipBackgroundOomWake("UI_VISIBILITY", 18, 950, false));
        assertTrue(FrozenWakePolicy.maySkipBackgroundOomWake("OOM_ADJ_FOLLOW_UP", 19, 999, false));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("ACTIVITY", 6, 900, false));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("ACTIVITY", 16, 100, false));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("ACTIVITY", 16, 900, true));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("GET_PROVIDER", 16, 900, false));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("START_RECEIVER", 16, 900, false));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("OOM_ADJ_FOLLOW_UP", 19, 999, true));
        assertFalse(FrozenWakePolicy.maySkipBackgroundOomWake("OOM_ADJ_RECONFIGURATION", 19, 999, false));
    }

    @Test public void wechatSuppressesPassiveOomRechecksAndKeepsRealDispatchPaths() {
        assertTrue(FrozenWakePolicy.usesUserAndNetworkWakeOnly("com.tencent.mm"));
        assertFalse(FrozenWakePolicy.usesUserAndNetworkWakeOnly("com.tencent.mobileqq"));
        for (String source : new String[]{"ACTIVITY", "UI_VISIBILITY", "OOM_ADJ_FOLLOW_UP", "ALLOWLIST",
                "OOM_ADJ_RECONFIGURATION"}) {
            assertTrue(FrozenWakePolicy.isWechatPassiveRecheck(source, 10, true, false, false));
            assertFalse(FrozenWakePolicy.isWechatPassiveRecheck(source, 2, true, false, false));
            assertFalse(FrozenWakePolicy.isWechatPassiveRecheck(source, 10, false, false, false));
        }
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("GET_PROVIDER", 16, true, true, true));
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("START_RECEIVER", 16, true, true, true));
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("BIND_SERVICE", 16, true, true, true));
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("BINDER_TXNS", 16, true, true, true));
        assertTrue(FrozenWakePolicy.isWechatPassiveRecheck("PROCESS_END", 10, true, false, true));
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("PROCESS_END", 10, true, false, false));
        assertTrue(FrozenWakePolicy.isWechatPassiveRecheck("REMOVE_PROVIDER", 10, true, true, false));
        assertFalse(FrozenWakePolicy.isWechatPassiveRecheck("REMOVE_PROVIDER", 10, true, false, false));
    }

    @Test
    public void retentionRechecksRequireAnUnboundBackgroundProcessAndTheMatchingRemoval() {
        assertTrue(FrozenWakePolicy.maySkipRetentionOomWake("UI_VISIBILITY", 15, 700, "previous", true, false, false));
        assertTrue(FrozenWakePolicy.maySkipRetentionOomWake("ACTIVITY", 15, 750, "recent-provider", true, false, false));
        assertTrue(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 15, 700, "recent-provider", true, true, false));
        assertTrue(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 18, 950, "cch-empty", true, true, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 15, 700, "recent-provider", true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 15, 700, "previous", true, true, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("GET_PROVIDER", 15, 700, "recent-provider", true, true, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("START_SERVICE", 15, 700, "previous", true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("UI_VISIBILITY", 15, 700, null, true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("UI_VISIBILITY", 15, 700, "previous", false, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("UI_VISIBILITY", 14, 700, "previous", true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("UI_VISIBILITY", 15, 800, "previous", true, false, false));

        // The two known endpoints belong to another UID. Only an unbound cached process qualifies.
        assertTrue(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 16, 950, "cch-act", true, false, true));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 16, 950, "cch-act", true, false, false));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 16, 950, "cch-act", false, false, true));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 16, 500, "service", true, false, true));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("REMOVE_PROVIDER", 15, 700, "recent-provider", true, false, true));
        assertFalse(FrozenWakePolicy.maySkipRetentionOomWake("GET_PROVIDER", 16, 950, "cch-act", true, false, true));
    }

    @Test public void onlyOwnImplicitCpuTimeCanQualifyForRetentionRecheck() {
        assertTrue(FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(15, 700, 1001, 0, 1));
        assertFalse(FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(15, 700, 1001, 0, 3));
        assertFalse(FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(15, 700, 1001, 2, 1));
        assertFalse(FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(15, 700, 800, 0, 1));
        assertFalse(FrozenWakePolicy.hasOnlyImplicitRetentionCpuTime(14, 700, 1001, 0, 1));
    }

    @Test public void expiredPreviousActivityUsesItsOriginalCachedPriorityForVendorAttribution() {
        assertTrue(FrozenWakePolicy.isBackgroundRetentionPriority(15, 1001, "previous-expired"));
        assertFalse(FrozenWakePolicy.isBackgroundRetentionPriority(15, 500, "previous-expired"));
        assertFalse(FrozenWakePolicy.isBackgroundRetentionPriority(15, 1001, "service"));
        assertFalse(FrozenWakePolicy.isBackgroundRetentionPriority(14, 1001, "previous-expired"));
    }

    @Test public void isolatedServiceCanInheritOnlyTheHostsPreviousActivityRank() {
        assertTrue(FrozenWakePolicy.isInheritedRetentionPriority(15, 700, 15, 701, "service"));
        assertFalse(FrozenWakePolicy.isInheritedRetentionPriority(15, 700, 10, 701, "service"));
        assertFalse(FrozenWakePolicy.isInheritedRetentionPriority(15, 700, 15, 500, "service"));
        assertFalse(FrozenWakePolicy.isInheritedRetentionPriority(15, 700, 15, 701, "provider"));
    }

    @Test public void passiveOomPassDoesNotAuthorizeAnUnrelatedTarget() {
        assertTrue(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("UI_VISIBILITY", 4,
                false, false, false, false, false));
        assertTrue(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("REMOVE_PROVIDER", 4,
                false, false, false, true, false));
        assertFalse(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("REMOVE_PROVIDER", 4,
                false, false, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("ACTIVITY", 2,
                false, false, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("ACTIVITY", 4,
                false, true, false, false, false));
        assertFalse(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("ACTIVITY", 4,
                false, false, true, false, false));
        assertFalse(FrozenWakePolicy.maySkipUnrelatedOomReevaluation("START_RECEIVER", 16,
                false, false, false, false, false));
    }

    @Test public void deviceUnlockDoesNotAuthorizeFrozenBackgroundReceivers() {
        assertEquals("解锁仅恢复实际操作目标", FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_USER_PRESENT, "android", Process.SYSTEM_UID, 0, false, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_USER_PRESENT, "android", 10325, 0, false, false, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_USER_PRESENT, "android", Process.SYSTEM_UID, 0, false, false, false, true));
        assertEquals("关闭系统弹窗不唤醒后台接收者", FrozenWakePolicy.frozenSystemUpdateReason(
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS, null, Process.SYSTEM_UID, 0, false, false, false, false));
    }

    @Test public void powerConnectionFanoutOnlyAcceptsTrustedLiveSystemBroadcasts() {
        int system = Process.SYSTEM_UID;
        for (String action : new String[]{Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED,
                android.os.BatteryManager.ACTION_CHARGING, android.os.BatteryManager.ACTION_DISCHARGING}) {
            assertTrue(FrozenWakePolicy.isPassiveSystemFanout(action));
            assertFalse(FrozenWakePolicy.isOrdinaryWakeBroadcast(action));
            assertEquals("电源变化不唤醒无任务授权的后台接收者", FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, Intent.FLAG_RECEIVER_REGISTERED_ONLY, false, false, false, false));
            assertEquals("电源变化不唤醒无任务授权的后台接收者", FrozenWakePolicy.frozenSystemUpdateReason(
                    action, null, system, 0, false, false, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", 10325, 0, false, false, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "com.example", system, 0, false, false, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0, true, false, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0, false, true, false, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0, false, true, true, false));
            assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                    action, "android", system, 0, false, false, false, true));
        }
    }

    @Test public void usbStateFiltersTrustedLiveFanoutWithoutFilteringStickyReplay() {
        String usbState = "android.hardware.usb.action.USB_STATE";
        int flags = Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_RECEIVER_REPLACE_PENDING;
        int system = Process.SYSTEM_UID;

        assertTrue(FrozenWakePolicy.isPassiveSystemFanout(usbState));
        assertFalse(FrozenWakePolicy.isOrdinaryWakeBroadcast(usbState));
        assertEquals("电源变化不唤醒无任务授权的后台接收者", FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "android", system, flags, false, true, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "android", system, flags, false, true, true, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "android", system, flags, true, true, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "android", system, flags, false, true, false, true));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "android", 10325, flags, false, true, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState, "com.example", system, flags, false, true, false, false));
        assertNull(FrozenWakePolicy.frozenSystemUpdateReason(
                usbState + ".other", "android", system, flags, false, true, false, false));
    }

    @Test public void batchReevaluationRequiresAnActualReceiverOrForegroundOperation() {
        assertTrue(FrozenWakePolicy.maySkipBatchOomWake("START_RECEIVER", -1, false, true, 0));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("START_RECEIVER", 10, false, false, 1));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("START_RECEIVER", 10, false, false, -1));
        assertTrue(FrozenWakePolicy.maySkipBatchOomWake("ACTIVITY", 4, false, false, 0));
        assertTrue(FrozenWakePolicy.maySkipBatchOomWake("UI_VISIBILITY", 10, false, false, 0));
        assertTrue(FrozenWakePolicy.maySkipBatchOomWake("ALLOWLIST", 4, false, false, 0));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("ACTIVITY", 2, false, true, 0));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("UI_VISIBILITY", 4, true, false, 0));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("ALLOWLIST", 4, false, false, 1));
        assertFalse(FrozenWakePolicy.maySkipBatchOomWake("GET_PROVIDER", 4, false, false, 0));
    }

    @Test public void preservesDeliveryContracts() {
        String action = Intent.ACTION_BATTERY_CHANGED;
        int sender = Process.SYSTEM_UID;
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS, true, false, false, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS, false, true, false, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS, false, false, true, false, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS, false, false, false, true, false));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS, false, false, false, false, true));
        assertFalse(FrozenWakePolicy.mayDeferStateBroadcast(action, sender, FLAGS | Intent.FLAG_RECEIVER_FOREGROUND,
                false, false, false, false, false));
    }

    @Test public void matchesOnlyTheCurrentExclusiveFreezeGeneration() {
        int uid = 10001;
        FrozenUidIndex.markExclusiveOwner(uid, "com.example", 2);
        try {
            assertTrue(FrozenUidIndex.matchesExclusiveOwner(uid, "com.example", 2));
            assertFalse(FrozenUidIndex.matchesExclusiveOwner(uid, "com.example", 3));
            assertFalse(FrozenUidIndex.matchesExclusiveOwner(uid, "com.example.other", 2));
            FrozenUidIndex.mark(uid);
            assertFalse(FrozenUidIndex.matchesExclusiveOwner(uid, "com.example", 2));
        } finally {
            FrozenUidIndex.unmark(uid);
        }
        assertFalse(FrozenUidIndex.matchesExclusiveOwner(uid, "com.example", 2));
    }
}
