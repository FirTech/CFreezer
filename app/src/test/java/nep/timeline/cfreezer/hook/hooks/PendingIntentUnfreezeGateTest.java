package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * PendingIntentRecord.sendInner is a system-wide hot path (alarms, notification clicks, widgets).
 * Without a configuration gate every frozen package is thawed on every deliver, which on a real
 * device produces a continuous stream of "临时解冻 -> 原因=Intent" even when both the global and the
 * per-application Intent switches are off.
 */
public class PendingIntentUnfreezeGateTest {
    @Test
    public void pendingIntentHookHonoursIntentUnfreezeSwitches() throws IOException {
        String source = readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/intent/PendingIntentHook.java");

        assertTrue(source.contains("AppConfigs.shouldTemporaryUnfreezeForExplicitIntent("));
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
