package nep.timeline.cfreezer.binder;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.shared.local.LocalBinderRegistry;
import nep.timeline.cfreezer.shared.local.CoreFreezeCommand;
import nep.timeline.cfreezer.GlobalVars;

public class BinderService {
    private static final Uri MONITOR_PROVIDER_URI = Uri.parse("content://nep.timeline.cfreezer.monitor");
    private static final String KEY_MONITOR_SERVICE = "monitor_service";
    private static final long MONITOR_REPUBLISH_REQUEST_INTERVAL_MS = 10_000L;
    public static final Map<String, IBinder> binders = new ConcurrentHashMap<>();
    private static volatile long lastMonitorRepublishRequestAt;

    public static IBinder getBinder(String name) {
        return binders.get(name);
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    public static void register(Context context) {
        registerSystemMonitorBinder(context);
        Intent registerReceiver = context.registerReceiver(null, new IntentFilter(GlobalVars.TAG + "-Binder"));
        if (registerReceiver == null || registerReceiver.getExtras() == null) {
            LocalBinderRegistry.install(context);
            return;
        }

        Bundle extras = registerReceiver.getExtras();
        for (String name : extras.keySet()) {
            IBinder binder = extras.getBinder(name);
            if (binder != null) {
                binders.put(name, binder);
            }
        }
        LocalBinderRegistry.install(context);
    }

    private static void registerSystemMonitorBinder(Context context) {
        boolean registered = false;
        try {
            Bundle result = context.getContentResolver().call(MONITOR_PROVIDER_URI, "get", null, null);
            if (result == null) {
                requestMonitorRepublish(context);
                return;
            }
            IBinder binder = result.getBinder(KEY_MONITOR_SERVICE);
            if (binder != null && binder.isBinderAlive()) {
                binders.put("Application", binder);
                registered = true;
            }
        } catch (Throwable ignored) {
            // system_server has not published yet; LocalBinderRegistry installs the safe fallback.
        }
        if (!registered) {
            requestMonitorRepublish(context);
        }
    }

    private static void requestMonitorRepublish(Context context) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastMonitorRepublishRequestAt < MONITOR_REPUBLISH_REQUEST_INTERVAL_MS) {
            return;
        }
        lastMonitorRepublishRequestAt = now;
        try {
            CoreFreezeCommand.requestMonitorBinder(context.getApplicationContext());
        } catch (Throwable ignored) {
            // Settings.Global remains a boot-time fallback.
        }
    }
}
