package nep.timeline.cfreezer.hook.hooks.android.oom;

import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.hooks.android.oom.OomLogFormatter.MaxAdjResult;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.services.ProcessService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.OomPriorityPolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.ScreenOffForegroundPolicy;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.shared.util.HardProtectionPolicy;

/**
 * Re-applies an explicitly configured LMKD adj after Android has completed its own calculation.
 * This hook is intentionally best-effort: missing OEM/version internals are ignored.
 */
public final class OomAdjustmentHook {
    private static final String[] OOM_ADJUSTER_CLASSES = {
            "com.android.server.am.OomAdjuster",
            "com.android.server.am.psc.OomAdjuster",
            "com.android.server.am.psc.OomAdjusterImpl"
    };
    private static final String[] PROCESS_RECORD_FIELDS = {"mApp", "app", "mProcessRecord", "processRecord"};
    private static final int LMK_PROCPRIO = 1;
    private static final long LMKD_APPLY_SETTLE_DELAY_MS = 250L;
    private static final long LMKD_REAPPLY_MIN_INTERVAL_MS = 5_000L;
    private static final Map<ProcessKey, OomLogResult> LAST_APPLIED_ADJ = new ConcurrentHashMap<>();
    private static final Map<ProcessKey, String> LAST_FAILED_RESULT = new ConcurrentHashMap<>();
    private static final Map<ProcessKey, MaxAdjAccessor.Access> ACTIVE_MAX_ADJ_OVERRIDES = new ConcurrentHashMap<>();
    private static final Map<ProcessKey, MaxAdjResult> MAX_ADJ_RESULTS = new ConcurrentHashMap<>();
    private static final Map<ProcessKey, Integer> ACTIVE_OOM_TARGETS = new ConcurrentHashMap<>();
    private static final Map<ProcessKey, Long> LAST_LMKD_REAPPLY_AT = new ConcurrentHashMap<>();

    private record ProcessKey(int runningUid, int pid) {}

    private record OomLogResult(int requestedAdj, int observedAdj, MaxAdjResult maxAdj) {}
    private static final Map<String, Field> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> MISSING_FIELDS = ConcurrentHashMap.newKeySet();
    private static final Handler OOM_HANDLER = Handlers.makeHandlerBackground("OomAdj");
    private static volatile Class<?> processListClass;
    private static volatile Method writeLmkdMethod;
    private static volatile boolean writeLmkdResolved;

    private final ClassLoader classLoader;

    public OomAdjustmentHook(ClassLoader classLoader) {
        this.classLoader = classLoader;
        install();
    }

    private void install() {
        processListClass = XposedHelpers.findClassIfExists("com.android.server.am.ProcessList", classLoader);
        boolean installed = false;
        for (String className : OOM_ADJUSTER_CLASSES) {
            Class<?> target = XposedHelpers.findClassIfExists(className, classLoader);
            if (target == null) {
                continue;
            }
            for (Method method : target.getDeclaredMethods()) {
                if (!"applyOomAdjLSP".equals(method.getName())) {
                    continue;
                }
                XposedBridge.hookMethod(method, new ApplyOomAdjHook());
                installed = true;
            }
        }
        if (installed) {
            Log.i("OOM优先级Hook已安装");
        } else {
            Log.i("OOM优先级Hook不可用，使用LMKD降级");
        }
    }

