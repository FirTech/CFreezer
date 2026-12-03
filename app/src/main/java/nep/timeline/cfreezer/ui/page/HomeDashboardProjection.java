package nep.timeline.cfreezer.ui.page;

import java.text.SimpleDateFormat;
import java.util.*;
import nep.timeline.cfreezer.shared.util.DashboardSnapshot;
import nep.timeline.cfreezer.shared.util.DecisionReasonLabels;
import nep.timeline.cfreezer.shared.util.DecisionTimeline;

public final class HomeDashboardProjection {
    private HomeDashboardProjection() { }

    /** Which events a decision view shows. Filters are a projection so they can be tested. */
    public enum EventFilter {
        ALL,
        FREEZE,
        THAW,
        FAILURE,
        EXEMPT;

        public boolean matches(DecisionTimeline.Row row) {
            if (row == null || row.action == null) {
                return false;
            }
            return switch (this) {
                case ALL -> true;
                case FREEZE -> DecisionReasonLabels.ACTION_FREEZE.equals(row.action)
                        || DecisionReasonLabels.ACTION_REFREEZE.equals(row.action);
                case THAW -> DecisionReasonLabels.ACTION_THAW.equals(row.action)
                        || DecisionReasonLabels.ACTION_RECOVER.equals(row.action);
                case FAILURE -> DecisionReasonLabels.ACTION_ROLLBACK.equals(row.action);
                case EXEMPT -> DecisionReasonLabels.ACTION_EXEMPT.equals(row.action)
                        || DecisionReasonLabels.ACTION_DEFER.equals(row.action);
            };
        }
    }

    /**
     * One application's aggregate: its counters, plus the newest event it produced.
     *
     * <p>The card and the detail page both read this. Before it existed the card rendered one row
     * per <em>action</em> for anything that was not a freeze or a thaw, so the same application
     * appeared twice — once as "解冻 3 次" and once as "恢复 · 外部解冻".
     */
    public static final class AppRow {
        public final String key;
        public final String packageName;
        public final int userId;
        public final long freezes;
        public final long thaws;
        public final long failures;
        public final long recoveries;
        /** Wall clock of the newest event, or 0 when the timeline no longer holds one. */
        public final long lastWallTimeMs;
        public final long lastCostMs;
        public final String lastAction;
        public final String lastReason;

        AppRow(String key, String packageName, int userId, long freezes, long thaws, long failures,
               long recoveries, long lastWallTimeMs, long lastCostMs, String lastAction, String lastReason) {
            this.key = key;
            this.packageName = packageName;
            this.userId = userId;
            this.freezes = freezes;
            this.thaws = thaws;
            this.failures = failures;
            this.recoveries = recoveries;
            this.lastWallTimeMs = lastWallTimeMs;
            this.lastCostMs = lastCostMs;
            this.lastAction = lastAction == null ? "" : lastAction;
            this.lastReason = lastReason == null ? "" : lastReason;
        }

        public boolean hasFailure() {
            return failures > 0;
        }

        public boolean hasEvent() {
            return lastWallTimeMs > 0;
        }
    }

    /** Period totals, so a page can state its own scope in one line. */
    public static final class Totals {
        public final long freezes;
        public final long thaws;
        public final long failures;
        public final long recoveries;

        Totals(long freezes, long thaws, long failures, long recoveries) {
            this.freezes = freezes;
            this.thaws = thaws;
            this.failures = failures;
            this.recoveries = recoveries;
        }
    }

    public static Totals totals(DashboardSnapshot.Snapshot snapshot) {
        long freezes = 0, thaws = 0, failures = 0, recoveries = 0;
        if (snapshot != null) {
            for (DashboardSnapshot.AppCounters counters : snapshot.applications.values()) {
                freezes += counters.freezes;
                thaws += counters.getTotalThaws();
                failures += counters.failures;
                recoveries += counters.recoveries;
            }
        }
        return new Totals(freezes, thaws, failures, recoveries);
    }

