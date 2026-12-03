package nep.timeline.cfreezer.hook.services;

import android.os.SystemClock;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CompactionRateLimiter;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.RWUtils;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.shared.util.MemoryCompactionPolicy;

/** Bounded post-freeze compaction and optional pre-freeze trim. No periodic scan is used. */
public final class PostFreezeMemoryMaintenance {
    private static final long PRE_FREEZE_SETTLE_DELAY_MS = 250L;
    private static final long PRE_FREEZE_TRIM_COOLDOWN_MS = 10 * 60 * 1000L;
    private static final long MIN_COMPACT_COOLDOWN_MS = 10 * 1000L;
    private static final long MAX_COMPACT_COOLDOWN_MS = 5 * 60 * 1000L;
    private static final long GLOBAL_COMPACT_INTERVAL_MS = 5 * 1000L;
    /**
     * A keepalive wake refreezes the application every few minutes. Nothing meaningful changes in
     * its heap between those cycles, so compacting on each one is work for no gain; this floor
     * keeps the mechanical path useful while cutting most of its repetitions.
     */
    private static final long MECHANICAL_COMPACT_COOLDOWN_MS = 10 * 60 * 1000L;
    private static final int TRIM_MEMORY_MODERATE = 60;
    private static final Map<Integer, Long> LAST_TRIM_AT = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> LAST_COMPACT_AT = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> LAST_MECHANICAL_COMPACT_UID_AT = new ConcurrentHashMap<>();
    private static final CompactionRateLimiter GLOBAL_COMPACTION_LIMITER =
            new CompactionRateLimiter(GLOBAL_COMPACT_INTERVAL_MS);
    private static final boolean PID_RECLAIM_AVAILABLE = new File("/proc/self/reclaim").isFile();

    private PostFreezeMemoryMaintenance() {
    }

