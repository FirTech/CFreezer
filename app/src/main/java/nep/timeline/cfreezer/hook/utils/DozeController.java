package nep.timeline.cfreezer.hook.utils;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;

import java.io.File;
import java.io.PrintWriter;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.threads.Handlers;

/**
 * Keeps the device in Doze for as long as "使用 Freezer 的 Doze" is enabled.
 *
 * <p>This is the module's original behaviour and it is intentional: the switch means "the device
 * stays in Doze", not "the device may doze when the platform feels like it". Deep idle is otherwise
 * reached only after a long inactive window following screen-off, and a frequently used device may
 * never reach it at all -- which is why the switch exists.
 *
 * <p>The force is therefore unconditional while the switch is on: screen state and charger state are
 * deliberately not consulted. The Doze card's growing idle time is the visible sign that the force is
 * in effect.
 *
 * <p>Commands run through {@code /system/bin/sh} rather than the root shell: this code runs inside
 * system_server, which already holds the permission to call the deviceidle service, and spawning a
 * root shell for every re-arm would be both slower and unnecessary.
 */
public final class DozeController {
    private static final Object LOCK = new Object();
    private static volatile boolean forced;
    private static volatile boolean inProcessFailureLogged;
    private static volatile boolean execFailureLogged;

    private DozeController() {
    }

    /** Applies the switch's state right now. Idempotent; safe to call on boot and on config reload. */
    public static void refresh() {
        if (ActivityManagerService.getContext() == null) {
            return;
        }
        boolean enabled = GlobalConfigs.dozeForcedWhileScreenOff();
        boolean alreadyForced;
        synchronized (LOCK) {
            alreadyForced = forced;
            forced = enabled;
        }
        if (enabled) {
            // `enable` is cheap and idempotent; `force-idle` is what holds the device down, and it has
            // to be re-issued after a platform-side release, so both are sent each time.
            run("enable");
            run("force-idle");
        } else if (alreadyForced) {
            // Turning the switch off must actually undo the force, or the platform keeps behaving as
            // if the module still owned Doze until the next reboot.
            run("unforce");
        }
    }

    // DeviceIdleController state constants (AOSP). Read by value because the class is loaded from
    // the system_server class loader and its constants are not accessible here.
    private static final int STATE_IDLE_MAINTENANCE = 5;
    private static final int STATE_IDLE = 6;
    private static final int LIGHT_STATE_IDLE_MAINTENANCE = 3;
    private static final int LIGHT_STATE_IDLE = 2;

    private static volatile Object controller;

    /** What the platform currently reports, including whether the module is holding it there. */
    public static final class DeviceIdleState {
        public final boolean deep;
        public final boolean light;
        public final boolean forced;
        public final boolean interactive;

        DeviceIdleState(boolean deep, boolean light, boolean forced, boolean interactive) {
            this.deep = deep;
            this.light = light;
            this.forced = forced;
            this.interactive = interactive;
        }

        /**
         * The state as the Doze statistics classify it.
         *
         * <p>The screen decides which bucket deep idle goes into, not the force flag. With the
         * module's switch on, every deep-idle stretch is "forced" in the platform's own terms, so
         * keying on the flag would leave "natural Doze" permanently at zero and hide the very number
         * the card exists to show. The screen is the honest discriminator: screen off is the Doze the
         * user asked for, screen on is the module holding the device down while it is in use -- which
         * is the part that used to be counted as "打盹" and made the figure grow during use.
         */
        public nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator.Kind kind() {
            if (deep) {
                return interactive
                        ? nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator.Kind.FORCED_DEEP
                        : nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator.Kind.NATURAL_DEEP;
            }
            if (light) {
                return nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator.Kind.LIGHT;
            }
            return nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator.Kind.NONE;
        }
    }

    /** Keeps the controller instance captured at startup so state can be read without re-resolving. */
    public static void attachController(Object instance) {
        controller = instance;
    }

    /** Whether the rich state reader is available; false means the public-flag fallback is in use. */
    public static boolean hasController() {
        return controller != null;
    }

