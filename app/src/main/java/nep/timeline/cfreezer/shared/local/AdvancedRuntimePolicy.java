package nep.timeline.cfreezer.shared.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import nep.timeline.cfreezer.hook.backend.FreezeBackendType;
import nep.timeline.cfreezer.shared.util.DozeWhitelistRestorePolicy;
import nep.timeline.cfreezer.shared.util.AlarmAppProtection;
import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;

public final class AdvancedRuntimePolicy {
    static final long MEMORY_RECLAIM_COOLDOWN_MS = 5 * 60 * 1000L;
    public static final int FREEZE_METHOD_AUTO = 0;
    public static final int FREEZE_METHOD_API = 1;
    public static final int FREEZE_METHOD_V2 = 2;
    public static final int FREEZE_METHOD_V1 = 3;
    public static final int FREEZE_METHOD_SIGSTOP = 4;
    public static final int FREEZE_METHOD_SIGTSTP = 5;
    public static final int FREEZE_METHOD_SCHEMA_FREEZER_UI = 1;

    private AdvancedRuntimePolicy() {
    }

    public static List<String> planPowerCommands(GlobalSettings settings) {
        if (settings == null) {
            return Collections.emptyList();
        }
        List<String> commands = new ArrayList<>();
        if (settings.useDoze) {
            // "使用 Freezer 的 Doze" means the device stays in Doze. The core re-arms the force on
            // screen and charger events (DozeController); this command makes it take effect
            // immediately when the switch is turned on, instead of waiting for the next event.
            commands.add("cmd deviceidle enable");
            commands.add("cmd deviceidle force-idle");
        } else {
            // Turning the switch off must release the force, or the platform keeps behaving as if the
            // module still owned Doze until the next reboot.
            commands.add("cmd deviceidle unforce");
        }
        return commands;
    }

    /**
     * Re-adds installed clock and alarm apps and the configured network-wake apps.
     *
     * <p>MIUI rebuilds the whitelist during boot and silently drops entries written before that
     * rebuild, so the caller repeats this shortly after boot. The package name is the boundary
     * between settings and a root shell argument, hence the character whitelist.
     */
    public static List<String> planDozeWhitelistRestore(GlobalSettings settings, ApplicationSettings appSettings) {
        if (settings == null) {
            return Collections.emptyList();
        }
        // One policy for both sides: the manager app runs these through root, the core calls the
        // controller in-process, and a divergence between them would restore different lists.
        List<String> packages = DozeWhitelistRestorePolicy.plan(
                appSettings == null ? null : appSettings.netReceiveApps
        );
        List<String> commands = new ArrayList<>();
        for (String packageName : packages) {
            commands.add("cmd deviceidle whitelist +" + packageName);
        }
        return commands;
    }

    /** Two or more dot-separated segments of letters, digits and underscores. */
    static boolean isSafePackageName(String candidate) {
        return DozeWhitelistRestorePolicy.isSafePackageName(candidate);
    }

    public static List<String> planStandbyCommands(GlobalSettings settings, ApplicationSettings appSettings) {
        if (settings == null || appSettings == null) {
            return Collections.emptyList();
        }
        List<String> commands = new ArrayList<>();
        Set<String> whitePackages = packagesFromKeys(appSettings.whiteApps);
        Set<String> idlePackages = packagesFromKeys(appSettings.idleApps);
        // A "network wake" application must be able to use the network while the device sits in
        // Doze: the keepalive wake exists to send a heartbeat, and the dozable firewall blocks it
        // for every uid that is not on the device-idle whitelist. Without this exemption the switch
        // was empty -- observed on a device with force-idle on: the long connection died overnight
        // and messages only arrived after opening the app.
        Set<String> networkPackages = packagesFromKeys(appSettings.netReceiveApps);

        if (settings.batteryOptControlMode == 1) {
            for (String packageName : whitePackages) {
                commands.add("cmd deviceidle whitelist +" + packageName);
            }
            for (String packageName : idlePackages) {
                if (!whitePackages.contains(packageName) && !networkPackages.contains(packageName)) {
                    commands.add("cmd deviceidle whitelist -" + packageName);
                    commands.add("am set-inactive " + packageName + " true");
                }
            }
        } else if (settings.batteryOptControlMode == 3) {
            for (String packageName : whitePackages) {
                commands.add("cmd deviceidle whitelist +" + packageName);
            }
            for (String packageName : idlePackages) {
                commands.add("cmd deviceidle whitelist +" + packageName);
            }
        }

        return commands;
    }

