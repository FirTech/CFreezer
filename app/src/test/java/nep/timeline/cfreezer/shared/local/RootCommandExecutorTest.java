package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Test;

public class RootCommandExecutorTest {
    @Test
    public void dozeFailureKeepsTheCommandExitCodeAndStandardOutput() {
        RootCommandExecutor.Result result = new RootCommandExecutor.Result(false, 255,
                java.util.List.of("Unable to go deep idle; stopped at QUICK_DOZE_DELAY"),
                java.util.List.of());
        String detail = AdvancedRuntimeController.dozeFailureDetail("cmd deviceidle force-idle", result);

        assertEquals("step=force-idle exit=255 command=cmd deviceidle force-idle"
                + " stdout=Unable to go deep idle; stopped at QUICK_DOZE_DELAY stderr=-", detail);
    }

    @Test
    public void dozeFailureSeparatesUnexecutedCommandFromNonzeroExit() {
        RootCommandExecutor.Result result = new RootCommandExecutor.Result(false,
                java.util.List.of(), java.util.List.of("root_unavailable"));

        assertEquals("step=unforce exit=not_run command=cmd deviceidle unforce stdout=- stderr=root_unavailable",
                AdvancedRuntimeController.dozeFailureDetail("cmd deviceidle unforce", result));
    }
    @After
    public void tearDown() {
        RootCommandExecutor.setBackendForTests(null);
        OperationLogger.setSinkForTests(null);
    }

    @Test
    public void rootAvailabilityIsCachedWithinTtl() {
        FakeBackend backend = new FakeBackend();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> {
        });

        assertTrue(RootCommandExecutor.isRootAvailable());
        assertTrue(RootCommandExecutor.isRootAvailable());

        assertEquals(1, backend.rootChecks);
    }

    @Test
    public void successfulRootAvailabilityIsCachedForSeveralMinutes() {
        FakeBackend backend = new FakeBackend();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> {
        });

        RootCommandExecutor.isRootAvailable();
        backend.nowMs = 9 * 60_000L;
        RootCommandExecutor.isRootAvailable();

        assertEquals(1, backend.rootChecks);
    }

    @Test
    public void rootProbeLogIsOnlyWrittenWhenProbeRuns() {
        FakeBackend backend = new FakeBackend();
        List<String> logs = new ArrayList<>();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> logs.add(message));

        RootCommandExecutor.isRootAvailable();
        RootCommandExecutor.isRootAvailable();

        long probeLogs = logs.stream().filter(message -> message.contains("Root") && message.contains("成功")).count();
        assertEquals(1, probeLogs);
        assertFalse(logs.isEmpty());
    }

    @Test
    public void rootAvailabilityRefreshesAfterTtl() {
        FakeBackend backend = new FakeBackend();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> {
        });

        RootCommandExecutor.isRootAvailable();
        backend.nowMs = RootCommandExecutor.ROOT_SUCCESS_CACHE_TTL_MS + 1;
        RootCommandExecutor.isRootAvailable();

        assertEquals(2, backend.rootChecks);
    }

    @Test
    public void unavailableRootUsesLongerCooldownBeforeRetrying() {
        FakeBackend backend = new FakeBackend();
        backend.rootAvailable = false;
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> {
        });

        RootCommandExecutor.isRootAvailable();
        backend.nowMs = RootCommandExecutor.ROOT_CACHE_TTL_MS + 1;
        RootCommandExecutor.isRootAvailable();

        assertEquals(1, backend.rootChecks);
    }

    @Test
    public void commandExecutionDelegatesAndLogsResult() {
        FakeBackend backend = new FakeBackend();
        List<String> logs = new ArrayList<>();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> logs.add(level + ":" + message));

        RootCommandExecutor.Result result = RootCommandExecutor.run(
                "冻结",
                "uid=10045 pid=1234 method=V2 UID",
                "echo 1 > /sys/fs/cgroup/apps/uid_10045/cgroup.freeze"
        );

        assertTrue(result.isSuccess());
        assertEquals(1, backend.commands.size());
        assertTrue(logs.get(0).contains("冻结成功"));
        assertTrue(logs.get(0).contains("uid=10045 pid=1234 method=V2 UID"));
    }

    @Test
    public void quietCommandExecutionDoesNotWriteOperationLog() {
        FakeBackend backend = new FakeBackend();
        List<String> logs = new ArrayList<>();
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> logs.add(level + ":" + message));

        RootCommandExecutor.runQuiet("ps -A");

        assertEquals(1, backend.commands.size());
        assertTrue(logs.isEmpty());
    }

    @Test
    public void quietCommandSkipsRootWhenUnavailableCacheIsFresh() {
        FakeBackend backend = new FakeBackend();
        backend.rootAvailable = false;
        RootCommandExecutor.setBackendForTests(backend);
        OperationLogger.setSinkForTests((level, message) -> {
        });

        RootCommandExecutor.isRootAvailable();
        RootCommandExecutor.Result result = RootCommandExecutor.runQuiet("id");

        assertEquals(1, backend.rootChecks);
        assertEquals(0, backend.commands.size());
        assertTrue(result.getErr().contains("root_unavailable"));
    }

    private static final class FakeBackend implements RootCommandExecutor.Backend {
        private long nowMs;
        private int rootChecks;
        private boolean rootAvailable = true;
        private final List<String[]> commands = new ArrayList<>();

        @Override
        public boolean isRoot() {
            rootChecks++;
            return rootAvailable;
        }

        @Override
        public RootCommandExecutor.Result run(String... commands) {
            this.commands.add(commands);
            return new RootCommandExecutor.Result(true, Collections.singletonList("ok"), Collections.emptyList());
        }

        @Override
        public long elapsedRealtime() {
            return nowMs;
        }
    }
}
