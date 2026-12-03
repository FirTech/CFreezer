package nep.timeline.cfreezer.hook.utils;

import android.content.Intent;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.Test;

public class BroadcastUnfreezePolicyTest {
    @Test
    public void wechatTimerRequiresTheObservedAlarmDeliveryContract() {
        String action = "ALARM_ACTION(10000)";
        String pkg = "com.tencent.mm";
        String completion = "android.app.PendingIntent$FinishedDispatcher";
        int flags = Intent.FLAG_RECEIVER_REGISTERED_ONLY;
        assertTrue(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, flags, false, false, true, false, completion));
        assertTrue(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1,
                Intent.FLAG_EXCLUDE_STOPPED_PACKAGES, true, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1,
                Intent.FLAG_EXCLUDE_STOPPED_PACKAGES, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer("ALARM_ACTION(10001)", pkg, 10335, -1, flags, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, "com.example", 10335, -1, flags, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, 1234, flags, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, 0, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, flags, false, true, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, flags, false, false, false, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, flags, false, false, true, true, completion));
        assertFalse(BroadcastUnfreezePolicy.isWechatTimer(action, pkg, 10335, -1, flags, false, false, true, false, null));
    }

    @Test
    public void youpuKeepaliveRequiresItsOwnSystemDispatchedAlarm() {
        String action = "YYIM_JUMP_CONNECTION_DEAMON_ALARM";
        String pkg = "com.yongyou.youpu";
        String completion = "android.app.PendingIntent$FinishedDispatcher";
        // The phone delivers this alarm without FLAG_RECEIVER_REGISTERED_ONLY.
        int flags = Intent.FLAG_EXCLUDE_STOPPED_PACKAGES;
        assertTrue(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, true, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                "other.ACTION", pkg, 10352, -1, flags, true, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, "other.app", 10352, -1, flags, true, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, 321, flags, true, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, false, false, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, true, true, true, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, true, false, false, false, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, true, false, true, true, completion));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, flags, true, false, true, false, "other.Receiver"));
        assertFalse(BroadcastUnfreezePolicy.isYoupuKeepaliveAlarm(
                action, pkg, 10352, -1, Intent.FLAG_RECEIVER_FOREGROUND, true, false, true, false, completion));
    }

    @Test
    public void confirmedSelfTimersAreFilteredBeforeOptionalWakeRestrictions() throws Exception {
        String source = Files.readString(Path.of("src/main/java/nep/timeline/cfreezer/hook/hooks/android/broadcast",
                "FrozenBroadcastDeferralHook.java"));
        int selfTimerCall = source.indexOf("&& filterSelfTimer(");
        int optionalRestriction = source.indexOf("AppConfigs.hasFrozenWakeRestrictions()");
        assertTrue(selfTimerCall >= 0 && optionalRestriction > selfTimerCall);

        int start = source.indexOf("private static boolean filterSelfTimer(");
        int end = source.indexOf("private static String basicBroadcastBlock(", start);
        assertTrue(start >= 0 && end > start);
        String selfTimerFilter = source.substring(start, end);
        assertTrue(selfTimerFilter.contains("FrozenWakePolicy.isFrozenBackgroundTimerTarget(target)"));
        assertFalse(selfTimerFilter.contains("AppConfigs.limitsFrozenWake("));
    }

    @Test
    public void systemCompletionProcessIsDistinctFromAnAppResultTarget() {
        assertTrue(BroadcastUnfreezePolicy.isSystemAlarmResultTarget("system", 1000));
        assertFalse(BroadcastUnfreezePolicy.isSystemAlarmResultTarget("system", 10352));
        assertFalse(BroadcastUnfreezePolicy.isSystemAlarmResultTarget("com.yongyou.youpu", 1000));
        assertFalse(BroadcastUnfreezePolicy.isSystemAlarmResultTarget("system", null));
    }

    @Test
    public void selfTimerOnlySkipsReceiversInTheSendingPackageAndProfile() {
        String pkg = "com.yongyou.youpu";
        assertTrue(BroadcastUnfreezePolicy.isSelfTimerReceiver(
                new BroadcastReceiverTarget.Identity(pkg, 10352), pkg, 10352));
        assertFalse(BroadcastUnfreezePolicy.isSelfTimerReceiver(
                new BroadcastReceiverTarget.Identity(pkg, 99910352), pkg, 10352));
        assertFalse(BroadcastUnfreezePolicy.isSelfTimerReceiver(
                new BroadcastReceiverTarget.Identity("com.example", 10352), pkg, 10352));
        assertFalse(BroadcastUnfreezePolicy.isSelfTimerReceiver(null, pkg, 10352));
    }

    @Test
    public void genericBroadcastPolicyDoesNotWakePushAppsWithoutPerAppOptIn() {
        assertFalse(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "com.google.android.c2dm.intent.RECEIVE",
                false,
                Set.of()
        ));
        assertFalse(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "com.google.android.c2dm.intent.RECEIVE",
                true,
                Set.of()
        ));
    }

    @Test
    public void selectedPushBroadcastRequiresAppOptInAndGlobalPermission() {
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreezeSelectedPush(true, true));
        assertFalse(BroadcastUnfreezePolicy.shouldTemporaryUnfreezeSelectedPush(true, false));
        assertFalse(BroadcastUnfreezePolicy.shouldTemporaryUnfreezeSelectedPush(false, true));
    }

    @Test
    public void bootBroadcastsCanWakeFrozenApps() {
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.BOOT_COMPLETED",
                true,
                Set.of()
        ));
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.LOCKED_BOOT_COMPLETED",
                true,
                Set.of()
        ));
    }

    @Test
    public void storageMountBroadcastsCanWakeFrozenApps() {
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.MEDIA_MOUNTED",
                true,
                Set.of()
        ));
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.MEDIA_UNMOUNTED",
                true,
                Set.of()
        ));
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.MEDIA_CHECKING",
                true,
                Set.of()
        ));
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "android.intent.action.MEDIA_EJECT",
                true,
                Set.of()
        ));
    }

    @Test
    public void protectedSystemBroadcastsRequireSystemSender() {
        assertTrue(BroadcastUnfreezePolicy.requiresSystemSender(
                "android.intent.action.MEDIA_MOUNTED"
        ));
        assertTrue(BroadcastUnfreezePolicy.requiresSystemSender(
                "android.intent.action.BOOT_COMPLETED"
        ));
        assertFalse(BroadcastUnfreezePolicy.requiresSystemSender(
                "com.google.android.c2dm.intent.RECEIVE"
        ));
    }

    @Test
    public void broadcastReasonMatchesActionKind() {
        assertEquals("存储广播", BroadcastUnfreezePolicy.reasonFor("android.intent.action.MEDIA_MOUNTED"));
        assertEquals("启动广播", BroadcastUnfreezePolicy.reasonFor("android.intent.action.BOOT_COMPLETED"));
        assertEquals("推送广播", BroadcastUnfreezePolicy.reasonFor("com.google.android.c2dm.intent.RECEIVE"));
        assertEquals("广播", BroadcastUnfreezePolicy.reasonFor("example.ACTION"));
    }

    @Test
    public void configuredBroadcastsCanWakeFrozenApps() {
        assertTrue(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "example.ACTION",
                true,
                Set.of("example.ACTION")
        ));
        assertFalse(BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                "example.OTHER",
                true,
                Set.of("example.ACTION")
        ));
    }
    @Test
    public void trustedPushUsesDefaultProtectionAndHonorsThePushPreference() {
        String action = BroadcastUnfreezePolicy.MI_PUSH_MESSAGE_ARRIVED;
        assertTrue(BroadcastUnfreezePolicy.isVerifiedPushSender(action, "com.xiaomi.xmsf", 10209));
        assertFalse(BroadcastUnfreezePolicy.isVerifiedPushSender(action, "com.example", 10209));
        assertFalse(BroadcastUnfreezePolicy.isVerifiedPushSender(action, "com.xiaomi.xmsf", -1));
        assertTrue(BroadcastUnfreezePolicy.isVerifiedPushSender("com.google.android.c2dm.intent.RECEIVE",
                "com.google.android.gms", 10100));
        assertFalse(BroadcastUnfreezePolicy.isVerifiedPushSender("example.android.c2dm.intent.RECEIVE",
                "com.google.android.gms", 10100));
        assertTrue(BroadcastUnfreezePolicy.isVerifiedPushSender(BroadcastUnfreezePolicy.MI_PUSH_RECEIVE_MESSAGE,
                "com.xiaomi.xmsf", 10209));
        assertFalse(BroadcastUnfreezePolicy.isVerifiedPushSender(BroadcastUnfreezePolicy.MI_PUSH_RECEIVE_MESSAGE,
                "com.tencent.mobileqq", 10209));

        var skip = BroadcastUnfreezePolicy.MiPushDelivery.SKIP;
        assertEquals(skip, BroadcastUnfreezePolicy.decideMiPushDelivery(
                false, false, false, false, false, true));
        assertEquals(BroadcastUnfreezePolicy.MiPushDelivery.ALLOW_PUSH_ENABLED,
                BroadcastUnfreezePolicy.decideMiPushDelivery(true, false, false, false, false, true));
        assertEquals(BroadcastUnfreezePolicy.MiPushDelivery.ALLOW_TARGET_NOT_RESTRICTABLE,
                BroadcastUnfreezePolicy.decideMiPushDelivery(false, false, false, false, false, false));
    }

    @Test
    public void miPushPreservesOrderedStickyForegroundAndResultCallbacks() {
        var allow = BroadcastUnfreezePolicy.MiPushDelivery.ALLOW_DELIVERY_CONTRACT;
        assertEquals(allow, BroadcastUnfreezePolicy.decideMiPushDelivery(
                false, true, false, false, false, true));
        assertEquals(allow, BroadcastUnfreezePolicy.decideMiPushDelivery(
                false, false, true, false, false, true));
        assertEquals(allow, BroadcastUnfreezePolicy.decideMiPushDelivery(
                false, false, false, true, false, true));
        assertEquals(allow, BroadcastUnfreezePolicy.decideMiPushDelivery(
                false, false, false, false, true, true));
    }

    @Test
    public void netdiskHeartbeatRuleDoesNotMatchPushEventsOrDeliveryContracts() {
        String action = BroadcastUnfreezePolicy.NETDISK_HEARTBEAT_ACTION;
        String finished = "android.app.PendingIntent$FinishedDispatcher";
        assertTrue(BroadcastUnfreezePolicy.isKnownSelfTimer(action, "com.baidu.netdisk"));
        assertTrue(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, 10852, 0, false, false, false, false, false, null));
        assertTrue(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, Intent.FLAG_EXCLUDE_STOPPED_PACKAGES, true, false, true, false, false, finished));
        assertTrue(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, 0, true, false, true, true, false, null));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat("com.baidu.techain.push.action.PUSH_EVENT",
                "com.baidu.netdisk", 10383, -1, 0, true, false, true, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.input",
                10383, -1, 0, true, false, true, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, 0, true, false, true, true, true, finished));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, 0, true, false, false, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, 10852, 0, true, false, true, false, false, null));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, Intent.FLAG_GRANT_PREFIX_URI_PERMISSION, true, false, true, false, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isNetdiskHeartbeat(action, "com.baidu.netdisk",
                10383, -1, 0, true, false, true, true, false, "com.example.CustomResult"));
    }

    @Test
    public void qqMsfRequiresSameAppAlarmEvidenceAndSafeDelivery() {
        String qq = "com.tencent.mobileqq";
        String action = qq + ":MSF_243834068";
        String finished = "android.app.PendingIntent$FinishedDispatcher";
        assertTrue(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 99910331, -1,
                Intent.FLAG_EXCLUDE_STOPPED_PACKAGES, false, false, false, finished));
        assertTrue(BroadcastUnfreezePolicy.isQqMsfAlarm(qq + ":MSF_197055728", qq, 10331, -1,
                0, false, true, false, null));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, "other.app", 10331, -1,
                0, false, true, false, null));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 10331, 1234,
                0, false, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 10331, -1,
                0, false, false, false, null));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 10331, -1,
                Intent.FLAG_RECEIVER_FOREGROUND, false, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 10331, -1,
                0, true, true, false, finished));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(action, qq, 10331, -1,
                0, false, true, true, finished));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(qq + ":MSF_MESSAGE", qq, 10331, -1,
                0, false, true, false, null));
        assertFalse(BroadcastUnfreezePolicy.isQqMsfAlarm(BroadcastUnfreezePolicy.MI_PUSH_MESSAGE_ARRIVED,
                qq, 10331, -1, 0, false, true, false, null));
    }

    @Test
    public void allRecognizedVendorPushActionsUseTheBroadcastGate() {
        for (String action : new String[]{BroadcastUnfreezePolicy.MI_PUSH_MESSAGE_ARRIVED,
                BroadcastUnfreezePolicy.MI_PUSH_RECEIVE_MESSAGE, "com.google.android.c2dm.intent.RECEIVE",
                "com.heytap.mcs.action.RECEIVE_MCS_MESSAGE", "com.huawei.android.push.intent.RECEIVE"}) {
            assertTrue(BroadcastUnfreezePolicy.isPushAction(action));
        }
        assertFalse(BroadcastUnfreezePolicy.isPushAction(BroadcastUnfreezePolicy.NETDISK_HEARTBEAT_ACTION));
    }
}
