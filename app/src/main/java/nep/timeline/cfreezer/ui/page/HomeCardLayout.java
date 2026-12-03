package nep.timeline.cfreezer.ui.page;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The home page's card layout: which cards exist, their order, their width (half or full) and their
 * height.
 *
 * <p>The stored form is one string of {@code id:span:ticks} entries, because the config schema
 * contract pins the JSON name and type of every shared field: a list of objects would add a type an
 * older core cannot round-trip, while a string is already the shape the existing settings use.
 * Normalisation and resizing are pure functions so the rules are testable without a running UI.
 *
 * <p>Height is counted in ticks rather than pixels so the stored layout survives a density change
 * and so the "how much preview fits" rule can be a single pure function
 * ({@link #previewRowsFor}).
 */
public final class HomeCardLayout {
    public static final String ID_STATUS = "status";
    public static final String ID_DECISIONS = "decisions";
    public static final String ID_DURATION = "duration";
    public static final String ID_CORE = "core";
    public static final String ID_LOG = "log";
    public static final String ID_ABOUT = "about";

    /**
     * Prefix marking a card the user explicitly removed. Without it a removed card is
     * indistinguishable from a card that did not exist when the layout was saved, and the
     * "append unseen cards" rule would silently put it back on the next launch.
     */
    public static final String HIDDEN_PREFIX = "!";

    /**
     * One tick of edit-mode body height, excluding the edit bar. View mode removes the 32dp grip.
     *
     * <p>One tick is exactly the card's own vertical padding step, so a resize can land on the same
     * spacing the rest of the page uses and the grip's band is a whole number of ticks. A coarser
     * unit made a one-step change add more empty space than a row of content.
     */
    public static final int TICK_DP = 8;

    public static final int SPAN_HALF = 1;
    public static final int SPAN_FULL = 2;

    /** Title, title spacing and symmetric top/bottom padding. */
    private static final int HEADER_TICKS = 6;
    /** Ticks one preview row occupies: a 26dp icon plus its row padding, at TICK_DP = 8. */
    private static final int ROW_TICKS = 4;
    /**
     * Ticks the resize grip's touch band occupies at the card's bottom edge.
     *
     * <p>Four ticks (32dp) rather than a hairline: the grip is the only way to resize a card, and a
     * band that is hard to hit makes the feature unusable on a phone.
     */
    private static final int HANDLE_TICKS = 3;

    /**
     * Bounds for the height drag.
     *
     * <p>The floor is derived from the card's own chrome plus one content row rather than being a
     * free-standing number: a card must never be draggable into a state where it shows no content at
     * all, and a floor that can drift away from the chrome it has to cover is exactly how that
     * happened. The ceiling keeps a single card from filling the page.
     */
    public static final int MIN_TICKS = HEADER_TICKS + HANDLE_TICKS + ROW_TICKS;
    /** The cap's exact height in edit mode: above it a card could only ever show empty space. */
    public static final int MAX_TICKS = HEADER_TICKS + HANDLE_TICKS + 8 * ROW_TICKS;

    /** How many preview rows a card can show at a given height before it stops being a preview. */
    private static final int MAX_PREVIEW_ROWS = 8;

    /** Display order used when no layout has been stored yet: the cards users check first. */
    public static final List<Placement> DEFAULT_LAYOUT = defaultLayout();

    /** These are structural entry points and may not be removed from the home page. */
    private static final Set<String> PINNED = Set.of(ID_STATUS, ID_LOG, ID_ABOUT);

    private HomeCardLayout() {
    }

    private static List<Placement> defaultLayout() {
        return List.of(
                new Placement(ID_STATUS, SPAN_FULL, ticksForRows(3)),
                new Placement(ID_DECISIONS, SPAN_FULL, ticksForRows(4)),
                new Placement(HomeDashboardDataLoader.ID_MEMORY, SPAN_FULL, ticksForRows(2)),
                new Placement(ID_CORE, SPAN_FULL, ticksForRows(5)),
                new Placement(HomeDashboardDataLoader.ID_DOZE, SPAN_FULL, ticksForRows(3)),
                new Placement(ID_LOG, SPAN_FULL, ticksForRows(1)),
                new Placement(ID_ABOUT, SPAN_FULL, ticksForRows(1))
        );
    }

    /** One card's position in the dashboard: identity, width and height. */
    public static final class Placement {
        public final String id;
        public final int span;
        public final int ticks;

        public Placement(String id, int span, int ticks) {
            this.id = id;
            this.span = span >= SPAN_FULL ? SPAN_FULL : SPAN_HALF;
            this.ticks = clampTicks(ticks);
        }

        public Placement withSpan(int newSpan) {
            return new Placement(id, newSpan, ticks);
        }

        public Placement withTicks(int newTicks) {
            return new Placement(id, span, newTicks);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Placement)) {
                return false;
            }
            Placement that = (Placement) other;
            return span == that.span && ticks == that.ticks
                    && (id == null ? that.id == null : id.equals(that.id));
        }

        @Override
        public int hashCode() {
            int result = id == null ? 0 : id.hashCode();
            result = 31 * result + span;
            result = 31 * result + ticks;
            return result;
        }
    }

    /**
     * Ticks needed for a card that shows {@code rows} content rows.
     *
     * <p>Every default height is expressed this way, so a card's box and its content are the same
     * height by construction and no row ever has to be clipped away.
     */
    public static int ticksForRows(int rows) {
        // Sizes for the edit-mode layout: that is the mode needing more room for the same row count,
        // so a height that fits its rows while editing also fits them after editing ends.
        int wanted = HEADER_TICKS + HANDLE_TICKS + Math.max(1, rows) * ROW_TICKS;
        return Math.max(MIN_TICKS, Math.min(MAX_TICKS, wanted));
    }

    /**
     * Snaps a height to the nearest whole number of rows.
     *
     * <p>This is what removes the empty band a resized card used to show below its last row: a card
     * can only ever be as tall as its chrome plus a whole number of rows, so there is no leftover
     * height left over to render as blank space inside the card.
     */
    public static int snapTicks(int ticks) {
        int clamped = Math.max(MIN_TICKS, Math.min(MAX_TICKS, ticks));
        // Round to the NEAREST row (the +ROW_TICKS/2), not down: rounding down would make a drag do
        // nothing until a whole row had been crossed, which reads as a stuck control. The result is
        // still always an exact ticksForRows value, so no height can leave leftover space.
        int rows = Math.max(1, (clamped - HEADER_TICKS - HANDLE_TICKS + ROW_TICKS / 2) / ROW_TICKS);
        return ticksForRows(rows);
    }

    public static int clampTicks(int ticks) {
        return snapTicks(ticks);
    }

    public static List<String> catalogue() {
        List<String> ids = new ArrayList<>();
        for (Placement placement : DEFAULT_LAYOUT) {
            ids.add(placement.id);
        }
        return List.copyOf(ids);
    }

    /** The default placement for an id, used when a card was never in the stored layout. */
    public static Placement defaultPlacement(String id) {
        for (Placement placement : DEFAULT_LAYOUT) {
            if (placement.id.equals(id)) {
                return placement;
            }
        }
        return new Placement(id, SPAN_FULL, ticksForRows(2));
    }

    /**
     * Resolves the stored string into a usable layout.
     *
     * <p>Rules, in order: unknown ids are dropped, duplicates collapse to the first mention, ids
     * marked hidden are removed (and remembered, so they are not re-appended), ids absent from the
     * stored layout are appended with their default placement (so a newly shipped card appears
     * without disturbing an existing arrangement), and cards that must not be removable are
     * re-inserted when absent.
     *
     * <p>The legacy comma-only form ("decisions,status") is still readable: an entry with no colon
     * takes its default span and height.
     */
    public static List<Placement> normalize(String stored, List<String> catalogue) {
        List<String> known = catalogue == null || catalogue.isEmpty() ? catalogue() : catalogue;
        Map<String, Placement> byId = new LinkedHashMap<>();
        Set<String> hidden = new LinkedHashSet<>();

        if (stored != null && !stored.isEmpty()) {
            for (String raw : stored.split(",")) {
                String entry = raw == null ? "" : raw.trim();
                if (entry.isEmpty()) {
                    continue;
                }
                if (entry.startsWith(HIDDEN_PREFIX)) {
                    String target = entry.substring(HIDDEN_PREFIX.length()).trim();
                    if (known.contains(target) && !PINNED.contains(target)) {
                        hidden.add(target);
                    }
                    continue;
                }
                Placement parsed = parseEntry(entry, known);
                if (parsed == null || byId.containsKey(parsed.id)) {
                    continue;
                }
                byId.put(parsed.id, parsed);
            }
        }

        List<Placement> result = new ArrayList<>();
        for (Placement placement : byId.values()) {
            if (!hidden.contains(placement.id)) {
                result.add(placement);
            }
        }
        for (String id : known) {
            if (!hidden.contains(id) && !byId.containsKey(id)) {
                result.add(defaultPlacement(id));
            }
        }
        for (String pinned : PINNED) {
            if (!known.contains(pinned) || containsId(result, pinned)) {
                continue;
            }
            result.add(defaultPlacement(pinned));
        }
        return result;
    }

    public static List<Placement> normalize(String stored) {
        return normalize(stored, catalogue());
    }

    private static Placement parseEntry(String entry, List<String> known) {
        String[] fields = entry.split(":", -1);
        String id = fields[0].trim();
        if (id.isEmpty() || !known.contains(id)) {
            return null;
        }
        Placement fallback = defaultPlacement(id);
        if (fields.length < 3) {
            // Legacy entry, or a partially written one: keep the card, keep its default size.
            return fallback;
        }
        try {
            return new Placement(id, Integer.parseInt(fields[1].trim()), Integer.parseInt(fields[2].trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean containsId(List<Placement> layout, String id) {
        for (Placement placement : layout) {
            if (placement.id.equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** The id markers the layout must remember as removed. */
    public static Set<String> hiddenIds(String stored, List<String> catalogue) {
        List<String> known = catalogue == null || catalogue.isEmpty() ? catalogue() : catalogue;
        Set<String> hidden = new LinkedHashSet<>();
        if (stored == null || stored.isEmpty()) {
            return hidden;
        }
        for (String raw : stored.split(",")) {
            String entry = raw == null ? "" : raw.trim();
            if (entry.length() <= HIDDEN_PREFIX.length() || !entry.startsWith(HIDDEN_PREFIX)) {
                continue;
            }
            String target = entry.substring(HIDDEN_PREFIX.length()).trim();
            if (known.contains(target) && !PINNED.contains(target)) {
                hidden.add(target);
            }
        }
        return hidden;
    }

    public static String encode(List<Placement> layout) {
        return encode(layout, null);
    }

    /** Encodes the layout together with the ids the user removed, for persistence. */
    public static String encode(List<Placement> layout, Set<String> hidden) {
        StringBuilder builder = new StringBuilder();
        if (layout != null) {
            for (Placement placement : layout) {
                if (placement == null || placement.id == null || placement.id.isEmpty()) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append(',');
                }
                builder.append(placement.id).append(':')
                        .append(placement.span).append(':')
                        .append(placement.ticks);
            }
        }
        if (hidden != null) {
            for (String id : new LinkedHashSet<>(hidden)) {
                if (id == null || id.isEmpty() || !isRemovable(id) || containsId(layout, id)) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append(',');
                }
                builder.append(HIDDEN_PREFIX).append(id);
            }
        }
        return builder.toString();
    }

    /* ---------------------------------------------------------------- editing */

    public static boolean isRemovable(String id) {
        return id != null && !id.isEmpty() && !PINNED.contains(id);
    }

    public static List<Placement> remove(List<Placement> layout, String id) {
        List<Placement> result = new ArrayList<>(layout == null ? List.of() : layout);
        if (id == null || !isRemovable(id)) {
            return result;
        }
        result.removeIf(placement -> placement.id.equals(id));
        return result;
    }

    public static List<Placement> add(List<Placement> layout, String id, List<String> catalogue) {
        List<String> known = catalogue == null || catalogue.isEmpty() ? catalogue() : catalogue;
        List<Placement> result = new ArrayList<>(layout == null ? List.of() : layout);
        if (id == null || id.isEmpty() || !known.contains(id) || containsId(result, id)) {
            return result;
        }
        result.add(defaultPlacement(id));
        return result;
    }

    /**
     * Moves the card at {@code from} to {@code to}. Out-of-range indices are ignored rather than
     * clamped: a drag that lands outside the grid must not silently reorder it.
     */
    public static List<Placement> move(List<Placement> layout, int from, int to) {
        List<Placement> result = new ArrayList<>(layout == null ? List.of() : layout);
        if (from < 0 || to < 0 || from >= result.size() || to >= result.size() || from == to) {
            return result;
        }
        Placement moved = result.remove(from);
        result.add(to, moved);
        return result;
    }

    /** Replaces one card's placement, leaving the rest untouched. */
    public static List<Placement> update(List<Placement> layout, Placement updated) {
        List<Placement> result = new ArrayList<>(layout == null ? List.of() : layout);
        if (updated == null || updated.id == null) {
            return result;
        }
        for (int index = 0; index < result.size(); index++) {
            if (result.get(index).id.equals(updated.id)) {
                // Keep the position, take the new size: resizing must not move the card.
                result.set(index, new Placement(updated.id, updated.span, updated.ticks));
                return result;
            }
        }
        result.add(new Placement(updated.id, updated.span, updated.ticks));
        return result;
    }

    /** Cycles half -> full -> half, the two widths the grid offers. */
    public static int toggleSpan(int span) {
        return span == SPAN_FULL ? SPAN_HALF : SPAN_FULL;
    }

    /* ---------------------------------------------------------------- preview */

    public static int bodyHeightDp(int ticks, boolean editing) {
        return (clampTicks(ticks) - (editing ? 0 : HANDLE_TICKS)) * TICK_DP;
    }

    /**
     * Resizes only the card whose grip was dragged.
     *
     * <p>A row resize used to be applied to both halves, on the theory that the grid stretches a row
     * to its tallest item anyway. What the user saw was the opposite: dragging the short card made
     * its taller neighbour grow, which read as the drag hitting the wrong card. Each card now owns
     * its own height; a half pair may differ, and the shorter one simply ends earlier.
     */
    public static List<Placement> resizeCard(List<Placement> layout, int index, int ticks) {
        List<Placement> result = new ArrayList<>(layout == null ? List.of() : layout);
        if (index < 0 || index >= result.size()) {
            return result;
        }
        Placement target = result.get(index);
        result.set(index, target.withTicks(ticks));
        return result;
    }

    /** The body loses the grip band, not a content row, when editing ends. */
    public static int previewRowsFor(int ticks, boolean editing) {
        int reserved = HEADER_TICKS + (editing ? HANDLE_TICKS : 0);
        int usable = bodyHeightDp(ticks, editing) / TICK_DP - reserved;
        return Math.min(MAX_PREVIEW_ROWS, Math.max(1, usable / ROW_TICKS));
    }

    /** The view-mode row count, which is what the manager draws on the dashboard. */
    public static int previewRowsFor(int ticks) {
        return previewRowsFor(ticks, false);
    }

    /** Ticks one log line occupies: a 10sp monospace line, half the height of an application row. */
    private static final int LOG_ROW_TICKS = 2;

    /** The log card is read while it grows, so its ceiling is higher than an application row's. */
    static final int MAX_LOG_PREVIEW_ROWS = 14;

    /**
     * Preview rows for the log card.
     *
     * <p>A log line is one line of monospace text, not an icon plus a value, so the same card height
     * holds roughly twice as many of them. Sharing {@link #previewRowsFor} would have left half the
     * card empty.
     */
    public static int logPreviewRowsFor(int ticks, boolean editing) {
        int reserved = HEADER_TICKS + (editing ? HANDLE_TICKS : 0);
        int usable = bodyHeightDp(ticks, editing) / TICK_DP - reserved;
        return Math.min(MAX_LOG_PREVIEW_ROWS, Math.max(1, usable / LOG_ROW_TICKS));
    }

    public static int logPreviewRowsFor(int ticks) {
        return logPreviewRowsFor(ticks, false);
    }

    /** The row cap a card can reach, so callers and tests can reason about the ceiling. */
    public static int maxPreviewRows() {
        return MAX_PREVIEW_ROWS;
    }

    /** The tallest height that still only draws the preview cap rather than empty space. */
    public static int ticksForMaxRows() {
        return ticksForRows(MAX_PREVIEW_ROWS);
    }

    /**
     * The height every card in {@code placement}'s row must adopt: the tallest one in that row.
     *
     * <p>Compose's fixed grid already stretches a row to its tallest item, so drawing a shorter
     * card at its own height would leave the row's remaining space blank while a taller neighbour
     * defines the gap below it. Unifying the value here means the layout the manager renders, the
     * layout it persists and the layout tests assert on all describe the same geometry.
     *
     * @param layout the full dashboard order
     * @param index  the index of the card whose row height is wanted
     * @return the row's tick height, or the card's own height when it is a full-width row
     */
    public static int rowTicks(List<Placement> layout, int index) {
        if (layout == null || index < 0 || index >= layout.size()) {
            return MIN_TICKS;
        }
        Placement placement = layout.get(index);
        if (placement.span == SPAN_FULL) {
            return placement.ticks;
        }
        int start = laneStartIndex(layout, index);
        int end = laneEndIndex(layout, start);
        int tallest = MIN_TICKS;
        for (int cursor = start; cursor < end; cursor++) {
            tallest = Math.max(tallest, layout.get(cursor).ticks);
        }
        return tallest;
    }

    /**
     * The first index of the group that shares a row with {@code index}.
     *
     * <p>A row is either one full-width card or up to two half-width cards, so the only question is
     * whether the card before this one shares its row: it does when it is half-width <em>and</em> it
     * itself starts a row. Walking from the beginning of the list is what makes that decidable
     * without a second index, and the list is short enough that the cost is irrelevant.
     */
    static int laneStartIndex(List<Placement> layout, int index) {
        if (layout == null || index <= 0 || index >= layout.size()) {
            return Math.max(0, Math.min(index, layout == null ? 0 : layout.size() - 1));
        }
        if (layout.get(index).span == SPAN_FULL) {
            return index;
        }
        int cursor = 0;
        while (cursor < layout.size()) {
            Placement head = layout.get(cursor);
            if (head.span == SPAN_FULL) {
                if (cursor == index) {
                    return index;
                }
                cursor++;
                continue;
            }
            // head opens a half-width row; it owns one or two cards.
            int second = cursor + 1;
            if (second == index) {
                return cursor;
            }
            if (second < layout.size() && layout.get(second).span != SPAN_FULL) {
                if (second == index) {
                    return cursor;
                }
                cursor += 2;
            } else {
                cursor++;
            }
            if (cursor > index) {
                break;
            }
        }
        return index;
    }

    /** The exclusive end index of the row that begins at {@code start}. */
    static int laneEndIndex(List<Placement> layout, int start) {
        if (layout == null || start < 0 || start >= layout.size()) {
            return start;
        }
        if (layout.get(start).span == SPAN_FULL) {
            return start + 1;
        }
        int second = start + 1;
        if (second < layout.size() && layout.get(second).span != SPAN_FULL) {
            return second + 1;
        }
        return second;
    }


    public static boolean contains(String stored, String id) {
        for (Placement placement : normalize(stored)) {
            if (placement.id.equals(id)) {
                return true;
            }
        }
        return false;
    }
}
