package nep.timeline.cfreezer.ui.page;

import android.content.ContentResolver;
import android.provider.Settings;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import nep.timeline.cfreezer.shared.util.DecisionTimeline;
import nep.timeline.cfreezer.shared.util.FreezeAppStats;
import nep.timeline.cfreezer.shared.util.FreezeDurationStats;

/** Legacy Settings snapshots have no boot/session identity; do not merge them with live totals. */
public final class HomeStatsDataLoader {
    /** Duration summary rows are {@code count|avg|p50|p95|max}, joined by {@code ;}. */
    private static final int SUMMARY_FIELDS = 5;

    private HomeStatsDataLoader() {
    }

    public enum ReadStatus { COMPLETE, EMPTY, INCOMPLETE, ERROR }

    public static final class Snapshot {
        public final ReadStatus readStatus;
        private final List<DecisionTimeline.Row> decisions;
        private final FreezeDurationStats.Summary freeze;
        private final FreezeDurationStats.Summary thaw;
        private final Map<String, FreezeAppStats.Counters> appStats;

        Snapshot(
                List<DecisionTimeline.Row> decisions,
                FreezeDurationStats.Summary freeze,
                FreezeDurationStats.Summary thaw,
                Map<String, FreezeAppStats.Counters> appStats
        ) {
            this(decisions, freeze, thaw, appStats, ReadStatus.COMPLETE);
        }

        private Snapshot(List<DecisionTimeline.Row> decisions, FreezeDurationStats.Summary freeze,
                         FreezeDurationStats.Summary thaw, Map<String, FreezeAppStats.Counters> appStats,
                         ReadStatus readStatus) {
            this.decisions = decisions;
            this.freeze = freeze;
            this.thaw = thaw;
            this.appStats = appStats;
            this.readStatus = readStatus;
        }

        public List<DecisionTimeline.Row> getDecisions() {
            return decisions;
        }

        public FreezeDurationStats.Summary getFreeze() {
            return freeze;
        }

        public FreezeDurationStats.Summary getThaw() {
            return thaw;
        }

        public Map<String, FreezeAppStats.Counters> getAppStats() {
            return appStats;
        }

        public static Snapshot empty() {
            return empty(ReadStatus.EMPTY);
        }

        private static Snapshot empty(ReadStatus status) {
            return new Snapshot(Collections.emptyList(), FreezeDurationStats.Summary.empty(),
                    FreezeDurationStats.Summary.empty(), Collections.emptyMap(), status);
        }
    }

    public static Snapshot load(ContentResolver resolver) {
        return load(resolver, () -> { });
    }

    static Snapshot load(ContentResolver resolver, Runnable checkActive) {
        if (resolver == null) return Snapshot.empty(ReadStatus.INCOMPLETE);
        return loadSettings(key -> Settings.Global.getString(resolver, key), checkActive);
    }

    static Snapshot loadSettings(java.util.function.Function<String, String> reader) {
        return loadSettings(reader, () -> { });
    }

    static Snapshot loadSettings(java.util.function.Function<String, String> reader, Runnable checkActive) {
        try {
            checkActive.run();
            String decisions = reader.apply(DecisionTimeline.SETTINGS_KEY);
            checkActive.run();
            String duration = reader.apply(FreezeDurationStats.SETTINGS_KEY);
            checkActive.run();
            String applications = reader.apply(FreezeAppStats.SETTINGS_KEY);
            checkActive.run();
            ReadStatus status = decisions == null || duration == null || applications == null
                    ? ReadStatus.INCOMPLETE
                    : decisions.isEmpty() && duration.isEmpty() && applications.isEmpty()
                    ? ReadStatus.EMPTY : ReadStatus.COMPLETE;
            return new Snapshot(DecisionTimeline.decode(decisions), freezeSummary(duration),
                    thawSummary(duration), FreezeAppStats.decode(applications), status);
        } catch (java.util.concurrent.CancellationException cancelled) {
            throw cancelled;
        } catch (Exception error) {
            return Snapshot.empty(ReadStatus.ERROR);
        }
    }

    /** The decision timeline newest-last, which is the order both the card and the detail page want. */
    public static List<DecisionTimeline.Row> decisionsNewestFirst(Snapshot snapshot) {
        if (snapshot == null || snapshot.getDecisions().isEmpty()) {
            return Collections.emptyList();
        }
        java.util.List<DecisionTimeline.Row> reversed = new java.util.ArrayList<>(snapshot.getDecisions());
        Collections.reverse(reversed);
        return reversed;
    }

    static FreezeDurationStats.Summary freezeSummary(String encoded) {
        return parseSummary(encoded, 0);
    }

    static FreezeDurationStats.Summary thawSummary(String encoded) {
        return parseSummary(encoded, 1);
    }

    /**
     * Parses one side of the two-part duration snapshot. A malformed half yields an empty summary
     * rather than the other half's numbers: showing thaw latency under the freeze label would be
     * worse than showing nothing.
     */
    static FreezeDurationStats.Summary parseSummary(String encoded, int partIndex) {
        if (encoded == null || encoded.isEmpty()) {
            return FreezeDurationStats.Summary.empty();
        }
        String[] parts = encoded.split(";", -1);
        if (partIndex < 0 || partIndex >= parts.length) {
            return FreezeDurationStats.Summary.empty();
        }
        String[] fields = parts[partIndex].split("\\|", -1);
        if (fields.length != SUMMARY_FIELDS) {
            return FreezeDurationStats.Summary.empty();
        }
        try {
            return new FreezeDurationStats.Summary(
                    Integer.parseInt(fields[0]),
                    Long.parseLong(fields[1]),
                    Long.parseLong(fields[2]),
                    Long.parseLong(fields[3]),
                    Long.parseLong(fields[4]),
                    Long.parseLong(fields[3])
            );
        } catch (NumberFormatException ignored) {
            return FreezeDurationStats.Summary.empty();
        }
    }

    /** Legacy diagnostic query; excluded from dashboard sampling. */
    public static int freezeErrorCount(nep.timeline.cfreezer.shared.binders.DataInterface binder) {
        if (binder == null) {
            return 0;
        }
        try {
            String value = binder.get("ERROR_COUNT");
            return value == null || value.isEmpty() ? 0 : Integer.parseInt(value.trim());
        } catch (Throwable ignored) {
            return 0;
        }
    }

}
