package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CoreStatusLabelsTest {
    @Test
    public void mapsTheTokensTheCoreReports() {
        assertEquals(CoreStatusLabels.Kind.ACTIVE, CoreStatusLabels.classify("Active"));
        assertEquals(CoreStatusLabels.Kind.INACTIVE, CoreStatusLabels.classify("Not active"));
        assertEquals(CoreStatusLabels.Kind.AVAILABLE, CoreStatusLabels.classify("Available"));
        assertEquals(CoreStatusLabels.Kind.UNAVAILABLE, CoreStatusLabels.classify("Unavailable"));
        assertEquals(CoreStatusLabels.Kind.NONE, CoreStatusLabels.classify("None"));
    }

    @Test
    public void rootGrantsHaveTheirOwnAuthorizedTokens() {
        // "root 可用" read like a capability; the row means the grant itself.
        assertEquals(CoreStatusLabels.Kind.AUTHORIZED, CoreStatusLabels.classify("Authorized"));
        assertEquals(CoreStatusLabels.Kind.UNAUTHORIZED, CoreStatusLabels.classify("Unauthorized"));
    }

    @Test
    public void splitsTheConfigurationDirectoryOffItsState() {
        assertEquals(CoreStatusLabels.Kind.CONFIG_READY,
                CoreStatusLabels.classify("Ready: /data/misc/CFreezer"));
        assertEquals("/data/misc/CFreezer", CoreStatusLabels.path("Ready: /data/misc/CFreezer"));
        assertEquals(CoreStatusLabels.Kind.CONFIG_MISSING,
                CoreStatusLabels.classify("Missing: /data/misc/CFreezer"));
        assertEquals("/data/misc/CFreezer", CoreStatusLabels.path("Missing: /data/misc/CFreezer"));
    }

    @Test
    public void keepsUnknownTextVerbatimInsteadOfSwallowingIt() {
        String error = "java.io.IOException: open failed: EACCES";

        assertEquals(CoreStatusLabels.Kind.RAW, CoreStatusLabels.classify(error));
        assertEquals(CoreStatusLabels.Kind.RAW, CoreStatusLabels.classify("Something new"));
    }

    @Test
    public void treatsEmptyValuesAsRaw() {
        assertEquals(CoreStatusLabels.Kind.RAW, CoreStatusLabels.classify(null));
        assertEquals(CoreStatusLabels.Kind.RAW, CoreStatusLabels.classify(""));
        assertEquals(CoreStatusLabels.Kind.RAW, CoreStatusLabels.classify("   "));
    }

    @Test
    public void pathKeepsEverythingAfterTheFirstColon() {
        assertEquals("/data/a:b", CoreStatusLabels.path("Ready: /data/a:b"));
        assertEquals("plain", CoreStatusLabels.path("plain"));
        assertEquals("", CoreStatusLabels.path(null));
    }
}
