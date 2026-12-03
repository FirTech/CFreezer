package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The ANR fallback recovery is the last line of defence for a frozen process that is asked to do
 * work anyway. On MuMu API 35 it missed dev.tombstone.intentprobe four times in a row and left no
 * trace: AnrHelper.processingAnr had three silent null-bails and CFreezerService.recoverFrozenApp
 * only logged on the success path, so "why was my frozen app killed" was unanswerable from the
 * module log. Every skip decision must now name its reason.
 */
public class AnrRecoveryObservabilityTest {
    @Test
    public void anrHookPrefersTheSharedExactEntryAndInstallsOnlyOnce() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/anr/ANRHelperHooks.java");
        String modernSignature = "PROCESS_RECORD, String.class, ApplicationInfo.class, String.class, "
                + "WINDOW_PROCESS_CONTROLLER, boolean.class, TIMEOUT_RECORD, boolean.class";
        String legacySignature = "PROCESS_RECORD, String.class, ApplicationInfo.class, String.class, "
                + "WINDOW_PROCESS_CONTROLLER, boolean.class, String.class";
        String executorSignature = "PROCESS_RECORD, String.class, ApplicationInfo.class, String.class, "
                + "WINDOW_PROCESS_CONTROLLER, boolean.class, ExecutorService.class, TIMEOUT_RECORD, boolean.class";
        String normalized = source.replaceAll("\\s+", " ");
        int modern = normalized.indexOf(modernSignature);
        int legacy = normalized.indexOf(legacySignature);
        int executor = normalized.indexOf(executorSignature);
        int fallback = normalized.indexOf("targetClass.getDeclaredMethods()");

        assertTrue("The shared signatures must be preferred to the ROM fallback",
                modern >= 0 && modern < legacy && legacy < executor && executor < fallback);
        assertEquals("The forwarding overload and the shared entry must not both be hooked",
                1, source.split("XposedBridge\\.hookMethod\\(", -1).length - 1);
    }

    @Test
    public void anrEntryPointNamesWhyItGaveUp() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/utils/AnrHelper.java");

        assertTrue(source.contains("ANR 兜底跳过 -> 原因=无法解析进程"));
        assertTrue(source.contains("ANR 兜底跳过 -> 原因=无法解析应用"));
    }

    @Test
    public void recoveryNamesWhyItGaveUp() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java");

        assertTrue(source.contains("\"ANR 兜底跳过\""));
        assertTrue(source.contains("原因=未发现冻结进程"));
        assertTrue(source.contains("原因=解冻失败"));
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
