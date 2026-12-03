package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Test;

/**
 * The detail sheet used to show the <em>first readable</em> freeze path, which for a uid-frozen
 * application is the pid-level file whose value is 0 — a path that contradicted the "冻结 (S)" row
 * right above it. It also killed processes without confirmation and without checking whether the
 * system had already started the application again.
 */
public class ProcessDetailReaderKillAndPathTest {
    @After
    public void tearDown() {
        OperationLogger.setSinkForTests(null);
    }

    @Test
    public void systemUidsAreRefusedAndJournalled() {
        List<String> messages = new ArrayList<>();
        OperationLogger.setSinkForTests((level, message) -> messages.add(message));

        assertFalse(ProcessDetailReader.killProcess(1234, 1000));

        assertTrue("the refusal must be visible in the journal, captured=" + messages,
                messages.stream().anyMatch(message -> message.contains("结束进程被拒绝")));
    }

    @Test
    public void freezePathLookupPrefersTheFileThatActuallyHoldsTheFreeze() {
        String command = ProcessDetailReader.buildSnapshotCommand(10325, "com.example", false);

        assertTrue("the lookup must read the value, not just the permission",
                command.contains("read -r state < \"$file\"") && command.contains("[ \"$state\" = \"1\" ]"));
        assertTrue("and must fall back to the first readable candidate only when nothing is frozen",
                command.contains("[ -z \"$freeze\" ] && freeze=\"$first\""));
    }

    @Test
    public void theSheetAsksBeforeKillingAndReReadsAfterwards() throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of(
                "app/src/main/java/nep/timeline/cfreezer/ui/dialog/ProcessDetailOverlay.kt");
        if (!java.nio.file.Files.exists(path)) {
            path = java.nio.file.Path.of("..").resolve(path);
        }
        String source = java.nio.file.Files.readString(path).replace(" ", "");

        assertTrue("a kill must go through the confirmation state", source.contains("pendingKill"));
        assertTrue("the kill must be journalled with the uid", source.contains("killProcess(target,appUid)"));
        assertTrue("the sheet must re-read the process table instead of trusting the exit code",
                source.contains("delay(300L)"));
        assertTrue("system uids must not offer the action", source.contains("killEnabled=appUid>=android.os.Process.FIRST_APPLICATION_UID"));
    }
}
