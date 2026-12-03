package nep.timeline.cfreezer.shared.util;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DashboardSnapshot {
    public static final int SCHEMA_VERSION = 3;
    public static final String SETTINGS_KEY = "cfreezer_monitor_dashboard_v1";
    public static final int MAX_ID_BYTES = 128;
    public static final int MAX_PACKAGE_BYTES = 255;
    public static final int MAX_TIMELINE_BYTES = 20_480;
    public static final int MAX_ENCODED_CHARS = 98_304;
    private static final int MAX_TOKEN_BYTES = 32;
    private static final int MAX_FAILURE_DETAIL_LENGTH = 160;
    private static final String PREFIX = "DASH1:";

    private DashboardSnapshot() { }

    private static boolean validIdentity(String value, boolean allowEmpty) {
        if (value == null || value.length() > MAX_ID_BYTES || (!allowEmpty && value.isEmpty())) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!asciiLetter(c) && (c < '0' || c > '9') && c != '.' && c != '_' && c != ':' && c != '-') return false;
        }
        return true;
    }

    private static String identity(String value, boolean allowEmpty) {
        if (!validIdentity(value, allowEmpty)) throw new IllegalArgumentException("Invalid session identity");
        return value;
    }

    private static boolean asciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    static boolean validPackageName(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_PACKAGE_BYTES) return false;
        boolean first = true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.') {
                if (first) return false;
                first = true;
            } else {
                if (!asciiLetter(c) && c != '_' && (first || c < '0' || c > '9')) return false;
                first = false;
            }
        }
        return !first;
    }

    static boolean validEvent(String pkg, int user, String action, String reason, long costMs) {
        return validPackageName(pkg) && user >= 0 && costMs >= 0L
                && DecisionReasonLabels.hasAction(action) && action.length() <= MAX_TOKEN_BYTES
                && DecisionReasonLabels.hasReason(reason) && reason.length() <= MAX_TOKEN_BYTES;
    }

    private static boolean validApplicationKey(String key) {
        if (key == null || key.length() > MAX_PACKAGE_BYTES + 11) return false;
        int separator = key.indexOf('#');
        if (separator <= 0 || !validPackageName(key.substring(0, separator))) return false;
        try {
            String user = key.substring(separator + 1);
            int userId = Integer.parseInt(user);
            return userId >= 0 && Integer.toString(userId).equals(user);
        } catch (NumberFormatException error) {
            return false;
        }
    }

    public interface Clock {
        long wallTimeMs();
        long elapsedRealtimeMs();
    }

    public static final class AppCounters {
        public final long freezes, thaws, failures, recoveries;
        public final long lastFreezeCostMs, lastFreezeAtElapsedMs, screenOffWakes, quickWakes;
        public final String lastVerificationFailure;
        public final long lastVerificationFailureWallMs;

        private AppCounters(long freezes, long thaws, long failures, long recoveries,
                            long lastFreezeCostMs, long lastFreezeAtElapsedMs, long screenOffWakes, long quickWakes,
                            String lastVerificationFailure, long lastVerificationFailureWallMs) {
            this.freezes = freezes;
            this.thaws = thaws;
            this.failures = failures;
            this.recoveries = recoveries;
            this.screenOffWakes = screenOffWakes;
            this.quickWakes = quickWakes;
            this.lastFreezeCostMs = lastFreezeCostMs;
            this.lastFreezeAtElapsedMs = lastFreezeAtElapsedMs;
            this.lastVerificationFailure = lastVerificationFailure;
            this.lastVerificationFailureWallMs = lastVerificationFailureWallMs;
        }

        public long getTotalThaws() {
            return thaws + recoveries;
        }
    }

    public static final int MAX_ACTIVE_REASONS = 32;
    /** Upper bound on the published fully-frozen list, mirroring {@link FreezeAppStats#MAX_ENTRIES}. */
    public static final int MAX_FROZEN_KEYS = 128;

    public static final class RuntimeSummary {
        public final long applications, frozenApplications, processes, frozenProcesses;
        public final Map<String, String> activeReasons;
        /**
         * Applications the core reports as fully frozen right now, as {@code package#userId}.
         *
         * <p>Carried so a consumer can attribute time to the applications that were actually frozen
         * during it. The counts above say how many; this says which.
         */
        public final java.util.List<String> fullyFrozen;

        public RuntimeSummary(long applications, long frozenApplications, long processes,
                              long frozenProcesses, Map<String, String> activeReasons) {
            this(applications, frozenApplications, processes, frozenProcesses, activeReasons,
                    Collections.emptyList());
        }

        public RuntimeSummary(long applications, long frozenApplications, long processes,
                              long frozenProcesses, Map<String, String> activeReasons,
                              java.util.List<String> fullyFrozen) {
            this.applications = applications;
            this.frozenApplications = frozenApplications;
            this.processes = processes;
            this.frozenProcesses = frozenProcesses;
            this.activeReasons = Collections.unmodifiableMap(new LinkedHashMap<>(activeReasons));
            this.fullyFrozen = fullyFrozen == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new java.util.ArrayList<>(fullyFrozen));
        }
    }

    private static boolean validRuntime(RuntimeSummary runtime) {
        if (runtime == null) return true;
        if (!nonnegativeValues(runtime.applications, runtime.frozenApplications, runtime.processes,
                runtime.frozenProcesses) || runtime.frozenApplications > runtime.applications
                || runtime.frozenProcesses > runtime.processes || runtime.applications > runtime.processes
                || runtime.activeReasons.size() > MAX_ACTIVE_REASONS
                || runtime.activeReasons.size() > runtime.applications - runtime.frozenApplications) return false;
        for (Map.Entry<String, String> entry : runtime.activeReasons.entrySet()) {
            if (!validApplicationKey(entry.getKey()) || !validRuntimeReason(entry.getValue())) return false;
        }
        return true;
    }

    private static boolean validRuntimeReason(String reason) {
        return reason != null && reason.length() <= MAX_TOKEN_BYTES
                && reason.indexOf(';') < 0 && reason.indexOf('=') < 0
                && (reason.equals("UNKNOWN") || reason.equals("WHITELIST")
                || !MonitorReasonSnapshot.decode("android#0=" + reason).isEmpty());
    }

    public static final class Snapshot {
        public final int schemaVersion = SCHEMA_VERSION;
        public final String bootId, sessionId;
        public final long startedAtWallMs, startedAtElapsedMs, capturedAtElapsedMs;
        public final long freezes, thaws, failures, recoveries, screenOffWakes, quickWakes;
        public final Map<String, AppCounters> applications;
        public final List<DecisionTimeline.Row> timeline;
        public final FreezeDurationStats.Summary freezeDuration, thawDuration;
        public final RuntimeSummary runtime;

        private Snapshot(String bootId, String sessionId, long startedAtWallMs,
                         long startedAtElapsedMs, long capturedAtElapsedMs,
                         long freezes, long thaws, long failures, long recoveries, long screenOffWakes, long quickWakes,
                         Map<String, AppCounters> applications, List<DecisionTimeline.Row> timeline,
                         FreezeDurationStats.Summary freezeDuration, FreezeDurationStats.Summary thawDuration) {
            this(bootId, sessionId, startedAtWallMs, startedAtElapsedMs, capturedAtElapsedMs,
                    freezes, thaws, failures, recoveries, screenOffWakes, quickWakes, applications, timeline, freezeDuration, thawDuration, null);
        }

        private Snapshot(String bootId, String sessionId, long startedAtWallMs,
                         long startedAtElapsedMs, long capturedAtElapsedMs,
                         long freezes, long thaws, long failures, long recoveries, long screenOffWakes, long quickWakes,
                         Map<String, AppCounters> applications, List<DecisionTimeline.Row> timeline,
                         FreezeDurationStats.Summary freezeDuration, FreezeDurationStats.Summary thawDuration,
                         RuntimeSummary runtime) {
            this.screenOffWakes = screenOffWakes;
            this.quickWakes = quickWakes;
            this.runtime = runtime;
            this.bootId = identity(bootId, true);
            this.sessionId = identity(sessionId, false);
            this.startedAtWallMs = startedAtWallMs;
            this.startedAtElapsedMs = startedAtElapsedMs;
            this.capturedAtElapsedMs = capturedAtElapsedMs;
            this.freezes = freezes;
            this.thaws = thaws;
            this.failures = failures;
            this.recoveries = recoveries;
            this.applications = Collections.unmodifiableMap(new LinkedHashMap<>(applications));
            this.timeline = Collections.unmodifiableList(new ArrayList<>(timeline));
            this.freezeDuration = freezeDuration;
            this.thawDuration = thawDuration;
        }

        /** Includes confirmed external and watchdog recovery thaws. */
        public long getTotalThaws() {
            return thaws + recoveries;
        }

        public boolean matchesSession(String bootId, String sessionId) {
            return !this.bootId.isEmpty() && !this.sessionId.isEmpty()
                    && this.bootId.equals(bootId) && this.sessionId.equals(sessionId);
        }

        public Snapshot withBootId(String bootId) {
            return new Snapshot(bootId, sessionId, startedAtWallMs, startedAtElapsedMs,
                    capturedAtElapsedMs, freezes, thaws, failures, recoveries, screenOffWakes, quickWakes,
                    applications, timeline, freezeDuration, thawDuration, runtime);
        }

        public Snapshot withRuntime(RuntimeSummary runtime) {
            return new Snapshot(bootId, sessionId, startedAtWallMs, startedAtElapsedMs,
                    capturedAtElapsedMs, freezes, thaws, failures, recoveries, screenOffWakes, quickWakes,
                    applications, timeline, freezeDuration, thawDuration, runtime);
        }
    }

    public static final class Ledger {
        private final String bootId, sessionId;
        private final Clock clock;
        private final long startedAtWallMs, startedAtElapsedMs;
        private long sequence, freezes, thaws, failures, recoveries, screenOffWakes, quickWakes;
        private final Map<String, FreezeAppStats.Counters> applications = new LinkedHashMap<>();
        private List<DecisionTimeline.Row> timeline = new ArrayList<>();
        private final long[] freezeCosts = new long[FreezeDurationStats.MAX_SAMPLES];
        private final long[] thawCosts = new long[FreezeDurationStats.MAX_SAMPLES];
        private int freezeCostCount, thawCostCount;

        public Ledger(String bootId, String sessionId, Clock clock) {
            this.bootId = identity(bootId, true);
            this.sessionId = identity(sessionId, false);
            this.clock = Objects.requireNonNull(clock);
            startedAtWallMs = clock.wallTimeMs();
            startedAtElapsedMs = clock.elapsedRealtimeMs();
        }

        public synchronized void recordDecision(String pkg, int user, String action, String reason,
                                                long costMs, long eventElapsedMs) {
            recordDecision(pkg, user, action, reason, costMs, eventElapsedMs, "");
        }

        public synchronized void recordVerificationFailure(String pkg, int user, String detail, long costMs, long elapsedMs) {
            recordDecision(pkg, user, DecisionReasonLabels.ACTION_ROLLBACK, DecisionReasonLabels.REASON_PARTIAL,
                    costMs, elapsedMs, detail);
        }

        private void recordDecision(String pkg, int user, String action, String reason,
                                    long costMs, long eventElapsedMs, String verificationFailure) {
            if (!validEvent(pkg, user, action, reason, costMs) || eventElapsedMs < 0L) return;
            long wallTimeMs = clock.wallTimeMs();
            if (wallTimeMs <= 0L || sequence == Long.MAX_VALUE) return;
            timeline = DecisionTimeline.append(timeline, new DecisionTimeline.Row(++sequence,
                    wallTimeMs, pkg, user, action, reason, costMs), DecisionTimeline.MAX_ROWS);
            String key = FreezeAppStats.key(pkg, user);
            switch (action) {
                case DecisionReasonLabels.ACTION_FREEZE -> {
                    freezes++;
                    FreezeAppStats.recordFreeze(applications, key, costMs, eventElapsedMs);
                }
                case DecisionReasonLabels.ACTION_THAW -> {
                    thaws++;
                    FreezeAppStats.recordThaw(applications, key);
                }
                case DecisionReasonLabels.ACTION_ROLLBACK -> {
                    failures++;
                    FreezeAppStats.recordFailure(applications, key);
                    if (verificationFailure != null && !verificationFailure.isEmpty()) {
                        var app = FreezeAppStats.counters(applications, key);
                        app.lastVerificationFailure = verificationFailure.substring(0,
                                Math.min(MAX_FAILURE_DETAIL_LENGTH, verificationFailure.length()))
                                .replaceAll("[^ -~]", "?");
                        app.lastVerificationFailureWallMs = wallTimeMs;
                    }
                }
                case DecisionReasonLabels.ACTION_RECOVER -> {
                    recoveries++;
                    FreezeAppStats.recordRescue(applications, key);
                }
                default -> { }
            }
        }

        public synchronized void recordFreezeDuration(long costMs) {
            if (costMs >= 0L) freezeCostCount = FreezeDurationStats.append(freezeCosts, freezeCostCount, costMs);
        }

        public synchronized void recordThawDuration(long costMs) {
            if (costMs >= 0L) thawCostCount = FreezeDurationStats.append(thawCosts, thawCostCount, costMs);
        }

        /** Confirmed transitions, including maintenance cycles omitted from the headline counts. */
        public synchronized void observeTransition(String pkg, int user, boolean frozen, boolean screenOff,
                                                   boolean backgroundWake, long now) {
            if (!validPackageName(pkg) || user < 0 || now < 0) return;
            var c = FreezeAppStats.counters(applications, FreezeAppStats.key(pkg, user));
            FreezeAppStats.evictOverflow(applications);
            if (frozen == c.frozen) return;
            c.frozen = frozen;
            if (frozen) {
                c.refrozenAtMs = c.backgroundWake ? now : -1;
                c.backgroundWake = false;
            } else {
                if (screenOff) {
                    c.screenOffWakes++;
                    screenOffWakes++;
                }
                if (c.refrozenAtMs >= 0 && now >= c.refrozenAtMs && now - c.refrozenAtMs <= 10_000L) {
                    c.quickWakes++;
                    quickWakes++;
                }
                c.refrozenAtMs = -1;
                c.backgroundWake = backgroundWake;
            }
        }

        public synchronized Snapshot snapshot() {
            Map<String, AppCounters> copy = new LinkedHashMap<>();
            applications.forEach((key, c) -> copy.put(key, new AppCounters(c.freezes, c.thaws,
                    c.failures, c.rescues, c.lastFreezeCostMs, c.lastFreezeAtMs, c.screenOffWakes, c.quickWakes,
                    c.lastVerificationFailure, c.lastVerificationFailureWallMs)));
            return new Snapshot(bootId, sessionId, startedAtWallMs, startedAtElapsedMs,
                    clock.elapsedRealtimeMs(), freezes, thaws, failures, recoveries, screenOffWakes, quickWakes, copy, timeline,
                    FreezeDurationStats.summarize(freezeCosts, freezeCostCount),
                    FreezeDurationStats.summarize(thawCosts, thawCostCount));
        }
    }

    public interface Writer {
        boolean write(String key, String value);
    }

    public static final class Publication {
        private final Map<String, String> acknowledged = new LinkedHashMap<>();

        public synchronized String changed(String key, String value) {
            return value == null || value.equals(acknowledged.get(key)) ? null : value;
        }

        public synchronized boolean writeIfChanged(String key, String value, Writer writer) {
            if (changed(key, value) == null) return false;
            if (!writer.write(key, value)) return false;
            acknowledged.put(key, value);
            return true;
        }
    }

    private static boolean validSnapshot(Snapshot snapshot) {
        if (snapshot == null || snapshot.schemaVersion != SCHEMA_VERSION
                || !validIdentity(snapshot.bootId, true) || !validIdentity(snapshot.sessionId, false)
                || !nonnegativeValues(snapshot.startedAtWallMs, snapshot.startedAtElapsedMs,
                snapshot.capturedAtElapsedMs, snapshot.freezes, snapshot.thaws, snapshot.failures, snapshot.recoveries, snapshot.screenOffWakes, snapshot.quickWakes)
                || snapshot.capturedAtElapsedMs < snapshot.startedAtElapsedMs
                || snapshot.applications.size() > FreezeAppStats.MAX_ENTRIES
                || snapshot.timeline.size() > DecisionTimeline.MAX_ROWS
                || !validSummary(snapshot.freezeDuration) || !validSummary(snapshot.thawDuration)) return false;
        for (Map.Entry<String, AppCounters> entry : snapshot.applications.entrySet()) {
            AppCounters c = entry.getValue();
            if (!validApplicationKey(entry.getKey()) || c == null
                    || !nonnegativeValues(c.freezes, c.thaws, c.failures, c.recoveries,
                    c.lastFreezeCostMs, c.lastFreezeAtElapsedMs, c.screenOffWakes, c.quickWakes,
                    c.lastVerificationFailureWallMs)
                    || c.lastVerificationFailure.length() > MAX_FAILURE_DETAIL_LENGTH
                    || !c.lastVerificationFailure.chars().allMatch(ch -> ch >= ' ' && ch <= '~')
                    || (c.lastVerificationFailure.isEmpty() != (c.lastVerificationFailureWallMs == 0))) return false;
        }
        long previous = 0L;
        for (DecisionTimeline.Row row : snapshot.timeline) {
            if (row == null || row.sequence <= previous || row.wallTimeMs <= 0L
                    || !validEvent(row.packageName, row.userId, row.action, row.reason, row.costMs)) return false;
            previous = row.sequence;
        }
        return true;
    }

    private static boolean nonnegativeValues(long... values) {
        for (long value : values) if (value < 0L) return false;
        return true;
    }

    private static boolean validSummary(FreezeDurationStats.Summary summary) {
        return summary != null && summary.count >= 0 && summary.count <= FreezeDurationStats.MAX_SAMPLES
                && nonnegativeValues(summary.averageMs, summary.p50Ms, summary.p95Ms, summary.maxMs, summary.lastMs);
    }

    public static String encode(Snapshot snapshot) {
        if (!validSnapshot(snapshot)) return null;
        String timeline = DecisionTimeline.encode(snapshot.timeline);
        if (timeline.length() > MAX_TIMELINE_BYTES) return null;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(snapshot.schemaVersion);
            out.writeUTF(snapshot.bootId);
            out.writeUTF(snapshot.sessionId);
            out.writeLong(snapshot.startedAtWallMs);
            out.writeLong(snapshot.startedAtElapsedMs);
            out.writeLong(snapshot.capturedAtElapsedMs);
            out.writeLong(snapshot.freezes);
            out.writeLong(snapshot.thaws);
            out.writeLong(snapshot.failures);
            out.writeLong(snapshot.recoveries);
            out.writeLong(snapshot.screenOffWakes);
            out.writeLong(snapshot.quickWakes);
            out.writeInt(snapshot.applications.size());
            for (Map.Entry<String, AppCounters> entry : snapshot.applications.entrySet()) {
                out.writeUTF(entry.getKey());
                AppCounters c = entry.getValue();
                out.writeLong(c.freezes);
                out.writeLong(c.thaws);
                out.writeLong(c.failures);
                out.writeLong(c.recoveries);
                out.writeLong(c.lastFreezeCostMs);
                out.writeLong(c.lastFreezeAtElapsedMs);
                out.writeLong(c.screenOffWakes);
                out.writeLong(c.quickWakes);
                out.writeUTF(c.lastVerificationFailure);
                if (!c.lastVerificationFailure.isEmpty()) out.writeLong(c.lastVerificationFailureWallMs);
            }
            out.writeUTF(timeline);
            writeSummary(out, snapshot.freezeDuration);
            writeSummary(out, snapshot.thawDuration);
            if (!validRuntime(snapshot.runtime)) return null;
            if (snapshot.runtime != null) {
                RuntimeSummary runtime = snapshot.runtime;
                out.writeInt(0x52554e31);
                out.writeLong(runtime.applications);
                out.writeLong(runtime.frozenApplications);
                out.writeLong(runtime.processes);
                out.writeLong(runtime.frozenProcesses);
                out.writeInt(runtime.activeReasons.size());
                for (Map.Entry<String, String> entry : runtime.activeReasons.entrySet()) {
                    out.writeUTF(entry.getKey());
                    out.writeUTF(entry.getValue());
                }
                out.writeInt(runtime.fullyFrozen.size());
                for (String key : runtime.fullyFrozen) {
                    out.writeUTF(key);
                }
            }
            out.flush();
            String encoded = PREFIX + Base64.getEncoder().encodeToString(bytes.toByteArray());
            return encoded.length() <= MAX_ENCODED_CHARS ? encoded : null;
        } catch (IOException error) {
            return null;
        }
    }

    public static Snapshot decode(String encoded) {
        if (encoded == null || !encoded.startsWith(PREFIX) || encoded.length() > MAX_ENCODED_CHARS) return null;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(
                    Base64.getDecoder().decode(encoded.substring(PREFIX.length()))));
            int version = in.readInt();
            if (version < 1 || version > SCHEMA_VERSION) return null;
            String boot = identity(in.readUTF(), true), session = identity(in.readUTF(), false);
            long wall = nonnegative(in.readLong()), start = nonnegative(in.readLong());
            long captured = nonnegative(in.readLong());
            if (captured < start) return null;
            long freezes = nonnegative(in.readLong()), thaws = nonnegative(in.readLong());
            long failures = nonnegative(in.readLong()), recoveries = nonnegative(in.readLong());
            long screenOffWakes = version >= 2 ? nonnegative(in.readLong()) : 0;
            long quickWakes = version >= 2 ? nonnegative(in.readLong()) : 0;
            int count = in.readInt();
            if (count < 0 || count > FreezeAppStats.MAX_ENTRIES) return null;
            Map<String, AppCounters> apps = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String key = in.readUTF();
                if (!validApplicationKey(key) || apps.containsKey(key)) return null;
                long appFreezes = nonnegative(in.readLong()), appThaws = nonnegative(in.readLong());
                long appFailures = nonnegative(in.readLong()), appRecoveries = nonnegative(in.readLong());
                long freezeCost = nonnegative(in.readLong()), freezeAt = nonnegative(in.readLong());
                long appScreenOffWakes = version >= 2 ? nonnegative(in.readLong()) : 0;
                long appQuickWakes = version >= 2 ? nonnegative(in.readLong()) : 0;
                String failureDetail = version >= 3 ? in.readUTF() : "";
                long failureAt = failureDetail.isEmpty() ? 0 : nonnegative(in.readLong());
                apps.put(key, new AppCounters(appFreezes, appThaws, appFailures, appRecoveries, freezeCost, freezeAt,
                        appScreenOffWakes, appQuickWakes, failureDetail, failureAt));
            }
            String rows = in.readUTF();
            if (rows.length() > MAX_TIMELINE_BYTES) return null;
            List<DecisionTimeline.Row> timeline = DecisionTimeline.decode(rows);
            if (timeline.size() > DecisionTimeline.MAX_ROWS || !DecisionTimeline.encode(timeline).equals(rows)) return null;
            FreezeDurationStats.Summary freeze = readSummary(in), thaw = readSummary(in);
            RuntimeSummary runtime = null;
            if (in.available() != 0) {
                if (in.readInt() != 0x52554e31) return null;
                long runningApps = in.readLong(), frozenApps = in.readLong();
                long processes = in.readLong(), frozenProcesses = in.readLong();
                int reasonCount = in.readInt();
                if (reasonCount < 0 || reasonCount > MAX_ACTIVE_REASONS) return null;
                Map<String, String> reasons = new LinkedHashMap<>();
                for (int i = 0; i < reasonCount; i++) {
                    String key = in.readUTF(), reason = in.readUTF();
                    if (reasons.put(key, reason) != null) return null;
                }
                int frozenCount = in.readInt();
                if (frozenCount < 0 || frozenCount > MAX_FROZEN_KEYS) return null;
                java.util.List<String> fullyFrozen = new java.util.ArrayList<>(frozenCount);
                for (int i = 0; i < frozenCount; i++) {
                    String key = in.readUTF();
                    if (!validApplicationKey(key) || fullyFrozen.contains(key)) return null;
                    fullyFrozen.add(key);
                }
                runtime = new RuntimeSummary(runningApps, frozenApps, processes, frozenProcesses,
                        reasons, fullyFrozen);
            }
            if (in.available() != 0 || !validRuntime(runtime)) return null;
            Snapshot snapshot = new Snapshot(boot, session, wall, start, captured, freezes, thaws, failures,
                    recoveries, screenOffWakes, quickWakes, apps, timeline, freeze, thaw, runtime);
            return validSnapshot(snapshot) ? snapshot : null;
        } catch (IOException | IllegalArgumentException error) {
            return null;
        }
    }

    private static long nonnegative(long value) {
        if (value < 0L) throw new IllegalArgumentException("Negative statistic");
        return value;
    }

    private static void writeSummary(DataOutputStream out, FreezeDurationStats.Summary s) throws IOException {
        out.writeInt(s.count);
        out.writeLong(s.averageMs);
        out.writeLong(s.p50Ms);
        out.writeLong(s.p95Ms);
        out.writeLong(s.maxMs);
        out.writeLong(s.lastMs);
    }

    private static FreezeDurationStats.Summary readSummary(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > FreezeDurationStats.MAX_SAMPLES) throw new IllegalArgumentException("Sample count");
        return new FreezeDurationStats.Summary(count, nonnegative(in.readLong()), nonnegative(in.readLong()),
                nonnegative(in.readLong()), nonnegative(in.readLong()), nonnegative(in.readLong()));
    }
}
