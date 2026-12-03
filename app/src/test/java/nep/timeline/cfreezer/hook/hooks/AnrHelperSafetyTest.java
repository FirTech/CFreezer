package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class AnrHelperSafetyTest {
    @Test
    public void doesNotSuppressAnrOnlyBecauseOfAPreviousRecovery() throws IOException {
        Path path = Path.of("app/src/main/java/nep/timeline/cfreezer/hook/utils/AnrHelper.java");
        if (!Files.exists(path))
            path = Path.of("..").resolve(path);
        String source = Files.readString(path, StandardCharsets.UTF_8);

        assertTrue(source.contains("CFreezerHandler.sendAnrRecoveryMessage(appRecord)"));
        assertFalse(source.contains("recoverFrozenApp("));
        assertFalse(source.contains("setResult("));
    }
}
