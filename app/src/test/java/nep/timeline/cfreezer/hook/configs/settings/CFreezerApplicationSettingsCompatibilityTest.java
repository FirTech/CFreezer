package nep.timeline.cfreezer.hook.configs.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;

import org.junit.Test;

public class CFreezerApplicationSettingsCompatibilityTest {
    @Test
    public void readsFreezerUiApplicationSettings() {
        String json = "{"
                + "\"whiteApps\":[\"com.example.white#0\"],"
                + "\"blackSystemApps\":[\"com.example.black#0\"],"
                + "\"binderFreezeApps\":[\"com.example.binder#0\"],"
                + "\"backgroundIntentApps\":[\"com.example.intent#0\"],"
                + "\"notificationKeepApps\":[\"com.example.notify#0\"],"
                + "\"forceNoExemptApps\":[\"com.example.force#0\"],"
                + "\"ignoreRecordingApps\":[\"com.example.record#0\"],"
                + "\"locationCheckApps\":{\"com.example.location#0\":2},"
                + "\"backgroundLevelApps\":{\"com.example.level#0\":1},"
                + "\"oomPriorityApps\":{\"com.example.oom#0\":3}"
                + "}";

        ApplicationSettings settings = new Gson().fromJson(json, ApplicationSettings.class);

        assertTrue(settings.whiteApps.contains("com.example.white#0"));
        assertTrue(settings.blackSystemApps.contains("com.example.black#0"));
        assertTrue(settings.binderFreezeApps.contains("com.example.binder#0"));
        assertTrue(settings.backgroundIntentApps.contains("com.example.intent#0"));
        assertTrue(settings.notificationKeepApps.contains("com.example.notify#0"));
        assertTrue(settings.forceNoExemptApps.contains("com.example.force#0"));
        assertTrue(settings.ignoreRecordingApps.contains("com.example.record#0"));
        assertEquals(Integer.valueOf(2), settings.locationCheckApps.get("com.example.location#0"));
        assertEquals(Integer.valueOf(1), settings.backgroundLevelApps.get("com.example.level#0"));
        assertEquals(Integer.valueOf(3), settings.oomPriorityApps.get("com.example.oom#0"));
    }

    @Test
    public void initializesCollectionsWhenConfigIsMissing() {
        ApplicationSettings settings = new Gson().fromJson("{}", ApplicationSettings.class);

        assertFalse(settings.whiteApps.isEmpty());
        assertTrue(settings.whiteApps.contains("com.tencent.mm#0"));
        assertTrue(settings.whiteApps.contains("com.tencent.mm#999"));
        assertTrue(settings.blackSystemApps.isEmpty());
        assertTrue(settings.binderFreezeApps.isEmpty());
        assertTrue(settings.backgroundIntentApps.isEmpty());
        assertTrue(settings.notificationKeepApps.isEmpty());
        assertTrue(settings.forceNoExemptApps.isEmpty());
        assertTrue(settings.ignoreRecordingApps.isEmpty());
        assertTrue(settings.locationCheckApps.isEmpty());
        assertTrue(settings.backgroundLevelApps.isEmpty());
        assertTrue(settings.oomPriorityApps.isEmpty());
    }
}
