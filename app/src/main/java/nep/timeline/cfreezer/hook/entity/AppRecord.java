package nep.timeline.cfreezer.hook.entity;

import android.content.pm.ApplicationInfo;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import lombok.Data;
import nep.timeline.cfreezer.hook.CommonConstants;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.utils.InputMethodData;
import nep.timeline.cfreezer.hook.utils.LaunchFreezeGuard;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.SpecialServicePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.shared.util.HardProtectionPolicy;

@Data
public class AppRecord {
    /**
     * How long a mechanical wake may cover its refreeze. Long enough for the 4–6 s hold plus a queued
     * retry, short enough that a genuinely user-triggered freeze a minute later is counted again.
     */
    private static final long MECHANICAL_WAKE_WINDOW_MS = 90_000L;
    private final String packageName;
    private final int userId;
    private final int uid;
    private final ApplicationInfo applicationInfo;
    private volatile AppState appState;
    private volatile boolean frozen;
    private transient volatile Object freezeMethodChange;
    @lombok.ToString.Exclude
    private transient volatile UnfreezeTicket.ConfirmedThaw lastJobRelatedThaw;
    /**
     * Deadline of the current mechanical wake window. A packet or keepalive wake thaws the app so a
     * frozen connection survives; the refreeze that closes that window must not be counted as
     * activity, or one idle IM session produces hundreds of freeze/thaw pairs in the counters.
     *
     * <p>Expressed as a deadline rather than a flag because the freeze path is entered from many
     * hooks: an attempt that returns early (visible app, exemption) used to consume the flag and the
     * real refreeze seconds later was then counted as user-visible activity.
     */
    private volatile long mechanicalWakeUntilMs;
    private final nep.timeline.cfreezer.hook.utils.RecoveryHold recoveryHold =
            new nep.timeline.cfreezer.hook.utils.RecoveryHold();

    public nep.timeline.cfreezer.hook.utils.RecoveryHold recoveryHold() {
        return recoveryHold;
    }
    private volatile String logTarget;
    private String lastExemptionReason;
    private int repeatedExemptions;
    private volatile boolean waitingForServiceCompletion;

    public boolean isWaitingForServiceCompletion() {
        return waitingForServiceCompletion;
    }

    public void setWaitingForServiceCompletion(boolean waiting) {
        waitingForServiceCompletion = waiting;
    }

    /** Freeze decisions for the same UID run on one queue. */
    public int changeExemptionReason(String reason) {
        if (java.util.Objects.equals(reason, lastExemptionReason)) {
            if (reason != null)
                repeatedExemptions++;
            return -1;
        }
        int repeats = repeatedExemptions;
        lastExemptionReason = reason;
        repeatedExemptions = 0;
        return repeats;
    }
    private final java.util.concurrent.atomic.AtomicLong lastWakeObservationAt = new java.util.concurrent.atomic.AtomicLong(-1L);
    private final java.util.concurrent.atomic.AtomicLong lastWakeDeferralAt = new java.util.concurrent.atomic.AtomicLong(-1L);

    public boolean markWakeObservation(long now, long intervalMs, boolean deferred) {
        java.util.concurrent.atomic.AtomicLong clock = deferred ? lastWakeDeferralAt : lastWakeObservationAt;
        long previous = clock.get();
        return (previous < 0L || now - previous >= intervalMs) && clock.compareAndSet(previous, now);
    }
    /**
     * Generation of the freeze state machine, bumped by every thaw and every freeze that publishes.
     *
     * <p>A freeze pass writes several cgroups and only then flips the ledger; a thaw that arrives
     * in that window must win, or the application ends up frozen behind the user's back. The pass
     * captures the generation before its first write and re-reads it before publishing: a changed
     * value means another exemption already decided, and the pass rolls itself back instead of
     * reporting a contradictory transition.
     */
    private volatile java.util.concurrent.atomic.AtomicInteger freezeGeneration =
            new java.util.concurrent.atomic.AtomicInteger();
    private final List<ProcessRecord> processRecords = new CopyOnWriteArrayList<>();

    public synchronized boolean completeFreezeMethodChange(Object request) {
        if (freezeMethodChange != request)
            return false;
        freezeMethodChange = null;
        return true;
    }

    public synchronized void setFreezeMethodChange(Object request) {
        freezeMethodChange = request;
    }

