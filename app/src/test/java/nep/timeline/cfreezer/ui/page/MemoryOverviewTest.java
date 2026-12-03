package nep.timeline.cfreezer.ui.page;

import org.junit.Test;
import static org.junit.Assert.*;

public class MemoryOverviewTest {
    private Object parse(String text) throws Exception {
        try {
            return Class.forName("nep.timeline.cfreezer.ui.page.MemoryOverview")
                    .getMethod("parse", String.class).invoke(null, text);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("MemoryOverview parser not implemented", e);
        }
    }
    private Object field(Object value, String name) throws Exception {
        return value.getClass().getField(name).get(value);
    }
    private String sample(String available, String swapTotal, String swapFree) {
        return "MemTotal: 1000 kB\nMemFree: 10 kB\nMemAvailable: " + available
                + " kB\nSwapTotal: " + swapTotal + " kB\nSwapFree: " + swapFree + " kB\n";
    }
    @Test public void usesAvailableNotFreeAndConvertsKilobytes() throws Exception {
        Object result = parse(sample("400", "200", "50"));
        assertEquals(true, field(result, "physicalAvailable"));
        assertEquals(1024000L, field(result, "totalBytes"));
        assertEquals(409600L, field(result, "availableBytes"));
        assertEquals(614400L, field(result, "usedBytes"));
        assertEquals(204800L, field(result, "swapTotalBytes"));
        assertEquals(153600L, field(result, "swapUsedBytes"));
    }
    @Test public void missingNegativeOverflowAndBadUnitsAreUnavailable() throws Exception {
        for (String value : new String[]{null, "", "MemTotal: 100 kB\nMemFree: 40 kB",
                sample("-1", "0", "0"), sample("9007199254740992", "0", "0"),
                sample("400", "0", "0").replace("MemTotal: 1000 kB", "MemTotal: 1000 MB"),
                sample("1001", "0", "0"), sample("18014398509481984", "0", "0"),
                sample("400", "0", "0") + "MemAvailable: 1 kB\n"}) {
            assertEquals("invalid sample: " + value, false, field(parse(value), "physicalAvailable"));
            assertEquals(-1L, field(parse(value), "usedBytes"));
        }
    }
    @Test public void zeroSwapIsAvailableButOutOfRangeFreeIsNot() throws Exception {
        Object zero = parse(sample("400", "0", "0"));
        assertEquals(true, field(zero, "swapAvailable"));
        assertEquals(0L, field(zero, "swapUsedBytes"));
        for (String free : new String[]{"201", "-1", "9223372036854775808"}) {
            Object result = parse(sample("400", "200", free));
            assertEquals(true, field(result, "physicalAvailable"));
            assertEquals(false, field(result, "swapAvailable"));
            assertEquals(-1L, field(result, "swapUsedBytes"));
        }
    }
    @Test public void missingSwapDoesNotInvalidatePhysicalMemory() throws Exception {
        Object result = parse("MemTotal: 1000 kB\nMemAvailable: 500 kB\n");
        assertEquals(true, field(result, "physicalAvailable"));
        assertEquals(false, field(result, "swapAvailable"));
    }
}
