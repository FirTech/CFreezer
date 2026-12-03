package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * The foreground answer must not be decided by {@code /proc/<pid>/oom_score_adj}: that value is
 * what keep-alive tools rewrite to pin an application, and treating a pin as "on screen" stopped
 * the module from ever freezing it. This pins the decision table; the reflection that fills it is
 * covered by the contract test over the source.
 */
public class ForegroundPriorityTest {
    @Test
    public void aTopProcessWinsOverEverythingElse() {
        assertEquals(ForegroundPriority.Priority.TOP, ForegroundPriority.decide(true, true));
    }

    @Test
    public void readableNonTopProcessesAreBackground() {
        assertEquals(ForegroundPriority.Priority.BACKGROUND, ForegroundPriority.decide(false, true));
    }

    @Test
    public void unreadableFieldsAreUnknownRatherThanBackground() {
        // Unknown must stay distinguishable: the caller only falls back to /proc while the launch
        // window is open, and an unreadable build must not silently mean "never foreground".
        assertEquals(ForegroundPriority.Priority.UNKNOWN, ForegroundPriority.decide(false, false));
    }
}
