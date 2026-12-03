package nep.timeline.cfreezer.hook.entity;

import android.os.IBinder;
import android.os.SystemClock;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import nep.timeline.cfreezer.hook.utils.NetworkSpeedPolicy.TransferHold;
import nep.timeline.cfreezer.hook.utils.TaskNotificationWindow;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;

@Getter
public class AppState {
    private final AppRecord parent;
    private final transient nep.timeline.cfreezer.hook.utils.BroadcastRefreezeWindow broadcastWindow =
            new nep.timeline.cfreezer.hook.utils.BroadcastRefreezeWindow();
    @Getter(AccessLevel.NONE)
    private final transient AtomicReference<WakeLogContext.Refreeze> wakeForRefreeze = new AtomicReference<>();
    private volatile boolean visible = false;
    @Setter
    private transient volatile boolean freezeVerificationFailed;
    private volatile boolean location = false;
    private volatile boolean audio = false;
    private final nep.timeline.cfreezer.hook.handlers.AudioProbeState audioProbe =
            new nep.timeline.cfreezer.hook.handlers.AudioProbeState();
    @Setter
    private volatile long lastPlaybackStartUptime;
    @Setter
    private volatile long lastPlaybackPauseUptime = -1L;
    @Setter
    private volatile long lastPlaybackEvidenceUptime = -1L;
    private volatile boolean recording = false;
    private volatile boolean camera = false;
    private volatile boolean vpn = false;
    private volatile NetworkSample networkSample;
    @Getter(AccessLevel.NONE)
    private final transient TaskNotificationWindow taskNotifications = new TaskNotificationWindow();
    private volatile boolean waitingNotification = false;
    @Getter(AccessLevel.NONE)
    private final transient AtomicLong idleServiceCleanupUntil = new AtomicLong();
    @Getter(AccessLevel.NONE)
    private final transient AtomicInteger activeAccountSyncs = new AtomicInteger();
    private final Set<IBinder> activities = ConcurrentHashMap.newKeySet();
    // An overlay window only counts once it is both app-visible and app-op-visible; the pair is
    // what WMS itself uses before drawing it. Tracking both lets an app that is merely registered
    // (but denied or hidden) stay freezable.
    private final Set<IBinder> windowTokens = ConcurrentHashMap.newKeySet();
    private final Set<IBinder> appVisibleWindowTokens = ConcurrentHashMap.newKeySet();
    private final Set<IBinder> appOpVisibleWindowTokens = ConcurrentHashMap.newKeySet();
    private volatile boolean overlay = false;
    @Getter(AccessLevel.NONE)
    private final LocationListenerRegistry locationListenerRegistry = new LocationListenerRegistry();
    private final Set<Integer> interfaceIds = ConcurrentHashMap.newKeySet();
    private final Set<Integer> recodingIds = ConcurrentHashMap.newKeySet();
    private final Set<String> cameraIds = ConcurrentHashMap.newKeySet();

    // Gson needs initializers for transient runtime-only state when restoring a record.
    private AppState() { this(null); }

    public AppState(AppRecord appRecord) {
        this.parent = appRecord;
    }

    public void beginAccountSync() {
        activeAccountSyncs.incrementAndGet();
    }

    public void endAccountSync() {
        activeAccountSyncs.updateAndGet(count -> Math.max(0, count - 1));
    }

    public boolean isAccountSyncActive() {
        return activeAccountSyncs.get() > 0;
    }

    public void rememberWake(WakeLogContext wake, int recoveryGeneration) {
        if (wake != null) wakeForRefreeze.set(new WakeLogContext.Refreeze(recoveryGeneration, wake));
    }

    public String takeRefreezeLog(int generation) {
        var wake = takeWake(generation, false);
        return wake == null ? "" : wake.fields("refreeze");
    }

    public WakeLogContext takeServiceWakeOnExit(int generation) {
        return takeWake(generation, true);
    }

    private WakeLogContext takeWake(int generation, boolean serviceOnly) {
        var recovery = wakeForRefreeze.get();
        if (recovery == null || recovery.recoveryGeneration() != generation
                || (serviceOnly && !recovery.wake().sourceFields().startsWith(" service="))
                || !wakeForRefreeze.compareAndSet(recovery, null)) return null;
        return recovery.wake();
    }

    public Set<IBinder> getLocationListeners() {
        return locationListenerRegistry.listeners();
    }

    public boolean registerLocationListener(IBinder binder, Runnable onDeath) {
        return locationListenerRegistry.register(binder, onDeath);
    }

