package nep.timeline.cfreezer.hook.master;

import android.os.Build;
import android.os.FileObserver;

import nep.timeline.cfreezer.hook.backend.EventBackendProbe;
import nep.timeline.cfreezer.hook.backend.FreezeBackendRegistry;
import nep.timeline.cfreezer.hook.backend.EventBackendStatusPublisher;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.configs.ConfigFileObserver;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.hooks.android.activity.ActivityManagerServiceHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.ActivityManagerReadyHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.ActivityLaunchThawHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.ActivityStatsHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.DisableClearTaskHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.ShareChooserSelectionHook;
import nep.timeline.cfreezer.hook.hooks.android.alarm.FrozenAlarmAudit;
import nep.timeline.cfreezer.hook.hooks.android.window.WindowAddHook;
import nep.timeline.cfreezer.hook.hooks.android.window.WindowAppOpStateInitHook;
import nep.timeline.cfreezer.hook.hooks.android.window.WindowAppOpVisibilityHook;
import nep.timeline.cfreezer.hook.hooks.android.window.WindowRemoveHook;
import nep.timeline.cfreezer.hook.hooks.android.window.WindowViewVisibilityHook;
import nep.timeline.cfreezer.hook.hooks.android.anr.ANRHelperHooks;
import nep.timeline.cfreezer.hook.hooks.android.audio.AudioStateHook;
import nep.timeline.cfreezer.hook.hooks.android.autofill.AutofillSessionHook;
import nep.timeline.cfreezer.hook.hooks.android.audio.PlayerBanHook;
import nep.timeline.cfreezer.hook.hooks.android.audio.SendMediaButtonHook;
import nep.timeline.cfreezer.hook.hooks.android.binder.HansKernelUnfreezeHook;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastDeliveryHook;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastIntentHook;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastSkipHook;
import nep.timeline.cfreezer.hook.hooks.android.broadcast.FrozenBroadcastDeferralHook;
import nep.timeline.cfreezer.hook.hooks.android.camera.CameraStateHook;
import nep.timeline.cfreezer.hook.hooks.android.input.InputMethodManagerService;
import nep.timeline.cfreezer.hook.hooks.android.intent.PendingIntentHook;
import nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral;
import nep.timeline.cfreezer.hook.hooks.android.job.SyncAdapterWakeHook;
import nep.timeline.cfreezer.hook.hooks.android.TileClickWakeHook;
import nep.timeline.cfreezer.hook.hooks.android.location.ListenerRegisterHook;
import nep.timeline.cfreezer.hook.hooks.android.location.ListenerUnregisterHook;
import nep.timeline.cfreezer.hook.hooks.android.network.NetworkManagerHook;
import nep.timeline.cfreezer.hook.hooks.android.network.FrozenSocketRetentionHook;
import nep.timeline.cfreezer.hook.hooks.android.notification.NotificationHook;
import nep.timeline.cfreezer.hook.hooks.android.oom.OomAdjustmentHook;
import nep.timeline.cfreezer.hook.hooks.android.process.ProcessAddHook;
import nep.timeline.cfreezer.hook.hooks.android.process.ProcessRemoveHook;
import nep.timeline.cfreezer.hook.hooks.android.provider.ContentProviderAccessHook;
import nep.timeline.cfreezer.hook.hooks.android.recorder.RecorderEventHook;
import nep.timeline.cfreezer.hook.hooks.android.recorder.ReleaseRecorderHook;
import nep.timeline.cfreezer.hook.hooks.android.signal.SendSignalHook;
import nep.timeline.cfreezer.hook.hooks.android.signal.SendSignalQuietHook;
import nep.timeline.cfreezer.hook.hooks.android.vivo.VivoFreezeNetCtrlHook;
import nep.timeline.cfreezer.hook.hooks.android.vivo.VivoFreezeStateSupervisorHook;
import nep.timeline.cfreezer.hook.hooks.android.vivo.VivoFrozenImAppNetworkHook;
import nep.timeline.cfreezer.hook.hooks.android.vpn.VpnStateHook;
import nep.timeline.cfreezer.hook.hooks.android.xiaomi.MilletThawTrace;
import nep.timeline.cfreezer.hook.hooks.android.wakelock.WakeLockHook;
import nep.timeline.cfreezer.hook.services.BinderService;
import nep.timeline.cfreezer.hook.services.NetworkKeepAlive;
import nep.timeline.cfreezer.hook.services.V1KillSweeper;
import nep.timeline.cfreezer.hook.services.CoreFreezeCommandReceiver;
import nep.timeline.cfreezer.hook.services.MemoryMaintenanceStatusPublisher;
import nep.timeline.cfreezer.hook.services.SystemMonitorBinder;
import nep.timeline.cfreezer.hook.utils.DozeTracker;
import nep.timeline.cfreezer.hook.utils.FrameworkFreezeState;
import nep.timeline.cfreezer.hook.utils.NativeThawShadow;
import nep.timeline.cfreezer.hook.utils.StartupFreezeGuard;

