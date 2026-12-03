package nep.timeline.cfreezer.hook.hooks.android.audio;

import android.view.KeyEvent;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SendMediaButtonHookTest {
    @Test
    public void onlyPlaybackKeysAreEligibleForTheHardwareTicket() {
        assertTrue(SendMediaButtonHook.isPlaybackKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        assertTrue(SendMediaButtonHook.isPlaybackKey(KeyEvent.KEYCODE_HEADSETHOOK));
        assertFalse(SendMediaButtonHook.isPlaybackKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertFalse(SendMediaButtonHook.isPlaybackKey(KeyEvent.KEYCODE_POWER));
        assertFalse(SendMediaButtonHook.isPlaybackKey(KeyEvent.KEYCODE_MEDIA_RECORD));
    }
}
