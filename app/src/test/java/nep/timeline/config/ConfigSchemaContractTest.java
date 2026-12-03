package nep.timeline.config;

import static org.junit.Assert.assertEquals;

import com.google.gson.annotations.SerializedName;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class ConfigSchemaContractTest {
    private static final Set<String> CORE_ONLY_GLOBAL_FIELDS = Set.of(
            "fcmfix",
            "blockAutoClear",
            "relaunchOnNotificationClick",
            "keepAllProcessAlive",
            "searchNetlinkUnit"
    );

    private static final Set<String> CRITICAL_GLOBAL_DEFAULTS = Set.of(
            "fullyAutomatic",
            "freezeMethod",
            "freezeMethodSchemaVersion",
            "advancedFreezeBackend",
            "freezeInterval",
            "temporaryInterval",
            "binderInterval",
            "memoryThreshold",
            "memoryReclaimThreshold",
            "proMode",
            "liteMode"
    );

    @Test
    public void globalSettingsShareSchemaExceptDocumentedCoreLegacyFields() {
        Map<String, Class<?>> coreSchema =
                serializedSchema(nep.timeline.cfreezer.hook.configs.settings.GlobalSettings.class);
        Map<String, Class<?>> uiSchema =
                serializedSchema(nep.timeline.cfreezer.configs.settings.GlobalSettings.class);

        Set<String> coreOnly = new LinkedHashSet<>(coreSchema.keySet());
        coreOnly.removeAll(uiSchema.keySet());
        assertEquals(CORE_ONLY_GLOBAL_FIELDS, coreOnly);

        Set<String> uiOnly = new LinkedHashSet<>(uiSchema.keySet());
        uiOnly.removeAll(coreSchema.keySet());
        assertEquals(Set.of(), uiOnly);

        for (String jsonName : uiSchema.keySet()) {
            assertEquals(jsonName, coreSchema.get(jsonName), uiSchema.get(jsonName));
        }
    }

    @Test
    public void applicationSettingsSchemasMatchExactly() {
        assertEquals(
                serializedSchema(nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings.class),
                serializedSchema(nep.timeline.cfreezer.configs.settings.ApplicationSettings.class)
        );
    }

    @Test
    public void criticalGlobalDefaultsStayAligned() throws ReflectiveOperationException {
        Object core = new nep.timeline.cfreezer.hook.configs.settings.GlobalSettings();
        Object ui = new nep.timeline.cfreezer.configs.settings.GlobalSettings();

        Map<String, Field> coreFields = serializedFields(core.getClass());
        Map<String, Field> uiFields = serializedFields(ui.getClass());
        for (String jsonName : CRITICAL_GLOBAL_DEFAULTS) {
            assertEquals(
                    jsonName,
                    coreFields.get(jsonName).get(core),
                    uiFields.get(jsonName).get(ui)
            );
        }
    }

    private static Map<String, Class<?>> serializedSchema(Class<?> settingsClass) {
        Map<String, Class<?>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Field> entry : serializedFields(settingsClass).entrySet()) {
            result.put(entry.getKey(), entry.getValue().getType());
        }
        return result;
    }

    private static Map<String, Field> serializedFields(Class<?> settingsClass) {
        Map<String, Field> result = new LinkedHashMap<>();
        for (Field field : settingsClass.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            SerializedName serializedName = field.getAnnotation(SerializedName.class);
            if (serializedName != null) {
                result.put(serializedName.value(), field);
            }
        }
        return result;
    }
}