public class AndroidHooks {
    private static volatile FileObserver configFileObserver;

    public static void start(ClassLoader classLoader) {
        startConfigObserver();

        startCoreHooks(classLoader);
        long deferredDelayMs = HookStartupPolicy.deferredSystemHookDelayMs();
        StartupFreezeGuard.blockFreezingFor(deferredDelayMs + GlobalConfigs.freezeInterval());
        HookStartupPolicy.scheduleDeferredSystemHooks(() -> startDeferredHooks(classLoader));
    }

    private static synchronized void startConfigObserver() {
        if (configFileObserver != null) {
            return;
        }
        FileObserver observer = new ConfigFileObserver();
        observer.startWatching();
        configFileObserver = observer;
    }

    private static void startCoreHooks(ClassLoader classLoader) {
        // Signal
        new SendSignalHook(classLoader);
        new SendSignalQuietHook(classLoader);
        // Audio
        new AudioStateHook(classLoader);
        new PlayerBanHook(classLoader);
        new SendMediaButtonHook(classLoader);
        // Location
        new ListenerRegisterHook(classLoader);
        new ListenerUnregisterHook(classLoader);
        // InputMethod
        new InputMethodManagerService(classLoader);
        // Network
        new NetworkManagerHook(classLoader);
        // WakeLock
        new WakeLockHook(classLoader);
        // Activity
        new ActivityManagerServiceHook(classLoader);
        new ActivityManagerReadyHook(classLoader);
        ActivityLaunchThawHook launch = new ActivityLaunchThawHook(classLoader);
        if (launch.isInstalled())
            ShareChooserSelectionHook.installSystemServer(classLoader);
        if (launch.isInstalled() && Build.VERSION.SDK_INT >= 30) {
            launch.installCommittedShareHook();
            try {
                launch.installResolvedTargetHook();
            } catch (Throwable failure) {
                nep.timeline.cfreezer.hook.log.Log.w("隐式启动解析降级", failure);
            }
        }
        FrameworkFreezeState.installProcessMirror(classLoader);
        boolean activity = new ActivityStatsHook(classLoader).isInstalled();
        // Overlay (floating) windows: an app can be on screen while every activity is paused, and
        // activity visibility alone then misses it. WindowManager's own two gates are tracked.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            new WindowAddHook(classLoader);
            new WindowRemoveHook(classLoader);
            new WindowViewVisibilityHook(classLoader);
            new WindowAppOpVisibilityHook(classLoader);
            new WindowAppOpStateInitHook(classLoader);
        }
        new DisableClearTaskHook(classLoader);
        // Process
        boolean added = new ProcessAddHook(classLoader).isInstalled();
        boolean removed = new ProcessRemoveHook(classLoader).isInstalled();
        Class<?> recordType = de.robv.android.xposed.XposedHelpers.findClassIfExists("com.android.server.am.ProcessRecord", classLoader);
        var pid = recordType == null ? null : nep.timeline.cfreezer.hook.utils.ProcessPidField.resolve(recordType);
        nep.timeline.cfreezer.hook.services.CFreezerService.setLifecycleReady(
                pid != null && added && removed && launch.isInstalled() && activity);
        nep.timeline.cfreezer.hook.log.Log.i("核心生命周期 -> SDK=" + Build.VERSION.SDK_INT
                + " PID字段=" + (pid == null ? "缺失" : pid.getName()) + " 登记=" + added
                + " 退出=" + removed + " 启动=" + launch.isInstalled() + " 可见性=" + activity);
        // Intent
        nep.timeline.cfreezer.hook.hooks.android.broadcast.WidgetWakeEvidence.install(classLoader);
        new PendingIntentHook(classLoader);
    }

    private static void startDeferredHooks(ClassLoader classLoader) {
        // Provider registration happens after boot-sensitive startup work and never from an AMS lock.
        SystemMonitorBinder.publish();
        java.util.Map<nep.timeline.cfreezer.hook.backend.FreezeBackendType, nep.timeline.cfreezer.hook.backend.BackendCapability>
                eventCapabilities = EventBackendProbe.probe(classLoader);
        FreezeBackendRegistry.publishCapabilities(eventCapabilities);
        if (GlobalConfigs.shouldHandleMilletEvent())
            MilletBackendDiagnostics.install(classLoader);
        EventBackendStatusPublisher.publish(eventCapabilities);
        MilletThawTrace.install(classLoader);
        NativeThawShadow.installDirectObservers(classLoader);
        MemoryMaintenanceStatusPublisher.publish(classLoader);
        // OOM calculation is boot-sensitive and must never run during system-server startup.
        new OomAdjustmentHook(classLoader);
        // ANR
        new ANRHelperHooks(classLoader);
        // Broadcast
        new BroadcastIntentHook(classLoader);
        // Notification: ends the push wait window once the notification is posted.
        new NotificationHook(classLoader);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM)
            new BroadcastDeliveryHook(classLoader);
        else
            new BroadcastSkipHook(classLoader);
        nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastWakeGate.install(classLoader);
        nep.timeline.cfreezer.hook.hooks.android.broadcast.BroadcastTraceHook.install(classLoader);
        FrozenBroadcastDeferralHook.install(classLoader);
        JobSchedulerWakeDeferral.install(classLoader);
        TileClickWakeHook.installSystemServer(classLoader);
        FrozenAlarmAudit.install(classLoader);
        nep.timeline.cfreezer.hook.utils.FrozenUidIndex.setOnOwnerReleased(() -> {
            JobSchedulerWakeDeferral.recheck();
            SyncAdapterWakeHook.recheck();
            FrozenAlarmAudit.recheck();
        });
        nep.timeline.cfreezer.hook.hooks.android.ServiceExecutionHook.install(classLoader);
        nep.timeline.cfreezer.hook.hooks.android.BackgroundServiceStartHook.install(classLoader);
        // Provider
        new ContentProviderAccessHook(classLoader);
        // Autofill: a session can outlive the provider-access window by minutes.
        new AutofillSessionHook(classLoader);
        // Binder
        if (GlobalConfigs.shouldStartAndroidBinderHooks()) {
            if (GlobalConfigs.shouldHandleHansEvent()) {
                new HansKernelUnfreezeHook(classLoader);
            }
        }
        // vivo
        if (GlobalConfigs.shouldHandleVivoEvent()) {
            new VivoFreezeStateSupervisorHook(classLoader);
            new VivoFrozenImAppNetworkHook(classLoader);
            new VivoFreezeNetCtrlHook(classLoader);
        }
        // Recorder
        new RecorderEventHook(classLoader);
        new ReleaseRecorderHook(classLoader);
        // Camera
        new CameraStateHook(classLoader);
        new CameraStateHook.Finish(classLoader);
        // Vpn
        new VpnStateHook(classLoader);
        // ReKernel
        if (GlobalConfigs.shouldStartKernelBinderService())
            BinderService.start(classLoader);
        FrozenSocketRetentionHook.install(classLoader);
        // cgroup v1 will not let a SIGKILL'd frozen process die; release them so memory comes back.
        V1KillSweeper.start();
        // Packet-driven waking needs a live connection; keep it alive with a short periodic wake.
        NetworkKeepAlive.start();
        // Doze statistics are measured here, in system_server, because the manager process is
        // stopped exactly when the device really dozes.
        DozeTracker.start(classLoader);
    }
}
