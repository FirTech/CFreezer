package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The 2026-10-12 BOOT_COMPLETED re-broadcast field test proved that reporting a local freeze to
 * the core is necessary but not sufficient: the core re-evaluated its own exemptions (for
 * example the foreground-service exemption for 星野Scene), quietly declined to freeze the
 * application, and nothing undid the local cgroup write. The orphan freeze remained.
 *
 * <p>The convergence rule lives in {@code LocalFreezeReportPolicy} and is unit-tested there.
 * What cannot run on the JVM is the wiring: after the core handles a locally reported freeze it
 * must schedule a bounded reconciliation, and the reconciliation must use the real cgroup
 * read-back and the normal thaw path. That wiring is pinned here by assertion on the source,
 * comparing whitespace-normalized call shapes so commented-out or emptied variants are caught.
 */
public class LocalFreezeReportReconciliationContractTest {
    @Test
    public void coreReconcilesLocallyReportedFreezesAfterTheAttemptSettles() throws IOException {
        String receiver = normalize(readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/services/CoreFreezeCommandReceiver.java"));

        assertTrue("a locally reported freeze must schedule a reconciliation",
                receiver.contains("ProcessService.reconcileLocallyReportedFreeze(packageName,userId)"));
    }

    @Test
    public void reconciliationUndoesOnlyUnsanctionedActualFreezes() throws IOException {
        String service = normalize(readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/services/ProcessService.java"));

        assertTrue("the reconciliation must consult the shared policy with the core book and the real state",
                service.contains("LocalFreezeReportPolicy.shouldUndoUnsanctionedFreeze(appRecord.isFrozen(),actuallyFrozen)"));
        assertTrue("the actual state must come from the cgroup read-back",
                service.contains("FrozenRW.isActuallyFrozen(processRecord.getRunningUid(),processRecord.getPid())"));
        assertTrue("an unsanctioned freeze must be undone through the normal thaw path",
                service.contains("CFreezerService.manualThaw(appRecord)"));
        assertTrue("the reconciliation must run after the freeze attempt settles",
                service.contains("Handlers.config.postDelayed("));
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
