package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MonitorFrozenTagTest {
    private static final String FREEZE_SUFFIX = " Frozen";
    private static final String MIXED_SUFFIX = "Mixed";

    @Test
    public void aKnownMethodIsKeptAsIs() {
        assertEquals("V2", MonitorFrozenTag.resolve("V2"));
        assertEquals("SIGSTOP", MonitorFrozenTag.resolve("SIGSTOP"));
    }

    @Test
    public void aMissingMethodStillYieldsATag() {
        // The row's frozen count already proves the processes are frozen; an older snapshot or a
        // freeze recorded without a verification result must not render as "unfrozen".
        assertEquals(MonitorFrozenTag.FROZEN, MonitorFrozenTag.resolve(null));
        assertEquals(MonitorFrozenTag.FROZEN, MonitorFrozenTag.resolve(""));
        assertEquals(MonitorFrozenTag.FROZEN, MonitorFrozenTag.resolve("   "));
    }

    @Test
    public void labelAppendsTheLocalisedSuffixForAKnownMethod() {
        assertEquals("V2 Frozen", MonitorFrozenTag.label("V2", FREEZE_SUFFIX, MIXED_SUFFIX));
        assertEquals("SIGSTOP Frozen", MonitorFrozenTag.label("SIGSTOP", FREEZE_SUFFIX, MIXED_SUFFIX));
    }

    @Test
    public void labelKeepsTheSpecialV2Phrasing() {
        assertEquals("V2 Frozen",
                MonitorFrozenTag.label(MonitorFrozenTag.SYSTEM_NOT_FLAGGED, FREEZE_SUFFIX, MIXED_SUFFIX));
    }

    @Test
    public void aPartiallyFrozenApplicationGetsItsOwnTag() {
        // 1 of 6 processes frozen while the player runs: the method label would claim the whole
        // application is frozen, which the user can see is false.
        assertEquals(MonitorFrozenTag.PARTIAL, MonitorFrozenTag.typeFor(1, 6, "V2"));
        assertEquals(MonitorFrozenTag.PARTIAL, MonitorFrozenTag.typeFor(2, 2 + 1, "SIGSTOP"));
        assertEquals("V2", MonitorFrozenTag.typeFor(6, 6, "V2"));
        assertEquals(MonitorFrozenTag.FROZEN, MonitorFrozenTag.typeFor(6, 6, null));
        assertNull("nothing frozen means no tag", MonitorFrozenTag.typeFor(0, 6, "V2"));
        assertNull(MonitorFrozenTag.typeFor(0, 0, "V2"));
    }

    @Test
    public void thePartialLabelWinsOverTheMethodLabel() {
        assertEquals("部分冻结",
                MonitorFrozenTag.label(MonitorFrozenTag.PARTIAL, FREEZE_SUFFIX, MIXED_SUFFIX, "部分冻结"));
        // The three-argument overload keeps the old behaviour for callers that have no partial word.
        assertEquals("V2 Frozen", MonitorFrozenTag.label("V2", FREEZE_SUFFIX, MIXED_SUFFIX));
    }

    @Test
    public void labelKeepsTheMixedPhrasing() {
        assertEquals("Mixed Frozen",
                MonitorFrozenTag.label(MonitorFrozenTag.MIXED, FREEZE_SUFFIX, MIXED_SUFFIX));
    }

    @Test
    public void labelForAnUnknownMethodDoesNotInventOne() {
        // "FROZEN Frozen" / "V2 Frozen" would claim a method or read like a bug; the tag says only
        // that the application is frozen.
        assertEquals("Frozen",
                MonitorFrozenTag.label(MonitorFrozenTag.FROZEN, FREEZE_SUFFIX, MIXED_SUFFIX));
    }

    @Test
    public void labelOfAnEmptyTypeIsEmpty() {
        assertEquals("", MonitorFrozenTag.label(null, FREEZE_SUFFIX, MIXED_SUFFIX));
        assertEquals("", MonitorFrozenTag.label("", FREEZE_SUFFIX, MIXED_SUFFIX));
    }
}
