package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The receiver exemption used to be visible in the module log only: the freeze path detected an
 * executing broadcast receiver, thawed the application and rescheduled the freeze, but the monitor
 * never learned a reason code, so the row in the application list had no tag at all (the string and
 * the tag mapping for BROADCASTING already existed in both languages).
 * <p>
 * The freeze branch itself needs a real ProcessRecord and cannot run on the JVM, so the two links
 * that can silently regress are pinned by assertion on the source: the branch must keep publishing
 * the exemption to the monitor, and the code it publishes must come from the shared helper rather
 * than a hand-typed literal in a second place.
 */
public class BroadcastReceiverExemptionTagContractTest {
    @Test
    public void receiverExemptionPublishesTheBroadcastingCode() throws IOException {
        String source = readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java");

        assertTrue("the receiver exemption must still notify the monitor",
                source.contains("notifyAppStateChanged(appRecord, \"exempt_broadcast_receiver\")"));
        assertTrue("the monitor reason must come from the receiver exemption helper",
                source.contains("receiverExemptionReason(hasActiveBroadcastReceivers(appRecord))"));
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
