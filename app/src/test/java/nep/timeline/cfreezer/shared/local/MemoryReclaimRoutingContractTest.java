package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The memory-management threshold used to end in a log line: {@code runMemoryReclaim} checked the
 * usage percentage and wrote "managed_by_system_server" without asking anyone to reclaim. The
 * scheduled check was also one-shot — after execution the future was cleared and never re-armed,
 * and {@code onApplicationSwitch} had no caller in the whole tree.
 *
 * <p>The threshold now routes a sweep request to the system-server core, which compacts only
 * process-verification-passed frozen PIDs (the UI process must never touch active applications),
 * and the check re-arms itself so pressure is re-evaluated periodically. Both links need a
 * Context and root and cannot run on the JVM, so they are pinned by contract assertions over the
 * normalized source.
 */
public class MemoryReclaimRoutingContractTest {
    private static final String CONTROLLER =
            "app/src/main/java/nep/timeline/cfreezer/shared/local/AdvancedRuntimeController.java";
    private static final String COMMAND =
            "app/src/main/java/nep/timeline/cfreezer/shared/local/CoreFreezeCommand.java";
    private static final String RECEIVER =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CoreFreezeCommandReceiver.java";
    private static final String MAINTENANCE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/PostFreezeMemoryMaintenance.java";

    @Test
    public void thresholdHitRequestsARealReclaimInsteadOfLoggingOnly() throws IOException {
        String source = normalize(readSource(CONTROLLER));
        String body = methodBody(source, "privatestaticvoidrunMemoryReclaim(Contextcontext){");

        assertTrue("runMemoryReclaim must route the hit to the core command channel; a log-only "
                        + "action is what this test exists to prevent",
                body.contains("CoreFreezeCommand.requestMemoryReclaim(context)"));
        assertTrue("the check must re-arm itself, otherwise it only ever runs once per settings change",
                body.contains("rescheduleMemoryReclaim(context)"));
    }

    @Test
    public void reclaimSweepIsPeriodicRatherThanOneShot() throws IOException {
        String source = normalize(readSource(CONTROLLER));
        String body = methodBody(source, "privatestaticvoidrescheduleMemoryReclaim(Contextcontext){");

        assertTrue("the periodic re-arm must schedule the next check with the interval constant",
                body.contains("scheduleMemoryReclaimCheckLocked(MEMORY_RECLAIM_INTERVAL_MS)"));
    }

    @Test
    public void commandChannelCarriesTheSweepOperation() throws IOException {
        String command = normalize(readSource(COMMAND));
        assertTrue("the command class must define the sweep operation",
                command.contains("OPERATION_MEMORY_RECLAIM=\"memory_reclaim\""));
        assertTrue("the command class must expose the request entry point",
                command.contains("publicstaticbooleanrequestMemoryReclaim(Contextcontext)"));

        String receiver = normalize(readSource(RECEIVER));
        assertTrue("the core receiver must handle the sweep operation",
                receiver.contains("OPERATION_MEMORY_RECLAIM.equals(intent.getStringExtra(EXTRA_OPERATION))"));
        assertTrue("the core receiver must dispatch the sweep",
                receiver.contains("reclaimFrozenProcesses()"));
    }

    @Test
    public void sweepCompactsOnlyVerifiedFrozenProcesses() throws IOException {
        String source = normalize(readSource(MAINTENANCE));
        String body = methodBody(source, "publicstaticintreclaimFrozenProcesses(){");

        assertTrue("the sweep must skip processes that are not tracked as frozen in the ledger",
                body.contains("process.isFrozen()"));
        assertTrue("the sweep must re-verify the real cgroup state before writing",
                body.contains("FrozenRW.isActuallyFrozen("));
        assertTrue("the sweep must go through the shared eligibility gate rather than writing blindly",
                body.contains("compactIfStillEligible("));
    }

    @Test
    public void applicationSwitchHasARealCaller() throws IOException {
        String activity = normalize(readSource(
                "app/src/main/java/nep/timeline/cfreezer/MainActivity.kt"));

        assertTrue("onApplicationSwitch had zero callers; the manager foreground point must wire it",
                activity.contains("AdvancedRuntimeController.onApplicationSwitch(this)"));
    }

    @Test
    public void configPathRepairsThePlatformCompactionFlag() throws IOException {
        String source = normalize(readSource(CONTROLLER));
        String body = methodBody(source, "privatestaticvoidrepairPlatformCompaction(GlobalSettingssettings){");

        assertTrue("the repair must read the live platform flag",
                body.contains("RootCommandExecutor.runQuiet("));
        assertTrue("the repair must gate the write through the shared policy",
                body.contains("shouldEnablePlatformCompaction(settings,reported)"));
        assertTrue("the repair must restore the flag through the shared command",
                body.contains("platformCompactionEnableCommand()"));
        String configure = methodBody(source, "privatestaticsynchronizedvoidconfigureMemoryManagement(Contextcontext){");
        assertTrue("every settings application path must run the repair, including with memory management off",
                configure.contains("repairPlatformCompaction(settings)"));
    }

    @Test
    public void configPathRepairsTheHansDaemonForTheHansBackend() throws IOException {
        String source = normalize(readSource(CONTROLLER));
        String body = methodBody(source, "privatestaticvoidrepairHansDaemon(GlobalSettingssettings){");

        assertTrue("the repair must read the live service state",
                body.contains("hansDaemonStateCommand()"));
        assertTrue("the repair must gate the start through the shared policy",
                body.contains("shouldRepairHansDaemon(settings,reported)"));
        assertTrue("the repair must start the stopped daemon through the shared command",
                body.contains("hansDaemonStartCommand()"));
        String configure = methodBody(source, "privatestaticsynchronizedvoidconfigureMemoryManagement(Contextcontext){");
        assertTrue("every settings application path must run the daemon repair",
                configure.contains("repairHansDaemon(settings)"));
    }

    private static String methodBody(String source, String normalizedSignature) {
        int start = source.indexOf(normalizedSignature);
        assertTrue("method not found: " + normalizedSignature, start >= 0);
        int open = start + normalizedSignature.length() - 1;
        int close = matchingBrace(source, open);
        assertTrue("method body not delimited: " + normalizedSignature, close > open);
        return source.substring(open + 1, close);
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
