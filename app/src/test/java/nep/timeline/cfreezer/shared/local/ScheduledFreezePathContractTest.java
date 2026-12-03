package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The scheduled re-freeze task inside {@code AdvancedRuntimeController} used to write cgroup
 * state directly through {@code LocalProcessTools.setFrozen}. That bypassed both the shared
 * dynamic-protection policy and the core-ledger report, so the same orphan-freeze class as the
 * 2026-10-12 stuck-splash incident could be produced by the temporary-unfreeze refreeze path.
 *
 * <p>The task body needs a Context and root and cannot run on the JVM, so the routing is pinned
 * by assertion on the source: the task must go through {@code FrozenBinder} (which consults
 * {@code LocalFrozenBinder.shouldFreezeUid} and reports the result to the core), and no direct
 * cgroup write may remain in the controller.
 */
public class ScheduledFreezePathContractTest {
    @Test
    public void scheduledFreezesRouteThroughTheProtectedBinderPath() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java"));

        assertFalse("scheduled freeze must not write cgroup state directly (bypasses protection and the core report)",
                source.contains("LocalProcessTools.setFrozen(uid,process.pid,true)"));
        assertFalse("scheduled exemption must not write cgroup state directly",
                source.contains("LocalProcessTools.setFrozen(uid,process.pid,false)"));
        assertTrue("scheduled freeze must route through the binder",
                source.contains("frozen.freezerWithUID(uid)"));
        assertTrue("scheduled exemption must route through the binder",
                source.contains("frozen.thawWithUID(uid)"));
    }

    @Test
    public void deadContextlessSchedulerVariantIsGone() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java"));

        assertFalse("the dead context-less scheduler variant could freeze without protection or report",
                source.contains("scheduleFreezeUid(intuid,longintervalMs)"));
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
