package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class ActivityLaunchThawHookSafetyTest {
    @Test
    public void postsLaunchRecoveryInsteadOfWritingFrozenStateInsideActivityStarter() throws IOException {
        Path path = Path.of("app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityLaunchThawHook.java");
        if (!Files.exists(path))
            path = Path.of("..").resolve(path);
        String source = Files.readString(path, StandardCharsets.UTF_8);

        assertFalse(source.contains("CFreezerService."));
        assertTrue(source.contains("AppService.getCached(packageName, userId)"));
        // The launch recovery must not depend on the ledger flag: a reset record hides a freeze
        // whose uid cgroup is still on, and gating here skipped the only thaw that could fix it.
        assertFalse(source.contains("!appRecord.isFrozen()"));
        assertTrue(source.contains("CFreezerHandler.sendLaunchRecoveryMessage(appRecord, launcherInteraction, authorization)"));
    }
}
