package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class ProcessDetailReaderTest {
    @Test
    public void permitsOnlyReadOnlyKernelPaths() {
        assertTrue(ProcessDetailReader.isBrowsablePath("/proc/123/status"));
        assertTrue(ProcessDetailReader.isBrowsablePath("/sys/fs/cgroup/apps"));
        assertTrue(ProcessDetailReader.isBrowsablePath("/dev/freezer"));
        assertFalse(ProcessDetailReader.isBrowsablePath("/data/local/tmp"));
        assertFalse(ProcessDetailReader.isBrowsablePath("/proc/../data"));
    }

    @Test
    public void refusesReservedProcessIdsWithoutExecutingRoot() {
        assertFalse(ProcessDetailReader.killProcess(0));
        assertFalse(ProcessDetailReader.killProcess(1));
    }

    @Test
    public void sharedUidFiltersThePackageBeforeReadingProcessFiles() {
        String command = ProcessDetailReader.buildSnapshotCommand(1000, "com.android.dynsystem", true);
        assertTrue(command.contains("-v uid=1000 -v pkg='com.android.dynsystem'"));
        assertTrue(command.indexOf("index($5, pkg \":\") == 1") < command.indexOf("while read -r pid"));
        assertTrue(command.contains("${cmd%% *}"));
        assertFalse(ProcessDetailReader.buildSnapshotCommand(10510, "com.example", false)
                .contains("index($5, pkg"));
    }

    @Test
    public void parsesTargetedRowsWithClockRateAndIgnoresTruncatedOnes() {
        var processes = ProcessDetailReader.parseSnapshotLines(List.of(
                "@@META\t3600.0\t200",
                "@@PROC\t123\t1\tS\t4\t9000\t0\t-10\tcom.example\t0::/uid_1;\t/sys/fs/cgroup/cgroup.freeze\t600000\t1",
                "@@PROC\t124\t1"));
        assertEquals(1, processes.size());
        var row = processes.get(123);
        assertEquals("0h 10m", row.getRuntime());
        assertEquals("9000", row.getRssKb());
        assertTrue(row.isFrozen());
    }
}
