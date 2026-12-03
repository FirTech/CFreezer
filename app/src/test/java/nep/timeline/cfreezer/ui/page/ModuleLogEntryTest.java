package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;

import java.util.List;

import nep.timeline.cfreezer.shared.local.LsposedLogReader;

import org.junit.Test;

public class ModuleLogEntryTest {
    @Test public void broadcastCompletionShowsTheAppAndKeepsTelemetryInRawOnly() {
        ModuleLogEntry row = ModuleLogEntry.parse("com.example.player -> 广播接收端完成 -> uid=10001 pid=42 id=5/1 action=TEST 派发=100 结束=112 耗时=12ms thawMs=90");
        org.junit.Assert.assertEquals("com.example.player", row.packageName);
        org.junit.Assert.assertEquals(10001, row.uid);
        org.junit.Assert.assertEquals("广播 类型未知 → 回执 12 ms", row.summary);
    }

    @Test public void showsChineseBroadcastNameAndTheConfirmedThawTime() {
        ModuleLogEntry row = ModuleLogEntry.parse("友空间(com.yongyou.youpu) -> 广播派发解冻 -> uid=10352"
                + " wakeId=10352/4 wakeStage=recover broadcastAction=YYIM_JUMP_CONNECTION_DEAMON_ALARM"
                + " decision=recover reason=broadcast_delivery cost=13ms");
        assertEquals("广播 连接保活 → 解冻 13 ms", row.summary);
    }

    @Test public void showsServiceClassAndAmsReasonWithoutRawTelemetry() {
        ModuleLogEntry service = ModuleLogEntry.parse("QQ(com.tencent.mobileqq) -> 服务派发解冻 -> uid=99910331"
                + " wakeId=99910331/8 service=com.tencent.mobileqq/.msf.service.MSFAliveJobService"
                + " servicePhase=bind decision=recover reason=service_execution cost=3ms");
        assertEquals("服务 后台保活绑定 → 解冻 3 ms", service.summary);
        ModuleLogEntry ams = ModuleLogEntry.parse("Via(mark.via) -> AMS 解冻 -> uid=10343"
                + " amsReason=12 amsSource=UI_VISIBILITY decision=recover reason=ams_request cost=0ms");
        assertEquals("AMS 界面可见性 → 解冻", ams.summary);
    }

    @Test public void showsLinkedRefreezeWithoutShowingTheRawId() {
        ModuleLogEntry row = ModuleLogEntry.parse("微信(com.tencent.mm) -> 冻结成功 -> uid=10335"
                + " mode=V2/UID wakeId=10335/12 wakeStage=refreeze broadcastAction=ALARM_ACTION(10000)"
                + " decision=freeze reason=ok cost=8ms");
        assertEquals("广播 定时回调 → 8 ms", row.summary);
        assertEquals("补冻", row.badge);
    }

    @Test public void identifiesTheEarlierServiceWakeOnAConfirmedRefreeze() {
        String raw = "友空间(com.yongyou.youpu) -> 冻结成功 -> uid=10352 mode=V2/UID"
                + " wakeId=10352/1 wakeStage=refreeze service=com.yongyou.youpu/com.yonyou.sns.im.core.YYIMService"
                + " servicePhase=destroy decision=freeze reason=ok cost=7ms";
        ModuleLogEntry row = ModuleLogEntry.parse(raw);
        assertEquals("服务 即时通信销毁 → 7 ms", row.summary);
        assertEquals("补冻", row.badge);
    }

    @Test public void distinguishesServiceAcknowledgementFromProcessExitBeforeRefreeze() {
        String target = "百度网盘(com.baidu.netdisk) -> ";
        String service = " service=com.baidu.netdisk/com.baidu.swan.apps.process.messaging.service.SwanAppMessengerService"
                + " servicePhase=unbind";
        ModuleLogEntry ack = ModuleLogEntry.parse(target + "AMS 服务回调回执 -> uid=10383"
                + " wakeId=10383/1 wakeStage=service_done" + service + " serviceDoneUptimeMs=70712 serviceAckDelayMs=72");
        ModuleLogEntry exit = ModuleLogEntry.parse(target + "最后进程退出，未补冻 -> uid=10383 pid=13663"
                + " wakeId=10383/1 wakeStage=process_exit" + service + " refreezeOutcome=no_process");
        assertEquals("服务 小程序消息解绑 → 回调回执", ack.summary);
        assertEquals("进程退出未补冻 → 服务 小程序消息解绑", exit.summary);
        assertEquals("", exit.decision);
    }

