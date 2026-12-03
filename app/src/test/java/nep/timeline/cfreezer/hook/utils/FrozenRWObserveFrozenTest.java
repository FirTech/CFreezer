package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FrozenRWObserveFrozenTest {
    @Test
    public void pendingOrUnreadableEventsCannotPublishV2() {
        for (String events : new String[] {null, "populated 1", "frozen 0"}) {
            java.util.function.Function<String,String> read = path ->
                    path.endsWith("cgroup.freeze") ? "1" : path.endsWith("cgroup.events") ? events : null;
            assertFalse(FrozenRW.resolveFrozen(10123, 4567, read, pid -> "R").frozen());
            assertFalse(FrozenRW.verifyForMethod(FrozenRW.Method.V2, 10123, 4567, read, pid -> "R").verified());
        }
    }

    @Test
    public void aFrozenV2PathReportsV2() {
        FrozenRW.ObservedFrozen observed = FrozenRW.resolveFrozen(
                10123, 4567,
                path -> path.endsWith("/pid_4567/cgroup.events") ? "populated 1\nfrozen 1" : "0",
                pid -> "R");

        assertTrue(observed.frozen());
        assertEquals(FrozenRW.Method.V2, observed.method());
        assertTrue(observed.path().contains("cgroup.freeze"));
    }

    @Test
    public void aFrozenV1StateReportsV1() {
        FrozenRW.ObservedFrozen observed = FrozenRW.resolveFrozen(
                10123, 4567,
                path -> path.endsWith("freezer.state") ? "FROZEN" : null,
                pid -> "R");

        assertTrue(observed.frozen());
        assertEquals(FrozenRW.Method.V1, observed.method());
    }

    @Test
    public void aMembershipFrozenProcessReportsV1() {
        FrozenRW.ObservedFrozen observed = FrozenRW.resolveFrozen(
                10123, 4567,
                path -> path.equals("/proc/4567/cgroup") ? "5:freezer:/frozen" : null,
                pid -> "S");

        assertTrue(observed.frozen());
        assertEquals(FrozenRW.Method.V1, observed.method());
        assertEquals(FrozenPathPolicy.V1_FROZEN_PROCS, observed.path());
    }

    @Test
    public void aStoppedProcessReportsSigstop() {
        FrozenRW.ObservedFrozen observed = FrozenRW.resolveFrozen(
                10123, 4567,
                path -> null,
                pid -> "T");

        assertTrue(observed.frozen());
        assertEquals(FrozenRW.Method.SIGSTOP, observed.method());
    }

    @Test
    public void aThawedProcessReportsNoMethod() {
        // The point of the API: "not frozen" must not invent a method, or a thaw would be recorded
        // as a freeze with an unknown tag.
        FrozenRW.ObservedFrozen observed = FrozenRW.resolveFrozen(
                10123, 4567,
                path -> "0",
                pid -> "S");

        assertFalse(observed.frozen());
        assertEquals(null, observed.method());
        assertEquals(null, observed.path());
    }
}
