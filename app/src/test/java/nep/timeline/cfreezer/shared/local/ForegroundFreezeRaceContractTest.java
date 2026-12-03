package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Repeated reports of "the application is visible but taps do nothing" all came from one shape:
 * the freeze decision and the resume event raced. The freeze thread passed its foreground checks
 * while the activity hook still saw {@code isFrozen() == false}, so the hook skipped its thaw, the
 * freeze then completed, and nothing was left to undo it until the periodic unfreeze.
 *
 * <p>The fix has three parts that must all stay in place: a foreground answer built from three
 * independent sources, a rollback immediately after the ledger flips, and the same self-heal in
 * the verification pass. These are pinned here because all three are one-line deletions away from
 * silently reintroducing the bug.
 */
public class ForegroundFreezeRaceContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String PRIORITY =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/ForegroundPriority.java";

    @Test
    public void foregroundAnswerUsesThreeIndependentSources() throws IOException {
        String source = normalize(readSource(SERVICE));
        String body = methodBody(source, "staticbooleanisForegroundNow(AppRecordappRecord){");

        assertTrue("the activity ledger must stay one of the sources",
                body.contains("appRecord.getAppState().isVisible()"));
        // Tri-state on purpose: only a positive "another package is on top" may overrule the
        // ledger. An unreadable window manager must not be mistaken for "nothing is on screen".
        assertTrue("the window manager's resumed activity must stay one of the sources",
                body.contains("ForegroundAppResolver.resumedStateOf("));
        assertTrue("the framework's own priority must stay one of the sources",
                body.contains("ForegroundPriority.priorityOf("));
        assertTrue("a /proc adj pin may only be honoured inside the launch window",
                body.contains("LaunchFreezeGuard.remainingMs("));
    }

    @Test
    public void freezeIsRolledBackWhenTheApplicationBecameForeground() throws IOException {
        String source = normalize(readSource(SERVICE));
        String body = methodBody(source, "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        int flip = body.indexOf("appRecord.setFrozen(true)");
        int rollback = body.indexOf("isForegroundNow(appRecord)", flip);
        assertTrue("the ledger must be flipped before the freeze is reported", flip >= 0);
        assertTrue("a foreground application must roll the freeze back after the ledger flips",
                rollback > flip);
        assertTrue("the rollback must actually thaw instead of only logging",
                body.indexOf("thaw(appRecord,UnfreezeTicket.KernelThawSource.FOREGROUND_FREEZE_ROLLBACK)", rollback) > rollback);
    }

    @Test
    public void verificationPassHealsAForegroundFreeze() throws IOException {
        String source = normalize(readSource(SERVICE));
        String body = methodBody(source, "publicstaticvoidverifyFrozenOrRefreeze(AppRecordappRecord){");

        int guard = body.indexOf("isForegroundNow(appRecord)");
        assertTrue("the verification pass must re-check the foreground state", guard >= 0);
        assertTrue("the self-heal must run before any refreeze decision",
                guard < body.indexOf("reconcileFrozenState(appRecord)"));
        assertTrue("the self-heal must thaw the application", body.contains("thaw(appRecord,UnfreezeTicket.KernelThawSource.FOREGROUND_FREEZE_CORRECTION)"));
    }

    @Test
    public void priorityComesFromTheFrameworkNotFromProc() throws IOException {
        String source = normalize(readSource(PRIORITY));
        String body = methodBody(source, "publicstaticPrioritypriorityOf(List<ProcessRecord>processes){");

        assertTrue("the framework's own adj field must be read", source.contains("\"mCurAdj\""));
        assertFalse("the /proc value is rewritten by keep-alive tools and must not decide alone",
                body.contains("readProcAdj("));
        assertTrue("a dead process must not contribute a stale pid",
                body.contains("process.isDeathProcess()"));
        assertTrue("only the top-application slot counts as foreground", source.contains("TOP_APP_ADJ=0"));
    }

    private static String methodBody(String source, String normalizedSignature) {
        int start = source.indexOf(normalizedSignature);
        assertTrue("method not found: " + normalizedSignature, start >= 0);
        int open = start + normalizedSignature.length() - 1;
        int close = matchingBrace(source, open);
        assertTrue("method body not delimited: " + normalizedSignature, close > open);
        return source.substring(open + 1, close);
    }

    private static int matchingBrace(String source, int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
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
