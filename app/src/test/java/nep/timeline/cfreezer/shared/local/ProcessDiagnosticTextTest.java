package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class ProcessDiagnosticTextTest {
    @Test
    public void reportsTheFactsAReaderNeeds() {
        ProcessDetailReader.Detail detail = new ProcessDetailReader.Detail(
                15958, "10275", "S", "142", "166000", "0", "0", "com.tencent.mm",
                "0::/apps/uid_10325", "/sys/fs/cgroup/apps/uid_10325/cgroup.freeze", "2h", true);

        String text = ProcessDiagnosticText.build(
                "微信", "com.tencent.mm", 0, "V2", "2026-10-27 23:00:00", 15958, List.of(detail));

        assertTrue(text.contains("应用: 微信 (com.tencent.mm) user=0"));
        assertTrue(text.contains("冻结: V2"));
        assertTrue(text.contains("时间: 2026-10-27 23:00:00"));
        assertTrue(text.contains("--- pid=15958 (主进程)"));
        assertTrue(text.contains("frozen=true"));
        assertTrue(text.contains("freezePath=/sys/fs/cgroup/apps/uid_10325/cgroup.freeze"));
        assertTrue(text.contains("cgroup=0::/apps/uid_10325"));
    }

    @Test
    public void anUnfrozenProcessSaysSoInsteadOfShowingAPath() {
        ProcessDetailReader.Detail detail = new ProcessDetailReader.Detail(
                4321, "1", "S", "9", "1024", "0", "0", "com.example",
                "0::/apps/uid_10000", "/sys/fs/cgroup/apps/uid_10000/pid_4321/cgroup.freeze", "1m", false);

        String text = ProcessDiagnosticText.build(
                "Example", "com.example", 0, null, "2026-10-27 23:00:00", 4321, List.of(detail));

        assertTrue(text.contains("冻结: 未冻结"));
        assertTrue(text.contains("freezePath=未冻结"));
    }

    @Test
    public void emptyProcessListIsExplicit() {
        String text = ProcessDiagnosticText.build("Example", "com.example", 0, null, "t", 0, List.of());

        assertTrue(text.contains("进程: 无"));
    }
}
