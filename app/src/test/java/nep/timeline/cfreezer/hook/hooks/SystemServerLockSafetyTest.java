package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class SystemServerLockSafetyTest {
    @Test
    public void activityStatsHookDoesNotSynchronouslyThawInsideWindowManagerCallback() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityStatsHook.java");

        assertFalse(source.contains("CFreezerService.thaw(appRecord)"));
        assertFalse(source.contains("CFreezerService.thawWithAuthorization("));
        assertTrue(source.contains("CFreezerHandler.sendAuthorizedThawMessage(appRecord,"));
        // The thaw used to be skipped while a launch recovery was pending. That recovery bails out
        // when it runs before the freeze flips the ledger, and the skip then left a foreground
        // application frozen with no event left to undo it -- so the request is always queued now
        // and thaw() decides whether there is anything to do.
        assertFalse(source.contains("!CFreezerHandler.isLaunchRecoveryPending(appRecord)"));
    }

    @Test
    public void processServiceDoesNotWriteFrozenStateWhileRemovingProcessRecords() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/ProcessService.java");

        assertFalse(source.contains("FrozenRW.thaw("));
        assertTrue(source.contains("CFreezerHandler.sendProcessThawMessage("));
    }

    @Test
    public void systemHooksPostUnfreezeWorkInsteadOfRunningItInline() throws IOException {
        String[] hookSources = {
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/broadcast/BroadcastIntentHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/intent/PendingIntentHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/input/InputMethodManagerService.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/provider/ContentProviderAccessHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/vpn/VpnStateHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/binder/HansKernelUnfreezeHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/binder/MilletBinderTransHook.java",
                "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/audio/SendMediaButtonHook.java"
        };

        for (String sourcePath : hookSources) {
            String source = readSource(sourcePath);
            assertFalse(sourcePath, source.contains("CFreezerService.thaw("));
            assertFalse(sourcePath, source.contains("CFreezerService.recoverFrozenApp("));
            assertFalse(sourcePath, source.contains("CFreezerService.temporaryUnfreeze"));
        }
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