    /**
     * One row per application, newest event first. Applications with a failed freeze sort above the
     * rest: a rollback is the only row a reader may have to act on.
     */
    public static List<AppRow> appRows(DashboardSnapshot.Snapshot snapshot) {
        if (snapshot == null) {
            return List.of();
        }
        Map<String, DecisionTimeline.Row> newest = new HashMap<>();
        for (DecisionTimeline.Row row : snapshot.timeline) {
            String key = row.packageName + "#" + row.userId;
            DecisionTimeline.Row current = newest.get(key);
            if (current == null || row.sequence > current.sequence) {
                newest.put(key, row);
            }
        }
        List<AppRow> rows = new ArrayList<>();
        for (Map.Entry<String, DashboardSnapshot.AppCounters> entry : snapshot.applications.entrySet()) {
            String key = entry.getKey();
            DashboardSnapshot.AppCounters counters = entry.getValue();
            DecisionTimeline.Row last = newest.get(key);
            int separator = key.lastIndexOf('#');
            String packageName = separator > 0 ? key.substring(0, separator) : key;
            int userId = 0;
            if (separator > 0) {
                try {
                    userId = Integer.parseInt(key.substring(separator + 1));
                } catch (NumberFormatException ignored) {
                    userId = 0;
                }
            }
            rows.add(new AppRow(key, packageName, userId,
                    counters.freezes, counters.getTotalThaws(), counters.failures, counters.recoveries,
                    last == null ? 0L : last.wallTimeMs,
                    last == null ? counters.lastFreezeCostMs : last.costMs,
                    last == null ? "" : last.action,
                    last == null ? "" : last.reason));
        }
        rows.sort(HomeDashboardProjection::compareAppRows);
        return List.copyOf(rows);
    }

    private static int compareAppRows(AppRow left, AppRow right) {
        if (left.hasFailure() != right.hasFailure()) {
            return left.hasFailure() ? -1 : 1;
        }
        int byTime = Long.compare(right.lastWallTimeMs, left.lastWallTimeMs);
        return byTime != 0 ? byTime : left.key.compareTo(right.key);
    }

