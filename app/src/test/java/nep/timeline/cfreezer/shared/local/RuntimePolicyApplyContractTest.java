package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The standby policy (battery-optimisation mode, super/extreme standby) is delivered as root
 * shell commands. {@code onSettingsChanged} and {@code onBootCompleted} both apply it, but
 * {@code onAppReady} used to skip it: the "interactive startup standby" placeholder it called
 * instead hard-codes an empty plan, so a user who never received the boot broadcast would open
 * the application, see their change saved, and still have no standby command applied.
 *
 * <p>{@code onAppReady} needs a Context and root, so the wiring is pinned by assertion on the
 * source: the method body must invoke the real standby planner.
 */
public class RuntimePolicyApplyContractTest {
    @Test
    public void appReadyAppliesTheStandbyPolicy() throws IOException {
        String source = normalize(readSource(
                "app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java"));

        int start = source.indexOf("publicstaticvoidonAppReady(Contextcontext){");
        assertTrue("onAppReady not found", start >= 0);
        int open = start + "publicstaticvoidonAppReady(Contextcontext){".length() - 1;
        int end = matchingBrace(source, open);
        assertTrue("onAppReady body not delimited", end > open);
        String body = source.substring(open + 1, end);

        assertTrue("onAppReady must apply the standby policy (battery optimisation / standby modes), "
                        + "or a saved change never reaches the device when the boot broadcast is missed",
                body.contains("applyStandbyPolicy()"));
    }

    /** Returns the index of the brace that closes the block opened at {@code open}. */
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
