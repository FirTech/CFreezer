package nep.timeline.cfreezer.hook.utils;

import nep.timeline.cfreezer.hook.entity.AppState;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WakeLogContextTest {
    @Test public void keepsTheOriginalWakeIdAcrossAllStagesAndConsumesTheRefreezeOnce() {
        var wake = new WakeLogContext(99910331, 9, " service=com.tencent.mobileqq/.ExampleService");
        var state = new AppState(null);
        state.rememberWake(wake, 10);
        assertEquals("", state.takeRefreezeLog(9));
        assertTrue(wake.fields("request").contains("wakeId=99910331/9 wakeStage=request"));
        assertTrue(wake.fields("recover").contains("wakeId=99910331/9 wakeStage=recover"));
        assertTrue(state.takeRefreezeLog(10).contains("wakeId=99910331/9 wakeStage=refreeze"));
        assertEquals("", state.takeRefreezeLog(10));
    }

    @Test public void escapesLineBreaksInRawMetadata() {
        assertEquals(" servicePhase=a___b", WakeLogContext.token("servicePhase", "a\r\n b"));
        assertEquals(" receiver=?", WakeLogContext.token("receiver", null));
    }
}
