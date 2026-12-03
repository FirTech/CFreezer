package nep.timeline.cfreezer.hook.services;

import android.os.SystemClock;
import android.content.pm.ApplicationInfo;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntToLongFunction;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.MonitorReasonSnapshot;
import nep.timeline.cfreezer.shared.util.MonitorFrozenTag;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.ProcessIdentity;
import nep.timeline.cfreezer.hook.utils.ProcessPidField;
import nep.timeline.cfreezer.hook.utils.RWUtils;
import nep.timeline.cfreezer.shared.util.MonitorProcessSnapshot;

/**
 * Incremental system_server process snapshot. Process hooks maintain the common path; a bounded
 * A delayed AMS reconciliation repairs a missed process hook after the event stream settles.
 */
public final class SystemMonitorSnapshot {
    private static final long RECONCILE_INTERVAL_MS = 10_000L;
    private static final long RSS_SAMPLE_TTL_MS = 2_500L;
    private static final Object LOCK = new Object();
    private static final Map<Integer, Entry> PROCESSES = new LinkedHashMap<>();
    private static long lastReconcileAt;
    private static long removalGeneration;

    private SystemMonitorSnapshot() {
    }

    /**
     * Isolated processes (WebView sandboxes) run under a synthetic uid between 90000 and 99999.
     *
     * <p>AMS attributes them to the host application (its {@code info.packageName} is the host),
     * but their cgroup belongs to the synthetic uid, so an uid-scoped freeze can never touch them.
     * Counting them made a perfectly frozen application report "2 个进程 1 个已冻结" forever —
     * measured on this device: Via kept exactly one ISOLATED uid 99000 process alive.
     */
    static boolean isIsolatedUid(int uid) {
        return uid >= 90000 && uid <= 99999;
    }

    public static void onProcessAdded(ProcessRecord process) {
        if (process == null || process.getPid() <= 0 || isIsolatedUid(process.getRunningUid())) {
            return;
        }
        updateEntry(process, false);
    }

    public static void onProcessRemoved(int pid) {
        if (pid <= 0) return;
        synchronized (LOCK) {
            removalGeneration++;
            PROCESSES.remove(pid);
        }
    }

    public static void onProcessRemoved(ProcessRecord record) {
        int pid = record.getLastKnownPid();
        if (pid <= 0) return;
        synchronized (LOCK) {
            removalGeneration++;
            Entry entry = PROCESSES.get(pid);
            if (entry != null && entry.processIdentity == System.identityHashCode(record.getInstance()))
                PROCESSES.remove(pid);
        }
    }

    public static void onApplicationChanged(AppRecord app) {
        if (app == null) return;
        for (ProcessRecord process : app.getProcessRecords()) {
            if (process != null && !isIsolatedUid(process.getRunningUid()))
                updateEntry(process, true);
        }
    }

    private static void updateEntry(ProcessRecord process, boolean checkLive) {
        int pid = process.getPid();
        if (pid <= 0) return;
        Entry before;
        long generation;
        synchronized (LOCK) {
            generation = removalGeneration;
            before = PROCESSES.get(pid);
        }
        if (checkLive && !liveProcessCheck.test(process)) return;
        Entry next = Entry.from(process, before);
        if (next.pid != pid || process.getPid() != pid) return;
        if (!next.frozen && before != null && MonitorFrozenTag.KERNEL.equals(before.frozenMethod)
                && before.processIdentity == next.processIdentity && before.uid == next.uid
                && before.startTime == next.startTime)
            next = next.withFreeze(true, MonitorFrozenTag.KERNEL);
        synchronized (LOCK) {
            if (before == PROCESSES.get(pid) && (before != null || generation == removalGeneration))
                PROCESSES.put(pid, next);
        }
    }

    /**
     * Whether the pid still belongs to the process this record describes.
     *
     * <p>A record whose process died is normally removed, but when its pid is reused by another
     * process the record survives and every application-changed notification put it back into the
     * published counts — the application list then claimed an extra process that no longer existed.
     * The kernel's own command line is the cheapest ground truth: an app process runs with its
     * process name as argv[0].
     */
    private static volatile java.util.function.Predicate<ProcessRecord> liveProcessCheck =
            SystemMonitorSnapshot::isRecordForTheLiveProcess;

    /** Test seam: the harness runs without the fake pid existing in /proc. */
    static void setLiveProcessCheckForTests(java.util.function.Predicate<ProcessRecord> check) {
        liveProcessCheck = check == null ? SystemMonitorSnapshot::isRecordForTheLiveProcess : check;
    }