    private static final class ApplyOomAdjHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                if (!GlobalConfigs.shouldComputeOom() || ACTIVE_OOM_TARGETS.isEmpty()) {
                    return;
                }
                reapplyActiveMaxAdjOverride(param.args);
            } catch (Throwable ignored) {
                // OOM is a system-server hot path. Missing OEM internals must remain a no-op.
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                if (!FrozenUidIndex.isEmpty()) {
                    long started = nep.timeline.cfreezer.hook.utils.HookLatencyWatchdog.begin();
                    try {
                        thawIfPromotedToTop(param.args);
                    } finally {
                        nep.timeline.cfreezer.hook.utils.HookLatencyWatchdog.end("OomAdjHook", started);
                    }
                }
                if (!GlobalConfigs.shouldComputeOom() || ACTIVE_OOM_TARGETS.isEmpty()) {
                    return;
                }
                reapplyActiveLmkdAdj(param.args);
            } catch (Throwable ignored) {
                // OOM is a system-server hot path. Missing OEM internals must remain a no-op.
            }
        }
    }

    /**
     * The OOM adjuster is the one place that runs for every procstate change, including the ones no
     * activity event reports: a task brought forward from recents, a cold-start attach, a
     * notification launch. When it promotes an application we hold frozen, ask the freezer queue to
     * thaw it; nothing here touches a cgroup or allocates.
     */
    private static void thawIfPromotedToTop(Object[] args) {
        if (!ScreenOffForegroundPolicy.isScreenOn()) {
            return;
        }
        Object systemProcessRecord = findSystemProcessRecord(args);
        if (systemProcessRecord == null) {
            return;
        }
        Object uidValue = readField(systemProcessRecord, "uid");
        if (!(uidValue instanceof Integer uid) || uid <= 0 || !FrozenUidIndex.contains(uid)) {
            return;
        }
        Object state = readFirstField(systemProcessRecord, new String[]{"mState", "state"});
        Object adjValue = state == null ? null : readField(state, "mCurAdj");
        if (!(adjValue instanceof Integer adj) || adj != 0) {
            return;
        }
        CFreezerHandler.sendTopAdjThawMessage(uid);
    }

    private static void applyConfiguredAdj(Object[] args) {
        Object systemProcessRecord = findSystemProcessRecord(args);
        if (systemProcessRecord == null) {
            return;
        }

        ProcessRecord trackedProcess = findTrackedProcess(systemProcessRecord);
        if (trackedProcess == null) {
            return;
        }
        applyConfiguredAdj(trackedProcess);
    }

    private static void applyMaxAdjOverride(Object[] args) {
        Object systemProcessRecord = findSystemProcessRecord(args);
        if (systemProcessRecord == null) {
            return;
        }
        ProcessRecord trackedProcess = findTrackedProcess(systemProcessRecord);
        if (trackedProcess != null) {
            applyMaxAdjOverride(systemProcessRecord, trackedProcess);
        }
    }

    /**
     * Freezing changes cgroup state without causing AMS to recalculate OOM. Apply the configured
     * LMKD priority once the freeze has been verified, on a dedicated background handler.
     */
    public static void applyForFrozenAppAsync(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        OOM_HANDLER.post(() -> {
            if (!appRecord.isFrozen()) {
                return;
            }
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord != null && !processRecord.isDeathProcess()) {
                    applyMaxAdjOverride(processRecord.getInstance(), processRecord);
                    applyConfiguredAdj(processRecord);
                }
            }
        });
    }

    public static void revokeForAppAsync(AppRecord appRecord) {
        if (appRecord == null) {
            return;
        }
        OOM_HANDLER.post(() -> {
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                restoreMaxAdj(processRecord);
            }
        });
    }

    public static void revokeForProcessAsync(ProcessRecord processRecord) {
        if (processRecord != null) {
            ProcessKey key = new ProcessKey(processRecord.getRunningUid(), processRecord.getLastKnownPid());
            OOM_HANDLER.post(() -> {
                restoreMaxAdj(key);
                LAST_APPLIED_ADJ.remove(key);
                LAST_FAILED_RESULT.remove(key);
            });
        }
    }

    private static void applyConfiguredAdj(ProcessRecord trackedProcess) {
        if (trackedProcess == null) {
            return;
        }
        AppRecord appRecord = trackedProcess.getAppRecord();
        if (appRecord == null) {
            return;
        }

        ApplicationInfo applicationInfo = appRecord.getApplicationInfo();
        boolean systemApplication = PKGUtils.isSystemApp(applicationInfo);
        boolean exempt = CFreezerService.shouldKeepThawedByPolicy(appRecord);
        int requestedAdj = AppConfigs.backgroundOomAdj(appRecord.getPackageName(), appRecord.getUserId());
        if (!isEligibleForOom(appRecord, systemApplication, exempt, requestedAdj)) {
            restoreMaxAdj(trackedProcess);
            return;
        }

        ProcessKey key = processKey(trackedProcess);
        if (!isPidOwnedByUid(key.pid(), key.runningUid())) {
            restoreMaxAdj(trackedProcess);
            return;
        }
        ACTIVE_OOM_TARGETS.put(key, requestedAdj);
        if (!writeLmkd(key.pid(), key.runningUid(), requestedAdj)) {
            logFailureHuman(appRecord, key, requestedAdj, "LMKD写入失败");
            return;
        }

        // LMKD processes the socket message asynchronously. Reading immediately reports the
        // previous adj on some builds, so verify exactly once after it has settled.
        OOM_HANDLER.postDelayed(
                () -> verifyAppliedAdj(trackedProcess, appRecord, key, requestedAdj),
                LMKD_APPLY_SETTLE_DELAY_MS
        );
    }

    private static void applyMaxAdjOverride(Object systemProcessRecord, ProcessRecord trackedProcess) {
        if (trackedProcess == null) {
            return;
        }
        AppRecord appRecord = trackedProcess.getAppRecord();
        if (appRecord == null) {
            restoreMaxAdj(trackedProcess);
            return;
        }
        ApplicationInfo applicationInfo = appRecord.getApplicationInfo();
        boolean systemApplication = PKGUtils.isSystemApp(applicationInfo);
        boolean exempt = CFreezerService.shouldKeepThawedByPolicy(appRecord);
        int requestedAdj = AppConfigs.backgroundOomAdj(appRecord.getPackageName(), appRecord.getUserId());
        if (!isEligibleForOom(appRecord, systemApplication, exempt, requestedAdj)) {
            restoreMaxAdj(trackedProcess);
            return;
        }

        ProcessKey key = processKey(trackedProcess);
        ACTIVE_OOM_TARGETS.put(key, requestedAdj);
        MaxAdjAccessor.Access access = ACTIVE_MAX_ADJ_OVERRIDES.get(key);
        if (access == null) {
            access = MaxAdjAccessor.resolve(systemProcessRecord);
            if (!access.isAvailable()) {
                MAX_ADJ_RESULTS.put(key, MaxAdjResult.FIELD_UNAVAILABLE);
                return;
            }
            MaxAdjAccessor.Access existing = ACTIVE_MAX_ADJ_OVERRIDES.putIfAbsent(key, access);
            if (existing != null) {
                access = existing;
            }
        }
        if (access.apply(requestedAdj)) {
            MAX_ADJ_RESULTS.put(key, MaxAdjResult.WRITTEN);
        } else if (ACTIVE_MAX_ADJ_OVERRIDES.remove(key, access)) {
            MAX_ADJ_RESULTS.put(key, MaxAdjResult.WRITE_FAILED);
        }
    }

    private static boolean isEligibleForOom(
            AppRecord appRecord,
            boolean systemApplication,
            boolean exempt,
            int requestedAdj
    ) {
        return GlobalConfigs.shouldComputeOom()
                && OomPriorityPolicy.isEligible(
                systemApplication,
                appRecord.isFrozen(),
                exempt,
                HardProtectionPolicy.isHardProtectedPackage(appRecord.getPackageName()),
                requestedAdj
        );
    }

    private static void restoreMaxAdj(ProcessRecord processRecord) {
        if (processRecord != null) {
            restoreMaxAdj(processKey(processRecord));
        }
    }

    private static void restoreMaxAdj(ProcessKey key) {
        ACTIVE_OOM_TARGETS.remove(key);
        MAX_ADJ_RESULTS.remove(key);
        LAST_LMKD_REAPPLY_AT.remove(key);
        MaxAdjAccessor.Access access = ACTIVE_MAX_ADJ_OVERRIDES.remove(key);
        if (access != null) {
            access.restore();
        }
    }

    /**
     * applyOomAdjLSP is called for every system process on application switches. The heavy
     * eligibility lookup is performed only when a process becomes frozen. Here we touch only
     * already registered frozen targets and never do procfs reads or policy resolution.
     */
    private static void reapplyActiveMaxAdjOverride(Object[] args) {
        ProcessRecord processRecord = findTrackedProcess(findSystemProcessRecord(args));
        if (processRecord == null) {
            return;
        }
        ProcessKey key = processKey(processRecord);
        Integer requestedAdj = ACTIVE_OOM_TARGETS.get(key);
        if (requestedAdj == null) {
            return;
        }
        if (!processRecord.getAppRecord().isFrozen() || !OomPriorityPolicy.isValidAdj(requestedAdj)) {
            restoreMaxAdj(processRecord);
            return;
        }
        MaxAdjAccessor.Access access = ACTIVE_MAX_ADJ_OVERRIDES.get(key);
        if (access == null) {
            return;
        }
        if (access.apply(requestedAdj)) {
            MAX_ADJ_RESULTS.put(key, MaxAdjResult.WRITTEN);
        } else if (ACTIVE_MAX_ADJ_OVERRIDES.remove(key, access)) {
            MAX_ADJ_RESULTS.put(key, MaxAdjResult.WRITE_FAILED);
        }
    }

    private static void reapplyActiveLmkdAdj(Object[] args) {
        ProcessRecord processRecord = findTrackedProcess(findSystemProcessRecord(args));
        if (processRecord == null) {
            return;
        }
        ProcessKey key = processKey(processRecord);
        Integer requestedAdj = ACTIVE_OOM_TARGETS.get(key);
        if (requestedAdj == null) {
            return;
        }
        if (!processRecord.getAppRecord().isFrozen() || !OomPriorityPolicy.isValidAdj(requestedAdj)) {
            restoreMaxAdj(processRecord);
            return;
        }
        long now = SystemClock.uptimeMillis();
        Long previous = LAST_LMKD_REAPPLY_AT.putIfAbsent(key, now);
        if (previous != null) {
            if (now - previous < LMKD_REAPPLY_MIN_INTERVAL_MS) {
                return;
            }
            LAST_LMKD_REAPPLY_AT.put(key, now);
        }
        writeLmkd(key.pid(), key.runningUid(), requestedAdj);
    }

    private static ProcessKey processKey(ProcessRecord processRecord) {
        return new ProcessKey(processRecord.getRunningUid(), processRecord.getPid());
    }

    private static boolean isPidOwnedByUid(int pid, int expectedUid) {
        if (pid <= 0 || expectedUid <= 0) {
            return false;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/status"))) {
            StringBuilder status = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("Uid:")) {
                    status.append(line).append('\n');
                    break;
                }
            }
            return ProcStatusUidParser.parseUid(status.toString()) == expectedUid;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void verifyAppliedAdj(ProcessRecord process, AppRecord appRecord, ProcessKey key, int requestedAdj) {
        if (process.getPid() != key.pid() || !Integer.valueOf(requestedAdj).equals(ACTIVE_OOM_TARGETS.get(key))
                || !isPidOwnedByUid(key.pid(), key.runningUid())) {
            return;
        }
        int observedAdj = readOomScoreAdj(key.pid());
        if (!OomPriorityPolicy.isObservedAdjSatisfied(requestedAdj, observedAdj)) {
            logFailureHuman(appRecord, key, requestedAdj, "校验失败 actual=" + observedAdj);
            return;
        }
        logAppliedHuman(appRecord, key, requestedAdj, observedAdj);
    }

    private static Object findSystemProcessRecord(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            Object resolved = unwrapProcessRecord(arg);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private static Object unwrapProcessRecord(Object candidate) {
        if (candidate == null) {
            return null;
        }
        if (hasField(candidate, "processName") && hasField(candidate, "uid")) {
            return candidate;
        }
        return readFirstField(candidate, PROCESS_RECORD_FIELDS);
    }

    private static ProcessRecord findTrackedProcess(Object systemProcessRecord) {
        Object name = readField(systemProcessRecord, "processName");
        Object uid = readField(systemProcessRecord, "uid");
        if (!(name instanceof String) || !(uid instanceof Integer)) {
            return null;
        }
        return ProcessService.getProcessRecord((String) name, (Integer) uid);
    }

    private static void logAppliedHuman(AppRecord appRecord, ProcessKey key, int requestedAdj, int observedAdj) {
        MaxAdjResult maxAdj = MAX_ADJ_RESULTS.getOrDefault(key, MaxAdjResult.UNRECORDED);
        var result = new OomLogResult(requestedAdj, observedAdj, maxAdj);
        LAST_FAILED_RESULT.remove(key);
        if (result.equals(LAST_APPLIED_ADJ.put(key, result))) {
            return;
        }
        Log.i(CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(),
                OomLogFormatter.applied(requestedAdj, maxAdj),
                "uid=" + key.runningUid() + " pid=" + key.pid() + " actual=" + observedAdj
        ));
    }

    private static void logFailureHuman(AppRecord appRecord, ProcessKey key, int requestedAdj, String detail) {
        MaxAdjResult maxAdj = MAX_ADJ_RESULTS.getOrDefault(key, MaxAdjResult.UNRECORDED);
        String signature = requestedAdj + ":" + maxAdj + ":" + detail;
        LAST_APPLIED_ADJ.remove(key);
        if (signature.equals(LAST_FAILED_RESULT.put(key, signature))) {
            return;
        }
        Log.w(CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(),
                "OOM保护失败",
                "档位=" + requestedAdj + " MaxAdj=" + maxAdj.label + " -> " + detail
                        + " uid=" + key.runningUid() + " pid=" + key.pid()
        ));
    }

    private static boolean writeLmkd(int pid, int uid, int adj) {
        Method method = resolveWriteLmkdMethod();
        if (method == null || pid <= 0 || uid <= 0) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.allocate(4 * 4);
        buffer.putInt(LMK_PROCPRIO);
        buffer.putInt(pid);
        buffer.putInt(uid);
        buffer.putInt(adj);
        try {
            Object result = method.invoke(null, buffer, null);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method resolveWriteLmkdMethod() {
        if (writeLmkdResolved) {
            return writeLmkdMethod;
        }
        synchronized (OomAdjustmentHook.class) {
            if (writeLmkdResolved) {
                return writeLmkdMethod;
            }
            Class<?> type = processListClass;
            if (type != null) {
                for (Method method : type.getDeclaredMethods()) {
                    Class<?>[] types = method.getParameterTypes();
                    if (!"writeLmkd".equals(method.getName()) || types.length != 2
                            || !ByteBuffer.class.isAssignableFrom(types[0])
                            || !ByteBuffer.class.isAssignableFrom(types[1])) {
                        continue;
                    }
                    method.setAccessible(true);
                    writeLmkdMethod = method;
                    break;
                }
            }
            writeLmkdResolved = true;
            return writeLmkdMethod;
        }
    }

    private static int readOomScoreAdj(int pid) {
        if (pid <= 0) {
            return -1;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/oom_score_adj"))) {
            String line = reader.readLine();
            return line == null ? -1 : Integer.parseInt(line.trim());
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean hasField(Object instance, String name) {
        return findField(instance.getClass(), name) != null;
    }

    private static Object readFirstField(Object instance, String[] names) {
        for (String name : names) {
            Object value = readField(instance, name);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Object readField(Object instance, String name) {
        if (instance == null) {
            return null;
        }
        Field field = findField(instance.getClass(), name);
        if (field == null) {
            return null;
        }
        try {
            return field.get(instance);
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String name) {
        String cacheKey = type.getName() + ':' + name;
        Field cached = FIELD_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        if (MISSING_FIELDS.contains(cacheKey)) {
            return null;
        }
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                FIELD_CACHE.put(cacheKey, field);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue through the superclass hierarchy.
            }
        }
        MISSING_FIELDS.add(cacheKey);
        return null;
    }

}