    /**
     * A record restored from JSON (or built by Gson) never runs the field initialisers, so the
     * counter is created on first use instead of throwing on the first state change.
     */
    private java.util.concurrent.atomic.AtomicInteger generation() {
        java.util.concurrent.atomic.AtomicInteger current = freezeGeneration;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (freezeGeneration == null) {
                freezeGeneration = new java.util.concurrent.atomic.AtomicInteger();
            }
            return freezeGeneration;
        }
    }

    /** Opens the mechanical window; a refreeze inside it is machinery, not user activity. */
    public void markMechanicalWake() {
        mechanicalWakeUntilMs = android.os.SystemClock.elapsedRealtime() + MECHANICAL_WAKE_WINDOW_MS;
    }

    /** True while the wake window opened by {@link #markMechanicalWake()} is still open. */
    public boolean isMechanicalWake() {
        long until = mechanicalWakeUntilMs;
        return until > 0L && android.os.SystemClock.elapsedRealtime() < until;
    }

    /** Ends the window early, e.g. when the user opens the application during it. */
    public void clearMechanicalWake() {
        mechanicalWakeUntilMs = 0L;
    }

    public AppRecord(ApplicationInfo applicationInfo) {
        this.packageName = applicationInfo.packageName;
        this.userId = PKGUtils.getUserId(applicationInfo.uid);
        this.uid = applicationInfo.uid;
        this.applicationInfo = applicationInfo;
        this.appState = new AppState(this);
    }

    public boolean isSystem() {
        return protectedReason(
                packageName,
                userId,
                uid,
                PKGUtils.isSystemApp(applicationInfo),
                InputMethodData.isCurrentInputMethod(packageName, userId),
                SpecialServicePolicy.protectionReason(packageName, userId),
                ActivityManagerService.getPackagesForUid(uid)
        ) != null;
    }

    public static boolean isProtectedFromFreezer(String packageName, int userId, boolean systemApp, boolean currentInputMethod) {
        return protectedReason(packageName, userId, systemApp, currentInputMethod) != null;
    }

    public String protectedReason() {
        return protectedReason(
                packageName,
                userId,
                uid,
                PKGUtils.isSystemApp(applicationInfo),
                InputMethodData.isCurrentInputMethod(packageName, userId),
                SpecialServicePolicy.protectionReason(packageName, userId),
                ActivityManagerService.getPackagesForUid(uid)
        );
    }

    public static String protectedReason(String packageName, int userId, boolean systemApp, boolean currentInputMethod) {
        return protectedReason(packageName, userId, 0, systemApp, currentInputMethod, null, null);
    }

    public static String protectedReason(String packageName, int userId, boolean systemApp, boolean currentInputMethod, String specialServiceReason) {
        return protectedReason(packageName, userId, 0, systemApp, currentInputMethod, specialServiceReason, null);
    }

    public static String protectedReason(String packageName, int userId, int uid, boolean systemApp, boolean currentInputMethod, String specialServiceReason, String[] packagesForUid) {
        if (packageName == null)
            return "无效应用";

        if (isHardProtectedPackage(packageName))
            return "内置保护";

        // One read of the list configuration: separate lookups could straddle a config reload and
        // disagree about the same package inside one decision. A blacklisted package is a freeze
        // declaration, so it outranks the whitelist and is never exempted by it.
        AppConfigs.ListState lists = AppConfigs.listState(packageName, userId, packagesForUid);
        if (lists.blacklisted)
            return null;

        if (lists.whitelisted)
            return "白名单";

        if (!lists.forceNoExempt) {
            if (currentInputMethod)
                return "输入法";
            if (specialServiceReason != null && !specialServiceReason.isEmpty())
                return specialServiceReason;
        }

        if (CommonConstants.isWhitelistApps(packageName))
            return "内置保护";

        if (systemApp)
            return "系统应用";

        return null;
    }

    private static boolean isHardProtectedPackage(String packageName) {
        return HardProtectionPolicy.isHardProtectedPackage(packageName);
    }

    public String getPackageNameWithUser() {
        return LaunchFreezeGuard.keyFor(packageName, userId);
    }

    public String getLogTarget() {
        String cached = logTarget;
        if (cached != null) {
            return cached;
        }
        String label = null;
        try {
            CharSequence value = applicationInfo.loadLabel(ActivityManagerService.getContext().getPackageManager());
            if (value != null)
                label = value.toString().trim();
        } catch (Throwable ignored) {
        }
        String resolved = CFreezerLogFormatter.appTarget(label, packageName);
        logTarget = resolved;
        return resolved;
    }

    public void reset() {
        AppState previous = detachProcessState();
        if (previous != null) previous.clearLocationListeners();
    }

    public AppState detachProcessState() {
        AppState previous = this.appState;
        // Deliberately keeps the frozen claim. Clearing it here is how this module used to forget a
        // freeze it had applied: the last process died, the record was reset, the uid cgroup stayed
        // frozen, and the next start landed inside it (a white screen a force stop cannot clear).
        // The claim is dropped by whoever proves the kernel no longer holds it --
        // CFreezerService.releaseFreezeForEmptyRecord().
        this.appState = new AppState(this);
        bumpFreezeGeneration();
        return previous;
    }

    /** The current generation of the freeze state machine; see {@link #freezeGeneration}. */
    public int freezeGeneration() {
        return generation().get();
    }

    /** Marks a state transition; in-flight freeze work compares this before publishing. */
    public int bumpFreezeGeneration() {
        return generation().incrementAndGet();
    }

    /**
     * Drops the frozen claim. Only valid once the kernel no longer holds the freeze (or never did);
     * use {@link #reset()} alone and the claim survives, on purpose.
     */
    public void forgetFrozen() {
        this.frozen = false;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == null)
            return false;
        if (obj == this)
            return true;
        if (obj instanceof AppRecord appRecord)
            return getUserId() == appRecord.getUserId() && getPackageName().equals(appRecord.getPackageName());
        return false;
    }

    @Override
    public int hashCode() {
        int result = packageName.hashCode();
        result = 31 * result + userId;
        return result;
    }
}
