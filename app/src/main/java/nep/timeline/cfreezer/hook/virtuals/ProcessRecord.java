package nep.timeline.cfreezer.hook.virtuals;

import android.content.pm.ApplicationInfo;

import de.robv.android.xposed.XposedHelpers;
import lombok.AccessLevel;
import lombok.Getter;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.ForegroundServiceState;
import nep.timeline.cfreezer.hook.utils.OverlayUiState;
import nep.timeline.cfreezer.hook.utils.FreezeVerificationResult;
import nep.timeline.cfreezer.hook.utils.FrozenRW;
import nep.timeline.cfreezer.hook.utils.ProcessIdentity;
import nep.timeline.cfreezer.hook.utils.ProcessPidField;
import nep.timeline.cfreezer.hook.utils.ProcessThreadResolver;

@Getter
public class ProcessRecord {
    private final Object instance;
    private final int userId;
    private final int runningUid;
    private final ApplicationInfo applicationInfo;
    private final int uid;
    private final String packageName;
    private final String processName;
    /**
     * The pid this record was created with.
     *
     * <p>AMS zeroes {@code mPid} when a process dies, and the removal hook then runs with that zero
     * still in place. Anything that keys off the pid (the monitor snapshot, for one) then removes
     * nothing and leaves a phantom process behind — the application list showed "N 个进程 N-1 个
     * 已冻结" for applications whose every live process was frozen.
     */
    private volatile int lastKnownPid;
    /** Cached instance identity; {@link ProcessIdentity#UNKNOWN} means "not captured yet". */
    private volatile int capturedPid;
    private volatile long startTime = ProcessIdentity.UNKNOWN;
    @Getter(AccessLevel.NONE)
    private AppRecord appRecord;
    private volatile boolean frozen;
    private final java.util.concurrent.atomic.AtomicInteger lastWakeGeneration =
            new java.util.concurrent.atomic.AtomicInteger(-1);

    public boolean claimFrameworkWake(int generation) {
        return lastWakeGeneration.getAndSet(generation) != generation;
    }
    private volatile FrozenRW.Method frozenMethod;
    private volatile String frozenPath;

    public ProcessRecord(Object instance) {
        this.instance = instance;
        this.userId = XposedHelpers.getIntField(instance, "userId");
        this.runningUid = XposedHelpers.getIntField(instance, "uid");
        this.applicationInfo = (ApplicationInfo) XposedHelpers.getObjectField(instance, "info");
        this.uid = applicationInfo.uid;
        this.packageName = applicationInfo.packageName;
        this.processName = (String) XposedHelpers.getObjectField(instance, "processName");
        this.lastKnownPid = ProcessPidField.read(instance);
        this.appRecord = AppService.get(packageName, userId, applicationInfo);
    }

    public int getPid() {
        int pid = ProcessPidField.read(instance);
        if (pid > 0) lastKnownPid = pid;
        return pid;
    }

    /** The live pid, or the one this record was created with once AMS has zeroed it. */
    public int getLastKnownPid() {
        int pid = getPid();
        return pid > 0 ? pid : lastKnownPid;
    }

    /**
     * Instance identity of this pid: {@code /proc/<pid>/stat} starttime, captured on first use.
     *
     * <p>Tells "the process this record describes" apart from "another process that recycled the
     * pid", which is the difference between freezing the right application and freezing a stranger.
     */
    public long getStartTime() {
        long known = startTime;
        if (known == ProcessIdentity.UNKNOWN) {
            int pid = getPid();
            known = ProcessIdentity.startTime(pid);
            if (known == ProcessIdentity.UNKNOWN || getPid() != pid
                    || !nep.timeline.cfreezer.hook.services.ProcessService.ownsPid(instance, pid))
                return ProcessIdentity.UNKNOWN;
            capturedPid = pid;
            startTime = known;
        }
        return capturedPid == getPid() ? known : ProcessIdentity.UNKNOWN;
    }

    public int recordedPid() { return capturedPid; }

    /** Never sample a recycled PID to supply an identity for a delayed teardown. */
    public long recordedStartTime() {
        return startTime;
    }

    public Object getSystemInstance() {
        return instance;
    }

    public boolean isDeathProcess() {
        return getPid() <= 0;
    }

    public AppRecord getAppRecord() {
        if (appRecord == null)
            appRecord = AppService.get(packageName, userId, applicationInfo);
        return appRecord;
    }

    public Boolean foregroundServiceState() {
        return ForegroundServiceState.probe(instance);
    }

    public boolean hasForegroundServices() {
        return ForegroundServiceState.hasForegroundServices(instance);
    }

    public boolean hasOverlayUi() {
        return OverlayUiState.hasOverlayUi(instance);
    }

    /** Requests a normal app-side trim before freezing. Callers must never invoke this on a frozen process. */
    public boolean requestTrimMemory(int level) {
        if (isDeathProcess() || isFrozen()) {
            return false;
        }
        // The thread field was renamed across platform versions (thread -> mThread on Android 12,
        // with mOnewayThread added on Android 14). Reading the legacy name directly made every
        // trim a silent no-op on the test device; walk the rename-aware candidates instead.
        for (Object thread : ProcessThreadResolver.resolveCandidates(instance)) {
            try {
                XposedHelpers.callMethod(thread, "scheduleTrimMemory", level);
                return true;
            } catch (Throwable ignored) {
                // Try the next candidate field.
            }
        }
        return false;
    }

    public void markFrozen(FreezeVerificationResult result) {
        if (result == null || !result.verified()) {
            setFrozen(false);
            return;
        }
        frozenMethod = result.method();
        frozenPath = result.path();
        frozen = true;
    }

    public void setFrozen(boolean frozen) {
        this.frozen = frozen;
        if (!frozen) {
            frozenMethod = null;
            frozenPath = null;
        }
    }

    /**
     * Records a freeze observed by verification rather than performed by us.
     *
     * <p>Reconciliation reads the real cgroup state and cannot know which write produced it, so it
     * has no {@link FreezeVerificationResult} to pass to {@link #markFrozen}. Using
     * {@link #setFrozen(boolean)} there would set the flag but leave the method empty, and the UI
     * renders its freeze tag from the method: an application that was frozen by uid-scoped V2,
     * externally thawed and then re-verified came back as "frozen with no tag". Reusing the method
     * recorded before the thaw keeps the verification truthful -- the cgroup holding the process is
     * the one that method writes -- instead of inventing a method that was never applied.
     */
    public void reconcileFrozenState(boolean frozen, FrozenRW.Method verifiedMethod, String verifiedPath) {
        if (!frozen) {
            setFrozen(false);
            return;
        }
        if (verifiedMethod != null) {
            frozenMethod = verifiedMethod;
        }
        if (verifiedPath != null) {
            frozenPath = verifiedPath;
        }
        this.frozen = true;
    }
}
