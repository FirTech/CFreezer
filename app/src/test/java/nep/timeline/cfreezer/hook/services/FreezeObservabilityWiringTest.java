package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * The observability cards are only as good as the write points feeding them. Each counter here has a
 * matching test on the data classes, but nothing in a unit test can reach the real freeze path: it
 * needs system_server, cgroups and live process records. So the wiring is pinned by reading the
 * source, the same way {@code MonitorNotifierPersistPlumbingContractTest} pins its scheduling.
 *
 * <p>Each assertion names the failure it prevents, because the consequence is invisible at runtime:
 * a card that silently shows nothing looks identical to a system that has nothing to report.
 */
public class FreezeObservabilityWiringTest {
    private static final String FREEZER_SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";
    private static final String NOTIFIER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/CoreMonitorNotifier.java";

    @Test
    public void freezeSuccessRecordsADecisionAndADurationSample() throws IOException {
        String source = readSource(FREEZER_SERVICE);

        assertTrue(
                "a successful freeze must feed the timeline, or the decisions card stays empty",
                source.contains("DecisionReasonLabels.ACTION_FREEZE"));
        assertTrue(
                "a successful freeze must feed the latency card",
                source.contains("FreezeObservability.recordFreezeDuration(freezeCostMs)"));
        assertTrue(
                "the freeze cost must be measured around the cgroup writes, not hardcoded",
                source.contains("SystemClock.elapsedRealtime() - freezeStartedAt"));
    }

    @Test
    public void thawRecordsADecisionAndADurationSample() throws IOException {
        String source = readSource(FREEZER_SERVICE);
        String thaw = methodBody(source, "private static void releaseFrozenApp(AppRecord appRecord, boolean keepNetworkMonitor,");

        assertTrue(
                "a real thaw must feed the timeline",
                thaw.contains("FreezeObservability.recordDecision(")
                        && thaw.contains("DecisionReasonLabels.ACTION_THAW"));
        assertTrue(
                "a real thaw must feed the latency card",
                thaw.contains("FreezeObservability.recordThawDuration(thawCostMs)"));
    }

    @Test
    public void everyExemptionPathRecordsItsReason() throws IOException {
        String source = readSource(FREEZER_SERVICE);

        // Each exemption used to be a log line only; if one stops recording, that exemption becomes
        // invisible on the decisions card while still being visible in the journal.
        List<String> expected = List.of(
                "DecisionReasonLabels.REASON_INPUT",
                "DecisionReasonLabels.REASON_BROADCAST",
                "DecisionReasonLabels.REASON_OVERLAY",
                "DecisionReasonLabels.REASON_FOREGROUND_SERVICE",
                "DecisionReasonLabels.REASON_STARTUP_GUARD"
        );

        List<String> missing = new ArrayList<>();
        for (String reason : expected) {
            if (!source.contains("FreezeObservability.recordDecision") || !source.contains(reason)) {
                missing.add(reason);
            }
        }
        assertTrue("exemption paths that stopped recording: " + missing, missing.isEmpty());
    }

    @Test
    public void rollbackAndRecoveryRecordTheirOwnOutcome() throws IOException {
        String source = readSource(FREEZER_SERVICE);

        assertTrue(
                "a rolled-back freeze is a failure, not a freeze",
                source.contains("DecisionReasonLabels.ACTION_ROLLBACK"));
        assertTrue(
                "a recovery thaw is its own outcome",
                source.contains("DecisionReasonLabels.ACTION_RECOVER"));
    }

    @Test
    public void theManagerReceivesTheSnapshotsThroughTheExistingFlush() throws IOException {
        String source = readSource(NOTIFIER);

        assertTrue(
                "the snapshots must be written on the rate-limited flush rather than a new timer",
                source.contains("persistObservabilitySnapshots(context)"));
        assertTrue(
                "the decision timeline must reach Settings.Global",
                source.contains("DecisionTimeline.SETTINGS_KEY"));
        assertTrue(
                "the duration summary must reach Settings.Global",
                source.contains("FreezeDurationStats.SETTINGS_KEY"));
        assertTrue(
                "the per-application counters must reach Settings.Global",
                source.contains("FreezeAppStats.SETTINGS_KEY"));
    }

    @Test
    public void unchangedSnapshotsSkipTheWrite() throws IOException {
        String source = readSource(NOTIFIER);

        // The whole point of polling for a *change* is that an idle system performs no writes. A
        // blanket putString would rewrite identical values on every flush and cost wakeups for
        // nothing, which is exactly the failure mode monitor refresh policy exists to prevent.
        assertTrue(
                "each snapshot must skip the IPC when unchanged",
                source.contains("if (changed == null)"));
        assertTrue(
                "the change detection must come from the state owner, not the writer",
                source.contains("FreezeObservability::pollTimelineChange")
                        && source.contains("FreezeObservability::pollDurationChange")
                        && source.contains("FreezeObservability::pollAppStatsChange"));
    }

    @Test
    public void dynamicReasonCodesMapToThePublishedVocabulary() throws IOException {
        String source = readSource(FREEZER_SERVICE);

        // An exemption whose code has no label is dropped by the timeline as unknown, so the card
        // would say nothing happened during an exemption the journal does show.
        assertTrue(
                "monitor reason codes must be translated into the published vocabulary",
                source.contains("String monitorReason = monitorReasonCode(appRecord)")
                        && source.contains("DecisionReasonLabels.fromMonitorReasonCode(monitorReason)")
                        && source.contains("CoreMonitorNotifier.publishAppReason(appRecord, monitorReason)"));
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("method not found: " + signature, start >= 0);
        int open = start + signature.length() - 1;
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
        throw new AssertionError("method body not delimited: " + signature);
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