    @Test public void doesNotPresentUnspecifiedAmsReasonOrMistakeActionForPushSource() {
        ModuleLogEntry ams = ModuleLogEntry.parse("Via(mark.via) -> AMS 解冻 -> uid=10343"
                + " amsReason=0 amsSource=NONE decision=recover reason=ams_request cost=2ms");
        assertEquals("AMS 未细分原因 → 解冻 2 ms", ams.summary);
        String push = "友空间(com.yongyou.youpu) -> 广播派发解冻 -> uid=10352"
                + " broadcastAction=com.xiaomi.mipush.MESSAGE_ARRIVED senderPkg=%s"
                + " decision=recover reason=broadcast_delivery cost=3ms";
        assertEquals("广播 小米推送 → 解冻 3 ms", ModuleLogEntry.parse(push.formatted("?")).summary);
        assertEquals("广播 小米推送 → 解冻 3 ms", ModuleLogEntry.parse(push.formatted("com.xiaomi.xmsf")).summary);
    }

    @Test public void shortensServicesByComponentAndActualCallbackPhase() {
        assertEquals("服务 小程序消息解绑", ModuleLogText.wakeDetail("service=com.baidu.netdisk/com.baidu.swan.apps.process.messaging.service.SwanAppMessengerService servicePhase=unbind"));
        assertEquals("服务 组件监控销毁", ModuleLogText.wakeDetail("service=com.sankuai.meituan/com.meituan.android.hades.boot.PinMonitorService servicePhase=destroy"));
        assertEquals("服务 统计协调解绑", ModuleLogText.wakeDetail("service=com.sankuai.meituan/com.meituan.android.common.statistics.ipc.LeaderService servicePhase=bring_down_unbind"));
        assertEquals("服务回调销毁", ModuleLogText.wakeDetail("service=com.example/.OpaqueService servicePhase=destroy"));
        assertEquals("服务 下载服务销毁", ModuleLogText.wakeDetail("service=com.qq.e.comm.DownloadService servicePhase=destroy"));
        assertEquals("服务 计划任务创建", ModuleLogText.wakeDetail("service=androidx.work.impl.background.systemjob.SystemJobService servicePhase=create"));
        assertEquals("服务 自动备份创建", ModuleLogText.wakeDetail("service=dsh.android.client/com.deepseekharness.app.backup.AutomaticBackupService servicePhase=create"));
        assertEquals("服务 统计上报创建", ModuleLogText.wakeDetail("service=com.follow.clash/com.google.android.gms.measurement.AppMeasurementJobService servicePhase=create"));
        assertEquals("服务 个推消息解绑", ModuleLogText.wakeDetail("service=com.xingin.xhs/com.xingin.pushproxy.GeTuiIntentService servicePhase=unbind"));
        assertEquals("服务 SoFire 插件调度启动", ModuleLogText.wakeDetail("service=com.baidu.netdisk/com.baidu.sofire.MyService servicePhase=start"));
    }

    @Test public void distinguishesSuccessfulBroadcastFilteringFromAllowedDelivery() {
        String screen = "后台唤醒 -> 状态广播 action=android.intent.action.SCREEN_ON";
        ModuleLogEntry screened = ModuleLogEntry.parse(screen
                + " 处理=跳过接收者 原因=已冻结的后台动态接收器 接收者=2");
        assertEquals("广播 亮屏 · 2 个接收者", screened.summary);
        assertEquals("拦截", screened.badge);
        String push = "后台唤醒 -> 小米推送 action=com.xiaomi.mipush.MESSAGE_ARRIVED";
        ModuleLogEntry skipped = ModuleLogEntry.parse(push + " 处理=跳过接收者 原因=已冻结、开启后台唤醒限制且未允许推送"
                + " target=com.tencent.mobileqq#0 senderPkg=com.xiaomi.xmsf senderUid=10209");
        assertEquals("广播 小米推送 → 未允许推送 → com.tencent.mobileqq#0", skipped.summary);
        assertEquals("拦截", skipped.badge);
        assertEquals("广播 小米推送 → 放行 → 应用允许推送广播解冻", ModuleLogEntry.parse(push
                + " 处理=放行 原因=应用允许推送广播解冻 target=com.tencent.mobileqq#0").summary);
    }

