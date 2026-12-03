package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The decision is covered by {@link CoreMonitorNotifierPersistPolicyTest}, but the scheduling around it
 * needs a live Handler and so is pinned by reading the source. Without the cancel the policy is
 * unreachable: a flush already queued seconds ahead would still run on its old delay, after the reason
 * it was supposed to publish has come and gone.
 */
public class MonitorNotifierPersistPlumbingContractTest {
    private static final String NOTIFIER =
            "app/src/main/java/nep/timeline/cfreezer/hook/utils/CoreMonitorNotifier.java";

    @Test
    public void expeditedFlushCancelsThePendingOne() throws IOException {
        String source = readSource(NOTIFIER);
        assertTrue(
                "the pending flush must be cancelable to be pulled forward",
                source.contains("removeCallbacks(PENDING_PERSIST)"));
        assertTrue(
                "the scheduled flush must be a named runnable so it can be canceled",
                source.contains("PENDING_PERSIST = () ->"));
    }

    @Test
    public void schedulingAsksWhetherATransientReasonIsInvolved() throws IOException {
        String source = readSource(NOTIFIER);
        assertTrue(
                "the scheduling decision must compare transient-reason involvement",
                source.contains(
                        "transientReasonInvolvementChanged(encodeReasons(), lastReasonSnapshot)"));
        assertTrue(
                "the scheduling decision must use the tested policy",
                source.contains("persistDelayMs("));
        assertTrue(
                "the policy's own sentinel must be honoured rather than posted as a delay",
                source.contains("PERSIST_ALREADY_SCHEDULED"));
        assertTrue(
                "a change in the written snapshot must be observable, so the last write is kept",
                source.contains("lastReasonSnapshot = "));
    }

    private static String readSource(String relativePath) throws IOException {
        Path direct = Path.of(relativePath);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("..").resolve(relativePath));
    }
}
