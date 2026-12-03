package nep.timeline.cfreezer.hook.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.shared.util.AlarmAppProtection;
import nep.timeline.cfreezer.shared.util.DozeWhitelistRestorePolicy;

/**
 * Re-applies the device-idle whitelist from inside system_server.
 *
 * <p>The manager app used to own this, scheduled from {@code BOOT_COMPLETED}. On this ROM that
 * broadcast can be delayed by minutes or never delivered to the app at all, and the app process can
 * be killed in between: the log of a real boot shows the whitelist restore running 45 s and 5 min
 * after one boot, then not at all after the next one, where the app only started four minutes later
 * when the user opened it. "开机保持" therefore kept nothing.
 *
 * <p>The core is the process that is always there, so it is the right owner: the same package set
 * (from {@link DozeWhitelistRestorePolicy}, shared with the app) is written at boot and again at
 * the delays MIUI needs, through the attached {@code DeviceIdleController} instead of a root shell.
 */
public final class DozeWhitelistKeeper {
    /** The platform rebuilds its own list while booting, so an early write alone does not stick. */
    private static final long[] RETRY_DELAYS_MS = {45_000L, 300_000L, 900_000L};
    private static final long SETTINGS_CHANGE_DELAY_MS = 2_000L;

    private static final ScheduledExecutorService SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, GlobalVars.TAG + "-DozeWhitelist");
                thread.setDaemon(true);
                return thread;
            });

    private static volatile boolean started;

    private DozeWhitelistKeeper() {
    }

    /** Called once the platform services are up. Idempotent. */
    public static void start() {
        if (started) {
            return;
        }
        started = true;
        applyNow();
        for (long delayMs : RETRY_DELAYS_MS) {
            schedule(delayMs, "白名单恢复");
        }
    }

    /** A settings write changed the saved list or the "开机保持" switch: apply it without a reboot. */
    public static void onSettingsChanged() {
        // Deliberately not gated on start(): the controller is attached long before the boot retries
        // have run, and a user who just flipped the switch must see the list take effect now.
        schedule(SETTINGS_CHANGE_DELAY_MS, "白名单恢复");
    }

    private static void schedule(long delayMs, String reason) {
        try {
            SCHEDULER.schedule(DozeWhitelistKeeper::applyNow, delayMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
            // A rejected task costs one retry, never the boot.
        }
    }

    static void applyNow() {
        List<String> packages = plan();
        if (packages.isEmpty()) {
            return;
        }
        if (!DozeController.hasController()) {
            // Early boot: the service object is captured by the Doze tracker on its next sample, and
            // the scheduled retries cover the wait. Saying so once is what keeps this diagnosable
            // instead of looking like "nothing happened".
            Log.d("白名单恢复 -> 来源=核心 等待 DeviceIdleController 挂接 commands=" + packages.size());
            return;
        }
        int written = 0;
        for (String packageName : packages) {
            if (DozeController.runDeviceIdleCommand("whitelist", "+" + packageName)) {
                written++;
            }
        }
        String line = "白名单恢复 -> 来源=核心 commands=" + packages.size();
        if (written < packages.size()) {
            Log.w(line + " 失败=" + (packages.size() - written));
        } else {
            Log.i(line);
        }
    }

    /** The same set the manager app would restore; see {@link DozeWhitelistRestorePolicy}. */
    static List<String> plan() {
        GlobalSettings settings = GlobalVars.globalSettings;
        if (settings == null) {
            return new ArrayList<>();
        }
        AlarmAppProtection.refresh(ActivityManagerService.getContext());
        ApplicationSettings appSettings = GlobalVars.applicationSettings;
        return DozeWhitelistRestorePolicy.plan(
                appSettings == null ? null : appSettings.netReceiveApps
        );
    }
}
