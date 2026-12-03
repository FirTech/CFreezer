package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Exemptions must be re-verified where they are used, not only where they are created.
 *
 * <p>Both real cases behind this file are the same shape: an exemption is set from an event, the
 * matching "it ended" event never arrives, and the application stays exempt for the rest of the
 * session. The audio flag kept 汽水音乐 exempt after playback stopped; the doze whitelist restore kept
 * waiting for a boot broadcast the manager never received.
 */
public class ExemptionRefreshContractTest {
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String AUDIO =
            "app/src/main/java/nep/timeline/cfreezer/hook/handlers/AudioHandler.java";
    private static final String KEEPER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeWhitelistKeeper.java";
    private static final String RUNTIME =
            "app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java";
    private static final String DOZE_PAGE =
            "app/src/main/java/nep/timeline/cfreezer/ui/page/HomeCardDetailPage.kt";

    @Test
    public void theAudioExemptionIsReVerifiedBeforeItCanVetoAFreeze() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "privatestaticStringfreezeApp(AppRecordappRecord,booleanverificationRetry){");

        int refresh = body.indexOf("AudioHandler.prepareForFreeze(appRecord)");
        int reason = body.indexOf("monitorReasonCode(appRecord)");
        assertTrue("the playback state must be re-read", refresh > 0);
        assertTrue("and before the exemption is turned into a reason", refresh < reason);
    }

    @Test
    public void everyEligibleAppIsCheckedAndMissingEvidenceHasABoundedGracePeriod() throws IOException {
        String refresh = methodBody(normalize(readSource(AUDIO)),
                "publicstaticlongprepareForFreeze(AppRecordappRecord){");
        assertTrue(refresh.contains("requestProbe(appRecord,now,true)"));
        assertTrue(refresh.contains("returnstartGraceMs"));
        assertTrue(refresh.contains("remainingWaitMs(now)"));
        assertFalse(refresh.contains("AudioPlaybackStateResolver.hasActivePlayback("));
        String source = normalize(readSource(AUDIO));
        assertTrue(source.contains("Handlers.audioProbe.post("));
        assertTrue(source.contains("probe.begin(now,backgroundFreeze)"));
        assertTrue(source.contains("now-evidence<UNAVAILABLE_EVIDENCE_GRACE_MS"));
    }

    @Test
    public void aSettingsWriteReachesTheWhitelistWithoutAReboot() throws IOException {
        String keeper = normalize(readSource(KEEPER));
        String settingsChanged = methodBody(keeper, "publicstaticvoidonSettingsChanged(){");

        assertFalse("a settings change must not wait for the boot retries",
                settingsChanged.contains("started"));
        assertTrue(settingsChanged.contains("schedule(SETTINGS_CHANGE_DELAY_MS"));
        assertTrue("an unattached controller must say so instead of silently doing nothing",
                keeper.contains("等待DeviceIdleController挂接"));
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
