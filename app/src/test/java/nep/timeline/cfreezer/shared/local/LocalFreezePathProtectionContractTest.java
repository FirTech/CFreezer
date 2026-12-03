package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * Source-level contract for the local freeze path. Two silent regressions produced the
 * 2026-10-12 stuck-splash incident and neither is detectable from JVM unit tests, because the
 * path needs a Context and root:
 *
 * <ol>
 *   <li>{@code LocalFrozenBinder.shouldFreezePackage} did not apply the core's dynamic
 *       protection (input method / accessibility service), so protected applications were
 *       orphan-frozen by the local boot-freeze path.</li>
 *   <li>{@code LocalFrozenBinder.setFrozen} never reported a successful local freeze or thaw
 *       back to the core, so the core's ledger and launch-recovery hook stayed blind to state
 *       the local path had created.</li>
 * </ol>
 *
 * The freeze branch itself cannot run on the JVM, so both links are pinned by assertion on the
 * source text. Assertions compare the whitespace-normalized call shapes rather than raw
 * substrings, so replacing a real input with a constant is caught (a pure substring check lets
 * that mutation escape).
 */
public class LocalFreezePathProtectionContractTest {
    @Test
    public void freezeGateConsultsTheSharedProtectionPolicyWithLiveInputs() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/shared/local/LocalFrozenBinder.java"));

        assertTrue("the gate must call the shared policy with the live input-method and "
                        + "accessibility judgements (constants would let protected apps be frozen)",
                source.contains("LocalFreezeProtectionPolicy.protectedReason("
                        + "isCurrentInputMethod(context,packageName),"
                        + "hasEnabledAccessibilityService(context,packageName),"
                        + "forceNoExempt)==null"));
        assertTrue("the gate must read the enabled accessibility services",
                source.contains("Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES"));
        assertTrue("the gate must read the current input method",
                source.contains("Settings.Secure.DEFAULT_INPUT_METHOD"));
        assertTrue("the forceNoExempt override must be honoured like the core does",
                source.contains("forceNoExemptApps"));
    }

    @Test
    public void successfulLocalWritesAreReportedToTheCoreLedger() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/shared/local/LocalFrozenBinder.java"));

        assertTrue("a successful local freeze/thaw must report the state to the core",
                source.contains("reportStateToCore(uid,frozen)"));
        assertTrue("the report must use the existing core command channel",
                source.contains("CoreFreezeCommand.request(context,packages[0],userId,frozen)"));
    }

    private static String normalize(String source) {
        // Strip line comments first: a commented-out call must not satisfy the assertions.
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
