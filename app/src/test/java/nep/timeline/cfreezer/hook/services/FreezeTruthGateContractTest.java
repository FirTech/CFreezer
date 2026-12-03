package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Every path that protects the user from a freeze must ask both sources of truth.
 *
 * <p>The ledger alone cannot answer "is this frozen right now": when the last tracked process dies
 * the record is reset while the uid cgroup stays frozen, and a gate that read only the ledger then
 * skipped the thaw, the recovery, or the wake -- leaving the application to start inside a frozen
 * cgroup (a white screen that a force stop cannot clear). This test pins the call sites, because a
 * single reverted gate is invisible in a green build.
 */
public class FreezeTruthGateContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String ACTIVITY =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/activity/ActivityStatsHook.java";
    private static final String WAKELOCK =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/wakelock/WakeLockHook.java";
    private static final String KEEPALIVE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/NetworkKeepAlive.java";
    private static final String NETWORK =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/NetworkEventUnfreeze.java";
    private static final String CONFIG =
            "app/src/main/java/nep/timeline/cfreezer/hook/configs/ConfigManager.java";

    @Test
    public void theForegroundThawGateAsksBothSources() throws IOException {
        assertTrue(normalize(readSource(ACTIVITY))
                .contains("if(CFreezerService.isFrozenNow(appRecord))"));
    }

    @Test
    public void theWakeLockGateUsesVerifiedOwnershipWithoutReadingTheKernel() throws IOException {
        String source = normalize(readSource(WAKELOCK));
        assertTrue(source.contains("FrozenUidIndex.contains(uid)"));
        assertTrue(source.contains("AppService.getCached("));
        assertTrue(!source.contains("isFrozenNow("));
    }

    @Test
    public void theKeepAliveGateAsksBothSources() throws IOException {
        assertTrue(normalize(readSource(KEEPALIVE))
                .contains("shouldWake(CFreezerService.isFrozenNow(appRecord)"));
    }

    @Test
    public void theNetworkWakeGateAsksBothSources() throws IOException {
        assertTrue(normalize(readSource(NETWORK))
                .contains("if(CFreezerService.isFrozenNow(appRecord))"));
    }

    @Test
    public void thePolicyChangeGatesAskBothSources() throws IOException {
        String source = normalize(readSource(CONFIG));
        assertTrue(source.contains("CFreezerService.isFrozenNow(appRecord)&&shouldKeepThawed"));
        assertTrue(source.contains("if(CFreezerService.isFrozenNow(appRecord)){"));
    }

    @Test
    public void theFreezeVerificationGateAsksBothSources() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "publicstaticvoidverifyFrozenOrRefreeze(AppRecordappRecord){");

        assertTrue(body.contains("!isFrozenNow(appRecord)"));
        assertTrue(!body.contains("!appRecord.isFrozen()"));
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