    public static List<String> planInteractiveStartupStandbyCommands(GlobalSettings settings, ApplicationSettings appSettings) {
        return Collections.emptyList();
    }

    public static String compactReclaimName(int compactMode) {
        return switch (compactMode) {
            case 1 -> "anon";
            case 2 -> "file";
            default -> "all";
        };
    }

    public static boolean shouldFreezeOnBoot(String key, boolean systemApp, ApplicationSettings settings) {
        return shouldFreezeTarget(key, systemApp, settings);
    }

    public static boolean shouldFreezeTarget(String key, boolean systemApp, ApplicationSettings settings) {
        if (key == null || settings == null) {
            return false;
        }
        int separator = key.indexOf('#');
        if (AlarmAppProtection.isProtected(separator < 0 ? key : key.substring(0, separator))) {
            return false;
        }
        if (systemApp) {
            return settings.blackSystemApps != null && settings.blackSystemApps.contains(key);
        }
        return settings.whiteApps == null || !settings.whiteApps.contains(key);
    }

    public static boolean isConfiguredFreezeTarget(String key, Set<String> configuredTargets) {
        return key != null && configuredTargets != null && configuredTargets.contains(key);
    }

    public static int normalizeFreezeMethod(int freezeMethod) {
        if (freezeMethod == FREEZE_METHOD_API || freezeMethod == FREEZE_METHOD_SIGTSTP) {
            return FREEZE_METHOD_AUTO;
        }
        if (freezeMethod >= FREEZE_METHOD_AUTO && freezeMethod <= FREEZE_METHOD_SIGSTOP) {
            return freezeMethod;
        }
        return FREEZE_METHOD_AUTO;
    }

    public static FreezeBackendType normalizeAdvancedFreezeBackend(int backend) {
        return FreezeBackendType.fromAdvancedPersisted(backend);
    }

    public static int migrateFreezeMethod(int freezeMethod, int schemaVersion) {
        if (schemaVersion <= 0 && freezeMethod == 1) {
            return FREEZE_METHOD_V2;
        }
        return normalizeFreezeMethod(freezeMethod);
    }

    /** Maps persisted methods to the compact UI list of executable methods. */
    public static int freezeMethodToUiSelection(int freezeMethod) {
        return switch (normalizeFreezeMethod(freezeMethod)) {
            case FREEZE_METHOD_V2 -> 1;
            case FREEZE_METHOD_V1 -> 2;
            case FREEZE_METHOD_SIGSTOP -> 3;
            default -> 0;
        };
    }

    /** Keeps the UI selection independent from legacy persisted method values. */
    public static int uiSelectionToFreezeMethod(int selection) {
        return switch (selection) {
            case 1 -> FREEZE_METHOD_V2;
            case 2 -> FREEZE_METHOD_V1;
            case 3 -> FREEZE_METHOD_SIGSTOP;
            default -> FREEZE_METHOD_AUTO;
        };
    }

    public static boolean isV2FreezeMethod(int freezeMethod) {
        return normalizeFreezeMethod(freezeMethod) == FREEZE_METHOD_V2;
    }

    /**
     * A persisted V1 selection on a device without a cgroup v1 {@code freezer.state} interface
     * freezes nothing at all, so the settings page coerces it back to 综合 instead of leaving a
     * configuration that looks enabled and silently does nothing.
     */
    public static int migrateUnsupportedFreezeMethod(int freezeMethod, boolean v1Available) {
        if (!v1Available && normalizeFreezeMethod(freezeMethod) == FREEZE_METHOD_V1) {
            return FREEZE_METHOD_AUTO;
        }
        return freezeMethod;
    }

    public static int normalizePreferV2Mode(int preferV2Mode) {
        return preferV2Mode == 1 ? 1 : 0;
    }

    public static boolean shouldCompact(GlobalSettings settings) {
        return settings != null && settings.memoryCompact && settings.compactMode > 0;
    }

    public static int normalizeEnabledCompactMode(int compactMode) {
        return switch (compactMode) {
            case 1, 2, 3 -> compactMode;
            default -> 3;
        };
    }