    /**
     * Reads the live Doze state.
     *
     * <p>Field reads are used rather than a public API because {@code PowerManager} only exposes
     * "is in deep idle"; it cannot say whether the state was forced, nor whether the device is in
     * light doze. Both are needed to report Doze honestly. If the controller is unavailable the
     * read degrades to the public flag rather than failing.
     */
    public static DeviceIdleState readState(Context context) {
        Object instance = controller;
        if (instance != null) {
            try {
                int state = XposedHelpers.getIntField(instance, "mState");
                int lightState = XposedHelpers.getIntField(instance, "mLightState");
                boolean forceIdle = XposedHelpers.getBooleanField(instance, "mForceIdle");
                boolean screenOn = XposedHelpers.getBooleanField(instance, "mScreenOn");
                boolean deep = state == STATE_IDLE || state == STATE_IDLE_MAINTENANCE;
                boolean light = lightState == LIGHT_STATE_IDLE
                        || lightState == LIGHT_STATE_IDLE_MAINTENANCE;
                return new DeviceIdleState(deep, light, forceIdle, screenOn);
            } catch (Throwable ignored) {
                // Fall through to the public flag below.
            }
        }
        boolean idle = false;
        boolean interactive = true;
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power != null) {
                idle = power.isDeviceIdleMode();
                interactive = power.isInteractive();
            }
        } catch (Throwable ignored) {
        }
        return new DeviceIdleState(idle, false, false, interactive);
    }

    /** Whether the module currently holds the device in Doze. */
    public static boolean isForced() {
        synchronized (LOCK) {
            return forced;
        }
    }

    static void resetForTests() {
        synchronized (LOCK) {
            forced = false;
        }
    }

    /**
     * Applies a {@code cmd deviceidle …} command.
     *
     * <p>The command is delivered through the controller's own dump entry point, in this process.
     * {@code cmd deviceidle force-idle} is nothing more than {@code IBinder.dump(fd, ["force-idle"])},
     * so the exec was never needed; it existed only because a shell is the convenient way to reach
     * the service from outside. From system_server the exec fails with an {@code IOException}
     * (every three minutes in the journal), while dumping an attached controller is a direct call.
     *
     * <p>The exec stays as a fallback, and its failure now records the message: the old line kept
     * only the exception class name, which is why the cause was invisible for so long.
     */
    private static void run(String command) {
        runDeviceIdleCommand(command);
    }

    /**
     * Runs one {@code cmd deviceidle} command from inside system_server.
     *
     * <p>Used by {@link DozeWhitelistKeeper} for the whitelist: the manager app cannot be relied on
     * being alive at boot, and spawning a root shell from system_server is neither fast nor needed.
     * Returns whether the command was dispatched; a service that is not attached yet reports false so
     * the caller can retry later.
     */
    public static boolean runDeviceIdleCommand(String... args) {
        if (args == null || args.length == 0) {
            return false;
        }
        if (runInProcess(args)) {
            return true;
        }
        // Nothing is attached yet (early boot). Exec cannot work here — this process is not allowed
        // to spawn anything — so the attempt only produced one failure line at every boot. The
        // tracker re-arms the force once the controller is attached.
        if (controller == null) {
            return false;
        }
        try {
            java.util.List<String> command = new java.util.ArrayList<>(args.length + 2);
            command.add("/system/bin/cmd");
            command.add("deviceidle");
            java.util.Collections.addAll(command, args);
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            process.waitFor();
            return true;
        } catch (Throwable throwable) {
            logExecFailureOnce(args[0], throwable);
            return false;
        }
    }

    /**
     * Runs the command against the attached controller in-process, the same way {@code cmd} reaches
     * it from a shell: the service's dump entry point receives the command words as its arguments.
     */
    private static boolean runInProcess(String... args) {
        Object instance = controller;
        if (instance == null) {
            return false;
        }
        try {
            ParcelFileDescriptor sink = ParcelFileDescriptor.open(
                    new File("/dev/null"), ParcelFileDescriptor.MODE_WRITE_ONLY);
            PrintWriter writer = new PrintWriter(new ParcelFileDescriptor.AutoCloseOutputStream(sink));
            try {
                // The cast keeps the command array as one argument instead of being spread by varargs.
                XposedHelpers.callMethod(instance, "dump", sink.getFileDescriptor(), writer, (Object) args);
            } finally {
                writer.flush();
                writer.close();
            }
            return true;
        } catch (Throwable throwable) {
            logInProcessFailureOnce(throwable);
            return false;
        }
    }

    private static void logInProcessFailureOnce(Throwable throwable) {
        if (inProcessFailureLogged) {
            return;
        }
        inProcessFailureLogged = true;
        Log.w("Doze 进程内控制失败: " + throwable.getClass().getSimpleName()
                + ": " + throwable.getMessage());
    }

    private static void logExecFailureOnce(String command, Throwable throwable) {
        if (execFailureLogged) {
            return;
        }
        execFailureLogged = true;
        Log.w("Doze 控制失败: " + command + " " + throwable.getClass().getSimpleName()
                + ": " + throwable.getMessage());
    }

    /**
     * Called from screen and charger broadcasts. The force is unconditional, so these events only
     * serve to re-arm it if the platform released it in the meantime.
     */
    public static void onScreenStateChanged() {
        if (GlobalConfigs.dozeForcedWhileScreenOff()) {
            Handlers.config.post(DozeController::refresh);
        }
    }
}
