package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * A reason code travels through three hand-maintained vocabularies before it becomes a tag:
 * CFreezerService.monitorReasonCode decides it, MonitorReasonSnapshot decides whether it survives
 * the settings write, and FreezeTagLabels decides whether it renders. Each one fails closed and
 * silently, so a code missing from any of them looks like "the row has no state" rather than an
 * error. This test binds the three together; it is the guard for the class of bug where an
 * exemption was applied by the core but never showed up in the list.
 */
public class MonitorReasonTagPipelineContractTest {

    private static final Pattern RETURNED_CODE = Pattern.compile("return \"([A-Z_]+)\";");

    @Test
    public void everyCodeTheFreezePathReportsIsAcceptedByTheSnapshotAndRenderedByTheList()
            throws IOException {
        Set<String> published = publishedReasonCodes();
        assertFalse("monitorReasonCode should report at least one code", published.isEmpty());

        String snapshot = readSource("app/src/main/java/nep/timeline/cfreezer/shared/util/MonitorReasonSnapshot.java");
        String labels = readSource("app/src/main/java/nep/timeline/cfreezer/ui/viewModel/FreezeTagLabels.kt");
        String freezerService = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java");

        for (String code : published) {
            assertTrue("MonitorReasonSnapshot.KNOWN_REASONS would silently drop " + code,
                    snapshot.contains("\"" + code + "\""));
            assertTrue("FreezeTagLabels has no label for " + code,
                    labels.contains("\"" + code + "\""));

            // The freeze path must actually honour the exemption, or the tag lies. Two codes
            // are covered by dedicated checks in the freeze path (WINDOW by shouldDeferForOverlayUi,
            // FORE_GROUND by shouldDeferForForegroundService); every other code must have a branch
            // in dynamicReasonLabel, because that is the only route that defers the freeze.
            // NETWORK would have regressed silently without this binding.
            if (!DEDICATED_FREEZE_PATH_CODES.contains(code)) {
                assertTrue("CFreezerService.dynamicReasonLabel has no branch for " + code
                                + " (the freeze path would not honour the exemption)",
                        dynamicReasonLabelHandles(freezerService, code));
            } else {
                assertTrue(code + " is expected to have a dedicated freeze-path check",
                        dedictedPathHandles(freezerService, code));
            }
        }
    }

    @Test
    public void aFloatingWindowIsReportedBeforeAudio() throws IOException {
        // Bilibili playing in a floating window also reports audio, so the order decided which word
        // the user saw. The window is the visible cause and must win.
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java");
        int window = source.indexOf("return \"WINDOW\";");
        int audio = source.indexOf("return \"AUDIO\";");

        assertTrue("both codes must exist", window > 0 && audio > 0);
        assertTrue("WINDOW must be decided before AUDIO", window < audio);
    }

    /** Codes the freeze path handles in its own branches rather than through the label switch. */
    private static final Set<String> DEDICATED_FREEZE_PATH_CODES = Set.of("WINDOW", "FORE_GROUND", "LAUNCH_GUARD");

    private static boolean dedictedPathHandles(String source, String code) {
        if ("WINDOW".equals(code)) {
            return source.contains("shouldDeferForOverlayUi(appRecord)");
        }
        if ("FORE_GROUND".equals(code)) {
            return source.contains("shouldDeferForForegroundService(appRecord)");
        }
        if ("LAUNCH_GUARD".equals(code)) {
            return source.contains("LaunchFreezeGuard.remainingMs(");
        }
        return false;
    }

    private static boolean dynamicReasonLabelHandles(String source, String code) {
        int start = source.indexOf("static String dynamicReasonLabel(String code) {");
        if (start < 0) {
            return false;
        }
        int end = source.indexOf("default -> null;", start);
        if (end < 0) {
            return false;
        }
        return source.substring(start, end).contains("case \"" + code + "\" ->");
    }

    /** Reads the codes out of the monitorReasonCode method body only. */
    private static Set<String> publishedReasonCodes() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java");
        String signature = "public static String monitorReasonCode(AppRecord appRecord) {";
        int start = source.indexOf(signature);
        assertTrue("monitorReasonCode not found", start >= 0);
        int open = start + signature.length() - 1;
        int depth = 0;
        int end = -1;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    end = i;
                    break;
                }
            }
        }
        assertTrue("monitorReasonCode body not delimited", end > open);

        Set<String> codes = new LinkedHashSet<>();
        Matcher matcher = RETURNED_CODE.matcher(source.substring(open, end));
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
        return codes;
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
