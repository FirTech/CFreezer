package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

/**
 * The application list counted a phantom process with 0 MB because a dead pid stayed in the
 * snapshot, making a fully frozen application show "N 个进程 N-1 个已冻结". The fix is to key
 * process identity on {@code starttime} instead of the pid: the pid alone says nothing after it is
 * recycled.
 */
public class ProcessIdentityTest {
    @Test
    public void aLivePidReportsItsInstance() {
        assumeTrue("requires Linux procfs", java.nio.file.Files.isReadable(java.nio.file.Path.of("/proc/1/stat")));
        // PID 1 exists in every Linux kernel; no JDK-only API is used because the unit-test
        // classpath is the Android one.
        int pid = 1;
        long start = ProcessIdentity.startTime(pid);

        assertTrue("a running process must expose a starttime", start >= 0L);
        assertTrue(ProcessIdentity.isAlive(pid));
        assertTrue("the recorded instance matches itself", ProcessIdentity.matches(pid, start));
        assertFalse("unknown identity must not authorize work even when 'alive'",
                ProcessIdentity.matches(pid, ProcessIdentity.UNKNOWN));
        assertFalse("a different starttime is a different process", ProcessIdentity.matches(pid, start + 1L));
    }

    @Test
    public void samePidRequiresAnEqualKnownGeneration() {
        assertTrue(ProcessIdentity.sameInstance(0, 0));
        assertFalse(ProcessIdentity.sameInstance(74, 75));
        assertFalse(ProcessIdentity.sameInstance(-1, 74));
        assertFalse(ProcessIdentity.sameInstance(-1, -1));
    }

    @Test
    public void aMissingPidHasNoIdentity() {
        int missing = 999_999;
        assertEquals(ProcessIdentity.UNKNOWN, ProcessIdentity.startTime(missing));
        assertFalse(ProcessIdentity.isAlive(missing));
        assertFalse(ProcessIdentity.matches(missing, ProcessIdentity.UNKNOWN));
        assertEquals(ProcessIdentity.UNKNOWN, ProcessIdentity.startTime(0));
    }
}
