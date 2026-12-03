package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class CFreezerLogFormatterTest {
    @Test
    public void trimsLsposedPrefixFromFreezerLines() {
        String raw = "[ 2026-07-08T16:23:44.064     1000:  1576:  1576 I/LSPosed-Bridge  ] CFreezer -> 2026-07-08 16:23:44 INFO -> setSystemProcess -> done";

        assertEquals(
                "CFreezer -> 2026-07-08 16:23:44 INFO -> setSystemProcess -> done",
                CFreezerLogFormatter.trimLsposedPrefix(raw)
        );
    }

    @Test
    public void normalizesLegacyTombstonePrefix() {
        assertEquals(
                "CFreezer -> INFO -> action=freeze",
                CFreezerLogFormatter.trimLsposedPrefix("CFreezer -> INFO -> action=freeze")
        );
    }

    @Test
    public void formatsOperationWithShortFreezerPrefix() {
        assertEquals(
                "CFreezer -> uid=10045 pid=1234 -> 冻结成功 -> mode=V2",
                CFreezerLogFormatter.formatOperation("INFO", "freeze", "uid=10045 pid=1234", "mode=V2 result=success")
        );
    }

    @Test
    public void formatsHumanAppLineWithMultiplePids() {
        assertEquals(
                "CFreezer -> QQ(com.tencent.mobileqq) -> 冻结成功 -> uid=10067 pid=4185 4210 mode=V2/UID",
                CFreezerLogFormatter.formatHumanLine("QQ(com.tencent.mobileqq)", "冻结成功", "uid=10067 pid=4185 4210 mode=V2/UID")
        );
    }

    @Test
    public void formatsRootProbeAsReadableChinese() {
        assertEquals(
                "CFreezer -> 系统 -> Root 探测成功",
                CFreezerLogFormatter.formatOperation("INFO", "Root探测", "root", "result=available")
        );
    }

    @Test
    public void formatsSkippedMemoryCleanAsReadableChinese() {
        assertEquals(
                "",
                CFreezerLogFormatter.formatOperation("INFO", "内存清理", "system", "result=skip usedPercent=31 threshold=85")
        );
    }

    @Test
    public void formatsRequestedMemorySweepAsReadableChinese() {
        assertEquals(
                "CFreezer -> 系统 -> 内存回收已请求 -> 内存占用 73%",
                CFreezerLogFormatter.formatOperation("INFO", "内存清理", "system",
                        "usedPercent=73 result=sweep_requested")
        );
    }

    @Test
    public void formatsSkippedMemorySweepAsReadableChinese() {
        assertEquals(
                "CFreezer -> 系统 -> 内存回收跳过 -> 内存占用 73%",
                CFreezerLogFormatter.formatOperation("INFO", "内存清理", "system",
                        "usedPercent=73 result=sweep_skipped")
        );
    }

    @Test
    public void formatsMemoryManagementAsConciseSummary() {
        assertEquals(
                "CFreezer -> 系统 -> 内存管理已启用 -> 阈值 80%，回收 60%",
                CFreezerLogFormatter.formatOperation(
                        "INFO",
                        "内存管理",
                        "system",
                        "enabled=true threshold=80 reclaimThreshold=60"
                )
        );
    }

    @Test
    public void formatsStartupPolicyAsConciseSummary() {
        assertEquals(
                "CFreezer -> 系统 -> 启动策略已应用 -> Doze=开 内存管理=开 内存压缩=关 省电策略=1",
                CFreezerLogFormatter.formatOperation(
                        "INFO",
                        "启动策略",
                        "system",
                        "doze=true memoryManagement=true memoryCompact=false batteryOpt=1"
                )
        );
    }

    @Test
    public void reportsUnavailablePidReclaimInsteadOfEnabledCompression() {
        assertEquals(
                "CFreezer -> \u7cfb\u7edf -> \u542f\u52a8\u7b56\u7565\u5df2\u5e94\u7528 -> Doze=\u5f00 \u5185\u5b58\u7ba1\u7406=\u5f00 \u5185\u5b58\u538b\u7f29=\u672a\u652f\u6301 \u7701\u7535\u7b56\u7565=1",
                CFreezerLogFormatter.formatOperation(
                        "INFO",
                        "\u542f\u52a8\u7b56\u7565",
                        "system",
                        "doze=true memoryManagement=true memoryCompact=true memoryCompactAvailable=false batteryOpt=1"
                )
        );
    }

    @Test
    public void formatsSuccessfulCommandCountAsReadableChinese() {
        assertEquals(
                "CFreezer -> 系统 -> 省电策略成功 -> 进入Doze、关闭省电模式",
                CFreezerLogFormatter.formatOperation("INFO", "省电策略", "root", "commands=4 summary=进入Doze,关闭省电模式 result=success")
        );
    }

    @Test
    public void hidesDisabledNetworkSentinelNoise() {
        assertEquals(
                "",
                CFreezerLogFormatter.formatOperation("INFO", "网络哨兵", "system", "enabled=false")
        );
    }

    @Test
    public void alignsHookSuccessMessage() {
        assertEquals(
                String.format("%-32s", "setSystemProcess") + " -> 成功Hook完毕!",
                CFreezerLogFormatter.formatHookSuccess("setSystemProcess")
        );
    }

    @Test
    public void listsAvailableSignaturesWhenHookSignatureMisses() {
        assertEquals(
                "acquireWakeLockInternal -> 挂载失败, 可用签名:"
                        + "\n  [class android.os.IBinder, int, class java.lang.String]"
                        + "\n  [class android.os.IBinder, int]",
                CFreezerLogFormatter.formatAvailableSignatures(
                        "acquireWakeLockInternal",
                        Arrays.asList(
                                "[class android.os.IBinder, int, class java.lang.String]",
                                "[class android.os.IBinder, int]"
                        )
                )
        );
    }

    @Test
    public void reportsMissingSameNameMethodWhenNoSignatureMatches() {
        assertEquals(
                "acquireWakeLockInternal -> 挂载失败, 未找到同名方法",
                CFreezerLogFormatter.formatAvailableSignatures(
                        "acquireWakeLockInternal",
                        Collections.emptyList()
                )
        );
    }

    @Test
    public void reportsMissingTargetClassWhenClassIsAbsent() {
        assertEquals(
                "acquireWakeLockInternal -> 挂载失败, 目标类未找到: com.android.server.power.PowerManagerService",
                CFreezerLogFormatter.formatMissingTargetClass(
                        "com.android.server.power.PowerManagerService",
                        "acquireWakeLockInternal"
                )
        );
    }
}
