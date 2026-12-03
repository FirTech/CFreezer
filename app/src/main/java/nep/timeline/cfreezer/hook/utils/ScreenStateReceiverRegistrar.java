package nep.timeline.cfreezer.hook.utils;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;

import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.hooks.android.job.SyncAdapterWakeHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;

/** Receives interactive state and reads display state off the system-service callback threads. */
public final class ScreenStateReceiverRegistrar {
    private static boolean registered;

    private ScreenStateReceiverRegistrar() {
    }

    public static void register(Context context) {
        if (registered || context == null)
            return;

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        Receiver receiver;
        try {
            receiver = new Receiver(context);
            Intent battery = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? context.registerReceiver(receiver, filter, null, Handlers.config, Context.RECEIVER_NOT_EXPORTED)
                    : context.registerReceiver(receiver, filter, null, Handlers.config);
            if (battery != null && Intent.ACTION_BATTERY_CHANGED.equals(battery.getAction()))
                SyncAdapterWakeHook.updatePlugged(battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1));
            registered = true;
        } catch (Throwable failure) {
            Log.w("注册屏幕状态广播失败: " + failure.getMessage());
            return;
        }
        receiver.start();
    }

    private static final class Receiver extends BroadcastReceiver implements DisplayManager.DisplayListener {
        private final DisplayManager displays;
        private final PowerManager power;
        private boolean interactive = true;
        private boolean externalDisplayOn;

        Receiver(Context context) {
            power = context.getSystemService(PowerManager.class);
            displays = context.getSystemService(DisplayManager.class);
        }

        void start() {
            try {
                if (power != null)
                    interactive = power.isInteractive();
                if (displays != null)
                    displays.registerDisplayListener(this, Handlers.config);
                update();
            } catch (RuntimeException failure) {
                Log.w("读取初始屏幕状态失败: " + failure.getClass().getSimpleName());
            }
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                SyncAdapterWakeHook.updatePlugged(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1));
                return;
            }
            if (Intent.ACTION_SCREEN_OFF.equals(action) || Intent.ACTION_SCREEN_ON.equals(action)) {
                interactive = Intent.ACTION_SCREEN_ON.equals(action);
                update();
            } else if (!Intent.ACTION_POWER_CONNECTED.equals(action) && !Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                return;
            }
            DozeController.onScreenStateChanged();
            DozeTracker.sampleNow();
        }

        @Override public void onDisplayAdded(int displayId) { update(); }
        @Override public void onDisplayChanged(int displayId) { update(); }
        @Override public void onDisplayRemoved(int displayId) { update(); }

        private void update() {
            boolean wasAvailable = ScreenOffForegroundPolicy.isScreenOn();
            if (displays != null) {
                try {
                    boolean visibleExternal = false;
                    for (Display display : displays.getDisplays()) {
                        if (display.getDisplayId() != Display.DEFAULT_DISPLAY
                                && (display.getFlags() & Display.FLAG_PRIVATE) == 0
                                && display.getState() == Display.STATE_ON) {
                            visibleExternal = true;
                            break;
                        }
                    }
                    externalDisplayOn = visibleExternal;
                } catch (RuntimeException ignored) {
                    // The interactive-state broadcast remains available if an OEM query fails.
                }
            }
            long now = SystemClock.elapsedRealtime();
            boolean retainLast = GlobalConfigs.foregroundLastAppWhenScreenOff();
            ScreenOffForegroundPolicy.AppKey previousTop =
                    ScreenOffForegroundPolicy.update(interactive, externalDisplayOn, retainLast, now);
            boolean available = ScreenOffForegroundPolicy.isScreenOn();
            if (wasAvailable == available)
                return;

            if (available) {
                SyncAdapterWakeHook.recheck();
                if (previousTop != null) {
                    AppRecord app = AppService.getCached(previousTop.packageName, previousTop.userId);
                    if (app != null)
                        CFreezerHandler.sendFreezeMessage(app, GlobalConfigs.freezeInterval());
                }
                return;
            }

            long delay = ScreenOffForegroundPolicy.remainingGraceMs(now);
            for (AppRecord app : AppService.getCachedRecords()) {
                if (app.getAppState().isVisible()
                        || (previousTop != null && previousTop.userId == app.getUserId()
                        && previousTop.packageName.equals(app.getPackageName()))) {
                    CFreezerHandler.sendFreezeMessage(app, delay);
                }
            }
        }
    }
}
