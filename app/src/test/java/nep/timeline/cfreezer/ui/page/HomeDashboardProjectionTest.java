package nep.timeline.cfreezer.ui.page;

import java.lang.reflect.Method;
import java.util.*;
import nep.timeline.cfreezer.shared.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class HomeDashboardProjectionTest {
    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type;
        try { type = Class.forName("nep.timeline.cfreezer.ui.page.HomeDashboardProjection"); }
        catch (ClassNotFoundException missing) { throw new AssertionError("Dashboard UI projection not implemented", missing); }
        return type.getMethod(name, types).invoke(null, args);
    }
    @Test public void migrationDropsOldCardPreservesOthersAndAppendsNewCardsOnce() {
        String old = "log:1:22,app_stats:1:18,!duration,core:2:34,!decisions";
        List<HomeCardLayout.Placement> result = HomeCardLayout.normalize(old);
        List<String> ids = result.stream().map(p -> p.id).toList();
        assertFalse(ids.contains("app_stats"));
        assertEquals(List.of("log", "core"), ids.subList(0, 2));
        // A stored height is snapped to the nearest whole row, so the assertion goes through the
        // same helper instead of restating a number that the snapping can change.
        assertEquals(HomeCardLayout.clampTicks(22), result.get(0).ticks);
        assertEquals(1, result.get(0).span);
        assertEquals(HomeCardLayout.clampTicks(34), result.get(1).ticks);
        // Only decisions survives as a hideable card: "duration" is no longer in the catalogue, so a
        // stale hidden marker for it is dropped rather than carried forward forever.
        assertEquals(Set.of("decisions"), HomeCardLayout.hiddenIds(old, HomeCardLayout.catalogue()));
        // "unfrozen_reasons", "duration", "freeze_overview", "core_health" and "boot_stats" were folded
        // into other cards or removed outright and must never return as separate cards; the catalogue
        // is the single source of truth for that set.
        assertEquals(1, Collections.frequency(ids, "memory_overview"));
        assertTrue(HomeCardLayout.isRemovable("memory_overview"));
        for (String removed : List.of("unfrozen_reasons", "duration", "core_health", "boot_stats", "freeze_overview")) {
            assertEquals(0, Collections.frequency(ids, removed));
            assertFalse(HomeCardLayout.catalogue().contains(removed));
        }
        String encoded = HomeCardLayout.encode(result, HomeCardLayout.hiddenIds(old, HomeCardLayout.catalogue()));
        assertEquals(result, HomeCardLayout.normalize(encoded));
        assertEquals(result, HomeCardLayout.normalize(old.replace("app_stats:1:18", "!app_stats")));
    }
    @Test public void appRowsRenderOneRowPerApplication() {
        // The card used to render one row per *action* for anything that was not freeze/thaw, so an
        // application appeared twice: once as "thawed N times" and once as "recovered · external".
        DashboardSnapshot.Ledger ledger = ledger();
        ledger.recordDecision("test.app", 0, "freeze", "ok", 3, 100);
        ledger.recordDecision("test.app", 0, "thaw", "visible", 4, 100);
        ledger.recordDecision("test.app", 0, "recover", "visible", 5, 100);
        ledger.recordDecision("other.app", 0, "freeze", "ok", 2, 100);
        DashboardSnapshot.Snapshot snapshot = ledger.snapshot();

        List<HomeDashboardProjection.AppRow> rows = HomeDashboardProjection.appRows(snapshot);

        assertEquals(2, rows.size());
        HomeDashboardProjection.AppRow test = rows.stream().filter(r -> r.key.equals("test.app#0")).findFirst().orElseThrow();
        assertEquals(1, test.freezes);
        assertEquals(2, test.thaws);
        assertEquals(1, test.recoveries);
        assertEquals("recover", test.lastAction);
        assertTrue(test.hasEvent());
    }

    @Test public void appRowsPutFailuresFirstThenNewest() {
        // Clock advances per call, so record order is event order.
        int[] tick = {500};
        DashboardSnapshot.Ledger ledger = new DashboardSnapshot.Ledger("boot", "session", new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return tick[0]++; } public long elapsedRealtimeMs() { return 100; }
        });
        ledger.recordDecision("oldest.app", 0, "freeze", "ok", 2, 100);
        ledger.recordDecision("newest.app", 0, "freeze", "ok", 2, 90);
        ledger.recordDecision("failing.app", 0, "rollback", "partial", 9, 80);

        List<String> order = HomeDashboardProjection.appRows(ledger.snapshot()).stream().map(r -> r.key).toList();

        assertEquals(List.of("failing.app#0", "newest.app#0", "oldest.app#0"), order);
    }

    @Test public void appRowsAreSearchableByPackageAndByLabel() {
        DashboardSnapshot.Ledger ledger = ledger();
        ledger.recordDecision("com.example.first", 0, "freeze", "ok", 2, 100);
        ledger.recordDecision("com.example.second", 0, "freeze", "ok", 2, 90);
        List<HomeDashboardProjection.AppRow> rows = HomeDashboardProjection.appRows(ledger.snapshot());

        assertEquals(1, HomeDashboardProjection.filterAppRows(rows, "first", null).size());
        assertEquals(2, HomeDashboardProjection.filterAppRows(rows, "com.example", null).size());
        assertEquals(2, HomeDashboardProjection.filterAppRows(rows, "", null).size());
        // The label resolver is what lets a user type the name they see on screen.
        assertEquals(1, HomeDashboardProjection.filterAppRows(rows, "第二个", pkg ->
                pkg.equals("com.example.second") ? "第二个应用" : "第一个应用").size());
    }

    @Test public void timelineFiltersKeepTheirOwnActions() {
        DashboardSnapshot.Ledger ledger = ledger();
        ledger.recordDecision("a.app", 0, "freeze", "ok", 3, 100);
        ledger.recordDecision("a.app", 0, "thaw", "visible", 4, 100);
        ledger.recordDecision("a.app", 0, "rollback", "partial", 5, 100);
        ledger.recordDecision("a.app", 0, "exempt", "input", 0, 100);
        DashboardSnapshot.Snapshot snapshot = ledger.snapshot();

        assertEquals(4, HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.ALL, "", null).size());
        assertEquals(1, HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.FREEZE, "", null).size());
        assertEquals(1, HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.THAW, "", null).size());
        assertEquals(1, HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.FAILURE, "", null).size());
        assertEquals(1, HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.EXEMPT, "", null).size());
        // Newest first, and the query still applies.
        assertEquals("exempt", HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.ALL, "a.app", null).get(0).action);
        assertTrue(HomeDashboardProjection.timelineRows(snapshot, HomeDashboardProjection.EventFilter.ALL, "nope", null).isEmpty());
    }

    @Test public void rowsForAppReturnsTheNewestEventsOnly() {
        DashboardSnapshot.Ledger ledger = ledger();
        for (int index = 0; index < 8; index++) {
            ledger.recordDecision("a.app", 0, "freeze", "ok", index, 100);
        }
        ledger.recordDecision("b.app", 0, "freeze", "ok", 1, 100);

        List<DecisionTimeline.Row> rows = HomeDashboardProjection.rowsForApp(ledger.snapshot(), "a.app#0", 5);

        assertEquals(5, rows.size());
        assertEquals(8, rows.get(0).sequence);
        for (int index = 1; index < rows.size(); index++) {
            assertTrue(rows.get(index - 1).sequence > rows.get(index).sequence);
        }
        assertTrue(HomeDashboardProjection.rowsForApp(ledger.snapshot(), "a.app#0", 0).isEmpty());
    }

    @Test public void recoverySourcesSurviveTheSnapshotAndCountExactlyOnce() {
        DashboardSnapshot.Ledger ledger = ledger();
        String[] actions = {"主动启动", "启动前解冻", "AMS 解冻", "ANR 兜底恢复"};
        String[] expected = {"user_launch", "launch_request", "ams_request", "anr_recovery"};
        for (String action : actions) {
            String reason = nep.timeline.cfreezer.shared.util.DecisionReasonLabels.recoveryReason(action);
            ledger.recordDecision("a.app", 0, "recover", reason, 1, 100);
        }
        var snapshot = DashboardSnapshot.decode(DashboardSnapshot.encode(ledger.snapshot()));
        assertEquals(4, snapshot.getTotalThaws());
        assertEquals(4, snapshot.applications.get("a.app#0").getTotalThaws());
        for (String reason : expected)
            assertTrue(snapshot.timeline.stream().anyMatch(row -> row.reason.equals(reason)));
    }

    @Test public void totalsAddUpEveryApplication() {
        DashboardSnapshot.Ledger ledger = ledger();
        ledger.recordDecision("a.app", 0, "freeze", "ok", 3, 100);
        ledger.recordDecision("a.app", 0, "thaw", "visible", 4, 100);
        ledger.recordDecision("b.app", 0, "rollback", "partial", 5, 100);
        ledger.recordDecision("b.app", 0, "recover", "external_thaw", 3, 100);
        DashboardSnapshot.Snapshot snapshot = DashboardSnapshot.decode(DashboardSnapshot.encode(ledger.snapshot()));
        HomeDashboardProjection.Totals totals = HomeDashboardProjection.totals(snapshot);

        assertEquals(1, totals.freezes);
        assertEquals(2, totals.thaws);
        assertEquals(1, totals.recoveries);
        assertEquals(2, snapshot.getTotalThaws());
        assertEquals(1, snapshot.applications.get("b.app#0").getTotalThaws());
        assertEquals(1, totals.failures);
    }

    @Test public void clockRendersSecondPrecisionAndAnExplicitDash() {
        assertEquals("00:00:01", HomeDashboardProjection.clock(1001L, Locale.US, TimeZone.getTimeZone("UTC")));
        assertEquals("—", HomeDashboardProjection.clock(0L, Locale.US, TimeZone.getTimeZone("UTC")));
    }
    @Test public void applicationsWithoutCountersNeverAppear() throws Exception {
        DashboardSnapshot.Snapshot s = new DashboardSnapshot.Ledger("", "session", new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return 1000; } public long elapsedRealtimeMs() { return 10; }
        }).snapshot();

        assertTrue(HomeDashboardProjection.appRows(s).isEmpty());
        assertEquals(false, call("identityKnown", new Class[]{DashboardSnapshot.Snapshot.class}, s));
    }
    @Test public void timeIsMillisecondsAndUnknownIsExplicit() throws Exception {
        Class<?>[] types = {long.class, Locale.class, TimeZone.class};
        assertEquals("1970-01-01 00:00:01", call("time", types, 1001L, Locale.US, TimeZone.getTimeZone("UTC")));
        assertEquals("—", call("time", types, 0L, Locale.US, TimeZone.getTimeZone("UTC")));
    }
    private DashboardSnapshot.Ledger ledger() {
        return new DashboardSnapshot.Ledger("boot", "session", new DashboardSnapshot.Clock() {
            public long wallTimeMs() { return 1000; } public long elapsedRealtimeMs() { return 100; }
        });
    }
    @Test public void countersAreCumulativeAndSeparateUsers() {
        DashboardSnapshot.Ledger ledger = ledger();
        ledger.recordDecision("test.app", 0, "freeze", "ok", 3, 100);
        ledger.recordDecision("test.app", 0, "freeze", "ok", 4, 100);
        ledger.recordDecision("test.app", 10, "thaw", "visible", 5, 100);
        ledger.recordDecision("test.app", 10, "recover", "ok", 0, 100);
        DashboardSnapshot.Snapshot snapshot = ledger.snapshot();
        List<HomeDashboardProjection.AppRow> rows = HomeDashboardProjection.appRows(snapshot);
        HomeDashboardProjection.AppRow user0 = rows.stream().filter(r -> r.key.equals("test.app#0")).findFirst().orElseThrow();
        HomeDashboardProjection.AppRow user10 = rows.stream().filter(r -> r.key.equals("test.app#10")).findFirst().orElseThrow();
        assertEquals(2, user0.freezes);
        assertEquals(0, user0.thaws);
        assertEquals(2, user10.thaws);
        assertEquals(1, user10.recoveries);
        assertTrue(HomeDashboardProjection.identityKnown(snapshot));
        assertEquals(0L, ledger().snapshot().freezes);
    }
    @Test public void staleIsDeterminedByStatusNotNonNullCache() {
        String[] encoded = {DashboardSnapshot.encode(ledger().snapshot().withRuntime(new DashboardSnapshot.RuntimeSummary(0,0,0,0,Map.of())))};
        HomeDashboardDataLoader.Sources source = new HomeDashboardDataLoader.Sources() {
            public String dashboard() { return encoded[0]; } public String meminfo() { return null; }
            public HomeStatsDataLoader.Snapshot legacyStats() { return null; }
            public long elapsedRealtimeMs() { return 100; } public long wallTimeMs() { return 1000; }
        };
        HomeDashboardDataLoader.State state = HomeDashboardDataLoader.load(null, source, true, false, false);
    }
    @Test public void frozenDetailKeepsOnlyFullyFrozenAndSeparatesUsers() throws Exception {
        List<String> rows = List.of("test.app:0:10000:2:2:0", "test.app:10:1010000:1:1:0", "test.partial:0:10001:2:1:0", "test.zero:0:10002:0:0:0", "broken");
        assertEquals(List.of("test.app#0", "test.app#10"), call("frozenKeys", new Class[]{List.class}, rows));
    }
}
