package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LogLineTimestampTest {
    @Test
    public void readsTheTimestampTheJournalWrites() {
        String line = "2026-10-22 14:01:43 信息 -> CFreezer -> 酷安 -> 冻结成功 -> uid=10319";

        assertTrue(LogLineTimestamp.hasFull(line));
        assertEquals("10-22 14:01:43", LogLineTimestamp.compact(line));
        assertEquals("10-22 14:01:43 信息 -> CFreezer -> 酷安 -> 冻结成功 -> uid=10319",
                LogLineTimestamp.present(line));
    }

    @Test
    public void leavesLinesWithoutATimestampAlone() {
        String moduleLine = "CFreezer -> 系统 -> 设置变更后重新应用策略 -> Doze=开";

        assertFalse(LogLineTimestamp.hasFull(moduleLine));
        assertEquals("", LogLineTimestamp.compact(moduleLine));
        assertEquals(moduleLine, LogLineTimestamp.present(moduleLine));
    }

    @Test
    public void doesNotMistakeAnIsoTimestampForTheJournalFormat() {
        String detailLine = "[ 2026-10-22T13:30:15.453  1000: 2854: 2854 I/LSPosedFramework ] hello";

        assertFalse(LogLineTimestamp.hasFull(detailLine));
        assertEquals(detailLine, LogLineTimestamp.present(detailLine));
    }

    @Test
    public void rejectsMalformedPrefixesInsteadOfTruncatingThem() {
        assertFalse(LogLineTimestamp.hasFull("2026-1-22 14:01:43 信息 -> x"));
        assertFalse(LogLineTimestamp.hasFull("2026-10-22 14:01:43x信息 -> x"));
        assertFalse(LogLineTimestamp.hasFull("2026/10/22 14:01:43 信息 -> x"));
        assertFalse(LogLineTimestamp.hasFull("2026-10-22 14:01:4 信息 -> x"));
        assertFalse(LogLineTimestamp.hasFull("2026-10-22  14:01:43 信息 -> x"));
        assertFalse(LogLineTimestamp.hasFull(""));
        assertFalse(LogLineTimestamp.hasFull(null));
    }

    @Test
    public void acceptsATimestampAtTheVeryEndOfTheLine() {
        assertEquals("10-22 14:01:43", LogLineTimestamp.compact("2026-10-22 14:01:43"));
    }

    @Test
    public void presentingTwiceChangesNothing() {
        String once = LogLineTimestamp.present("2026-10-22 14:01:43 警告 -> Doze 控制失败");

        assertEquals("10-22 14:01:43 警告 -> Doze 控制失败", once);
        assertEquals(once, LogLineTimestamp.present(once));
    }
}
