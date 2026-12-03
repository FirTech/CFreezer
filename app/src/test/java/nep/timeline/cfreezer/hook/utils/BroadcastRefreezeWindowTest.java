package nep.timeline.cfreezer.hook.utils;
import org.junit.Test;
import static org.junit.Assert.*;

public class BroadcastRefreezeWindowTest {
    @Test public void isolatedDeliveryAndRapidRepeatUseDifferentDeadlines() {
        var w = new BroadcastRefreezeWindow();
        w.recovered(1000);
        w.progress(17, 1001);
        w.progress(17, 1010);
        assertEquals(5000, w.remaining(1010));
        w.refrozen(6010);
        assertFalse(w.progress(17, 6011));
        w.recovered(8010);
        assertEquals(10000, w.remaining(8010));
        w.progress(23, 16000);
        assertEquals(10000, w.remaining(16000));
        w.clear();
        assertEquals(0, w.remaining(16000));
    }
    @Test public void frameworkWakeWaitsForCurrentReceiptOrBoundedFallback() {
        var window = new BroadcastRefreezeWindow();
        window.recoveredByFramework(1000);
        window.progress(17, 1200);
        assertEquals(14500, window.remaining(1500));
        assertFalse(window.acknowledge(17, 900));
        assertFalse(window.acknowledge(16, 1200));
        assertEquals(14500, window.remaining(1500));
        window.progress(17, 1600);
        assertTrue(window.acknowledge(17, 1200));
        assertEquals(5000, window.remaining(1600));
        assertFalse(window.acknowledge(17, 1200));
        window.refrozen(6600);
        window.recoveredByFramework(6800);
        assertEquals(15000, window.remaining(6800));
        window.progress(21, 7400);
        assertTrue(window.acknowledge(21, 7400));
        assertEquals(10000, window.remaining(7400));
    }

    @Test public void overlappingRecordsShareOneQuietPeriodAndRespectLastCompletion() {
        var w = new BroadcastRefreezeWindow();
        w.recovered(1000);
        w.progress(1, 1010);
        w.progress(2, 5200);
        w.progress(1, 8000);
        assertEquals(10000, w.remaining(8000));
        assertEquals(0, w.remaining(18000));
    }
}
