package nep.timeline.cfreezer.hook.hooks.android.job;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncAdapterWakeHookTest {
    @Test
    public void onlyAnIdentifiedAutomaticSourcePasses() {
        assertTrue(SyncAdapterWakeHook.isAutomaticSource(2, false, -1));
        assertTrue(SyncAdapterWakeHook.isAutomaticSource(4, true, -1));
        assertTrue(SyncAdapterWakeHook.isAutomaticSource(0, false, 110000));
        assertFalse(SyncAdapterWakeHook.isAutomaticSource(0, false, -1));
        assertFalse(SyncAdapterWakeHook.isAutomaticSource(3, true, 110000));
        assertFalse(SyncAdapterWakeHook.isAutomaticSource(-1, true, 110000));
    }
}
