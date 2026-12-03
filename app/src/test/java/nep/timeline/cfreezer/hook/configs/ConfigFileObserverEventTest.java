package nep.timeline.cfreezer.hook.configs;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.FileObserver;

import org.junit.Test;

public class ConfigFileObserverEventTest {
    @Test
    public void reloadsAfterDirectAndAtomicConfigurationWrites() {
        assertTrue(ConfigFileObserver.shouldReload(FileObserver.MODIFY));
        assertTrue(ConfigFileObserver.shouldReload(FileObserver.CLOSE_WRITE));
        assertTrue(ConfigFileObserver.shouldReload(FileObserver.MOVED_TO));
        assertTrue(ConfigFileObserver.shouldReload(FileObserver.MOVE_SELF));
    }

    @Test
    public void onlyDirectoryDeletionRequestsReinitialization() {
        assertTrue(ConfigFileObserver.shouldReinitialize(FileObserver.DELETE_SELF));
        assertFalse(ConfigFileObserver.shouldReinitialize(FileObserver.CLOSE_WRITE));
    }
}
