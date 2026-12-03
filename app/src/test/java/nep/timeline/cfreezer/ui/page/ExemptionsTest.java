package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/**
 * The freeze-overview detail lists why applications are exempt. Each source must be labelled
 * distinctly, and an unmapped dynamic code must surface as unknown rather than disappearing.
 */
public class ExemptionsTest {
    @Test public void listsAllThreeSourcesInOrder() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("hooked.app#0", "INPUT");
        Set<String> white = new LinkedHashSet<>(List.of("white.app#0"));
        Set<String> black = new LinkedHashSet<>(List.of("black.app#0"));

        List<HomeDashboardProjection.ExemptionRow> rows =
                HomeDashboardProjection.exemptions(reasons, white, black);

        assertEquals(3, rows.size());
        assertEquals(HomeDashboardProjection.ExemptionRow.SOURCE_DYNAMIC, rows.get(0).source);
        assertEquals("输入法", rows.get(0).reason);
        assertEquals(HomeDashboardProjection.ExemptionRow.SOURCE_WHITELIST, rows.get(1).source);
        assertEquals("WHITELIST", rows.get(1).reason);
        assertEquals(HomeDashboardProjection.ExemptionRow.SOURCE_BLACKLIST, rows.get(2).source);
        assertEquals("BLACKLIST", rows.get(2).reason);
    }

    @Test public void anUnmappedDynamicCodeIsUnknownWithItsCodeNotDropped() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("a.app#0", "SOMETHING_NEW");

        List<HomeDashboardProjection.ExemptionRow> rows =
                HomeDashboardProjection.exemptions(reasons, null, null);

        assertEquals(1, rows.size());
        assertEquals("UNKNOWN (SOMETHING_NEW)", rows.get(0).reason);
    }

    @Test public void anEmptyDynamicCodeIsPlainUnknown() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("a.app#0", "");

        assertEquals("UNKNOWN", HomeDashboardProjection.exemptions(reasons, null, null).get(0).reason);
    }

    @Test public void anApplicationNamedByTwoSourcesAppearsOnce() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("both.app#0", "AUDIO");
        Set<String> white = new LinkedHashSet<>(List.of("both.app#0"));

        List<HomeDashboardProjection.ExemptionRow> rows =
                HomeDashboardProjection.exemptions(reasons, white, null);

        assertEquals(1, rows.size());
        // The dynamic reason wins, because it is the reason that is currently in effect.
        assertEquals(HomeDashboardProjection.ExemptionRow.SOURCE_DYNAMIC, rows.get(0).source);
    }

    @Test public void usersAreKeptSeparate() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("a.app#0", "AUDIO");
        reasons.put("a.app#10", "VPN");

        List<HomeDashboardProjection.ExemptionRow> rows =
                HomeDashboardProjection.exemptions(reasons, null, null);

        assertEquals(2, rows.size());
        assertEquals("a.app#0", rows.get(0).key);
        assertEquals("VPN", rows.get(1).reason);
    }

    @Test public void nullSourcesAreSafe() {
        assertTrue(HomeDashboardProjection.exemptions(null, null, null).isEmpty());
        assertTrue(HomeDashboardProjection.exemptions(null, Set.of(), Set.of()).isEmpty());
    }

    @Test public void blankKeysAreIgnoredRatherThanRenderedAsEmptyRows() {
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("", "AUDIO");
        Set<String> white = new LinkedHashSet<>(List.of(""));

        assertTrue(HomeDashboardProjection.exemptions(reasons, white, null).isEmpty());
    }
}
