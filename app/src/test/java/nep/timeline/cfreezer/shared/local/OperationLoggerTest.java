package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Test;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;

public class OperationLoggerTest {
    @After
    public void tearDown() {
        OperationLogger.setSinkForTests(null);
        RootCommandExecutor.setBackendForTests(null);
    }

    @Test
    public void operationMessageIncludesActionTargetAndDetail() {
        assertEquals(
                "CFreezer -> uid=10045 pid=1234 -> 冻结成功 -> mode=V2/UID",
                OperationLogger.format("INFO", "freeze", "uid=10045 pid=1234", "mode=V2/UID result=success")
        );
    }

    @Test
    public void moduleJournalIsTheSingleFileModeSink() {
        GlobalSettings previous = GlobalVars.globalSettings;
        try {
            GlobalSettings settings = new GlobalSettings();
            GlobalVars.globalSettings = settings;

            settings.logPrintMode = 0;
            assertTrue(OperationLogger.shouldWriteToXposed());
            assertTrue(!OperationLogger.shouldWriteToFile());
            settings.logPrintMode = 1;
            assertTrue(!OperationLogger.shouldWriteToXposed());
            assertTrue(OperationLogger.shouldWriteToFile());
            settings.logPrintMode = 2;
            assertTrue(!OperationLogger.shouldWriteToXposed());
            assertTrue(!OperationLogger.shouldWriteToFile());
        } finally {
            GlobalVars.globalSettings = previous;
        }
    }

    @Test
    public void frozenStateLabelUsesReportedFreezeMethod() {
        assertEquals("AUTO(2/4) RSS [128]", LocalFrozenStateBinder.formatFrozenState(2, 4, 0, 128));
        assertEquals("V1(2/4) RSS [128]", LocalFrozenStateBinder.formatFrozenState(2, 4, 3, 128));
        assertEquals("SIGSTOP(2/4) RSS [128]", LocalFrozenStateBinder.formatFrozenState(2, 4, 4, 128));
    }

    @Test
    public void infoWritesToConfiguredSink() {
        List<String> messages = new ArrayList<>();
        OperationLogger.setSinkForTests((level, message) -> messages.add(level + ":" + message));

        OperationLogger.info("thaw", "uid=10045", "reason=launch result=success");

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("INFO:CFreezer -> uid=10045 -> 解冻成功 -> reason=launch"));
    }

    @Test
    public void buildsCurrentLogAppendCommandForOperationFallback() {
        String command = OperationLogger.buildAppendCurrentLogCommand("CFreezer -> INFO -> action=Doze target=system result=success");

        assertTrue(command.contains("/data/misc/CFreezer/log/current.log"));
        assertTrue(command.contains("CFreezer -> INFO -> action=Doze target=system result=success"));
    }

    @Test
    public void batchesCurrentLogWritesIntoOneRootCommand() {
        FakeBackend backend = new FakeBackend();
        RootCommandExecutor.setBackendForTests(backend);

        OperationLogger.writeToCurrentLogForTests("one");
        OperationLogger.writeToCurrentLogForTests("two");
        OperationLogger.flushForTests();

        assertEquals(1, backend.commands.size());
        assertTrue(backend.commands.get(0)[0].contains("one"));
        assertTrue(backend.commands.get(0)[0].contains("two"));
    }

    @Test
    public void journalLinesCarryASecondPrecisionTimestamp() {
        assertTrue(OperationLogger.stamp(0L).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
    }

    @Test
    public void journalWritePrefixesTheTimestampToTheMessage() {
        FakeBackend backend = new FakeBackend();
        RootCommandExecutor.setBackendForTests(backend);

        OperationLogger.writeToCurrentLogForTests("CFreezer -> 系统 -> 设置变更后重新应用策略");
        OperationLogger.flushForTests();

        assertEquals(1, backend.commands.size());
        assertTrue(backend.commands.get(0)[0].matches(
                "(?s).*\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} CFreezer -> 系统 -> 设置变更后重新应用策略.*"));
    }

    private static final class FakeBackend implements RootCommandExecutor.Backend {
        private final List<String[]> commands = new ArrayList<>();

        @Override
        public boolean isRoot() {
            return true;
        }

        @Override
        public RootCommandExecutor.Result run(String... commands) {
            this.commands.add(commands);
            return new RootCommandExecutor.Result(true, Collections.emptyList(), Collections.emptyList());
        }

        @Override
        public long elapsedRealtime() {
            return 0;
        }
    }
}