    public static long compactDelayMs(GlobalSettings settings) {
        if (settings == null || settings.compactDelay <= 0) {
            return 0L;
        }
        return settings.compactDelay * 1000L;
    }

    public static boolean shouldRunMemoryReclaim(GlobalSettings settings, int usedPercent) {
        return shouldRunMemoryReclaim(settings, usedPercent, 0L, 0L);
    }

    static boolean shouldRunMemoryReclaim(GlobalSettings settings, int usedPercent, long lastRunAt, long now) {
        if (settings == null || !settings.memoryManagement) {
            return false;
        }
        int threshold = settings.memoryThreshold <= 0 ? 75 : settings.memoryThreshold;
        if (usedPercent < threshold) {
            return false;
        }
        return lastRunAt <= 0L || now - lastRunAt >= MEMORY_RECLAIM_COOLDOWN_MS;
    }

    public static boolean isMemoryReclaimWhitelisted(String packageName, GlobalSettings settings) {
        return packageName != null
                && settings != null
                && settings.memoryThresholdWhitelistApp != null
                && settings.memoryThresholdWhitelistApp.contains(packageName);
    }

    // Some OEM builds ship the platform app-compaction switch turned off. On the test device the
    // ROM compiled in a false default while leaving the device_config entry unset, so the read
    // has to inspect the live value ActivityManagerService reports rather than the stored flag.
    // CachedAppOptimizer then throws internally on every request and the feature is silently
    // lost; restoring the flag with the command below made compaction work immediately.
    static final String PLATFORM_COMPACTION_FLAG = "activity_manager use_compaction";

    public static String platformCompactionReadCommand() {
        return "dumpsys activity 2>/dev/null | awk '/use_compaction=/{sub(/.*use_compaction=/,\"\");"
                + " sub(/ .*/,\"\"); print; exit}'";
    }

    public static String platformCompactionEnableCommand() {
        return "device_config put " + PLATFORM_COMPACTION_FLAG + " true";
    }

    /** Whether the reported live value asks for a repair: compaction enabled, platform false. */
    public static boolean shouldEnablePlatformCompaction(GlobalSettings settings, String reportedValue) {
        return settings != null
                && settings.memoryCompact
                && reportedValue != null
                && "false".equals(reportedValue.trim());
    }

    // The OPLUS binder-thaw event channel is the `hans` daemon (kernel -> netlink ->
    // OplusHansManager -> our hook). Verified on the test device 2026-10-14: with the daemon
    // stopped the kernel logs `hans_report: genlmsg_unicast failed! err = -111` for every event
    // (1000+) and zero binder thaws ever arrive; starting the daemon cleared the failures
    // immediately. The ROM stops it via property flips and does not always restart it, so the
    // module restores it under the exact gates its hook uses.
    static final int HANS_BACKEND_PERSISTED = 103;

    public static String hansDaemonStateCommand() {
        return "getprop init.svc.hans";
    }

    /**
     * The ROM starts the daemon from the property trigger in {@code hans.rc}; the explicit
     * {@code ctl.start} covers the case where the property already reads true but the service
     * is stopped (a no-op property set never fires the trigger). Both are idempotent.
     */
    public static String hansDaemonStartCommand() {
        return "setprop sys.hans.enable true; setprop ctl.start hans";
    }

    /**
     * Repair only when the user actually runs the Hans backend, and only when the daemon is
     * not running. {@code getprop} returns an empty string for a service that was never started
     * (observed on the test device: the daemon was never brought up after a cold boot, and the
     * kernel dropped every event with {@code genlmsg_unicast failed err=-111}); treating only
     * "stopped" as repairable missed exactly that state.
     */
    public static boolean shouldRepairHansDaemon(GlobalSettings settings, String reportedState) {
        if (settings == null
                || settings.advancedFreezeBackend != HANS_BACKEND_PERSISTED
                || !settings.proMode
                || settings.liteMode
                || settings.fullyAutomatic
                || reportedState == null) {
            return false;
        }
        String state = reportedState.trim();
        return "stopped".equals(state) || state.isEmpty();
    }

    private static Set<String> packagesFromKeys(Set<String> keys) {
        return DozeWhitelistRestorePolicy.packagesFromKeys(keys);
    }

}
