package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * The freeze-overview detail separates "everything frozen", "some processes frozen" and "nothing
 * frozen". Getting that split wrong would tell a user an application is fully frozen while only one
 * of its processes is, so the grouping is pinned here rather than only in the UI.
 */
public class FreezeGroupsTest {
    @Test
    public void splitsThreeStatesAndCountsProcesses() {
        HomeDashboardProjection.FreezeGroups groups = HomeDashboardProjection.freezeGroups(List.of(
                "a.app:0:10000:2:2:0",     // fully frozen
                "b.app:0:10001:3:1:0",     // partially frozen
                "c.app:0:10002:1:0:0"      // not frozen
        ));

        assertEquals(List.of("a.app#0"), groups.fullyFrozen);
        assertEquals(List.of("b.app#0"), groups.partiallyFrozen);
        assertEquals(List.of("c.app#0"), groups.unfrozen);
        assertEquals("1 / 3", groups.processCounts.get("b.app#0"));
    }

    @Test
    public void separatesUsersOfTheSamePackage() {
        HomeDashboardProjection.FreezeGroups groups = HomeDashboardProjection.freezeGroups(List.of(
                "a.app:0:10000:1:1:0",
                "a.app:10:1010000:1:0:0"
        ));

        assertEquals(List.of("a.app#0"), groups.fullyFrozen);
        assertEquals(List.of("a.app#10"), groups.unfrozen);
        assertEquals(2, groups.processCounts.size());
    }

    @Test
    public void aPackageWithNoProcessesIsInNoGroup() {
        // Nothing is running, so there is no freeze state to report; listing it under "not frozen"
        // would claim there is something to freeze.
        HomeDashboardProjection.FreezeGroups groups = HomeDashboardProjection.freezeGroups(List.of(
                "idle.app:0:10000:0:0:0"
        ));

        assertTrue(groups.fullyFrozen.isEmpty());
        assertTrue(groups.partiallyFrozen.isEmpty());
        assertTrue(groups.unfrozen.isEmpty());
    }

    @Test
    public void malformedAndContradictoryRowsAreIgnored() {
        HomeDashboardProjection.FreezeGroups groups = HomeDashboardProjection.freezeGroups(List.of(
                "broken",
                "no.count:0:10000:x:y:0",
                "over.frozen:0:10001:1:5:0",   // more frozen than total: cannot happen
                "ok.app:0:10002:1:1:0"
        ));

        assertEquals(List.of("ok.app#0"), groups.fullyFrozen);
        assertEquals(1, groups.processCounts.size());
    }

    @Test
    public void duplicateRowsDoNotDoubleCount() {
        HomeDashboardProjection.FreezeGroups groups = HomeDashboardProjection.freezeGroups(List.of(
                "a.app:0:10000:1:1:0",
                "a.app:0:10000:1:1:0"
        ));

        assertEquals(1, groups.fullyFrozen.size());
        assertEquals(1, groups.processCounts.size());
    }

    @Test
    public void nullAndEmptyInputAreSafe() {
        assertTrue(HomeDashboardProjection.freezeGroups(null).fullyFrozen.isEmpty());
        assertTrue(HomeDashboardProjection.freezeGroups(List.of()).unfrozen.isEmpty());
    }

    @Test
    public void frozenKeysRemainsTheFullyFrozenProjection() {
        // The card preview uses the flat list; it must stay equal to the fully-frozen group.
        List<String> rows = List.of("a.app:0:10000:1:1:0", "b.app:0:10001:2:1:0");

        assertEquals(List.of("a.app#0"), HomeDashboardProjection.frozenKeys(rows));
    }
}
