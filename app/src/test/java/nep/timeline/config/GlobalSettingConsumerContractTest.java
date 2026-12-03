package nep.timeline.config;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * Guards against "dead switches": a GlobalSettings field the UI writes but nothing ever reads.
 *
 * <p>The 2026-10-13 settings audit found three such switches that had shipped to users:
 * {@code rotationUnfreeze} (its manifest receiver never received the broadcast on API 26+),
 * {@code checkForegroundService} (the freeze path consulted the per-application background level
 * instead) and {@code safetyFrozen} (a commented-out block). All three were removed. This test
 * makes the removal durable.
 *
 * <p>A field that only appears in the settings model, the settings page and the config plumbing
 * (migration, config managers, binders) is exactly the shape of a dead switch, so a field must
 * have at least one reference in a file that actually consumes policy. Those plumbing files are
 * excluded by path, which is what makes the check meaningful rather than self-satisfying.
 */
public class GlobalSettingConsumerContractTest {

    /** Policy-free plumbing: declaring, migrating or transporting a field is not consuming it. */
    private static final List<String> PLUMBING_PATH_MARKERS = List.of(
            "/configs/settings/",
            "/configs/ConfigSafetyMigration.java",
            "/configs/ConfigManager",
            "/configs/ConfigManagerJson",
            "/freezerUI/ui/page/SettingsPage",
            "/freezerUI/configs/settings/",
            "/freezerUI/configs/ConfigSafetyMigration.java",
            "/freezerUI/configs/ConfigManager",
            "/binders/",
            "/provide/"
    );

    /** Written by the UI only (pure appearance) or read through reflection/serialization alone. */
    private static final Set<String> UI_ONLY_FIELDS = Set.of(
            "themeMode",
            "navigationStyle",
            "blurUI",
            "blurIntensity",
            "appListIgnoreSystem",
            "logPrintMode",
            "logLevelMode",
            "logLanguageMode",
            "mainType",
            "logFile",
            "dumpThaw",
            "liveUpdate",
            "allowBroadcastIntents",
            "netlinkUnit",
            "searchNetlinkUnit",
            "bootSafeMigrationVersion",
            "memoryCompactionCapabilityVersion",
            "freezeMethodSchemaVersion",
            "fullyAutomatic",
            "liteMode",
            "proMode"
    );

    /**
     * Fields intentionally kept for backward-compatible JSON reads after their feature was
     * removed or made unconditional. They are documented as such (see
     * {@code docs/current-system-spec.md} §8 and {@code docs/superpowers/plans/2026-08-08-unified-oom-priority.md}),
     * so their presence is a deliberate compatibility decision, not a dead switch.
     */
    private static final Set<String> COMPATIBILITY_ONLY_FIELDS = Set.of(
            "fcmfix",
            "blockAutoClear",
            "relaunchOnNotificationClick",
            "keepAllProcessAlive",
            "commandInject",
            "disableForceTotalFreeze",
            "computeOOM",
            "flymeInterval", "superStandbyMode", "extremeStandbyMode", "disablePowerSaveMode"
    );

    @Test
    public void everyGlobalSettingFieldHasAConsumerOutsideThePlumbing() throws IOException {
        String model = readSource("app/src/main/java/nep/timeline/cfreezer/hook/configs/settings/GlobalSettings.java");
        Set<String> fields = serializedFields(model);
        assertTrue("no serialized fields parsed from GlobalSettings", fields.size() > 20);

        String consumers = readPolicySources();

        List<String> dead = new ArrayList<>();
        for (String field : fields) {
            if (UI_ONLY_FIELDS.contains(field) || COMPATIBILITY_ONLY_FIELDS.contains(field)) {
                continue;
            }
            if (!consumers.contains(field)) {
                dead.add(field);
            }
        }
        assertTrue("GlobalSettings fields with no policy consumer (dead switch candidates): " + dead,
                dead.isEmpty());
    }

    /** Concatenates every source file that is not part of the settings plumbing. */
    private static String readPolicySources() throws IOException {
        Path root = Path.of("app/src/main/java");
        if (!Files.isDirectory(root)) {
            root = Path.of("..").resolve("app/src/main/java");
        }
        StringBuilder builder = new StringBuilder();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                String name = path.getFileName().toString();
                if (!name.endsWith(".java") && !name.endsWith(".kt")) {
                    continue;
                }
                String normalized = path.toString().replace('\\', '/');
                if (isPlumbing(normalized)) {
                    continue;
                }
                builder.append(Files.readString(path, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return builder.toString();
    }

    private static boolean isPlumbing(String path) {
        for (String marker : PLUMBING_PATH_MARKERS) {
            if (path.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> serializedFields(String source) {
        Set<String> result = new LinkedHashSet<>();
        Matcher matcher = Pattern
                .compile("@SerializedName\\(\"([^\"]+)\"\\)\\s*\\n\\s*public [^;=]+ ([A-Za-z0-9_]+)")
                .matcher(source);
        while (matcher.find()) {
            result.add(matcher.group(2));
        }
        return result;
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