    /** Requests a normal app-side trim before freezing and never forces a GC signal. */
    public static boolean requestPreFreezeTrim(AppRecord appRecord, boolean systemApplication, boolean mechanical) {
        if (!GlobalConfigs.shouldPreFreezeMemoryTrim() || appRecord == null || systemApplication
                || appRecord.protectedReason() != null) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        StringBuilder pids = new StringBuilder();
        for (ProcessRecord process : appRecord.getProcessRecords()) {
            if (process == null || process.isDeathProcess() || process.isFrozen()) {
                continue;
            }
            int pid = process.getPid();
            if (!shouldRun(LAST_TRIM_AT, pid, now, PRE_FREEZE_TRIM_COOLDOWN_MS)) {
                continue;
            }
            if (process.requestTrimMemory(TRIM_MEMORY_MODERATE)) {
                LAST_TRIM_AT.put(pid, now);
                if (pids.length() > 0) {
                    pids.append(' ');
                }
                pids.append(pid);
            }
        }
        if (pids.length() == 0) {
            return false;
        }
        logFreezeMaintenance(mechanical, CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(), "\u51bb\u7ed3\u524d\u5185\u5b58\u4fee\u526a", "pid=" + pids));
        return true;
    }

    public static long preFreezeSettleDelayMs() {
        return PRE_FREEZE_SETTLE_DELAY_MS;
    }

    public static boolean isPidReclaimAvailable() {
        return PID_RECLAIM_AVAILABLE;
    }

    public static String compactionBackend() {
        String ams = SystemServerCompactionBackend.currentBackend();
        if (MemoryCompactionPolicy.isAvailable(ams)) {
            return ams;
        }
        return PID_RECLAIM_AVAILABLE
                ? MemoryCompactionPolicy.BACKEND_PROC
                : MemoryCompactionPolicy.BACKEND_NONE;
    }

    public static boolean isCompactionAvailable() {
        return MemoryCompactionPolicy.isAvailable(compactionBackend());
    }

    public static void scheduleCompaction(AppRecord appRecord, List<ProcessRecord> processes,
                                          boolean systemApplication, boolean mechanical) {
        GlobalSettings settings = nep.timeline.cfreezer.hook.GlobalVars.globalSettings;
        String backend = compactionBackend();
        if (!MemoryCompactionPolicy.isAvailable(backend) || appRecord == null || processes == null
                || systemApplication || settings == null || !settings.memoryCompact
                || settings.compactMode <= MemoryCompactionPolicy.MODE_DISABLED
                || appRecord.protectedReason() != null || PKGUtils.isSystemApp(appRecord.getApplicationInfo())) {
            return;
        }
        long delayMs = Math.max(0L, settings.compactDelay) * 1000L;
        long cooldownMs = compactCooldownMs(settings.compactThrottle);
        // Captured here, not read inside the delayed task: the mechanical window is shorter than
        // the compaction delay, so a later read would almost always say "not mechanical".
        long effectiveCooldownMs = mechanical
                ? Math.max(cooldownMs, MECHANICAL_COMPACT_COOLDOWN_MS)
                : cooldownMs;
        int mode = MemoryCompactionPolicy.effectiveMode(backend, settings.compactMode);
        int generation = appRecord.freezeGeneration();
        for (ProcessRecord process : processes) {
            if (process == null || process.isDeathProcess()) {
                continue;
            }
            Handlers.config.postDelayed(
                    () -> {
                        if (appRecord.freezeGeneration() == generation)
                            compactIfStillEligible(appRecord, process, backend, mode, effectiveCooldownMs, mechanical);
                    },
                    delayMs
            );
        }
    }

    /**
     * Bounded sweep over ledger-frozen processes, requested by the memory-management threshold.
     * The freeze path compacts once per freeze; this pass catches pressure that builds later
     * while an application stays frozen. Only verified-frozen PIDs are eligible -- active
     * applications are never touched -- and both the per-PID cooldown and the global limiter
     * apply, so repeated sweeps cannot become a busy loop.
     *
     * @return the number of processes the backend actually compacted
     */
    public static int reclaimFrozenProcesses() {
        GlobalSettings settings = nep.timeline.cfreezer.hook.GlobalVars.globalSettings;
        String backend = compactionBackend();
        if (!MemoryCompactionPolicy.isAvailable(backend) || settings == null || !settings.memoryCompact
                || settings.compactMode <= MemoryCompactionPolicy.MODE_DISABLED) {
            Log.i("\u5185\u5b58\u56de\u6536\u8df3\u8fc7: \u540e\u7aef\u4e0d\u53ef\u7528\u6216\u538b\u7f29\u5df2\u5173\u95ed");
            return 0;
        }
        long cooldownMs = compactCooldownMs(settings.compactThrottle);
        int mode = MemoryCompactionPolicy.effectiveMode(backend, settings.compactMode);
        int reclaimed = 0;
        for (AppRecord appRecord : AppService.getCachedRecords()) {
            if (appRecord == null || appRecord.protectedReason() != null
                    || PKGUtils.isSystemApp(appRecord.getApplicationInfo())) {
                continue;
            }
            for (ProcessRecord process : appRecord.getProcessRecords()) {
                if (process == null || process.isDeathProcess() || !process.isFrozen()) {
                    continue;
                }
                if (!FrozenRW.isActuallyFrozen(process.getRunningUid(), process.getPid())) {
                    continue;
                }
                boolean mechanical = appRecord.isMechanicalWake()
                        || appRecord.recoveryHold().isRepeatedFrameworkWake(SystemClock.uptimeMillis());
                long effectiveCooldown = mechanical ? Math.max(cooldownMs, MECHANICAL_COMPACT_COOLDOWN_MS) : cooldownMs;
                if (compactIfStillEligible(appRecord, process, backend, mode, effectiveCooldown, mechanical)) {
                    reclaimed++;
                }
            }
        }
        if (reclaimed > 0) {
            Log.i("\u5185\u5b58\u56de\u6536\u5b8c\u6210: \u538b\u7f29 " + reclaimed + " \u4e2a\u8fdb\u7a0b backend=" + backend);
        } else {
            // The check runs on a timer whenever the threshold asks for it; an empty sweep is the
            // common case and says nothing worth an information-level line.
            Log.d("\u5185\u5b58\u56de\u6536\u5b8c\u6210: \u6ca1\u6709\u53ef\u538b\u7f29\u8fdb\u7a0b backend=" + backend);
        }
        return reclaimed;
    }

    private static boolean compactIfStillEligible(AppRecord appRecord, ProcessRecord process, String backend,
                                                int mode, long cooldownMs, boolean mechanical) {
        if (appRecord == null || process == null || process.isDeathProcess()
                || appRecord.protectedReason() != null || !process.isFrozen()
                || !FrozenRW.isActuallyFrozen(process.getRunningUid(), process.getPid())) {
            return false;
        }
        int pid = process.getPid();
        int uid = process.getRunningUid();
        long now = SystemClock.elapsedRealtime();
        if (!shouldRun(LAST_COMPACT_AT, pid, now, cooldownMs)
                || (mechanical && !shouldRun(LAST_MECHANICAL_COMPACT_UID_AT, uid, now, cooldownMs))
                || !GLOBAL_COMPACTION_LIMITER.tryAcquire(now)) {
            return false;
        }
        boolean compacted = false;
        String actualBackend = backend;
        if (MemoryCompactionPolicy.BACKEND_AMS.equals(backend)) {
            compacted = SystemServerCompactionBackend.compact(process);
        }
        if (!compacted && PID_RECLAIM_AVAILABLE) {
            compacted = RWUtils.writeValue("/proc/" + pid + "/reclaim", reclaimName(mode), false);
            actualBackend = MemoryCompactionPolicy.BACKEND_PROC;
        }
        if (!compacted) {
            return false;
        }
        LAST_COMPACT_AT.put(pid, now);
        if (mechanical)
            LAST_MECHANICAL_COMPACT_UID_AT.put(uid, now);
        // The released amount was attempted via /proc/<pid>/status VmRSS deltas, but reads from
        // system_server return null on the test ROM (hidepid=invisible) and the platform's own
        // counters are global and cannot attribute a single compaction (2026-10-13). The log
        // therefore reports the verified action only.
        logFreezeMaintenance(mechanical, CFreezerLogFormatter.formatHumanLine(
                appRecord.getLogTarget(),
                "\u5185\u5b58\u538b\u7f29\u6210\u529f",
                "pid=" + pid + " backend=" + actualBackend + " mode=" + reclaimName(mode)
        ));
        return true;
    }

    private static void logFreezeMaintenance(boolean mechanical, String line) {
        if (mechanical) {
            Log.d(line);
        } else {
            Log.i(line);
        }
    }

    private static long compactCooldownMs(int seconds) {
        long configured = Math.max(10L, Math.min(300L, seconds <= 0 ? 30L : seconds));
        return Math.max(MIN_COMPACT_COOLDOWN_MS, Math.min(MAX_COMPACT_COOLDOWN_MS, configured * 1000L));
    }

    private static String reclaimName(int mode) {
        return switch (mode) {
            case MemoryCompactionPolicy.MODE_ANON -> "anon";
            case MemoryCompactionPolicy.MODE_FILE -> "file";
            default -> "all";
        };
    }

    private static boolean shouldRun(Map<Integer, Long> timestamps, int pid, long now, long cooldownMs) {
        if (pid <= 0) {
            return false;
        }
        Long previous = timestamps.get(pid);
        return previous == null || now - previous >= cooldownMs;
    }
}
