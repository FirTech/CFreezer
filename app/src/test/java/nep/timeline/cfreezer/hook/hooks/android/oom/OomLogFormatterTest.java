package nep.timeline.cfreezer.hook.hooks.android.oom;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import nep.timeline.cfreezer.hook.hooks.android.oom.OomLogFormatter.MaxAdjResult;

public class OomLogFormatterTest {
    @Test
    public void formatsAppliedAndFallbackResultsForUsers() {
        assertEquals(
                "OOM保护生效 -> 档位=后台服务(800) MaxAdj=写入成功 LMKD=已写入",
                OomLogFormatter.applied(800, MaxAdjResult.WRITTEN)
        );
        assertEquals(
                "OOM保护降级 -> 档位=后台服务(800) MaxAdj=字段不可用 LMKD=已写入",
                OomLogFormatter.applied(800, MaxAdjResult.FIELD_UNAVAILABLE)
        );
        assertEquals(
                "OOM保护降级 -> 档位=后台服务(800) MaxAdj=写入失败 LMKD=已写入",
                OomLogFormatter.applied(800, MaxAdjResult.WRITE_FAILED)
        );
        assertEquals(
                "OOM保护降级 -> 档位=后台服务(800) MaxAdj=未记录 LMKD=已写入",
                OomLogFormatter.applied(800, MaxAdjResult.UNRECORDED)
        );
        assertEquals(
                "OOM保护跳过 -> 原因=动态豁免",
                OomLogFormatter.skipped("动态豁免")
        );
    }
}
