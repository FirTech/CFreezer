package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LocalDataBinderTest {
    @Test
    public void cgroupFreezeProbeChecksAndroid12To17Roots() {
        String command = LocalDataBinder.buildCgroupFreezeProbeCommand(10135);

        assertFalse(command.contains("for file in"));
        assertTrue(command.contains("/sys/fs/cgroup/apps/uid_10135/cgroup.freeze"));
        assertTrue(command.contains("/sys/fs/cgroup/system/uid_10135/cgroup.freeze"));
        assertTrue(command.contains("/sys/fs/cgroup/uid_10135/cgroup.freeze"));
        assertTrue(command.contains("/sys/fs/cgroup/apps/cgroup.freeze"));
        assertTrue(command.contains("/sys/fs/cgroup/system/cgroup.freeze"));
        assertTrue(command.contains("/pid_*/cgroup.freeze"));
    }

    @Test
    public void cgroupFreezeProbePathsCheckCurrentUidAndPid() {
        assertTrue(LocalDataBinder.buildCgroupFreezeProbePaths(10135, 4095)
                .contains("/sys/fs/cgroup/apps/uid_10135/cgroup.freeze"));
        assertTrue(LocalDataBinder.buildCgroupFreezeProbePaths(10135, 4095)
                .contains("/sys/fs/cgroup/apps/uid_10135/pid_4095/cgroup.freeze"));
        assertTrue(LocalDataBinder.buildCgroupFreezeProbePaths(10135, 4095)
                .contains("/sys/fs/cgroup/apps/cgroup.freeze"));
        assertTrue(LocalDataBinder.buildCgroupFreezeProbePaths(10135, 4095)
                .contains("/sys/fs/cgroup/system/uid_10135/cgroup.freeze"));
    }

    @Test
    public void xposedMarkerVersionCanBeParsed() {
        assertEquals("100", LocalDataBinder.parseXposedMarkerValue("bootId=abc version=100 process=android", "version"));
        assertEquals("", LocalDataBinder.parseXposedMarkerValue("bootId=abc process=android", "version"));
    }

    // The home page showed "Freezer出现内部错误" because ERROR_COUNT matched the substring
    // "exception" inside a WARN line ("disconnect network sockets disabled:
    // UnsupportedOperationException"). Only the level field of a timestamped line may decide
    // the severity; message content must not.
    @Test
    public void warningLineMentioningExceptionIsNotAnError() {
        assertFalse(LocalDataBinder.isErrorLevelLine(
                "2026-10-11 20:19:10 警告 -> disconnect network sockets disabled: UnsupportedOperationException"));
    }

    @Test
    public void errorLevelLineIsAnError() {
        assertTrue(LocalDataBinder.isErrorLevelLine("2026-10-11 20:19:10 错误 -> something failed"));
        assertTrue(LocalDataBinder.isErrorLevelLine("2026-10-11 20:19:10 ERROR -> boom"));
        assertTrue(LocalDataBinder.isErrorLevelLine("2026-10-11 20:19:10 エラー -> boom"));
    }

    @Test
    public void infoLineMentioningErrorIsNotAnError() {
        assertFalse(LocalDataBinder.isErrorLevelLine(
                "2026-10-11 20:19:10 信息 -> disconnect network sockets failed: error timeout"));
    }

    @Test
    public void warningLevelDetectionUsesTheLevelFieldOnly() {
        assertTrue(LocalDataBinder.isWarningLevelLine("2026-10-11 20:19:10 警告 -> slow path"));
        assertTrue(LocalDataBinder.isWarningLevelLine("2026-10-11 20:19:10 WARN -> slow path"));
        assertFalse(LocalDataBinder.isWarningLevelLine("2026-10-11 20:19:10 信息 -> 警告已清除"));
    }

    @Test
    public void timestamplessOperationLinesHaveNoLevelField() {
        assertNull(LocalDataBinder.logLevelToken("CFreezer -> 系统 -> Root 探测成功"));
        assertFalse(LocalDataBinder.isErrorLevelLine("CFreezer -> 系统 -> Root 探测成功"));
        assertNull(LocalDataBinder.logLevelToken(null));
    }
}
