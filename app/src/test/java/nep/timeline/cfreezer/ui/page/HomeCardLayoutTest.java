package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.Test;

public class HomeCardLayoutTest {
    private static final List<String> CATALOGUE = List.of("status", "decisions", "duration", "log");

    @Test
    public void emptyStoredLayoutYieldsTheCatalogueWithDefaultSizes() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("", CATALOGUE);

        assertEquals(CATALOGUE, idsOf(layout));
        assertEquals(HomeCardLayout.SPAN_FULL, layout.get(0).span);
    }

    @Test
    public void storedOrderAndSizesAreHonoured() {
        List<HomeCardLayout.Placement> layout =
                HomeCardLayout.normalize("duration:1:" + HomeCardLayout.ticksForRows(2) + ",status:2:" + HomeCardLayout.ticksForRows(3), CATALOGUE);

        assertEquals(List.of("duration", "status", "decisions", "log"), idsOf(layout));
        assertEquals(HomeCardLayout.SPAN_HALF, layout.get(0).span);
        assertEquals(HomeCardLayout.ticksForRows(2), layout.get(0).ticks);
        assertEquals(HomeCardLayout.SPAN_FULL, layout.get(1).span);
        assertEquals(HomeCardLayout.ticksForRows(3), layout.get(1).ticks);
    }

    @Test
    public void legacyCommaOnlyFormStillLoadsWithDefaultSizes() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("log,status", CATALOGUE);

        assertEquals(List.of("log", "status", "decisions", "duration"), idsOf(layout));
        for (HomeCardLayout.Placement placement : layout) {
            assertEquals(
                    HomeCardLayout.defaultPlacement(placement.id).ticks,
                    placement.ticks);
        }
    }

    @Test
    public void unknownIdsAndDuplicatesAreDropped() {
        // Unknown ids are dropped, duplicates collapse, and the catalogue cards that were not
        // mentioned are appended (that is the rule that makes a new card appear for existing users).
        assertEquals(
                List.of("status", "log", "decisions", "duration"),
                idsOf(HomeCardLayout.normalize("status,nonsense,status,log", CATALOGUE)));
    }

    @Test
    public void malformedSizeFallsBackToTheDefaultRatherThanDroppingTheCard() {
        List<HomeCardLayout.Placement> layout =
                HomeCardLayout.normalize("duration:xyz:abc,status:2:" + HomeCardLayout.ticksForRows(3), CATALOGUE);

        assertTrue(idsOf(layout).contains("duration"));
        assertEquals(
                HomeCardLayout.defaultPlacement("duration").ticks,
                layout.get(0).ticks);
    }

    @Test
    public void heightsSnapToWholeRows() {
        // Every stored height must be a whole number of content rows, which is what leaves no
        // leftover band inside a card. Values below the floor and above the ceiling snap into range.
        for (int ticks = 0; ticks <= 400; ticks++) {
            int snapped = HomeCardLayout.clampTicks(ticks);
            assertTrue("snapped into range at " + ticks,
                    snapped >= HomeCardLayout.MIN_TICKS && snapped <= HomeCardLayout.MAX_TICKS);
            assertEquals(
                    "snapping must be idempotent at " + ticks,
                    snapped,
                    HomeCardLayout.clampTicks(snapped));
        }
    }

    @Test
    public void leavingEditModeRemovesTheGripHeightWithoutAddingRows() {
        for (int ticks = HomeCardLayout.MIN_TICKS; ticks <= HomeCardLayout.MAX_TICKS; ticks++) {
            assertEquals(HomeCardLayout.previewRowsFor(ticks, true),
                    HomeCardLayout.previewRowsFor(ticks, false));
        }
    }

    @Test
    public void theEditModeGripBandIsWideEnoughToHit() {
        // The grip is the only resize control. Its band is a whole number of ticks; a band thinner
        // than a fingertip is what made it "very hard to hit" in the user's report.
        int bandDp = (HomeCardLayout.MIN_TICKS
                - HomeCardLayout.previewRowsFor(HomeCardLayout.MIN_TICKS, true) * 4) * 8;
        assertTrue("grip band is too thin: " + bandDp + "dp", bandDp >= 24);
    }

    @Test
    public void theLogCardFitsTwiceTheLinesOfAnApplicationRowCard() {
        // A log line is one line of monospace text; sharing the application-row budget would have
        // left half the card empty and made "resize to see more lines" untrue.
        int ticks = HomeCardLayout.ticksForRows(6);
        assertTrue(
                "log preview must hold more lines than application rows at the same height",
                HomeCardLayout.logPreviewRowsFor(ticks, true) > HomeCardLayout.previewRowsFor(ticks, true));
        // Monotonic in height, and never zero.
        int previous = 0;
        for (int step = HomeCardLayout.MIN_TICKS; step <= HomeCardLayout.MAX_TICKS; step++) {
            int rows = HomeCardLayout.logPreviewRowsFor(step, true);
            assertTrue("log preview rows must be at least one", rows >= 1);
            assertTrue("a taller log card must not show fewer lines", rows >= previous);
            previous = rows;
        }
        // Bounded, so a very tall card cannot ask the shell for an unbounded tail.
        assertTrue(HomeCardLayout.logPreviewRowsFor(HomeCardLayout.MAX_TICKS, true) <= 14);
    }

    @Test
    public void everyStoredHeightIsAWholeNumberOfRows() {
        // The user reported this as "a big blank area under the card": a height that is not a whole
        // number of rows has height left over after the chrome and the rows, and that leftover is
        // what renders as empty space inside the card. A stored height must therefore be reachable
        // as ticksForRows(n), i.e. it must equal the exact height its own row count needs.
        for (int ticks = 0; ticks <= 400; ticks++) {
            int snapped = HomeCardLayout.clampTicks(ticks);
            int rows = HomeCardLayout.previewRowsFor(snapped, true);
            assertEquals(
                    "height " + ticks + " (snapped " + snapped + ") is not a whole number of rows",
                    snapped,
                    HomeCardLayout.ticksForRows(rows));
            // And the snapped height must still be able to render the rows it claims: the rows plus
            // the chrome may never exceed the stored height.
            assertTrue(
                    "snapped " + snapped + " cannot fit its " + rows + " rows",
                    HomeCardLayout.ticksForRows(rows) <= snapped);
        }
    }

    @Test
    public void snapKeepsTheRowCountTheRequestedHeightWouldShow() {
        // Snapping must not silently change how much data a card shows: it only removes the leftover.
        for (int rows = 1; rows <= 8; rows++) {
            int exact = HomeCardLayout.ticksForRows(rows);
            // Edit mode shows exactly the rows the height was sized for...
            assertEquals(rows, HomeCardLayout.previewRowsFor(exact, true));
            assertEquals(
                    "a slightly taller request must snap back to the same row count",
                    rows,
                    HomeCardLayout.previewRowsFor(exact + 1, true));
            // View mode must show at least as many rows as edit mode; with the card now sized to its
            // content it simply has more room to draw them.
            assertTrue(rows <= HomeCardLayout.previewRowsFor(exact, false));
            // Edit mode's box is the stored height; view mode's is smaller by the grip band, which is
            // what "the card is content-sized in view mode" means arithmetically.
            assertTrue(
                    "view mode must be the edit box minus the grip band",
                    HomeCardLayout.bodyHeightDp(exact, false) < HomeCardLayout.bodyHeightDp(exact, true));
        }
    }

    @Test
    public void outOfRangeStoredTicksAreClampedOnLoad() {
        List<HomeCardLayout.Placement> layout =
                HomeCardLayout.normalize("status:2:9999", CATALOGUE);

        assertEquals(HomeCardLayout.MAX_TICKS, layout.get(0).ticks);
    }

    @Test
    public void spanIsNormalisedToOneOrTwoColumns() {
        assertEquals(HomeCardLayout.SPAN_FULL, new HomeCardLayout.Placement("x", 99, 12).span);
        assertEquals(HomeCardLayout.SPAN_HALF, new HomeCardLayout.Placement("x", 0, 12).span);
        assertEquals(HomeCardLayout.SPAN_HALF, new HomeCardLayout.Placement("x", -3, 12).span);
    }

    @Test
    public void pinnedCardsCannotBeRemoved() {
        assertFalse(HomeCardLayout.isRemovable(HomeCardLayout.ID_STATUS));
        assertFalse(HomeCardLayout.isRemovable(HomeCardLayout.ID_LOG));
        assertFalse(HomeCardLayout.isRemovable(HomeCardLayout.ID_ABOUT));
        assertTrue(HomeCardLayout.isRemovable(HomeCardLayout.ID_DECISIONS));
        assertTrue(HomeCardLayout.isRemovable(HomeCardLayout.ID_CORE));
    }

    @Test
    public void removedCardStaysRemovedAcrossAReLoad() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("", CATALOGUE);
        List<HomeCardLayout.Placement> afterRemove = HomeCardLayout.remove(layout, "duration");
        String encoded = HomeCardLayout.encode(afterRemove, Set.of("duration"));

        List<HomeCardLayout.Placement> reloaded = HomeCardLayout.normalize(encoded, CATALOGUE);

        // Without the hidden marker the append rule would silently resurrect it on next launch.
        assertFalse("removed card must not come back", idsOf(reloaded).contains("duration"));
        assertTrue(HomeCardLayout.hiddenIds(encoded, CATALOGUE).contains("duration"));
    }

    @Test
    public void reAddedCardClearsItsHiddenMarker() {
        String encoded = HomeCardLayout.encode(
                HomeCardLayout.normalize("", CATALOGUE), Set.of("duration"));
        Set<String> hidden = HomeCardLayout.hiddenIds(encoded, CATALOGUE);

        List<HomeCardLayout.Placement> layout = HomeCardLayout.add(
                HomeCardLayout.normalize("", CATALOGUE).subList(0, 1), "duration", CATALOGUE);
        hidden.remove("duration");
        String reEncoded = HomeCardLayout.encode(layout, hidden);

        assertTrue(HomeCardLayout.normalize(reEncoded, CATALOGUE).stream()
                .anyMatch(placement -> placement.id.equals("duration")));
        assertFalse(HomeCardLayout.hiddenIds(reEncoded, CATALOGUE).contains("duration"));
    }

    @Test
    public void pinnedCardsCannotBeMarkedHidden() {
        // Start from a layout where only the removable card is visible, then try to hide everything
        // including the pinned cards. The pinned ones must survive both the marker and the reload.
        // "decisions" must still be present in the layout for a hidden marker for it to be encoded;
        // only its pinned companions are missing, which is what the pinned re-insert rule repairs.
        List<HomeCardLayout.Placement> decisionsKept =
                HomeCardLayout.remove(
                        HomeCardLayout.remove(HomeCardLayout.normalize("", CATALOGUE), "duration"),
                        "log");
        String encoded = HomeCardLayout.encode(
                decisionsKept, Set.of("status", "log", "about", "decisions"));

        Set<String> hidden = HomeCardLayout.hiddenIds(encoded, CATALOGUE);
        assertFalse("a pinned card must not be hideable", hidden.contains("status"));
        assertFalse("a pinned card must not be hideable", hidden.contains("log"));
        // The marker is only meaningful for cards the user removed, i.e. cards that are not in the
        // visible layout. "decisions" is still visible above, so its marker is dropped.
        assertFalse("a card that is still visible must not carry a hidden marker", hidden.contains("decisions"));

        String afterRemoval = HomeCardLayout.encode(
                HomeCardLayout.remove(decisionsKept, "decisions"), Set.of("decisions"));
        assertTrue("a removed removable card is remembered as hidden",
                HomeCardLayout.hiddenIds(afterRemoval, CATALOGUE).contains("decisions"));

        List<String> reloaded = idsOf(HomeCardLayout.normalize(encoded, CATALOGUE));
        assertTrue("a pinned card must survive a hostile stored value", reloaded.contains("status"));
        assertTrue("a pinned card must survive a hostile stored value", reloaded.contains("log"));
        assertFalse("a removed removable card must stay hidden",
                idsOf(HomeCardLayout.normalize(afterRemoval, CATALOGUE)).contains("decisions"));
    }

    @Test
    public void moveReordersAndIgnoresOutOfRangeIndices() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("", CATALOGUE);

        assertEquals(List.of("duration", "status", "decisions", "log"),
                idsOf(HomeCardLayout.move(layout, 2, 0)));
        assertEquals(idsOf(layout), idsOf(HomeCardLayout.move(layout, -1, 0)));
        assertEquals(idsOf(layout), idsOf(HomeCardLayout.move(layout, 0, 9)));
        assertEquals(idsOf(layout), idsOf(HomeCardLayout.move(layout, 1, 1)));
    }

    @Test
    public void updateChangesSizeWithoutMovingTheCard() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("", CATALOGUE);
        List<String> before = idsOf(layout);

        List<HomeCardLayout.Placement> resized =
                HomeCardLayout.update(layout, new HomeCardLayout.Placement("decisions", 1, HomeCardLayout.ticksForRows(6)));

        assertEquals("resizing must not reorder the dashboard", before, idsOf(resized));
        HomeCardLayout.Placement updated = resized.get(before.indexOf("decisions"));
        assertEquals(HomeCardLayout.SPAN_HALF, updated.span);
        assertEquals(HomeCardLayout.ticksForRows(6), updated.ticks);
    }

    @Test
    public void updateClampsTheNewSize() {
        List<HomeCardLayout.Placement> resized = HomeCardLayout.update(
                HomeCardLayout.normalize("", CATALOGUE),
                new HomeCardLayout.Placement("core", 2, 100000));

        HomeCardLayout.Placement core = resized.stream()
                .filter(placement -> placement.id.equals("core"))
                .findFirst()
                .orElseThrow();
        assertEquals(HomeCardLayout.MAX_TICKS, core.ticks);
    }

    @Test
    public void toggleSpanFlipsBetweenHalfAndFull() {
        assertEquals(HomeCardLayout.SPAN_FULL, HomeCardLayout.toggleSpan(HomeCardLayout.SPAN_HALF));
        assertEquals(HomeCardLayout.SPAN_HALF, HomeCardLayout.toggleSpan(HomeCardLayout.SPAN_FULL));
    }

    @Test
    public void previewRowsGrowWithHeightAndSaturate() {
        // MIN_TICKS is header + grip + exactly one row in edit mode, so the floor yields one row
        // there and each further block of ROW_TICKS adds one more. Pinning the rate is the point: a
        // weaker "it got bigger" assertion passes while dragging stays cosmetic.
        int atFloor = HomeCardLayout.previewRowsFor(HomeCardLayout.MIN_TICKS, true);
        int plusRow = HomeCardLayout.previewRowsFor(HomeCardLayout.MIN_TICKS + 4, true);
        int plusTwoRows = HomeCardLayout.previewRowsFor(HomeCardLayout.MIN_TICKS + 8, true);
        int viewAtFloor = HomeCardLayout.previewRowsFor(HomeCardLayout.MIN_TICKS, false);

        assertEquals(1, atFloor);
        assertEquals(2, plusRow);
        assertEquals(3, plusTwoRows);
        assertEquals("view mode removes the grip's height", 1, viewAtFloor);
        assertEquals("one row per ROW_TICKS (4) of height", 1, plusRow - atFloor);
        assertEquals(
                HomeCardLayout.previewRowsFor(HomeCardLayout.MAX_TICKS, true),
                HomeCardLayout.previewRowsFor(HomeCardLayout.MAX_TICKS + 100, true));
    }

    @Test
    public void previewRowsStayPositiveEvenBelowTheFloor() {
        // A hostile stored value must not make a card render an empty body, in either mode.
        // Below the floor the clamp lifts the value to MIN_TICKS, so a card still renders its floor
        // row count rather than an empty body.
        assertEquals(1, HomeCardLayout.previewRowsFor(-100, true));
        assertEquals(1, HomeCardLayout.previewRowsFor(0, true));
        assertTrue(HomeCardLayout.previewRowsFor(-100, false) >= 1);
        assertTrue(HomeCardLayout.previewRowsFor(0, false) >= 1);
    }

    @Test
    public void halfWidthNeighboursShareTheTallerHeight() {
        // Two half-width cards in a row: the shorter one must report the taller one's height, so
        // the row is filled rather than leaving a gap that a later row could be drawn into.
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("duration", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("app_stats", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(3))
        );

        assertEquals(HomeCardLayout.ticksForRows(3), HomeCardLayout.rowTicks(layout, 0));
        assertEquals(HomeCardLayout.ticksForRows(3), HomeCardLayout.rowTicks(layout, 1));
    }

    @Test
    public void fullWidthCardKeepsItsOwnHeight() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("status", HomeCardLayout.SPAN_FULL, HomeCardLayout.ticksForRows(4)),
                new HomeCardLayout.Placement("duration", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2))
        );

        assertEquals(HomeCardLayout.ticksForRows(4), HomeCardLayout.rowTicks(layout, 0));
        assertEquals(HomeCardLayout.ticksForRows(2), HomeCardLayout.rowTicks(layout, 1));
    }

    @Test
    public void aFullWidthCardSplitsTheHalfWidthRow() {
        // duration | status(full) | app_stats — the two half cards are NOT in the same row, so each
        // keeps its own height. Getting this wrong would let one card's height leak across a row
        // boundary, which is exactly the overlap the user reported.
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("duration", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("status", HomeCardLayout.SPAN_FULL, HomeCardLayout.ticksForRows(3)),
                new HomeCardLayout.Placement("app_stats", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2))
        );

        assertEquals(HomeCardLayout.ticksForRows(2), HomeCardLayout.rowTicks(layout, 0));
        assertEquals(HomeCardLayout.ticksForRows(3), HomeCardLayout.rowTicks(layout, 1));
        assertEquals(HomeCardLayout.ticksForRows(2), HomeCardLayout.rowTicks(layout, 2));
    }

    @Test
    public void anOddHalfWidthCardAtTheEndHasNoPartner() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("core", HomeCardLayout.SPAN_FULL, HomeCardLayout.ticksForRows(4)),
                new HomeCardLayout.Placement("duration", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2))
        );

        assertEquals(HomeCardLayout.ticksForRows(2), HomeCardLayout.rowTicks(layout, 1));
    }

    @Test
    public void threeHalfWidthCardsGroupTwoThenOne() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("a", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("b", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(4)),
                new HomeCardLayout.Placement("c", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(3))
        );

        assertEquals(HomeCardLayout.ticksForRows(4), HomeCardLayout.rowTicks(layout, 0));
        assertEquals(HomeCardLayout.ticksForRows(4), HomeCardLayout.rowTicks(layout, 1));
        // c is alone on its row and keeps its own height: this is the case the user's report was
        // about, and asserting it stops a grouping change from silently merging c into the pair.
        assertEquals(HomeCardLayout.ticksForRows(3), HomeCardLayout.rowTicks(layout, 2));
    }

    @Test
    public void rowTicksIsSafeForOutOfRangeIndices() {
        List<HomeCardLayout.Placement> layout = HomeCardLayout.normalize("", CATALOGUE);

        assertEquals(HomeCardLayout.MIN_TICKS, HomeCardLayout.rowTicks(layout, -1));
        assertEquals(HomeCardLayout.MIN_TICKS, HomeCardLayout.rowTicks(layout, 99));
        assertEquals(HomeCardLayout.MIN_TICKS, HomeCardLayout.rowTicks(null, 0));
    }

    @Test
    public void placementEqualityIgnoresNothingItShouldNot() {
        assertEquals(new HomeCardLayout.Placement("a", 1, HomeCardLayout.ticksForRows(2)), new HomeCardLayout.Placement("a", 1, HomeCardLayout.ticksForRows(2)));
        assertNotEquals(new HomeCardLayout.Placement("a", 1, 12), new HomeCardLayout.Placement("a", 2, HomeCardLayout.ticksForRows(2)));
        assertNotEquals(new HomeCardLayout.Placement("a", 1, 12), new HomeCardLayout.Placement("a", 1, HomeCardLayout.ticksForRows(3)));
    }

    @Test
    public void encodeDecodeRoundTripsSizesAndOrder() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("log", HomeCardLayout.SPAN_HALF, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("status", HomeCardLayout.SPAN_FULL, HomeCardLayout.ticksForRows(4))
        );

        List<HomeCardLayout.Placement> decoded =
                HomeCardLayout.normalize(HomeCardLayout.encode(layout, null), CATALOGUE);

        assertEquals(List.of("log", "status", "decisions", "duration"), idsOf(decoded));
        assertEquals(HomeCardLayout.SPAN_HALF, decoded.get(0).span);
        assertEquals(HomeCardLayout.ticksForRows(2), decoded.get(0).ticks);
        assertEquals(HomeCardLayout.ticksForRows(4), decoded.get(1).ticks);
    }

    @Test
    public void containsChecksTheNormalisedLayout() {
        assertTrue(HomeCardLayout.contains("status:2:12,log:2:12", HomeCardLayout.ID_STATUS));
        assertFalse(HomeCardLayout.contains("status:2:12", "nonsense"));
    }

    @Test
    public void whitespaceInStoredValueIsTolerated() {
        assertEquals(
                List.of("log", "status"),
                idsOf(HomeCardLayout.normalize(" log:1:12 , status:2:12 ", CATALOGUE)).subList(0, 2));
    }

    @Test
    public void theResizeGripBandIsAlwaysReserved() {
        // The user hit this: a card dragged tall enough that content consumed the whole height had
        // no grip left to drag it back down. Every height must therefore leave the grip a band, and
        // the row count must never be computed from space that belongs to the grip.
        //
        // Derived from the layout's own constants rather than hardcoded dp values: the grip band and
        // the row height are the numbers this invariant is about, and restating them here is how a
        // stale test survives a change it should have caught.
        for (int ticks = HomeCardLayout.MIN_TICKS; ticks <= HomeCardLayout.MAX_TICKS; ticks++) {
            int rows = HomeCardLayout.previewRowsFor(ticks, true);
            assertTrue("rows must be positive at " + ticks, rows >= 1);
            int body = HomeCardLayout.bodyHeightDp(ticks, true);
            // Edit mode's box is the full stored height; its content plus the grip must fit inside it.
            assertTrue("content and grip must fit in the edit box at " + ticks,
                    HomeCardLayout.ticksForRows(rows) * 8 <= body);
            // View mode is content-sized, so it drops exactly the grip band.
            int view = HomeCardLayout.bodyHeightDp(ticks, false);
            assertTrue("view box is smaller than the edit box at " + ticks, view < body);
        }
    }

    @Test
    public void aLargerHeightNeverShowsFewerRows() {
        int previous = 0;
        for (int ticks = HomeCardLayout.MIN_TICKS; ticks <= HomeCardLayout.MAX_TICKS; ticks++) {
            int rows = HomeCardLayout.previewRowsFor(ticks);
            assertTrue("shrinking height must not add rows at " + ticks, rows >= previous);
            previous = rows;
        }
    }

    @Test
    public void resizingOneHalfLeavesItsNeighbourUntouched() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("status", 2, HomeCardLayout.ticksForRows(4)),
                new HomeCardLayout.Placement("duration", 1, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("app_stats", 1, HomeCardLayout.ticksForRows(5)),
                new HomeCardLayout.Placement("core", 2, HomeCardLayout.ticksForRows(6)));
        for (int index = 1; index <= 2; index++) {
            List<HomeCardLayout.Placement> resized = HomeCardLayout.resizeCard(
                    layout, index, HomeCardLayout.ticksForRows(1));
            assertEquals(idsOf(layout), idsOf(resized));
            for (int other = 0; other < layout.size(); other++) {
                assertEquals("dragging " + index + " must not touch " + other,
                        other == index ? layout.get(other).withTicks(HomeCardLayout.ticksForRows(1))
                                : layout.get(other),
                        resized.get(other));
            }
        }
    }

    @Test
    public void resizingAFullWidthOrUnpairedHalfOnlyChangesThatCard() {
        List<HomeCardLayout.Placement> layout = List.of(
                new HomeCardLayout.Placement("duration", 1, HomeCardLayout.ticksForRows(2)),
                new HomeCardLayout.Placement("core", 2, HomeCardLayout.ticksForRows(6)),
                new HomeCardLayout.Placement("app_stats", 1, HomeCardLayout.ticksForRows(3)));
        for (int index = 0; index < layout.size(); index++) {
            List<HomeCardLayout.Placement> resized = HomeCardLayout.resizeCard(
                    layout, index, HomeCardLayout.MIN_TICKS);
            for (int other = 0; other < layout.size(); other++) {
                assertEquals(other == index ? layout.get(other).withTicks(HomeCardLayout.MIN_TICKS)
                        : layout.get(other), resized.get(other));
            }
        }
        assertEquals(layout, HomeCardLayout.resizeCard(layout, -1, 999));
        assertEquals(layout, HomeCardLayout.resizeCard(layout, 3, 999));
        assertTrue(HomeCardLayout.resizeCard(null, 0, 999).isEmpty());
    }

    private static List<String> idsOf(List<HomeCardLayout.Placement> layout) {
        return layout.stream().map(placement -> placement.id).collect(java.util.stream.Collectors.toList());
    }
}
