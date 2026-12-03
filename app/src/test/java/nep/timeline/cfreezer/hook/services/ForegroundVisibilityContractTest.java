package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Pins "no visible window means freeze" against a stale visibility claim.
 *
 * <p>Real case (2026-11-19): a music application kept playing in the background, had no window, and
 * was still tagged 前台 and never frozen. The activity ledger had been told RESUMED and never got the
 * matching pause/stop, so {@code AppState.visible} stayed true for the rest of the session -- and the
 * freeze path is only reached while that flag is false.
 */
public class ForegroundVisibilityContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String RESOLVER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/ForegroundAppResolver.java";
    private static final String ACTIVITY_HOOK =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityStatsHook.java";

    @Test
    public void theWindowManagerCanOverruleAStaleVisibleClaim() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "staticbooleanisForegroundNow(AppRecordappRecord){");

        assertTrue("the window manager must be consulted before the ledger veto",
                body.indexOf("resumedStateOf(") < body.indexOf("getAppState().isVisible()"));
        assertTrue("a stale claim is cleared, not returned",
                body.contains("if(appRecord.getAppState().setVisible(false))"));
        assertTrue("the correction must be visible in the journal",
                body.contains("可见性校正"));
    }

    @Test
    public void aScreenOffDisplayStillTrustsTheLedger() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "staticbooleanisForegroundNow(AppRecordappRecord){");

        // While the display is dark the window manager's answer is meaningless; the last foreground
        // application is meant to be frozen then.
        assertTrue(body.contains("ScreenOffForegroundPolicy.isScreenOn()"));
    }

    @Test
    public void backgroundEventQueuesEvenWhenTheWindowCheckAlreadyClearedVisibility() throws IOException {
        String body = methodBody(normalize(readSource(ACTIVITY_HOOK)),
                "if(appRecord.getAppState().getActivities().isEmpty()){");
        assertTrue(body.contains("}CFreezerHandler.scheduleBackgroundCheck(appRecord,"));
    }

    @Test
    public void foregroundDeferralAndRecoveryEachKeepAFutureFreezeDecision() throws IOException {
        String service = normalize(readSource(SERVICE));
        String freeze = methodBody(service, "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");
        String foreground = methodBody(freeze, "if(isForegroundNow(appRecord)){");
        assertTrue(foreground.contains("?exemptionRecheckDelayMs():GlobalConfigs.freezeInterval()"));
        assertTrue(foreground.contains("sendFreezeMessage(appRecord,delay)"));

        String recovery = methodBody(service, "privatestaticbooleanrecoverFrozenApp(AppRecordappRecord,Stringaction,Stringsource,booleanframeworkBroadcast,WakeLogContextwake,UnfreezeTicketticket){");
        String temporarilyExempt = methodBody(recovery, "elseif(appRecord.protectedReason()==null){");
        assertTrue(temporarilyExempt.contains("sendFreezeMessage(appRecord,exemptionRecheckDelayMs())"));
    }

    @Test
    public void noOpThawKeepsPendingFreezeAndStaleLedgerQueuesAnotherDecision() throws IOException {
        String service = normalize(readSource(SERVICE));
        String thaw = methodBody(service, "privatestaticvoidthaw(AppRecordappRecord,booleankeepNetworkMonitor,");
        int thawGate = thaw.indexOf("if(!ThawPolicy.shouldAttemptThaw(hadFrozenState))return;");
        assertTrue(thawGate >= 0 && thaw.indexOf("removeAllAppMessages(appRecord)") > thawGate);

        String repair = methodBody(service, "publicstaticvoidclearStaleFrozenLedger(){");
        assertTrue(repair.contains("sendFreezeMessage(appRecord,GlobalConfigs.freezeInterval())"));
    }

    @Test
    public void anExemptionSchedulesItsOwnRecheck() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        int exemption = body.indexOf("CoreMonitorNotifier.publishAppReason(appRecord,monitorReason)");
        assertTrue("the exemption branch must exist", exemption > 0);
        assertTrue("an exemption that ends silently must not leave the app exempt forever",
                body.indexOf("sendFreezeMessage(appRecord,recheckDelay)", exemption) > exemption);
        assertTrue("network activity should be rechecked faster than the other exemptions",
                body.indexOf("case\"NETWORK\"->NetworkSpeedMonitor.ACTIVE_RECHECK_MS", exemption) > exemption);
    }

    @Test
    public void theRecheckIntervalHasAFloor() throws IOException {
        String source = normalize(readSource(SERVICE));

        assertTrue(source.contains("Math.max(GlobalConfigs.freezeInterval(),30_000L)"));
    }

    @Test
    public void theResolverDistinguishesUnknownFromNotOnTop() throws IOException {
        String resolver = normalize(readSource(RESOLVER));

        assertTrue(resolver.contains("publicstaticBooleanresumedStateOf(StringpackageName,intuserId)"));
        assertTrue("no readable record means unknown, never \"another app is on top\"",
                resolver.contains("if(record==null){returnnull;}"));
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
