package nep.timeline.cfreezer.hook.log;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

/**
 * Log sinks used to be dual: framework mode wrote both to LSPosed and to the module journal,
 * and the Xposed write ran inline on the caller thread. Those callers sit on system_server hot
 * paths (activity switches, binder events), so every state report paid a cross-process call on
 * the hot path -- identified in the 2026-10-14 performance audit as a likely cause of the
 * sluggishness users reported against Cirno.
 *
 * <p>The contract is now single-sink: framework mode writes LSPosed only, file mode writes the
 * journal only, close mode writes nothing. Both writes are dispatched to the log thread. These
 * tests pin the dispatch semantics; the thread hop is pinned by source assertion because the
 * JVM has no Android Handlers.
 */
public class CFreezerLogSinkContractTest {
    private static final String LOG_SOURCE = "app/src/main/java/nep/timeline/cfreezer/hook/log/Log.java";

    @Before
    public void setUp() {
        GlobalVars.globalSettings = new GlobalSettings();
    }

    @Test
    public void defaultModeIsTheFileJournal() {
        assertTrue("the shipped default must be the single file sink (no cross-process logging)",
                GlobalVars.globalSettings.logPrintMode == GlobalSettings.LOG_PRINT_MODE_FILE);
    }

    @Test
    public void eachModeSelectsExactlyOneSink() {
        GlobalSettings settings = GlobalVars.globalSettings;

        settings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_FRAMEWORK;
        assertTrue(Log.shouldWriteToXposed());
        assertFalse(Log.shouldWriteToFile());

        settings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_FILE;
        assertFalse(Log.shouldWriteToXposed());
        assertTrue(Log.shouldWriteToFile());

        settings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_CLOSE;
        assertFalse(Log.shouldWriteToXposed());
        assertFalse(Log.shouldWriteToFile());
    }

    @Test
    public void dispatchHasOnePostPerSinkAndNoInlineXposedCall() throws IOException {
        String source = normalize(readSource(LOG_SOURCE));
        String body = methodBody(source, "staticvoidexecute(Stringlevel,Stringmsg){");

        assertTrue("the Xposed write must be posted to the log thread",
                body.contains("Handlers.log.post(()->xposedLog("));
        assertTrue("the journal write must be posted to the log thread",
                body.contains("Handlers.log.post(()->fileLog("));
        assertEquals("exactly one Xposed dispatch; an inline call would make it two",
                1, countOccurrences(body, "xposedLog("));
        assertEquals("exactly one journal dispatch", 1, countOccurrences(body, "fileLog("));
    }

    @Test
    public void dualWriteSemanticsAreGone() throws IOException {
        String source = normalize(readSource(LOG_SOURCE));

        assertFalse("the module-journal decision no longer exists; file mode is the only journal writer",
                source.contains("shouldWriteToModuleJournal"));
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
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
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
