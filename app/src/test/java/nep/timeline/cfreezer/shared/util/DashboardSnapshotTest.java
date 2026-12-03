package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.*;

import org.junit.Test;

public class DashboardSnapshotTest {
    private final TestClock clock = new TestClock();
    private static final class TestClock implements DashboardSnapshot.Clock {
        long wall = 1700000000123L;
        long elapsed = 42L;
        public long wallTimeMs() { return wall; }
        public long elapsedRealtimeMs() { return elapsed; }
    }

    private void record(DashboardSnapshot.Ledger ledger, String pkg, int user, String action) {
        ledger.recordDecision(pkg, user, action, "ok", 7L, clock.elapsed);
    }

    @Test public void sameSecondEventsHaveUniqueSequenceAndRealWallTime() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        record(ledger, "com.a", 0, "freeze");
        clock.wall -= 100L;
        clock.elapsed += 10L;
        record(ledger, "com.a", 0, "thaw");
        DashboardSnapshot.Snapshot snapshot = ledger.snapshot();
        assertEquals(1L, snapshot.timeline.get(0).sequence);
        assertEquals(2L, snapshot.timeline.get(1).sequence);
        assertEquals(1700000000123L, snapshot.timeline.get(0).wallTimeMs);
        assertEquals(1700000000023L, snapshot.timeline.get(1).wallTimeMs);
        assertEquals(42L, snapshot.startedAtElapsedMs);
        assertEquals(52L, snapshot.capturedAtElapsedMs);
        assertEquals(1700000000123L, snapshot.startedAtWallMs);
    }

    @Test public void usersAndOutcomesStaySeparateAndTotalsSurviveEviction() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        record(ledger, "com.a", 0, "freeze");
        record(ledger, "com.a", 10, "freeze");
        record(ledger, "com.a", 10, "freeze");
        assertEquals(1L, ledger.snapshot().applications.get("com.a#0").freezes);
        assertEquals(2L, ledger.snapshot().applications.get("com.a#10").freezes);
        for (int i = 0; i < 140; i++) record(ledger, "com.p" + i, 0, "freeze");
        record(ledger, "com.a", 10, "thaw");
        record(ledger, "com.a", 10, "rollback");
        record(ledger, "com.a", 10, "recover");
        record(ledger, "com.a", 10, "exempt");
        DashboardSnapshot.Snapshot snapshot = ledger.snapshot();
        assertEquals(143L, snapshot.freezes);
        assertEquals(1L, snapshot.thaws);
        assertEquals(1L, snapshot.failures);
        assertEquals(1L, snapshot.recoveries);
        assertEquals(128, snapshot.applications.size());
        assertEquals(40, snapshot.timeline.size());
    }

    @Test public void newSessionStartsEmptyAndRejectsStaleIdentity() {
        DashboardSnapshot.Ledger old = new DashboardSnapshot.Ledger("boot", "old", clock);
        record(old, "com.a", 0, "freeze");
        DashboardSnapshot.Snapshot fresh = new DashboardSnapshot.Ledger("boot", "new", clock).snapshot();
        assertEquals(0L, fresh.freezes);
        assertTrue(fresh.timeline.isEmpty());
        assertTrue(fresh.applications.isEmpty());
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(DashboardSnapshot.encode(old.snapshot()));
        assertFalse(decoded.matchesSession("boot", "new"));
        assertFalse(decoded.matchesSession("other-boot", "old"));
        assertTrue(decoded.matchesSession("boot", "old"));
    }

    @Test public void codecRoundTripsIndependentTotalsIdentityAndImmutableData() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot.id", "session-1", clock);
        record(ledger, "com.a", 10, "freeze");
        DashboardSnapshot.Snapshot original = ledger.snapshot();
        record(ledger, "com.a", 10, "freeze");
        assertEquals(1L, original.applications.get("com.a#10").freezes);
        DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(DashboardSnapshot.encode(original));
        assertNotNull(decoded);
        assertEquals(DashboardSnapshot.SCHEMA_VERSION, decoded.schemaVersion);
        assertEquals("boot.id", decoded.bootId);
        assertEquals("session-1", decoded.sessionId);
        assertEquals(1L, decoded.freezes);
        assertEquals(7L, decoded.timeline.get(0).costMs);
        assertEquals(1700000000123L, decoded.timeline.get(0).wallTimeMs);
        assertEquals(1L, decoded.timeline.get(0).sequence);
        assertEquals(1L, decoded.applications.get("com.a#10").freezes);
        try { decoded.applications.clear(); fail("mutable snapshot"); } catch (UnsupportedOperationException expected) { }
        assertNull(DashboardSnapshot.decode(""));
        assertNull(DashboardSnapshot.decode("v99|garbage"));
        assertNull(DashboardSnapshot.decode(DashboardSnapshot.encode(original) + "\ninvalid"));
    }

    @Test public void everyChannelRetriesFalseOrThrowAndAcknowledgesOnlySuccess() {
        DashboardSnapshot.Publication publication = new DashboardSnapshot.Publication();
        for (String key : new String[]{"dashboard", "timeline", "duration", "apps"}) {
            assertFalse(publication.writeIfChanged(key, "value", (k, v) -> false));
            assertEquals("value", publication.changed(key, "value"));
            try {
                publication.writeIfChanged(key, "value", (k, v) -> { throw new IllegalStateException("unready"); });
                fail("exception swallowed");
            } catch (IllegalStateException expected) { }
            assertEquals("value", publication.changed(key, "value"));
            assertTrue(publication.writeIfChanged(key, "value", (k, v) -> true));
            assertNull(publication.changed(key, "value"));
            assertFalse(publication.writeIfChanged(key, "value", (k, v) -> { fail("unchanged write"); return true; }));
            assertEquals("new", publication.changed(key, "new"));
        }
    }

    @Test public void latestVerificationFailureSurvivesTimelineRotationAndSuccessfulRetry() {
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", clock);
        ledger.recordVerificationFailure("com.a", 0, "pid=40(V2/NOT_FROZEN)", 7L, clock.elapsed);
        clock.wall += 1_000L;
        ledger.recordVerificationFailure("com.a", 0, "pid=41(V2/WRITE_FAILED)", 9L, clock.elapsed);
        long lastFailureAt = clock.wall;
        record(ledger, "com.a", 0, "freeze");
        for (int i = 0; i < 50; i++) record(ledger, "com.b", 0, "freeze");

        var decoded = DashboardSnapshot.decode(DashboardSnapshot.encode(ledger.snapshot()));
        assertNotNull(decoded);
        var app = decoded.applications.get("com.a#0");
        assertEquals(2L, app.failures);
        assertEquals(1L, app.freezes);
        assertEquals("pid=41(V2/WRITE_FAILED)", app.lastVerificationFailure);
        assertEquals(lastFailureAt, app.lastVerificationFailureWallMs);
        assertEquals("", decoded.applications.get("com.b#0").lastVerificationFailure);
        assertTrue(decoded.timeline.stream().noneMatch(row -> "rollback".equals(row.action)));
    }

    @Test public void legacySecondsAreUnknownEvenWhenTheyLookLikeEpoch() {
        assertEquals(0L, DecisionTimeline.decode("1700000000|com.a|0|freeze|ok|4").get(0).timeSeconds);
        assertEquals(0L, DecisionTimeline.decode("123|com.a|0|freeze|ok|4").get(0).timeSeconds);
    }
}