    public boolean unregisterLocationListener(IBinder binder) {
        return locationListenerRegistry.unregister(binder);
    }

    public void clearLocationListeners() {
        locationListenerRegistry.clear();
    }

    public synchronized boolean setVisible(boolean value) {
        if (value) {
            broadcastWindow.clear();
            clearNetworkSample();
        }
        if (visible == value)
            return false;
        visible = value;
        if (value) idleServiceCleanupUntil.set(0);
        return true;
    }

    public long getIdleServiceCleanupUntil() {
        return idleServiceCleanupUntil.get();
    }

    public boolean beginIdleServiceCleanupGrace(long until) {
        return !visible && idleServiceCleanupUntil.compareAndSet(0, until);
    }

    public boolean finishIdleServiceCleanupGrace() {
        long pendingUntil = idleServiceCleanupUntil.get();
        return !visible && pendingUntil > 0 && idleServiceCleanupUntil.compareAndSet(pendingUntil, -1);
    }

    public synchronized boolean addWindowToken(IBinder token, boolean appVisible, boolean appOpVisible) {
        if (token == null || !windowTokens.add(token))
            return false;
        if (appVisible)
            appVisibleWindowTokens.add(token);
        if (appOpVisible)
            appOpVisibleWindowTokens.add(token);
        boolean wasOverlay = overlay;
        updateOverlayState();
        return !wasOverlay && overlay;
    }

    public synchronized boolean setWindowAppVisibility(IBinder token, boolean visible) {
        if (token == null || !windowTokens.contains(token))
            return false;
        boolean changed = visible
                ? appVisibleWindowTokens.add(token)
                : appVisibleWindowTokens.remove(token);
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean setWindowAppOpVisibility(IBinder token, boolean visible) {
        if (token == null || !windowTokens.contains(token))
            return false;
        boolean changed = visible
                ? appOpVisibleWindowTokens.add(token)
                : appOpVisibleWindowTokens.remove(token);
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean removeWindowToken(IBinder token) {
        if (token == null || !windowTokens.remove(token))
            return false;
        appVisibleWindowTokens.remove(token);
        appOpVisibleWindowTokens.remove(token);
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay && !overlay;
    }

    private void updateOverlayState() {
        for (IBinder token : appVisibleWindowTokens) {
            if (appOpVisibleWindowTokens.contains(token)) {
                overlay = true;
                return;
            }
        }
        overlay = false;
    }

    public boolean isOverlay() {
        return overlay;
    }

    public synchronized boolean setLocation(boolean value) {
        if (location == value)
            return false;
        location = value;
        return true;
    }

    public synchronized boolean setAudio(boolean value) {
        if (audio == value)
            return false;
        audio = value;
        return true;
    }

    public synchronized boolean setRecording(boolean value) {
        if (recording == value)
            return false;
        recording = value;
        return true;
    }

    public synchronized boolean setCamera(boolean value) {
        if (camera == value)
            return false;
        camera = value;
        return true;
    }

    public synchronized boolean setVpn(boolean value) {
        if (vpn == value)
            return false;
        vpn = value;
        return true;
    }

    public record NetworkSample(long rxBytes, long txBytes, long atMs, boolean measured, TransferHold hold) {
        public boolean countersAvailable() {
            return rxBytes >= 0 && txBytes >= 0;
        }
    }

    public synchronized void updateNetworkSample(NetworkSample expected, NetworkSample sample) {
        if (visible || networkSample != expected)
            return;
        networkSample = sample;
    }

    public synchronized boolean clearNetworkSample() {
        NetworkSample old = networkSample;
        networkSample = null;
        boolean wasActive = old != null && old.hold().untilMs() != 0;
        return wasActive;
    }

    public boolean isNetworkActive() {
        NetworkSample sample = networkSample;
        return sample != null && sample.hold().isActive(SystemClock.elapsedRealtime());
    }

    public TaskNotificationWindow getTaskNotifications() {
        return taskNotifications;
    }

    public long taskProtectionRemainingMs() {
        return taskNotifications.remainingMs(SystemClock.elapsedRealtime());
    }

    /**
     * A push broadcast arrived and the notification has not been posted yet. The application is
     * kept thawed until either the notification lands or the wait window expires.
     */
    public synchronized boolean setWaitingNotification(boolean value) {
        if (waitingNotification == value)
            return false;
        waitingNotification = value;
        return true;
    }

    public boolean isWaitingNotification() {
        return waitingNotification;
    }
}