    /** Keeps the rows whose package name or display label contains the query. */
    public static List<AppRow> filterAppRows(
            List<AppRow> rows,
            String query,
            java.util.function.Function<String, String> labelResolver
    ) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty() || rows == null) {
            return rows == null ? List.of() : rows;
        }
        List<AppRow> result = new ArrayList<>();
        for (AppRow row : rows) {
            if (matchesQuery(row.packageName, needle, labelResolver)) {
                result.add(row);
            }
        }
        return List.copyOf(result);
    }

    /** The events a timeline view shows, newest first, filtered and searched. */
    public static List<DecisionTimeline.Row> timelineRows(
            DashboardSnapshot.Snapshot snapshot,
            EventFilter filter,
            String query,
            java.util.function.Function<String, String> labelResolver
    ) {
        if (snapshot == null) {
            return List.of();
        }
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<DecisionTimeline.Row> rows = new ArrayList<>();
        for (DecisionTimeline.Row row : snapshot.timeline) {
            if (filter != null && !filter.matches(row)) {
                continue;
            }
            if (!needle.isEmpty() && !matchesQuery(row.packageName, needle, labelResolver)) {
                continue;
            }
            rows.add(row);
        }
        rows.sort(Comparator.comparingLong((DecisionTimeline.Row row) -> row.sequence).reversed());
        return List.copyOf(rows);
    }

    /** The newest events belonging to one {@code package#user} key. */
    public static List<DecisionTimeline.Row> rowsForApp(
            DashboardSnapshot.Snapshot snapshot,
            String key,
            int limit
    ) {
        if (snapshot == null || key == null || limit <= 0) {
            return List.of();
        }
        List<DecisionTimeline.Row> rows = new ArrayList<>();
        for (DecisionTimeline.Row row : snapshot.timeline) {
            if (key.equals(row.packageName + "#" + row.userId)) {
                rows.add(row);
            }
        }
        rows.sort(Comparator.comparingLong((DecisionTimeline.Row row) -> row.sequence).reversed());
        return List.copyOf(rows.subList(0, Math.min(limit, rows.size())));
    }

    private static boolean matchesQuery(
            String packageName,
            String needle,
            java.util.function.Function<String, String> labelResolver
    ) {
        if (packageName != null && packageName.toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        if (labelResolver == null || packageName == null) {
            return false;
        }
        String label = labelResolver.apply(packageName);
        return label != null && !label.isEmpty() && label.toLowerCase(Locale.ROOT).contains(needle);
    }

    /** {@code HH:mm:ss} of a wall clock, for rows that sit next to a date-less list. */
    public static String clock(long wallMs, Locale locale, TimeZone zone) {
        if (wallMs <= 0) {
            return "—";
        }
        SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss", locale);
        format.setTimeZone(zone);
        return format.format(new Date(wallMs));
    }

    public static boolean identityKnown(DashboardSnapshot.Snapshot snapshot) {
        return snapshot != null && !snapshot.bootId.isEmpty() && !snapshot.sessionId.isEmpty();
    }

    public static String time(long wallMs, Locale locale, TimeZone zone) {
        if (wallMs <= 0) return "—";
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", locale);
        format.setTimeZone(zone);
        return format.format(new Date(wallMs));
    }

    public static List<String> frozenKeys(List<String> rows) {
        return freezeGroups(rows).fullyFrozen;
    }

    /** The three groups a frozen-overview detail shows, each already sorted by package then user. */
    public static final class FreezeGroups {
        public final List<String> fullyFrozen;
        public final List<String> partiallyFrozen;
        public final List<String> unfrozen;
        /** Frozen process count per {@code package#user}, for the "X / Y" column. */
        public final java.util.Map<String, String> processCounts;

        FreezeGroups(List<String> fullyFrozen, List<String> partiallyFrozen, List<String> unfrozen,
                     java.util.Map<String, String> processCounts) {
            this.fullyFrozen = fullyFrozen;
            this.partiallyFrozen = partiallyFrozen;
            this.unfrozen = unfrozen;
            this.processCounts = processCounts;
        }
    }

    /**
     * Splits the core's process rows into the three states a user needs to tell apart: everything
     * frozen, some processes frozen, and nothing frozen. A row is one application's aggregate
     * ({@code package:userId:uid:processes:frozen:rssKb:method}).
     *
     * <p>Rows with no processes are left out of all three groups: they describe a package that is
     * not running, and listing it under "unfrozen" would claim there is something to freeze.
     */
    public static FreezeGroups freezeGroups(List<String> rows) {
        List<String> fully = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        List<String> none = new ArrayList<>();
        Map<String, String> counts = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String row : rows == null ? List.<String>of() : rows) {
            if (row == null) continue;
            String[] fields = row.split(":");
            if (fields.length < 5) continue;
            String packageName = fields[0];
            if (packageName.isEmpty()) continue;
            int user;
            long processes;
            long frozen;
            try {
                user = Integer.parseInt(fields[1]);
                processes = Long.parseLong(fields[3]);
                frozen = Long.parseLong(fields[4]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (user < 0 || processes <= 0 || frozen < 0 || frozen > processes) continue;
            String key = packageName + "#" + user;
            if (!seen.add(key)) continue;
            counts.put(key, frozen + " / " + processes);
            if (frozen == processes) fully.add(key);
            else if (frozen == 0) none.add(key);
            else partial.add(key);
        }
        return new FreezeGroups(List.copyOf(fully), List.copyOf(partial), List.copyOf(none), Map.copyOf(counts));
    }

    /**
     * One row of the freeze overview's exemption section: the application and why it is not frozen.
     *
     * <p>Kept as a pure projection so the vocabulary rules — a known dynamic reason, a configured
     * whitelist entry, a blacklisted system application, and honest "unknown" — are testable without
     * a device. An application appears once; the first source that names it wins.
     */
    public static final class ExemptionRow {
        public static final String SOURCE_DYNAMIC = "dynamic";
        public static final String SOURCE_WHITELIST = "whitelist";
        public static final String SOURCE_BLACKLIST = "blacklist";

        public final String source;
        public final String key;
        public final String reason;

        ExemptionRow(String source, String key, String reason) {
            this.source = source;
            this.key = key;
            this.reason = reason == null ? "" : reason;
        }
    }

    /**
     * Builds the exemption rows from the three sources a user can act on. An unmapped dynamic code is
     * reported as unknown-with-code rather than dropped: silently losing an exemption would make the
     * overview claim an application has no reason to be running.
     */
    public static List<ExemptionRow> exemptions(
            Map<String, String> activeReasons,
            Set<String> whiteApps,
            Set<String> blackSystemApps
    ) {
        List<ExemptionRow> rows = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (activeReasons != null) {
            for (Map.Entry<String, String> entry : activeReasons.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isEmpty() || !seen.add(entry.getKey())) {
                    continue;
                }
                String code = entry.getValue();
                String label = DecisionReasonLabels.reasonLabel(
                        DecisionReasonLabels.fromMonitorReasonCode(code));
                if (label.isEmpty()) {
                    label = code == null || code.isEmpty() ? "UNKNOWN" : "UNKNOWN (" + code + ")";
                }
                rows.add(new ExemptionRow(ExemptionRow.SOURCE_DYNAMIC, entry.getKey(), label));
            }
        }
        if (whiteApps != null) {
            for (String key : whiteApps) {
                if (key == null || key.isEmpty() || !seen.add(key)) continue;
                rows.add(new ExemptionRow(ExemptionRow.SOURCE_WHITELIST, key, "WHITELIST"));
            }
        }
        if (blackSystemApps != null) {
            for (String key : blackSystemApps) {
                if (key == null || key.isEmpty() || !seen.add(key)) continue;
                rows.add(new ExemptionRow(ExemptionRow.SOURCE_BLACKLIST, key, "BLACKLIST"));
            }
        }
        return List.copyOf(rows);
    }
}