    @Test public void keepsScreenOnDiagnosticsOutOfTheOrdinaryLog() {
        String raw = "2026-11-26 14:00:01 信息 -> CFreezer -> 后台唤醒 -> 亮屏广播判定"
                + " -> action=android.intent.action.SCREEN_ON 处理=保留接收者"
                + " 基础规则=系统角色保护状态待确认 严格规则=广播带系统派发选项";
        assertEquals(List.of(), LsposedLogReader.formatModuleLineList(List.of(raw), true));
    }

    @Test public void includesActualJournalWakeOutcomesWithoutTheFrameworkPrefix() {
        List<String> raw = List.of(
                "2026-11-26 14:17:33 信息 -> 后台唤醒 -> 状态广播 action=android.intent.action.SCREEN_ON"
                        + " 处理=跳过接收者 原因=已冻结的后台动态接收器 接收者=4",
                "2026-11-26 14:17:25 信息 -> 后台唤醒 -> dev.tombstone.wakeqa 来源=周期Job jobId=1128"
                        + " 结果=系统确认完成 stopReason=10 reschedule=false",
                "2026-11-26 14:17:33 信息 -> 后台唤醒 -> 亮屏广播判定"
                        + " -> action=android.intent.action.SCREEN_ON 处理=保留接收者");
        List<String> presented = LsposedLogReader.formatModuleLineList(raw, true);
        assertEquals(2, presented.size());
        assertEquals("广播 亮屏 · 4 个接收者", ModuleLogEntry.parse(presented.get(0)).summary);
        assertEquals("拦截", ModuleLogEntry.parse(presented.get(0)).badge);
        assertEquals("dev.tombstone.wakeqa → 周期任务 #1128 → 已完成", ModuleLogEntry.parse(presented.get(1)).summary);
    }

    @Test public void distinguishesPeriodicJobDeferralFromItsExecutionResult() {
        String event = "后台唤醒 -> dev.tombstone.wakeqa#0 来源=周期Job jobId=91 ";
        String headline = "dev.tombstone.wakeqa#0 → 周期任务 #91 → ";
        assertEquals(headline + "已延期", ModuleLogEntry.parse(event + "处理=暂缓调度 rejectActive=false").summary);
        assertEquals(headline + "已交回系统", ModuleLogEntry.parse(event + "处理=提交系统复查 原因=到期").summary);
        assertEquals(headline + "已开始", ModuleLogEntry.parse(event + "结果=收到开始回执 holdActive=false").summary);
        assertEquals(headline + "已完成", ModuleLogEntry.parse(event + "结果=系统确认完成 stopReason=0").summary);
        assertEquals(headline + "已完成", ModuleLogEntry.parse(event
                + "结果=系统确认完成 stopReason=10 处理=按原策略补冻").summary);
        assertEquals(headline + "等待系统执行回执超时", ModuleLogEntry.parse(event + "结果=等待系统执行回执超时").summary);
    }

    @Test public void translatesVendorActionsAndUsesChineseWhenTheMeaningIsUnavailable() {
        assertEquals("广播 聊天记录解锁", ModuleLogText.wakeDetail("broadcastAction=com.tencent.mm.ACTION.note_tracemsg_unlock"));
        assertEquals("广播 即时通信认证", ModuleLogText.wakeDetail("broadcastAction=upesn_esn_com.yongyou.youpu_IMJUMP_AUTHED"));
        assertEquals("广播 类型未知", ModuleLogText.wakeDetail("broadcastAction=com.example.OPAQUE"));
        assertEquals("AMS 停止服务", ModuleLogText.wakeDetail("amsSource=STOP_SERVICE amsReason=25"));
        assertEquals("AMS 原因码 999", ModuleLogText.wakeDetail("amsSource=VENDOR_OPAQUE amsReason=999"));
    }

