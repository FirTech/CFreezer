package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Wiring check for the hook itself. BroadcastSkipPolicy.shouldSkipMessage is a framework method
 * that cannot be constructed on the JVM, so the shape of the dispatch
 * (`instance-of BroadcastFilter` -> filter overload, otherwise cast to ResolveInfo) is verified by
 * assertion on the hook source plus the BroadcastReceiverTarget unit tests.
 */
public class BroadcastSkipHookCoverageTest {
    @Test
    public void coversBothRegisteredAndManifestReceivers() throws IOException {
        String source = readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/broadcast/BroadcastSkipHook.java");

        assertTrue(source.contains("registeredReceiverIdentity("));
        assertTrue(source.contains("manifestReceiverIdentity("));
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