    private static boolean isRecordForTheLiveProcess(ProcessRecord process) {
        String processName = process.getProcessName();
        if (processName == null || processName.isEmpty()) {
            return false;
        }
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.FileReader("/proc/" + process.getPid() + "/cmdline"))) {
            char[] buffer = new char[128];
            int count = reader.read(buffer);
            if (count <= 0) {
                return false;
            }
            String cmdline = new String(buffer, 0, count).replace('\0', ' ').trim();
            return cmdline.startsWith(processName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static nep.timeline.cfreezer.shared.util.DashboardSnapshot.RuntimeSummary dashboardSummary(Map<String, String> activeReasons) {
        List<Entry> entries;
        synchronized (LOCK) {
            entries = new ArrayList<>(PROCESSES.values());
        }
        Map<String, State> states = new LinkedHashMap<>();
        long processes = 0, frozenProcesses = 0, frozenApplications = 0;
        for (Entry entry : entries) {
            if (entry == null || entry.pid <= 0 || entry.uid <= 0 || entry.packageName == null
                    || isIsolatedUid(entry.uid)) continue;
            // A pid that no longer belongs to the recorded instance is a death notification the
            // hooks missed (or a recycled pid). Counting it made a fully frozen application show a
            // phantom "0 MB" process and therefore "部分冻结".
            if (entry.startTime != nep.timeline.cfreezer.hook.utils.ProcessIdentity.UNKNOWN
                    && !nep.timeline.cfreezer.hook.utils.ProcessIdentity.matches(entry.pid, entry.startTime)) {
                continue;
            }
            String key = entry.packageName + "#" + entry.userId;
            State state = states.computeIfAbsent(key, ignored -> new State(entry));
            state.processCount++;
            processes++;
            if (entry.frozen) {
                state.frozenCount++;
                frozenProcesses++;
            }
        }
        Map<String, String> reasons = new LinkedHashMap<>();
        java.util.List<String> frozenKeys = new java.util.ArrayList<>();
        for (Map.Entry<String, State> item : states.entrySet()) {
            State state = item.getValue();
            if (state.processCount == state.frozenCount) {
                frozenApplications++;
                if (frozenKeys.size() < nep.timeline.cfreezer.shared.util.DashboardSnapshot.MAX_FROZEN_KEYS) {
                    frozenKeys.add(item.getKey());
                }
            } else if (reasons.size() < nep.timeline.cfreezer.shared.util.DashboardSnapshot.MAX_ACTIVE_REASONS) {
                String reason = nep.timeline.cfreezer.hook.configs.checkers.AppConfigs.isWhiteApp(state.packageName, state.userId)
                        ? "WHITELIST" : activeReasons.getOrDefault(item.getKey(), "UNKNOWN");
                reasons.put(item.getKey(), reason);
            }
        }
        return new nep.timeline.cfreezer.shared.util.DashboardSnapshot.RuntimeSummary(states.size(), frozenApplications,
                processes, frozenProcesses, reasons, frozenKeys);
    }

    /**
     * Applications whose every tracked process is frozen, as {@code package#user} keys.
     *
     * <p>Cheaper than {@link #states}: it counts the frozen flags in memory and never reads
     * {@code /proc}, because the Doze tracker calls it every couple of seconds and a per-second sweep
     * of every process's status file would be exactly the kind of background cost this module exists
     * to avoid.
     */
    public static List<String> fullyFrozenKeys() {
        List<Entry> entries;
        synchronized (LOCK) {
            entries = new ArrayList<>(PROCESSES.values());
        }
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (entry == null || entry.pid <= 0 || entry.uid <= 0 || entry.packageName == null
                    || isIsolatedUid(entry.uid)) {
                continue;
            }
            int[] counter = counts.computeIfAbsent(entry.packageName + "#" + entry.userId, ignored -> new int[2]);
            counter[0]++;
            if (entry.frozen) {
                counter[1]++;
            }
        }
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, int[]> row : counts.entrySet()) {
            int[] counter = row.getValue();
            if (counter[0] > 0 && counter[0] == counter[1]) {
                result.add(row.getKey());
            }
        }
        return result;
    }

    static List<String> runningApplications() {
        List<String> result = new ArrayList<>();
        for (State state : states(true, false)) {
            result.add(state.packageName + ":" + state.userId + ":" + state.uid);
        }
        return result;
    }

    static List<String> runningApplicationStates() {
        return stateRows(true);
    }

    private static List<String> stateRows(boolean live) {
        Map<String, String> reasons = live ? CoreMonitorNotifier.activeReasonsSnapshot() : Map.of();
        Map<String, AppRecord> byApp = new LinkedHashMap<>();
        if (live) {
            for (AppRecord app : AppService.getCachedRecords()) {
                byApp.put(MonitorReasonSnapshot.key(app.getPackageName(), app.getUserId()), app);
            }
        }
        List<String> result = new ArrayList<>();
        for (State state : states(live, true)) {
            String row = state.packageName + ":" + state.userId + ":" + state.uid + ":"
                    + state.processCount + ":" + state.frozenCount + ":" + state.rssKb + ":" + state.frozenMethod;
            if (live && state.frozenCount == 0) {
                String key = MonitorReasonSnapshot.key(state.packageName, state.userId);
                String reason = reasons.get(key);
                AppRecord app = byApp.get(key);
                if (reason == null && app != null && CFreezerHandler.hasPendingFreeze(app))
                    reason = "WAITING_FROZEN";
                if (reason != null)
                    row += ":" + reason;
            }
            result.add(row);
        }
        return result;
    }

    public static String encodedCurrentStates() {
        // A missed death notification left a phantom process in the published counts forever:
        // nothing on the publish path reconciled the map, so an application whose every live process
        // was frozen still showed "N 个进程 N-1 个已冻结" (observed on this device for Via and 酷安).
        // Reconciliation reads AMS's own pid map and is throttled to once every ten seconds.
        reconcileIfNeeded();
        return MonitorProcessSnapshot.encode(stateRows(false));
    }

    public static String reconcileAndEncodeStates() {
        reconcileNow();
        return MonitorProcessSnapshot.encode(stateRows(false));
    }

    private static List<State> states(boolean allowReconcile, boolean includeRss) {
        if (allowReconcile) {
            reconcileIfNeeded();
        }
        List<Entry> entries;
        synchronized (LOCK) {
            entries = new ArrayList<>(PROCESSES.values());
        }
        Map<String, State> result = new LinkedHashMap<>();
        long sampleTime = includeRss ? SystemClock.elapsedRealtime() : 0L;
        for (Entry entry : entries) {
            if (entry == null || entry.pid <= 0 || entry.uid <= 0 || entry.packageName == null
                    || isIsolatedUid(entry.uid)) {
                continue;
            }
            if (entry.startTime != ProcessIdentity.UNKNOWN
                    && !ProcessIdentity.matches(entry.pid, entry.startTime)) {
                continue;
            }
            String key = entry.packageName + ":" + entry.userId;
            State state = result.computeIfAbsent(key, ignored -> new State(entry));
            state.processCount++;
            if (entry.frozen) {
                state.frozenCount++;
                state.frozenMethod = mergeFrozenMethod(state.frozenMethod, entry.frozenMethod);
            }
            if (includeRss) {
                state.rssKb += entry.startTime == ProcessIdentity.UNKNOWN
                        ? readRssKb(entry.pid)
                        : entry.rss.read(entry.pid, sampleTime, SystemMonitorSnapshot::readRssKb);
            }
        }
        return new ArrayList<>(result.values());
    }

    private static void reconcileIfNeeded() {
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (now - lastReconcileAt < RECONCILE_INTERVAL_MS) {
                return;
            }
            lastReconcileAt = now;
        }
        reconcileNow();
    }

    private static volatile boolean reconcileFailureLogged;

    private static void reconcileNow() {
        Map<Integer, Entry> fresh = new LinkedHashMap<>();
        Map<Integer, Entry> previous;
        long generation;
        synchronized (LOCK) {
            generation = removalGeneration;
            previous = new LinkedHashMap<>(PROCESSES);
        }
        Object pids = ActivityManagerService.getPidsSelfLocked();
        if (pids == null) {
            // No pid map means the field moved again. Clearing here would empty the published
            // counts; leave the last known state instead and say why once.
            logReconcileFailure("mPidsSelfLocked 不可用");
            return;
        }
        try {
            List<Object> records;
            synchronized (pids) {
                int size = (int) XposedHelpers.callMethod(pids, "size");
                records = new ArrayList<>(size);
                for (int index = 0; index < size; index++)
                    records.add(recordAt(pids, index));
            }
            for (Object raw : records) {
                int pid = ProcessPidField.read(raw);
                if (pid <= 0) continue;
                int uid = XposedHelpers.getIntField(raw, "uid");
                ApplicationInfo info = (ApplicationInfo) XposedHelpers.getObjectField(raw, "info");
                if (info == null || info.packageName == null || isIsolatedUid(uid)) continue;
                Entry before = previous.get(pid);
                boolean frozen = before != null && before.matches(raw, info) && before.frozen;
                Entry entry = Entry.fromRaw(raw, info, pid, uid, frozen, frozen ? before.frozenMethod : "", before);
                if (ProcessPidField.read(raw) == pid)
                    fresh.put(pid, entry);
            }
        } catch (Throwable throwable) {
            logReconcileFailure(throwable.getClass().getSimpleName() + ": " + throwable.getMessage());
            return;
        }
        // AMS's pid map can still hold an entry whose process is gone (observed on this device:
        // the map reports two wechat/via processes while /proc has one). A live process always has
        // a /proc directory, so drop anything without one before it reaches the published counts.
        int ghosts = 0;
        for (java.util.Iterator<Map.Entry<Integer, Entry>> iterator = fresh.entrySet().iterator();
             iterator.hasNext(); ) {
            Map.Entry<Integer, Entry> item = iterator.next();
            if (!new java.io.File("/proc/" + item.getKey()).exists()) {
                iterator.remove();
                ghosts++;
            }
        }
        MonitorCgroupState kernel = new MonitorCgroupState(RWUtils::readFirstLine);
        int staleFrozen = 0;
        for (Map.Entry<Integer, Entry> item : fresh.entrySet()) {
            Entry entry = item.getValue();
            Boolean effective = kernel.frozen(entry.uid, entry.pid);
            boolean observedOnly = MonitorFrozenTag.KERNEL.equals(entry.frozenMethod);
            if (Boolean.TRUE.equals(effective)) {
                if (!entry.frozen)
                    item.setValue(entry.withFreeze(true, MonitorFrozenTag.KERNEL));
            } else if (entry.frozen && observedOnly) {
                if (Boolean.FALSE.equals(effective))
                    item.setValue(entry.withFreeze(false, ""));
            } else if (entry.frozen && (Boolean.FALSE.equals(effective)
                    || !"V2".equals(entry.frozenMethod))
                    && !FrozenRW.isActuallyFrozen(entry.uid, entry.pid)) {
                item.setValue(entry.withFreeze(false, ""));
                staleFrozen++;
            }
        }
        synchronized (LOCK) {
            // Process events received during the kernel reads take precedence over this snapshot.
            previous.forEach((pid, before) -> {
                if (!fresh.containsKey(pid))
                    PROCESSES.remove(pid, before);
            });
            fresh.forEach((pid, entry) -> {
                Entry before = previous.get(pid);
                if (before == null) {
                    if (removalGeneration == generation) PROCESSES.putIfAbsent(pid, entry);
                } else
                    PROCESSES.replace(pid, before, entry);
            });
        }
        if (staleFrozen > 0) {
            CFreezerService.clearStaleFrozenLedger();
        }
        logReconcileResult(fresh.size(), ghosts);
    }

    private static volatile long lastReconcileLogAt;

    private static void logReconcileResult(int kept, int ghosts) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastReconcileLogAt < 60_000L) {
            return;
        }
        lastReconcileLogAt = now;
        StringBuilder samples = new StringBuilder();
        for (Map.Entry<String, int[]> sample : sampleCounts().entrySet()) {
            samples.append(' ').append(sample.getKey()).append('=')
                    .append(sample.getValue()[0]).append('/').append(sample.getValue()[1]);
        }
        nep.timeline.cfreezer.hook.log.Log.i("进程快照对账 -> 保留=" + kept + " 丢弃=" + ghosts + samples);
    }

    /** Per-package counts of the published map, for the once-a-minute reconciliation line. */
    private static Map<String, int[]> sampleCounts() {
        Map<String, int[]> counts = new LinkedHashMap<>();
        synchronized (LOCK) {
            for (Entry entry : PROCESSES.values()) {
                if (entry == null || entry.packageName == null || isIsolatedUid(entry.uid)) {
                    continue;
                }
                if (!"mark.via".equals(entry.packageName) && !"com.coolapk.market".equals(entry.packageName)) {
                    continue;
                }
                int[] counter = counts.computeIfAbsent(entry.packageName, ignored -> new int[2]);
                counter[0]++;
                if (entry.frozen) {
                    counter[1]++;
                }
            }
        }
        return counts;
    }

    /**
     * One entry of the pid map, whichever container shape this release uses.
     *
     * <p>Older builds stored a {@code SparseArray} ({@code valueAt}); Android 14's
     * {@code PidsSelfLocked} exposes {@code get(int)} instead, so both are tried.
     */
    private static Object recordAt(Object pids, int index) {
        try {
            return XposedHelpers.callMethod(pids, "valueAt", index);
        } catch (Throwable ignored) {
        }
        try {
            Object key = XposedHelpers.callMethod(pids, "keyAt", index);
            return XposedHelpers.callMethod(pids, "get", key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void logReconcileFailure(String detail) {
        if (reconcileFailureLogged) {
            return;
        }
        reconcileFailureLogged = true;
        nep.timeline.cfreezer.hook.log.Log.w("进程快照对账失败 -> " + detail);
    }

    private static long readRssKb(int pid) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("VmRSS:")) {
                    String[] values = line.trim().split("\\s+");
                    return values.length > 1 ? Long.parseLong(values[1]) : 0L;
                }
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    /** One process instance owns the sample. Failed reads remain eligible for the next snapshot. */
    static final class RssSample {
        private long sampledAt;
        private long valueKb;

        synchronized long read(int pid, long now, IntToLongFunction reader) {
            if (valueKb > 0L && now - sampledAt < RSS_SAMPLE_TTL_MS) {
                return valueKb;
            }
            long sample = reader.applyAsLong(pid);
            if (sample > 0L) {
                valueKb = sample;
                sampledAt = now;
            }
            return sample;
        }
    }

    static String mergeFrozenMethod(String current, String incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return current == null ? "" : current;
        }
        if (current == null || current.isEmpty()) {
            return incoming;
        }
        return current.equals(incoming) ? current : "MIXED";
    }

    private static final class Entry {
        final int pid;
        final int uid;
        final int userId;
        final String packageName;
        final boolean frozen;
        final String frozenMethod;
        final int processIdentity;
        /** /proc/<pid>/stat starttime: the instance, so a recycled pid is never mistaken for it. */
        final long startTime;
        final RssSample rss;

        Entry(int pid, int uid, int userId, String packageName, boolean frozen, String frozenMethod,
              int processIdentity, long startTime, Entry previous) {
            this.pid = pid;
            this.uid = uid;
            this.userId = userId;
            this.packageName = packageName;
            this.frozen = frozen;
            this.frozenMethod = frozenMethod == null ? "" : frozenMethod;
            this.processIdentity = processIdentity;
            this.startTime = startTime;
            rss = previous != null && startTime != ProcessIdentity.UNKNOWN
                    && startTime == previous.startTime && pid == previous.pid && uid == previous.uid
                    && userId == previous.userId && processIdentity == previous.processIdentity
                    && java.util.Objects.equals(packageName, previous.packageName)
                    ? previous.rss : new RssSample();
        }

        static Entry from(ProcessRecord process, Entry previous) {
            return new Entry(
                    process.getPid(),
                    process.getRunningUid(),
                    process.getUserId(),
                    process.getPackageName(),
                    process.isFrozen(),
                    process.getFrozenMethod() == null ? "" : process.getFrozenMethod().name(),
                    System.identityHashCode(process.getInstance()),
                    process.getStartTime(),
                    previous
            );
        }

        static Entry fromRaw(Object raw, ApplicationInfo info, int pid, int uid,
                             boolean frozen, String frozenMethod, Entry previous) {
            return new Entry(
                    pid,
                    uid,
                    XposedHelpers.getIntField(raw, "userId"),
                    info.packageName,
                    frozen,
                    frozenMethod,
                    System.identityHashCode(raw),
                    ProcessIdentity.startTime(pid),
                    previous
            );
        }

        Entry withFreeze(boolean frozen, String method) {
            return new Entry(pid, uid, userId, packageName, frozen, method, processIdentity, startTime, this);
        }

        boolean matches(Object raw, ApplicationInfo info) {
            return raw != null
                    && info != null
                    && uid == XposedHelpers.getIntField(raw, "uid")
                    && userId == XposedHelpers.getIntField(raw, "userId")
                    && packageName.equals(info.packageName)
                    && processIdentity == System.identityHashCode(raw);
        }
    }

    private static final class State {
        final String packageName;
        final int userId;
        final int uid;
        int processCount;
        int frozenCount;
        long rssKb;
        String frozenMethod = "";

        State(Entry entry) {
            packageName = entry.packageName;
            userId = entry.userId;
            uid = entry.uid;
        }
    }
}
