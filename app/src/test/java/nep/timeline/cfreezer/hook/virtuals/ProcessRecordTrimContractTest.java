package nep.timeline.cfreezer.hook.virtuals;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The pre-freeze trim was dead on the test device: {@code requestTrimMemory} read the legacy
 * {@code thread} field directly, but the platform renamed it to {@code mThread} on Android 12
 * and added {@code mOnewayThread} on Android 14. The field lookup threw, the catch swallowed it,
 * and no trim was ever sent -- zero trim lines across every captured log while freezing was
 * frequent. The call site must walk the rename-aware candidates and try each one.
 */
public class ProcessRecordTrimContractTest {
    @Test
    public void trimWalksEveryThreadCandidateInsteadOfOneLegacyField() throws IOException {
        String source = normalize(readSource(
                "app/src/main/java/nep/timeline/cfreezer/hook/virtuals/ProcessRecord.java"));

        int start = source.indexOf("publicbooleanrequestTrimMemory(intlevel){");
        assertTrue("requestTrimMemory not found", start >= 0);
        int open = start + "publicbooleanrequestTrimMemory(intlevel){".length() - 1;
        int close = matchingBrace(source, open);
        String body = source.substring(open + 1, close);

        assertTrue("the trim must resolve the renamed thread fields through the shared resolver",
                body.contains("ProcessThreadResolver.resolveCandidates(instance)"));
        assertTrue("the trim must keep trying candidates, not only the first",
                body.contains("for(Objectthread:ProcessThreadResolver.resolveCandidates(instance))"));
        assertFalse("the legacy direct field read made the trim a silent no-op on Android 12+",
                body.contains("getObjectField(instance,\"thread\")"));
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
