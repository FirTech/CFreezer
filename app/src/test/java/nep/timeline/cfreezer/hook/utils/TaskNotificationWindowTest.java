package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TaskNotificationWindowTest {
    private static TaskNotificationWindow.Evidence progress(int percent) {
        return new TaskNotificationWindow.Evidence(TaskNotificationWindow.Kind.PROGRESS, percent, 100, true, 0);
    }

    @Test public void progressingTaskRenewsButUnchangedProgressDoesNot() {
        var window = new TaskNotificationWindow();
        assertTrue(window.update("download", progress(0), 100));
        assertEquals(12_000, window.remainingMs(100));
        assertFalse(window.update("download", progress(12), 10_000));
        assertFalse(window.update("download", progress(12), 17_000));
        assertEquals(1, window.remainingMs(29_999));
        assertEquals(0, window.remainingMs(30_000));
        assertTrue(window.update("download", progress(13), 31_000));
        assertTrue(window.update("download", null, 32_000));
        assertEquals(0, window.remainingMs(32_000));
    }

    @Test public void liveUpdateRepostsAreRateLimitedAndEachTaskHasItsOwnKey() {
        var window = new TaskNotificationWindow();
        var live = TaskNotificationWindow.Kind.LIVE_UPDATE;
        assertTrue(window.update("island", new TaskNotificationWindow.Evidence(live, 0, 0, true, 1), 100));
        assertFalse(window.update("island", new TaskNotificationWindow.Evidence(live, 0, 0, true, 2), 3000));
        assertEquals(0, window.remainingMs(5100));
        assertTrue(window.update("island", new TaskNotificationWindow.Evidence(live, 0, 0, true, 3), 16_000));
        assertFalse(window.update("other", progress(0), 16_100));
        assertFalse(window.update("island", null, 16_200));
        assertEquals(11_900, window.remainingMs(16_200));
    }
}
