package nep.timeline.cfreezer.hook.master;

import android.os.Build;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;

final class HookStartupPolicy {
    private static final long ANDROID_12_TO_17_DEFERRED_DELAY_MS = 35_000L;
    private static final long LEGACY_DEFERRED_DELAY_MS = 20_000L;
    private static final long FUTURE_DEFERRED_DELAY_MS = 60_000L;

    private HookStartupPolicy() {
    }

    static long deferredSystemHookDelayMs() {
        return deferredSystemHookDelayMs(Build.VERSION.SDK_INT);
    }

    static long deferredSystemHookDelayMs(int sdkInt) {
        if (sdkInt >= 31 && sdkInt <= 37)
            return ANDROID_12_TO_17_DEFERRED_DELAY_MS;
        if (sdkInt > 37)
            return FUTURE_DEFERRED_DELAY_MS;
        return LEGACY_DEFERRED_DELAY_MS;
    }

    static void scheduleDeferredSystemHooks(Runnable installer) {
        long delayMs = deferredSystemHookDelayMs();
        Log.i("Deferring boot-sensitive system hooks for " + delayMs + "ms on Android API " + Build.VERSION.SDK_INT + ".");
        Handlers.config.postDelayed(() -> {
            try {
                Log.i("Installing deferred boot-sensitive system hooks.");
                installer.run();
                Log.i("Deferred boot-sensitive system hooks installed.");
            } catch (Throwable throwable) {
                Log.e(GlobalVars.TAG + " deferred system hooks", throwable);
            }
        }, delayMs);
    }
}