    @Test public void showsTimeAppAndVerifiedMechanismForAFreeze() {
        List<String> lines = LsposedLogReader.formatModuleLineList(List.of(
                "2026-11-20 16:57:46 信息 -> CFreezer -> MEMI輕音(com.mmc.merimusicplayer)"
                        + " -> 冻结成功 -> uid=1010327 pid=9983 mode=V2/UID decision=freeze reason=ok cost=11ms"), true);
        ModuleLogEntry row = ModuleLogEntry.parse(lines.get(0));

        assertEquals("16:57:46", row.time);
        assertEquals("MEMI輕音", row.title);
        assertEquals("com.mmc.merimusicplayer", row.packageName);
        assertEquals(1010327, row.uid);
        assertEquals("冻结", row.badge);
        assertEquals("V2/UID → 11 ms", row.summary);
    }

    @Test public void findsThePackageAfterParenthesesInAnAppLabel() {
        ModuleLogEntry row = ModuleLogEntry.parse(
                "11-20 16:57:12 CFreezer -> 浏览器 (测试版)(example.browser) -> 冻结前内存修剪 -> pid=99");

        assertEquals("浏览器 (测试版)", row.title);
        assertEquals("example.browser", row.packageName);
        assertEquals(-1, row.uid);
        assertEquals("整理内存 → pid=99", row.summary);
    }

    @Test public void keepsTheReadableReasonAndRepeatCount() {
        ModuleLogEntry row = ModuleLogEntry.parse(
                "11-20 16:57:12 CFreezer -> Ar 浏览器 -> 延迟冻结 -> 原因=网络传输中 decision=defer reason=network cost=0ms (x2)");

        assertEquals("延迟", row.badge);
        assertEquals("网络传输中 → 共 2 次", row.summary);
    }

    @Test public void understandsTheFrameworkTimestampAndLevelPrefix() {
        ModuleLogEntry row = ModuleLogEntry.parse(
                "CFreezer -> 2026-11-20 16:57:46 INFO -> CFreezer -> 测试应用 -> 冻结验证失败"
                        + " -> pid=123 decision=rollback reason=partial cost=7ms");

        assertEquals("16:57:46", row.time);
        assertEquals("测试应用", row.title);
        assertEquals("失败", row.badge);
        assertEquals("冻结验证失败 → 部分完成 → 7 ms", row.summary);
    }

    @Test public void presentsAnUnstructuredDiagnosticWithoutInventingAnEventType() {
        ModuleLogEntry row = ModuleLogEntry.parse("CFreezer -> 核心已加载 -> buildId=test");

        assertEquals("", row.time);
        assertEquals("核心已加载", row.title);
        assertEquals("", row.packageName);
        assertEquals("", row.badge);
        assertEquals("构建版本 test", row.summary);
    }

    @Test public void separatesTheReasonFromTheFreezeModeOnFailure() {
        ModuleLogEntry row = ModuleLogEntry.parse("CFreezer -> 浏览器(example.browser) -> 补冻失败"
                + " -> 原因=外部解冻校正 mode=SIGSTOP decision=rollback reason=refreeze cost=0ms");

        assertEquals("补冻失败 → 外部解冻校正 → SIGSTOP", row.summary);
    }

    @Test public void recognisesTheVerifiedProcessModeSpelling() {
        assertEquals("V2/PID", ModuleLogText.mode("V2/进程"));
        assertEquals("V2/PID", ModuleLogText.mode("V2/PID"));
    }

    @Test public void condensesASuccessfulMemoryRepair() {
        ModuleLogEntry row = ModuleLogEntry.parse("CFreezer -> 系统 -> 内存压缩修复成功"
                + " -> platform=use_compaction previous=false vendorCode=13");

        assertEquals("内存压缩已恢复", row.summary);
    }

    @Test public void translatesTheCompactDozeWordingUsedInPowerLogs() {
        ModuleLogEntry row = ModuleLogEntry.parse(
                "CFreezer -> 系统 -> 省电策略成功 -> 进入Doze、关闭省电模式");

        assertEquals("省电策略成功 → 进入打盹模式、关闭省电模式", row.summary);
    }

    @Test public void showsTheDozeFailureWithoutRepeatingTheRawShellOutput() {
        ModuleLogEntry row = ModuleLogEntry.parse("CFreezer -> 系统 -> Doze 命令失败"
                + " -> step=force-idle exit=255 command=cmd deviceidle force-idle"
                + " stdout=Unable to go deep idle; stopped at QUICK_DOZE_DELAY stderr=-");

        assertEquals("进入 Doze 失败 → 停在快速打盹等待", row.summary);
    }
}
