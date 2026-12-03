package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

public class MilletObservabilityContractTest {
    @Test
    public void signalAndMonitorCallbacksDoNotManufactureLifecycleEvidence() throws Exception {
        String signal = hookSource("hooks/android/xiaomi/MilletReportSignalHook.java");
        String monitor = hookSource("hooks/android/xiaomi/MilletMonitorHook.java");
        assertFalse(signal.contains("removeProcessRecord("));
        assertFalse(monitor.contains("setIntField("));
        assertTrue(signal.contains("MilletBackendDiagnostics.received"));
        assertTrue(monitor.contains("MilletBackendDiagnostics.monitorResult"));
    }

    @Test
    public void reportedSignalMatchesBothVerifiedRomSignatures() throws Exception {
        String diagnostics = hookSource("backend/MilletBackendDiagnostics.java");
        assertTrue(diagnostics.contains("\"reportSignal\", int.class, int.class, long.class, int.class"));
        assertTrue(diagnostics.contains("\"reportSignal\", int.class, int.class, long.class)"));
    }

    @Test
    public void frameworkRequestsOnlyContributeContextToRecoveryAccounting() throws Exception {
        String greeze = hookSource("hooks/android/xiaomi/MilletThawTrace.java");
        assertTrue(greeze.contains("FrozenUidIndex.noteWake"));
        assertFalse(greeze.contains("recordDecision("));
        assertTrue(greeze.contains("int[] retained = filterBatch(uids)"));
        assertTrue(greeze.contains("GLOBAL_THAW.get()) && isUnrelatedFrozenTarget(uid)"));
        assertTrue(hookSource("utils/FrameworkFreezeState.java").contains("FrozenUidIndex.noteWake"));
        assertTrue(hookSource("services/CFreezerService.java").contains("FrozenUidIndex.wakeSummary"));
    }

    @Test
    public void wakeRequestsStayWithTheOwningFreezeAndDuplicateEntriesAreCollapsed() {
        int uid = 99912345;
        String pkg = "com.example.clone";
        FrozenUidIndex.markExclusiveOwner(uid, pkg, 3);
        try {
            assertTrue(FrozenUidIndex.noteWake(uid, null, 0, FrozenUidIndex.WakeSource.GREEZE_BATCH,
                    "Activity Start").contains("wakeId=99912345/3"));
            assertNull(FrozenUidIndex.noteWake(uid, null, 0, FrozenUidIndex.WakeSource.GREEZE_BATCH,
                    "duplicate"));
            assertNull(FrozenUidIndex.noteWake(uid, pkg, 2, FrozenUidIndex.WakeSource.AMS, "stale generation"));
            FrozenUidIndex.noteWake(uid, pkg, 3, FrozenUidIndex.WakeSource.AMS, "UI_VISIBILITY");
            String summary = FrozenUidIndex.wakeSummary(uid, pkg, 3);
            assertTrue(summary.contains("GREEZE_BATCH(Activity Start)"));
            assertTrue(summary.contains("AMS(UI_VISIBILITY)"));
            assertFalse(summary.contains("duplicate"));
            FrozenUidIndex.markExclusiveOwner(uid, pkg, 4);
            assertEquals("", FrozenUidIndex.wakeSummary(uid, pkg, 3));
            assertEquals("", FrozenUidIndex.wakeSummary(uid, pkg, 4));
            FrozenUidIndex.mark(uid);
            assertNull(FrozenUidIndex.noteWake(uid, null, 0, FrozenUidIndex.WakeSource.GREEZE_UID, "shared"));
        } finally {
            FrozenUidIndex.unmark(uid);
        }
    }

    private static String hookSource(String relative) throws Exception {
        return Files.readString(Path.of("src/main/java/nep/timeline/cfreezer/hook", relative));
    }
}
