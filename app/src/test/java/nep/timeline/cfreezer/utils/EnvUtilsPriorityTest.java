package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EnvUtilsPriorityTest {
    @Test
    public void uiHandlerKeepsDefaultPrioritySoToastsStayResponsive() {
        assertEquals(android.os.Process.THREAD_PRIORITY_DEFAULT, EnvUtils.priorityFor("UI"));
    }

    @Test
    public void monitorRefreshHandlerRunsBelowTheRenderThread() {
        int priority = EnvUtils.priorityFor("MonitorRefresh");
        assertEquals(android.os.Process.THREAD_PRIORITY_BACKGROUND, priority);
        // Linux niceness: a numerically larger Android priority value is scheduled with less
        // preference, so background must be greater than default.
        assertTrue(priority > android.os.Process.THREAD_PRIORITY_DEFAULT);
    }

    @Test
    public void configSaveHandlerAlsoRunsInTheBackground() {
        assertEquals(android.os.Process.THREAD_PRIORITY_BACKGROUND, EnvUtils.priorityFor("ConfigSave"));
    }

    @Test
    public void unknownNamesDoNotSilentlyGetDeprioritised() {
        int priority = EnvUtils.priorityFor("SomethingElse");
        assertEquals(android.os.Process.THREAD_PRIORITY_DEFAULT, priority);
        assertNotEquals(android.os.Process.THREAD_PRIORITY_BACKGROUND, priority);
    }
}
