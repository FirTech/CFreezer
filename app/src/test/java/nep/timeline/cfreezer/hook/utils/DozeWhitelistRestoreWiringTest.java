package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Pins the wiring of "开机保持": the restore must run from system_server, not only from the app.
 *
 * <p>Real log from a boot where the feature did nothing: the app process only started four minutes
 * after boot (when the user opened it), so {@code BOOT_COMPLETED} never scheduled anything, and the
 * list was never written. The core is up from boot, so it owns the boot-time restore; the app keeps
 * an immediate attempt as a second chance.
 */
public class DozeWhitelistRestoreWiringTest {
    private static final String KEEPER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeWhitelistKeeper.java";
    private static final String CONTROLLER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeController.java";
    private static final String AMS_HOOK =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityManagerReadyHook.java";
    private static final String CONFIG =
            "app/src/main/java/nep/timeline/cfreezer/hook/configs/ConfigManager.java";
    private static final String RUNTIME =
            "app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java";

    @Test
    public void theCoreStartsTheRestoreAtBoot() throws IOException {
        String hook = normalize(readSource(AMS_HOOK));

        assertTrue(hook.contains("DozeWhitelistKeeper.start()"));
    }

    @Test
    public void theRestoreIsRetriedAfterThePlatformsOwnRebuild() throws IOException {
        String keeper = normalize(readSource(KEEPER));

        assertTrue(keeper.contains("RETRY_DELAYS_MS={45_000L,300_000L,900_000L}"));
        assertTrue("the first attempt happens before any delay", keeper.indexOf("applyNow()") > 0);
        assertTrue("a settings write re-applies without a reboot",
                keeper.contains("onSettingsChanged()"));
    }

    @Test
    public void theCoreWritesThroughTheAttachedController() throws IOException {
        String keeper = normalize(readSource(KEEPER));
        String controller = normalize(readSource(CONTROLLER));

        assertTrue(keeper.contains("DozeController.runDeviceIdleCommand(\"whitelist\",\"+\"+packageName)"));
        assertTrue(controller.contains("publicstaticbooleanrunDeviceIdleCommand(String...args)"));
        assertTrue("the command words must reach dump() as one array",
                controller.contains("(Object)args"));
    }

    @Test
    public void aConfigWriteReachesBothSides() throws IOException {
        assertTrue(normalize(readSource(CONFIG)).contains("DozeWhitelistKeeper.onSettingsChanged()"));
        assertTrue("opening the manager applies the saved list immediately",
                methodBody(normalize(readSource(RUNTIME)),
                        "publicstaticvoidonAppReady(Contextcontext){")
                        .contains("applyStandbyPolicy()"));
        assertTrue(normalize(readSource(RUNTIME)).contains("AdvancedRuntimePolicy.planDozeWhitelistRestore("));
    }

    private static String methodBody(String source, String normalizedSignature) {
        int start = source.indexOf(normalizedSignature);
        assertTrue("method not found: " + normalizedSignature, start >= 0);
        int open = start + normalizedSignature.length() - 1;
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("method body not delimited: " + normalizedSignature);
    }

    private static String normalize(String source) {
        return source.replaceAll("//[^\\n]*", "")
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .replace("\t", "");
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
