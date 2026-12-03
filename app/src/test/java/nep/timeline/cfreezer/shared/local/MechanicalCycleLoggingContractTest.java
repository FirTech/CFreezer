package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * A keepalive wake thaws the application, lets it run for a second, and refreezes it every few
 * minutes. Both memory-maintenance steps used to write an information-level line on every one of
 * those cycles, which buried the real freeze/thaw events under a repeating "内存压缩成功" /
 * "冻结前内存修剪" stream. The mechanical path now logs at debug level and compacts at a much
 * lower rate; the flag has to be captured where the compaction is scheduled because the delayed
 * task runs after the mechanical window has closed.
 */
public class MechanicalCycleLoggingContractTest {
    private static final String MAINTENANCE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/PostFreezeMemoryMaintenance.java";
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";

    @Test
    public void preFreezeTrimLogsThroughTheMechanicalAwareHelper() throws IOException {
        String body = methodBody(normalize(readSource(MAINTENANCE)),
                "publicstaticbooleanrequestPreFreezeTrim(AppRecordappRecord,booleansystemApplication,booleanmechanical){");

        assertTrue("the trim line must not bypass the mechanical-aware helper",
                body.contains("logFreezeMaintenance(mechanical,"));
    }

    @Test
    public void compactionSuccessLogsThroughTheMechanicalAwareHelper() throws IOException {
        String body = methodBody(normalize(readSource(MAINTENANCE)),
                "privatestaticbooleancompactIfStillEligible(AppRecordappRecord,ProcessRecordprocess,Stringbackend,intmode,longcooldownMs,booleanmechanical){");

        assertTrue("the compaction line must not bypass the mechanical-aware helper",
                body.contains("logFreezeMaintenance(mechanical,"));
    }

    @Test
    public void mechanicalCompactionRunsAtALowerRate() throws IOException {
        String source = normalize(readSource(MAINTENANCE));
        String body = methodBody(source,
                "publicstaticvoidscheduleCompaction(AppRecordappRecord,List<ProcessRecord>processes,booleansystemApplication,booleanmechanical){");

        assertTrue("mechanical cycles must get a longer cooldown floor than a real freeze",
                body.contains("Math.max(cooldownMs,MECHANICAL_COMPACT_COOLDOWN_MS)"));
        assertTrue("the delayed task must receive the captured flag, not re-read the wake window",
                body.contains("compactIfStillEligible(appRecord,process,backend,mode,effectiveCooldownMs,mechanical)"));
    }

    @Test
    public void freezePathPassesTheMechanicalFlagToBothSteps() throws IOException {
        String source = normalize(readSource(SERVICE));

        assertTrue("the trim request must know whether this freeze came from a keepalive cycle",
                source.contains("requestPreFreezeTrim(appRecord,systemApplication,mechanicalCycle||recurringFrameworkWake)"));
        assertTrue("the compaction request must capture the same flag",
                source.contains("scheduleCompaction(appRecord,verifiedProcesses,systemApplication,mechanicalCycle||recurringFrameworkWake)"));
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
