package nep.timeline.cfreezer.hook.configs.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;

import org.junit.Test;

public class CFreezerGlobalSettingsCompatibilityTest {
    @Test
    public void readsFreezerUiAdvancedGlobalSettings() {
        String json = "{"
                + "\"netlinkUnit\":24,"
                + "\"freezeMethod\":1,"
                + "\"freezeMethodSchemaVersion\":1,"
                + "\"ignorePushBroadcasts\":true,"
                + "\"temporaryInterval\":4500,"
                + "\"binderInterval\":6500,"
                + "\"allowNonHighAccuracyLocation\":false,"
                + "\"logPrintMode\":2,"
                + "\"logLevelMode\":1,"
                + "\"memoryThreshold\":82,"
                + "\"superStandbyMode\":false"
                + "}";

        GlobalSettings settings = new Gson().fromJson(json, GlobalSettings.class);

        assertEquals(24, settings.netlinkUnit);
        assertEquals(1, settings.freezeMethod);
        assertEquals(1, settings.freezeMethodSchemaVersion);
        assertTrue(settings.ignorePushBroadcasts);
        assertEquals(4500L, settings.temporaryInterval);
        assertEquals(6500L, settings.binderInterval);
        assertFalse(settings.allowNonHighAccuracyLocation);
        assertEquals(2, settings.logPrintMode);
        assertEquals(1, settings.logLevelMode);
        assertEquals(82, settings.memoryThreshold);
        assertFalse(settings.superStandbyMode);
    }

    @Test
    public void preservesFreezeMethodSchemaVersionWhenCoreSavesSettings() {
        String json = "{"
                + "\"freezeMethod\":1,"
                + "\"freezeMethodSchemaVersion\":1"
                + "}";

        GlobalSettings settings = new Gson().fromJson(json, GlobalSettings.class);
        String saved = new Gson().toJson(settings);

        assertTrue(saved.contains("\"freezeMethod\":1"));
        assertTrue(saved.contains("\"freezeMethodSchemaVersion\":1"));
    }

    @Test
    public void keepsFreezer31DefaultsForMissingFields() {
        GlobalSettings settings = new Gson().fromJson("{}", GlobalSettings.class);

        assertTrue(settings.allowNonHighAccuracyLocation);
        assertTrue(settings.ignoreXposedModule);
        assertTrue(settings.notificationKeep);
        assertTrue(settings.compatibleMode);
        assertFalse(settings.superStandbyMode);
        assertTrue(settings.liteMode);
        assertTrue(settings.searchNetlinkUnit);
        assertEquals(75, settings.memoryThreshold);
        assertEquals(60, settings.memoryReclaimThreshold);
        assertEquals(5000L, settings.freezeInterval);
        assertEquals(3000L, settings.temporaryInterval);
        assertEquals(3000L, settings.binderInterval);
        assertEquals(5000L, settings.flymeInterval);
    }
}
