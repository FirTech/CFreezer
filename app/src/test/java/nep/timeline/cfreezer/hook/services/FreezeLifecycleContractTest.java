package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Pins the freeze lifecycle rules that keep the ledger and the kernel from drifting apart.
 *
 * <p>Each rule is a single line that is easy to delete and impossible to notice in a green build:
 *
 * <ul>
 *   <li>a record reset must not forget the freeze claim (that is what created orphan freezes);</li>
 *   <li>the claim is released only after the last process is gone, and only with a kernel write;</li>
 *   <li>a freeze pass that was superseded by a thaw rolls itself back instead of publishing;</li>
 *   <li>every transition is mirrored into the framework, so the system can thaw on its own.</li>
 * </ul>
 */
public class FreezeLifecycleContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String PROCESS_SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/ProcessService.java";
    private static final String APP_RECORD =
            "app/src/main/java/nep/timeline/cfreezer/hook/entity/AppRecord.java";
    private static final String FRAMEWORK_STATE =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/FrameworkFreezeState.java";

    @Test
    public void resettingARecordDoesNotForgetTheFreeze() throws IOException {
        String reset = methodBody(normalize(readSource(APP_RECORD)), "publicAppStatedetachProcessState(){");

        assertFalse("reset() must not drop the frozen claim: the uid cgroup outlives the record",
                reset.contains("frozen=false"));
        assertTrue("a reset is a state transition and must bump the generation",
                reset.contains("bumpFreezeGeneration()"));
        assertTrue("forgetting is a separate, explicit operation",
                normalize(readSource(APP_RECORD)).contains("publicvoidforgetFrozen(){"));
    }

    @Test
    public void theLastProcessLeavingReleasesTheFreezeWithAKernelWrite() throws IOException {
        String remove = methodBody(normalize(readSource(PROCESS_SERVICE)),
                "publicstaticvoidremoveProcessRecord(Stringname,intuid,Objectexpected){");

        assertTrue(remove.contains("CFreezerHandler.releaseFreezeForEmptyRecord(emptiedApp)"));
        assertTrue(remove.contains("emptiedApp=appRecord"));
        assertTrue("a stale callback must not remove a replacement process",
                remove.contains("processRecord.getInstance()!=expected"));

        String release = methodBody(normalize(readSource(SERVICE)),
                "privatestaticvoidreleaseFreezeForEmptyRecord(AppRecordappRecord,intretries){");
        assertTrue("the decision must consult both sources",
                release.contains("shouldReleaseOnEmptyRecord(ledgerFrozen,uidScopedFrozen)"));
        assertTrue("the kernel write comes before the claim is dropped",
                release.indexOf("thawUidScope") < release.indexOf("forgetFrozen()"));
        assertTrue("a uid that refilled with processes is left to the normal freeze decision",
                release.contains("appRecord.getProcessRecords().isEmpty()"));
    }

    @Test
    public void aSupersededFreezePassRollsBackInsteadOfPublishing() throws IOException {
        String freezer = methodBody(normalize(readSource(SERVICE)),
                "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        int publish = freezer.indexOf("appRecord.setFrozen(true)");
        int generationCheck = freezer.indexOf("thawEpoch(appRecord)!=thawEpochAtStart");
        assertTrue("the pass must capture the generation before its first write",
                freezer.contains("thawEpochAtStart=thawEpoch(appRecord)"));
        assertTrue("a thaw that won the race must stop the publish",
                generationCheck > 0 && generationCheck < publish);
        assertTrue(freezer.substring(generationCheck, publish)
                .contains("rollbackVerifiedProcesses(appRecord"));
    }

    @Test
    public void everyTransitionIsMirroredIntoTheFramework() throws IOException {
        String service = normalize(readSource(SERVICE));
        String freezer = methodBody(service, "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");
        String thaw = methodBody(service, "privatestaticvoidreleaseFrozenApp(AppRecordappRecord,booleankeepNetworkMonitor,");

        assertTrue("a successful freeze tells the platform",
                freezer.contains("FrameworkFreezeState.mirrorFrozen(verifiedProcesses,true)"));
        assertTrue(freezer.contains("FrameworkFreezeState.reportUidFrozen(lastUid,true)"));
        assertTrue("a thaw clears the platform's view too",
                thaw.contains("FrameworkFreezeState.mirrorFrozen(appRecord.getProcessRecords(),false)"));
        assertTrue(thaw.contains("FrameworkFreezeState.reportUidFrozen(appUid,false)"));
        assertTrue("a rollback is a thaw in disguise",
                methodBody(service, "privatestaticbooleanrollbackVerifiedProcesses(")
                        .contains("FrameworkFreezeState.mirrorFrozen(verifiedProcesses,false)"));
    }

    @Test
    public void theFrameworkMirrorNeverBecomesADependency() throws IOException {
        String mirror = normalize(readSource(FRAMEWORK_STATE));

        assertTrue("every reflection write is guarded", mirror.contains("catch(Throwablethrowable)"));
        assertTrue("an unsupported ROM disables the mirror permanently",
                mirror.contains("state.getAndSet(UNSUPPORTED)!=UNSUPPORTED"));
        assertTrue("the uid fan-out is posted, not run inline",
                mirror.contains("Handlers.config.post("));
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
