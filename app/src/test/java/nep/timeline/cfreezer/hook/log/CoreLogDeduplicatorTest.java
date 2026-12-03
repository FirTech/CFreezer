package nep.timeline.cfreezer.hook.log;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CoreLogDeduplicatorTest {
    @Test
    public void suppressesOnlyTheSameLineInsideTheWindow() {
        CoreLogDeduplicator deduplicator = new CoreLogDeduplicator(2_000L, 8);

        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 冻结成功", 1_000L));
        assertFalse(deduplicator.shouldLog("CFreezer -> QQ -> 冻结成功", 2_999L));
        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 解冻成功", 2_999L));
        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 冻结成功", 3_000L));
    }

    @Test
    public void supportsLongerWindowsForRepeatedStateReportsOnly() {
        CoreLogDeduplicator deduplicator = new CoreLogDeduplicator(2_000L, 8);

        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 豁免冻结 -> 原因=音乐", 1_000L, 30_000L));
        assertFalse(deduplicator.shouldLog("CFreezer -> QQ -> 豁免冻结 -> 原因=音乐", 20_000L, 30_000L));
        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 解冻成功", 20_000L, 2_000L));
        assertTrue(deduplicator.shouldLog("CFreezer -> QQ -> 豁免冻结 -> 原因=音乐", 31_000L, 30_000L));
    }
}
