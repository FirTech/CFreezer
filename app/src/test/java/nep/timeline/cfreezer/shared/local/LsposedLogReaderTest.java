package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class LsposedLogReaderTest {
    @Test
    public void moduleLogDropsTechnicalHookBootstrapLinesButKeepsOperationalActions() {
        String output = LsposedLogReader.formatModuleLines(List.of(
                "2026-08-06 20:26:08 \u4fe1\u606f -> \u6838\u5fc3\u547d\u4ee4\u901a\u9053\u5df2\u6ce8\u518c",
                "2026-08-06 20:26:30 \u4fe1\u606f -> Installing deferred boot-sensitive system hooks.",
                "2026-08-06 20:26:30 \u4fe1\u606f -> OOM MaxAdj hook installed",
                "2026-08-06 20:26:30 \u4fe1\u606f -> Provider access hook installed: com.android.server.am.ActivityManagerService",
                "CFreezer -> QQ(com.tencent.mobileqq) -> \u51b0\u7ed3\u6210\u529f -> uid=10067 pid=2822 mode=V2/\u8fdb\u7a0b"
        ));

        assertFalse(output.contains("\u6838\u5fc3\u547d\u4ee4\u901a\u9053\u5df2\u6ce8\u518c"));
        assertTrue(output.contains("QQ -> \u51b0\u7ed3\u6210\u529f"));
        assertFalse(output.contains("QQ(com.tencent.mobileqq)"));
        assertFalse(output.contains("Installing deferred boot-sensitive system hooks"));
        assertFalse(output.contains("OOM MaxAdj hook installed"));
        assertFalse(output.contains("Provider access hook installed"));
    }

    @Test
    public void moduleLogDropsHookNoiseAndCollapsesAdjacentDuplicateMessages() {
        String output = LsposedLogReader.formatModuleLines(List.of(
                "2026-07-13 01:00:00 INFO -> sendSignal -> 成功Hook完毕!",
                "2026-07-13 01:00:01 INFO -> CFreezer -> QQ(com.tencent.mobileqq) -> 冻结成功 -> uid=10067",
                "2026-07-13 01:00:02 INFO -> CFreezer -> QQ(com.tencent.mobileqq) -> 冻结成功 -> uid=10067"
        ));

        assertFalse(output.contains("成功Hook完毕"));
        assertTrue(output.contains("QQ -> 冻结成功 -> uid=10067 (x2)"));
    }

    @Test
    public void moduleLogLineListKeepsOneRenderedLinePerAction() {
        List<String> output = LsposedLogReader.formatModuleLineList(List.of(
                "CFreezer -> 系统 -> Root 探测成功",
                "CFreezer -> QQ(com.tencent.mobileqq) -> 冻结成功 -> uid=10067"
        ));

        assertEquals(2, output.size());
        assertEquals("CFreezer -> 系统 -> Root 探测成功", output.get(0));
        assertEquals("CFreezer -> QQ -> 冻结成功 -> uid=10067", output.get(1));
    }

    @Test
    public void moduleLogCollapsesInterleavedBootstrapMessagesOnly() {
        String output = LsposedLogReader.formatModuleLines(List.of(
                "CFreezer -> 系统 -> 启动策略已应用 -> Doze=开",
                "CFreezer -> 系统 -> 省电策略成功 -> 进入Doze",
                "CFreezer -> 系统 -> 内存管理已启用 -> 阈值 80%",
                "CFreezer -> 系统 -> 启动策略已应用 -> Doze=开",
                "CFreezer -> 系统 -> 省电策略成功 -> 进入Doze",
                "CFreezer -> 系统 -> 内存管理已启用 -> 阈值 80%",
                "CFreezer -> QQ(com.tencent.mobileqq) -> 冻结成功 -> uid=10067"
        ));

        assertTrue(output.contains("启动策略已应用 -> Doze=开 (x2)"));
        assertTrue(output.contains("省电策略成功 -> 进入Doze (x2)"));
        assertTrue(output.contains("内存管理已启用 -> 阈值 80% (x2)"));
        assertTrue(output.contains("QQ -> 冻结成功 -> uid=10067"));
    }

    @Test
    public void moduleLogIgnoresTimestampWhenCollapsingRepeatedSystemActions() {
        String output = LsposedLogReader.formatModuleLines(List.of(
                "CFreezer -> 2026-07-13 01:00:00 INFO -> 系统 -> 启动策略已应用 -> Doze=开",
                "CFreezer -> 2026-07-13 01:00:09 INFO -> 系统 -> 启动策略已应用 -> Doze=开"
        ));

        assertTrue(output.contains("启动策略已应用 -> Doze=开 (x2)"));
    }

    @Test
    public void detailLogPreservesOriginalLsposedLine() {
        String raw = "[ 2026-07-13T01:00:00 I/LSPosed-Bridge ] CFreezer -> 系统 -> 进入 Doze -> 成功";

        assertEquals(raw, LsposedLogReader.formatDetailLines(List.of(raw)));
    }

    @Test
    public void dashboardTailDistinguishesReadFailureFromAnEmptyJournal() {
        RootCommandExecutor.setBackendForTests(new RootCommandExecutor.Backend() {
            private boolean failed;

            @Override
            public boolean isRoot() {
                return true;
            }

            @Override
            public RootCommandExecutor.Result run(String... commands) {
                failed = !failed;
                return new RootCommandExecutor.Result(
                        !failed, List.of("__FREEZER_PREVIEW__=1 - missing 0 -"), List.of());
            }

            @Override
            public long elapsedRealtime() {
                return RootCommandExecutor.ROOT_FAILURE_CACHE_TTL_MS + 1;
            }
        });
        try {
            assertNull(LsposedLogReader.readPreviewAfter(null, 14));
            LsposedLogReader.PreviewBatch empty = LsposedLogReader.readPreviewAfter(null, 14);
            assertTrue(empty.reset);
            assertEquals(List.of(), empty.lines);
        } finally {
            RootCommandExecutor.setBackendForTests(null);
        }
    }

    @Test
    public void dashboardAppendKeepsTheNewRowsInOrderAndUsesThePreviousOffset() {
        String header = "__FREEZER_PREVIEW__=0 0a 1:8 125 2026-11-25 11:42:01.123 +0800";
        LsposedLogReader.PreviewBatch batch = LsposedLogReader.parsePreviewBatch(List.of(
                header,
                "CFreezer -> 微信(com.tencent.mm) -> 冻结成功",
                "CFreezer -> 微信(com.tencent.mm) -> 冻结成功",
                "CFreezer -> Via(mark.via) -> 解冻成功"
        ), 2);
        assertFalse(batch.reset);
        assertEquals(List.of("CFreezer -> 微信(com.tencent.mm) -> 冻结成功",
                "CFreezer -> Via(mark.via) -> 解冻成功"), batch.lines);
        assertTrue(LsposedLogReader.buildReadPreviewCommand("/tmp/preview", batch.cursor)
                .contains("tail -c +126"));
        assertNull(LsposedLogReader.parsePreviewBatch(List.of(), 14));
    }

    @Test
    public void dashboardTailKeepsTheNewestLinesWithoutCollapsingThem() {
        // The dashboard preview is a rolling window, not an operation summary: collapsing repeats
        // into "(xN)" would hide exactly the churn a reader is watching for.
        List<String> output = LsposedLogReader.formatTail(List.of(
                "2026-10-23 08:19:01 信息 -> CFreezer -> 微信 -> 冻结成功 -> uid=10325",
                "2026-10-23 08:20:02 信息 -> CFreezer -> 微信 -> 冻结成功 -> uid=10325",
                "2026-10-23 08:20:30 警告 -> Doze 统计：已挂接",
                "CFreezer -> 系统 -> Hans修复成功 -> daemon=stopped",
                "2026-10-23 08:21:00 信息 -> CFreezer -> Via -> 解冻成功 -> uid=10329"
        ), 3);

        assertEquals(3, output.size());
        assertEquals("10-23 08:20:02 CFreezer -> 微信 -> 冻结成功 -> uid=10325", output.get(0));
        assertEquals("CFreezer -> 系统 -> Hans修复成功 -> daemon=stopped", output.get(1));
        assertEquals("10-23 08:21:00 CFreezer -> Via -> 解冻成功 -> uid=10329", output.get(2));
    }

    @Test
    public void dashboardTailSkipsTheRoutineConfigApplyBurst() {
        // Every settings save emits this block. Keeping it in the tail pushed freeze/thaw activity
        // out of the preview for minutes after a reboot.
        List<String> output = LsposedLogReader.formatTail(List.of(
                "2026-11-13 06:06:04 信息 -> CFreezer -> 系统 -> 省电策略成功 -> 进入Doze、关闭省电模式",
                "2026-11-13 06:06:04 信息 -> CFreezer -> 系统 -> 待机策略成功 -> 接管电池优化",
                "2026-11-13 06:06:04 信息 -> CFreezer -> 系统 -> 内存管理已启用 -> 阈值 90%",
                "2026-11-13 06:06:05 信息 -> CFreezer -> 系统 -> 创建目录成功 -> path=/data/misc/CFreezer",
                "2026-11-13 06:06:05 信息 -> CFreezer -> 系统 -> 启动策略已应用 -> Doze=开",
                "2026-11-13 06:06:51 信息 -> CFreezer -> 系统 -> Root 探测成功",
                "2026-11-13 06:10:51 信息 -> CFreezer -> 微信 -> 冻结成功 -> uid=10325"
        ), 10);

        assertEquals(1, output.size());
        assertEquals("11-13 06:10:51 CFreezer -> 微信 -> 冻结成功 -> uid=10325", output.get(0));
    }

    @Test
    public void dashboardTailDropsHookNoiseAndHandlesEmptyInput() {
        List<String> output = LsposedLogReader.formatTail(List.of(
                "2026-10-23 08:20:00 信息 -> sendSignal -> 成功Hook完毕!",
                "2026-10-23 08:20:01 信息 -> CFreezer -> 系统 -> Root 探测成功"
        ), 5);

        // Both lines are noise: hook bootstrap and the periodic Root probe. The preview keeps
        // operation lines only, so nothing survives here.
        assertTrue(output.isEmpty());
        assertTrue(LsposedLogReader.formatTail(List.of(), 5).isEmpty());
        assertTrue(LsposedLogReader.formatTail(null, 5).isEmpty());
        assertTrue(LsposedLogReader.formatTail(List.of("CFreezer -> a -> 冻结成功"), 0).isEmpty());
    }

    @Test
    public void moduleLogStartsWithCompactTimestamp() {
        List<String> output = LsposedLogReader.formatModuleLineList(List.of(
                "2026-10-22 14:01:43 信息 -> CFreezer -> 酷安 -> 冻结成功 -> uid=10319"
        ));

        assertEquals(List.of("10-22 14:01:43 CFreezer -> 酷安 -> 冻结成功 -> uid=10319"), output);
    }

    @Test
    public void collapsedGroupShowsTheNewestTimestamp() {
        List<String> output = LsposedLogReader.formatModuleLineList(List.of(
                "2026-10-22 14:01:43 信息 -> CFreezer -> 酷安 -> 冻结成功 -> uid=10319",
                "2026-10-22 14:09:07 信息 -> CFreezer -> 酷安 -> 冻结成功 -> uid=10319"
        ));

        assertEquals(1, output.size());
        assertEquals("10-22 14:09:07 CFreezer -> 酷安 -> 冻结成功 -> uid=10319 (x2)", output.get(0));
    }

    @Test
    public void collapsedBootstrapGroupAppearsAtItsLatestOccurrence() {
        List<String> output = LsposedLogReader.formatModuleLineList(List.of(
                "2026-10-22 14:01:43 信息 -> CFreezer -> 系统 -> Root 探测成功",
                "2026-10-22 14:02:43 信息 -> CFreezer -> 酷安 -> 冻结成功",
                "2026-10-22 14:03:43 信息 -> CFreezer -> 系统 -> Root 探测成功"
        ));

        assertEquals(List.of(
                "10-22 14:02:43 CFreezer -> 酷安 -> 冻结成功",
                "10-22 14:03:43 CFreezer -> 系统 -> Root 探测成功 (x2)"
        ), output);
    }

    @Test
    public void moduleLogWithoutTimestampIsNotStampedWithTheCurrentTime() {
        List<String> output = LsposedLogReader.formatModuleLineList(List.of(
                "CFreezer -> 系统 -> Root 探测成功"
        ));

        assertEquals(List.of("CFreezer -> 系统 -> Root 探测成功"), output);
    }

    @Test
    public void moduleCommandUsesCoreFileAndDetailCommandUsesOnlyLatestLsposedFile() {
        assertTrue(LsposedLogReader.buildReadModuleCommand().contains("current.log"));
        assertFalse(LsposedLogReader.buildReadModuleCommand().contains("ls -t"));
        assertTrue(LsposedLogReader.buildReadModuleCommand().contains("wc -c"));
        assertTrue(LsposedLogReader.buildReadModuleCommand().contains("tail -n 10000"));
        assertTrue(LsposedLogReader.buildReadModuleIncrementalCommand(123L).contains("tail -c +124"));
        assertTrue(LsposedLogReader.buildReadModuleIncrementalCommand(123L).contains("tail -n 10000"));
        assertTrue(LsposedLogReader.buildReadDetailCommand().contains("head -n 1"));
        assertFalse(LsposedLogReader.buildReadDetailCommand().contains("head -n 4"));
    }

}
