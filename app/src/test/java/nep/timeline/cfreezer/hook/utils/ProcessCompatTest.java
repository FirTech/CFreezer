package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.*;
import org.junit.Test;

public class ProcessCompatTest {
    private static class RRecord { private int pid = 42; }
    private static class SRecord { private int mPid = 73; }
    private static class VendorRecord extends RRecord { private String mPid; }
    private static class UnknownRecord { private static int pid = 1; }
    private static class ROptimizer { private void unfreezeAppLocked(RRecord app) {} }
    private static class SOptimizer { private void unfreezeAppLSP(SRecord app) {} }
    private static class TOptimizer { private void unfreezeAppLSP(SRecord app, String reason) {} }
    private static class LegacyOomAdjuster {
        private boolean applyOomAdjLSP(SRecord app, boolean all, long now, long elapsed) { return true; }
    }
    private static class StringOomAdjuster {
        private boolean applyOomAdjLSP(SRecord app, boolean all, long now, long elapsed, String reason) {
            return true;
        }
    }
    private static class UnsupportedLegacyOomAdjuster {
        private static boolean applyOomAdjLSP(SRecord app, boolean all, long now, long elapsed, String reason) {
            return false;
        }
        private int applyOomAdjLSP(SRecord app, boolean all, long now, long elapsed) { return 0; }
        private boolean applyOomAdjLSP(RRecord app, boolean all, long now, long elapsed, Object reason) {
            return false;
        }
    }
    private static class WrongReason { private void unfreezeAppLSP(SRecord app, Object reason) {} }
    private static class Incompatible { private boolean unfreezeAppLSP(SRecord app) { return true; } }
    private static class UAdjuster { private void updateAppFreezeStateLSP(SRecord app, int reason) {} }
    private static class VAdjuster { private void updateAppFreezeStateLSP(SRecord app, int reason, boolean now) {} }
    private static class RomOomReasons {
        private static final int OOM_ADJ_REASON_NONE = 0;
        private static final int OOM_ADJ_REASON_PROCESS_END = 52;
        private static final int OOM_ADJ_REASON_FOLLOW_UP = 61;
        private static final int OOM_ADJ_REASON_RECONFIGURATION = 63;
        private static final int OOM_ADJ_REASON_OPLUS_ADJUST = 71;
        private static final long OOM_ADJ_REASON_WRONG_TYPE = 72;
        private final int OOM_ADJ_REASON_NOT_STATIC = 73;
    }
    private static class WAdjuster {
        private void updateAppFreezeStateLSP(SRecord app, int reason, boolean now, int oldAdj) {}
    }
    private static class UnsupportedAdjuster {
        private static void updateAppFreezeStateLSP(SRecord app, int reason) {}
        private int updateAppFreezeStateLSP(SRecord app, int reason, boolean now) { return 0; }
        private void updateAppFreezeStateLSP(SRecord app, int reason, boolean now, long oldAdj) {}
    }

    @Test public void resolvesLiveLegacyModernAndInheritedPidWithoutTrustingWrongTypes() {
        RRecord r = new RRecord();
        assertEquals(42, ProcessPidField.read(r));
        r.pid = 0;
        assertEquals(0, ProcessPidField.read(r));
        assertEquals(73, ProcessPidField.read(new SRecord()));
        assertEquals(42, ProcessPidField.read(new VendorRecord()));
        assertNull(ProcessPidField.resolve(UnknownRecord.class));
        assertEquals(0, ProcessPidField.read(new UnknownRecord()));
    }

    @Test public void observerAcceptsOnlyKnownLegacyThawContracts() {
        assertEquals("unfreezeAppLocked", FrameworkFreezeState.legacyThawMethod(ROptimizer.class, RRecord.class).getName());
        assertEquals("unfreezeAppLSP", FrameworkFreezeState.legacyThawMethod(SOptimizer.class, SRecord.class).getName());
        assertArrayEquals(new Class<?>[]{SRecord.class, String.class},
                FrameworkFreezeState.legacyThawMethod(TOptimizer.class, SRecord.class).getParameterTypes());
        assertNull(FrameworkFreezeState.legacyThawMethod(WrongReason.class, SRecord.class));
        assertNull(FrameworkFreezeState.legacyThawMethod(ROptimizer.class, SRecord.class));
        assertNull(FrameworkFreezeState.legacyThawMethod(Incompatible.class, SRecord.class));
    }

    @Test public void legacyOomApplyMatchesTheExactFourAndFiveParameterForms() {
        assertArrayEquals(new Class<?>[]{SRecord.class, boolean.class, long.class, long.class, String.class},
                FrameworkFreezeState.legacyOomApplyMethod(StringOomAdjuster.class, SRecord.class).getParameterTypes());
        assertArrayEquals(new Class<?>[]{SRecord.class, boolean.class, long.class, long.class},
                FrameworkFreezeState.legacyOomApplyMethod(LegacyOomAdjuster.class, SRecord.class).getParameterTypes());
        assertNull(FrameworkFreezeState.legacyOomApplyMethod(StringOomAdjuster.class, RRecord.class));
        assertNull(FrameworkFreezeState.legacyOomApplyMethod(UnsupportedLegacyOomAdjuster.class, SRecord.class));
    }

    @Test public void readsAdditionalOomReasonsFromTheRomWithoutAssumingAospNumbers() {
        assertEquals(java.util.Map.of(
                52, "PROCESS_END", 61, "OOM_ADJ_FOLLOW_UP",
                63, "OOM_ADJ_RECONFIGURATION", 71, "OPLUS_ADJUST"),
                FrameworkFreezeState.readOomSources(RomOomReasons.class));
    }

    @Test public void exitRecheckRequiresTwoKnownAndDistinctApplicationUids() {
        assertEquals(10380, ProcessExitAttribution.packageUid(10380, 0));
        assertEquals(110380, ProcessExitAttribution.packageUid(10380, 1));
        assertEquals(-1, ProcessExitAttribution.packageUid(10380, -1));
        assertEquals(-1, ProcessExitAttribution.packageUid(-1, 0));
        assertEquals(-1, ProcessExitAttribution.packageUid(10380, Integer.MAX_VALUE));
        assertFalse(ProcessExitAttribution.isOtherApplication(-1, 10329));
        assertFalse(ProcessExitAttribution.isOtherApplication(10329, 10329));
        assertFalse(ProcessExitAttribution.isOtherApplication(1000, 10329));
        assertFalse(ProcessExitAttribution.isOtherApplication(10380, 99000));
        assertTrue(ProcessExitAttribution.isOtherApplication(10380, 10329));
    }

    @Test public void reevaluationAcceptsExactAospSignaturesOnly() {
        assertEquals(2, FrameworkFreezeState.legacyFreezeReevaluation(UAdjuster.class, SRecord.class).getParameterCount());
        assertEquals(3, FrameworkFreezeState.legacyFreezeReevaluation(VAdjuster.class, SRecord.class).getParameterCount());
        assertEquals(4, FrameworkFreezeState.legacyFreezeReevaluation(WAdjuster.class, SRecord.class).getParameterCount());
        assertNull(FrameworkFreezeState.legacyFreezeReevaluation(WAdjuster.class, RRecord.class));
        assertNull(FrameworkFreezeState.legacyFreezeReevaluation(UnsupportedAdjuster.class, SRecord.class));
    }
}
