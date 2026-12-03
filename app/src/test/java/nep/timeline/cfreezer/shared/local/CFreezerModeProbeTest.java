package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class CFreezerModeProbeTest {
    @Test
    public void probeCoversEveryV1CandidatePath() {
        String command = CFreezerModeProbe.buildV1ProbeCommand(10123);

        assertTrue(command.contains("'/sys/fs/cgroup/freezer/uid_10123/freezer.state'"));
        assertTrue(command.contains("'/dev/freezer/uid_10123/freezer.state'"));
        assertTrue(command.contains("'/acct/uid_10123/freezer.state'"));
        assertTrue(command.contains(CFreezerModeProbe.AVAILABLE_MARKER));
    }

    @Test
    public void probeReportsAvailableOnlyForTheMarker() {
        assertTrue(CFreezerModeProbe.parseV1Probe(List.of(CFreezerModeProbe.AVAILABLE_MARKER)));
        assertTrue(CFreezerModeProbe.parseV1Probe(List.of("noise", " " + CFreezerModeProbe.AVAILABLE_MARKER)));
        assertFalse(CFreezerModeProbe.parseV1Probe(Collections.emptyList()));
        assertFalse(CFreezerModeProbe.parseV1Probe(List.of("noise")));
        assertFalse(CFreezerModeProbe.parseV1Probe(null));
    }
}
