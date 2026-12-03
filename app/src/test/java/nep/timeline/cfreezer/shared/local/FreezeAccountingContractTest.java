package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Two reports from a one-day device log, both one accounting bug away from coming back:
 *
 * <ul>
 *   <li>One idle application showed 93 freezes in a day. Almost all of them were helper processes
 *       spawned after the uid cgroup had been frozen: each spawn counted as a fresh "冻结成功", and
 *       each platform-side thaw was reported as a user thaw.</li>
 *   <li>Cold starts showed a white screen that a force stop could not clear, because the freeze
 *       landed between process creation and the first resumed activity -- or because a uid cgroup
 *       freeze outlived the process record that created it.</li>
 * </ul>
 */
public class FreezeAccountingContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String HANDLER =
            "app/src/main/java/nep/timeline/cfreezer/hook/threads/CFreezerHandler.java";
    private static final String LAUNCH_HOOK =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityLaunchThawHook.java";

    @Test
    public void helperProcessSpawnFreezesOnlyTheNewcomerAndStaysUncounted() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        int quiet = body.indexOf("freezeNewcomersQuietly(appRecord)");
        assertTrue("a partially frozen application must be repaired quietly", quiet >= 0);
        assertTrue("the quiet repair must run before anything is counted as a thaw",
                quiet < body.indexOf("冻结校正"));
    }

    @Test
    public void repairedFreezeIsNotCountedAgain() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        assertTrue("repairs must be flagged", body.contains("repairing=true"));
        assertTrue("a repair must not reach the counted freeze branch",
                body.contains("if(mechanicalCycle||repairing){"));
    }

    @Test
    public void verificationRepairsNewcomersInsteadOfReportingAnExternalThaw() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "publicstaticvoidverifyFrozenOrRefreeze(AppRecordappRecord){");

        assertTrue("the verification pass must catch up new processes",
                body.contains("freezeNewcomersQuietly(appRecord)"));
        assertTrue("the automatic repair must not be reported as a user-visible thaw",
                body.contains("冻结校正"));
    }

    @Test
    public void hookInitiatedWakesStayOutOfTheCounters() throws IOException {
        String source = normalize(readSource(SERVICE));
        String body = methodBody(source, "privatestaticbooleanisMachineWakeReason(Stringreason){");

        assertTrue("kernel binder transactions must not count as user activity",
                body.contains("startsWith(\"内核Binder\")"));
        assertTrue("provider queries must not count as user activity",
                body.contains("startsWith(\"Provider\")"));
        assertTrue("the temporary wake must mark the application as machine-woken",
                source.contains("booleanmachineWake=wasFrozen&&(networkWake||isMachineWakeReason(reason))"));
    }

    @Test
    public void launchProtectionCoversTheColdStartGap() throws IOException {
        String hook = normalize(readSource(LAUNCH_HOOK));
        String body = methodBody(hook, "privateUnfreezeTickethandleLaunch(Objectrequest){");

        int protect = body.indexOf("LaunchFreezeGuard.protect(");
        int unknownTarget = body.indexOf("if(appRecord==null)");
        assertTrue("accepted launches must be protected even without a tracked process", protect >= 0);
        assertTrue("protection must be installed before the unknown target can short-circuit",
                unknownTarget > protect);
        assertTrue("a verified frozen target and a known background caller use the default policy",
                body.contains("backgroundTarget=FrozenWakePolicy.canSkipBackgroundWake(appRecord);")
                        && body.contains("backgroundTarget?knownBackgroundCallerUid(request,appRecord):-1"));
        assertTrue("the touch timestamp only gates the specific launcher preload rule",
                body.contains("backgroundTarget&&!launcherInteraction&&isLauncherPreload(request)"));
        assertFalse("background Activity wake protection is independent of the per-app switch",
                body.contains("FrozenWakePolicy.isRestricted"));
    }

    @Test
    public void launchRecoveryRunsEvenWhenTheLedgerForgotTheFreeze() throws IOException {
        String body = methodBody(normalize(readSource(HANDLER)),
                "publicstaticvoidsendLaunchRecoveryMessage(AppRecordappRecord,booleanlauncherInteraction,UnfreezeTicketauthorization){");

        assertFalse("a uid cgroup freeze can outlive the ledger; gating on it hides the fix",
                body.contains("!appRecord.isFrozen()"));
        assertTrue("the recovery must still be reachable", body.contains("recoverWithAuthorization("));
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
