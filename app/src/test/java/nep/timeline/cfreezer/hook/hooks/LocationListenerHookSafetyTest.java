package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class LocationListenerHookSafetyTest {
    @Test
    public void registrationCleansUpAndIgnoresAnObsoleteAppStateGeneration() throws IOException {
        String source = readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/location/ListenerRegisterHook.java"
        );

        assertTrue(count(source, "appRecord.getAppState() != appState") >= 2);
        assertTrue(source.contains("appState.unregisterLocationListener(binder);"));
    }

    @Test
    public void normalUnregisterDoesNotApplyAnObsoleteStateToTheNewGeneration() throws IOException {
        String source = readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/location/ListenerUnregisterHook.java"
        );

        assertTrue(source.contains("appRecord.getAppState() == appState"));
    }

    @Test
    public void locationLifecycleHasNoEmulatorOrPollingFallback() throws IOException {
        String source = readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/entity/LocationListenerRegistry.java"
        ) + readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/location/ListenerRegisterHook.java"
        ) + readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/location/ListenerUnregisterHook.java"
        );

        assertFalse(source.contains("MuMu"));
        assertFalse(source.contains("mumu"));
        assertFalse(source.contains("isBinderAlive"));
        assertFalse(source.contains("scheduleAtFixedRate"));
        assertFalse(source.contains("TimerTask"));
        assertFalse(source.contains("Build.MANUFACTURER"));
    }

    private static int count(String source, String value) {
        int count = 0;
        int index = 0;
        while ((index = source.indexOf(value, index)) >= 0) {
            count++;
            index += value.length();
        }
        return count;
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
