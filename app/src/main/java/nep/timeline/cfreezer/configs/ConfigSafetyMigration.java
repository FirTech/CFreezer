package nep.timeline.cfreezer.configs;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.constant.CommonConstants;
import nep.timeline.cfreezer.hook.backend.FreezeBackendType;
import nep.timeline.cfreezer.shared.util.HardProtectionPolicy;

public final class ConfigSafetyMigration {
    public static final int CURRENT_BOOT_SAFE_VERSION = 3;
    private static final int MEMORY_COMPACTION_CAPABILITY_VERSION = 1;

    private static final Set<String> IMMUTABLE_SYSTEM_PACKAGES = Set.of(
            CommonConstants.NATIVE_PACKAGE_NAME,
            CommonConstants.ANDROID,
            CommonConstants.SHELL,
            "com.android.systemui"
    );

    private ConfigSafetyMigration() {
    }

    public static boolean migrate(GlobalSettings globalSettings, ApplicationSettings applicationSettings) {
        boolean changed = false;

        if (globalSettings != null) {
            changed |= normalizeGlobalSettings(globalSettings);
        }

        if (applicationSettings != null) {
            changed |= normalizeApplicationSettings(applicationSettings);
        }

        return changed;
    }

    private static boolean normalizeGlobalSettings(GlobalSettings settings) {
        boolean changed = false;

        // Earlier releases exposed this switch while no usable compaction backend existed.
        // Do not turn on the newly available AMS operation without a fresh user opt-in.
        if (settings.memoryCompactionCapabilityVersion < MEMORY_COMPACTION_CAPABILITY_VERSION) {
            settings.memoryCompact = false;
            settings.memoryCompactionCapabilityVersion = MEMORY_COMPACTION_CAPABILITY_VERSION;
            changed = true;
        }

        if (settings.bootSafeMigrationVersion < 1) {
            settings.fullyAutomatic = false;
            settings.bootFreeze = false;
            settings.binderMode = 5;
            settings.getProviderProcessingMode = 0;
            settings.foregroundLastAppWhenScreenOff = false;
            settings.disableClearTask = false;
            settings.memoryManagement = false;
            settings.useDoze = false;
            settings.extremeStandbyMode = false;
            settings.bootSafeMigrationVersion = 1;
            changed = true;
        }

        if (settings.bootSafeMigrationVersion < 2) {
            settings.superStandbyMode = false;
            settings.bootSafeMigrationVersion = 2;
            changed = true;
        }

        // Log sinks became single-target in 3.1: framework mode used to also mirror into the
        // module journal. The journal is the only sink a plain user can read, so the default
        // moves there; the version stamp also re-runs the write once for configs still on 0/2.
        if (settings.bootSafeMigrationVersion < CURRENT_BOOT_SAFE_VERSION) {
            if (settings.logPrintMode == GlobalSettings.LOG_PRINT_MODE_FRAMEWORK) {
                settings.logPrintMode = GlobalSettings.LOG_PRINT_MODE_FILE;
            }
            settings.bootSafeMigrationVersion = CURRENT_BOOT_SAFE_VERSION;
            changed = true;
        }

        int normalizedBinderMode = normalizeBinderMode(settings.binderMode);
        if (settings.binderMode != normalizedBinderMode) {
            settings.binderMode = normalizedBinderMode;
            changed = true;
        }

        int normalizedAdvancedBackend = FreezeBackendType.fromAdvancedPersisted(settings.advancedFreezeBackend).persistedValue();
        if (settings.advancedFreezeBackend != normalizedAdvancedBackend) {
            settings.advancedFreezeBackend = normalizedAdvancedBackend;
            changed = true;
        }

        int normalizedProviderMode = normalizeProviderMode(settings.getProviderProcessingMode);
        if (settings.getProviderProcessingMode != normalizedProviderMode) {
            settings.getProviderProcessingMode = normalizedProviderMode;
            changed = true;
        }

        int normalizedThemeMode = normalizeThemeMode(settings.themeMode);
        if (settings.themeMode != normalizedThemeMode) {
            settings.themeMode = normalizedThemeMode;
            changed = true;
        }

        if (settings.globalBackgroundOomAdj != Integer.MIN_VALUE
                && (settings.globalBackgroundOomAdj < 0 || settings.globalBackgroundOomAdj > 999)) {
            settings.globalBackgroundOomAdj = Integer.MIN_VALUE;
            changed = true;
        }

        int normalizedNavigationStyle = Math.max(0, Math.min(2, settings.navigationStyle));
        if (settings.navigationStyle != normalizedNavigationStyle) {
            settings.navigationStyle = normalizedNavigationStyle;
            changed = true;
        }
        if (settings.navigationStyle != 2 && settings.blurUI) {
            settings.blurUI = false;
            changed = true;
        }

        int normalizedBlurIntensity = normalizeBlurIntensity(settings.blurIntensity);
        if (settings.blurIntensity != normalizedBlurIntensity) {
            settings.blurIntensity = normalizedBlurIntensity;
            changed = true;
        }

        long freezeInterval = normalizeInterval(settings.freezeInterval, 5000L);
        if (settings.freezeInterval != freezeInterval) {
            settings.freezeInterval = freezeInterval;
            changed = true;
        }

        long temporaryInterval = normalizeInterval(settings.temporaryInterval, 3000L);
        if (settings.temporaryInterval != temporaryInterval) {
            settings.temporaryInterval = temporaryInterval;
            changed = true;
        }

        long binderInterval = normalizeInterval(settings.binderInterval, 3000L);
        if (settings.binderInterval != binderInterval) {
            settings.binderInterval = binderInterval;
            changed = true;
        }

        return changed;
    }

    private static boolean normalizeApplicationSettings(ApplicationSettings settings) {
        boolean changed = false;

        if (settings.whiteApps == null) {
            settings.whiteApps = new HashSet<>();
            changed = true;
        }
        changed |= removeImmutableSystemPackages(settings.blackSystemApps);
        changed |= removeImmutableSystemPackages(settings.killProcessList);

        if (settings.backgroundLevelApps == null) {
            settings.backgroundLevelApps = new HashMap<>();
            changed = true;
        }
        if (settings.blackSystemApps == null) {
            settings.blackSystemApps = new HashSet<>();
            changed = true;
        }
        if (settings.whiteProcessList == null) {
            settings.whiteProcessList = new HashSet<>();
            changed = true;
        }
        if (settings.killProcessList == null) {
            settings.killProcessList = new HashSet<>();
            changed = true;
        }
        if (settings.socketApps == null) {
            settings.socketApps = new HashSet<>();
            changed = true;
        }
        if (settings.netReceiveApps == null) {
            settings.netReceiveApps = new HashSet<>();
            changed = true;
        }
        if (settings.networkCheckApps == null) {
            settings.networkCheckApps = new HashSet<>();
            changed = true;
        }
        if (settings.networkSentinelApps == null) {
            settings.networkSentinelApps = new HashSet<>();
            changed = true;
        }
        if (settings.pushBroadcastOverrides == null) {
            settings.pushBroadcastOverrides = new HashMap<>();
            changed = true;
        }
        if (settings.idleApps == null) {
            settings.idleApps = new HashSet<>();
            changed = true;
        }
        if (settings.intervalUnfreezeApps == null) {
            settings.intervalUnfreezeApps = new HashMap<>();
            changed = true;
        }
        if (settings.binderFreezeApps == null) {
            settings.binderFreezeApps = new HashSet<>();
            changed = true;
        }
        if (settings.backgroundPlayApps == null) {
            settings.backgroundPlayApps = new HashSet<>();
            changed = true;
        }
        if (settings.disabledBackgroundPlayApps == null) {
            settings.disabledBackgroundPlayApps = new HashSet<>();
            changed = true;
        }
        if (settings.forceNoExemptApps == null) {
            settings.forceNoExemptApps = new HashSet<>();
            changed = true;
        }
        if (settings.backgroundIntentApps == null) {
            settings.backgroundIntentApps = new HashSet<>();
            changed = true;
        }
        if (settings.notificationKeepApps == null) {
            settings.notificationKeepApps = new HashSet<>();
            changed = true;
        }
        if (settings.locationCheckApps == null) {
            settings.locationCheckApps = new HashMap<>();
            changed = true;
        }
        if (settings.limitedFrozenWakeApps == null) {
            settings.limitedFrozenWakeApps = new HashSet<>();
            changed = true;
        }
        if (settings.ignoreRecordingApps == null) {
            settings.ignoreRecordingApps = new HashSet<>();
            changed = true;
        }
        if (settings.oomPriorityApps == null) {
            settings.oomPriorityApps = new HashMap<>();
            changed = true;
        }
        changed |= migrateLegacyOomPriorityApps(settings);
        changed |= migrateLegacyFreezeStrategy(settings);
        if (settings.bluetoothCheckApps == null) {
            settings.bluetoothCheckApps = new HashSet<>();
            changed = true;
        }
        if (settings.ignoreBinderApps == null) {
            settings.ignoreBinderApps = new HashSet<>();
            changed = true;
        }

        changed |= removeDisabledIntervalUnfreeze(settings.intervalUnfreezeApps);
        return changed;
    }

    private static boolean migrateLegacyOomPriorityApps(ApplicationSettings settings) {
        if (settings.oomAdjSchemaVersion >= ApplicationSettings.OOM_ADJ_SCHEMA_VERSION) {
            return false;
        }
        for (Map.Entry<String, Integer> entry : settings.oomPriorityApps.entrySet()) {
            Integer value = entry.getValue();
            if (value == null) {
                continue;
            }
            if (value == 1) {
                entry.setValue(800);
            } else if (value == 2) {
                entry.setValue(800);
            } else if (value == 699 || value == 799) {
                entry.setValue(800);
            }
        }
        settings.oomAdjSchemaVersion = ApplicationSettings.OOM_ADJ_SCHEMA_VERSION;
        return true;
    }

    private static boolean migrateLegacyFreezeStrategy(ApplicationSettings settings) {
        boolean changed = false;
        for (String key : settings.forceNoExemptApps) {
            if (key != null) {
                settings.backgroundLevelApps.put(key, 1);
                changed = true;
            }
        }
        if (!settings.forceNoExemptApps.isEmpty()) {
            settings.forceNoExemptApps.clear();
            changed = true;
        }
        if (!settings.binderFreezeApps.isEmpty()) {
            settings.binderFreezeApps.clear();
            changed = true;
        }
        return changed;
    }

    private static int normalizeBinderMode(int mode) {
        return switch (mode) {
            case 0, 2, 3, 5 -> mode;
            default -> 5;
        };
    }

    private static int normalizeProviderMode(int mode) {
        return mode >= 0 && mode <= 4 ? mode : 0;
    }

    private static int normalizeThemeMode(int mode) {
        return mode >= 0 && mode <= 2 ? mode : 0;
    }

    private static int normalizeBlurIntensity(int intensity) {
        return Math.max(0, Math.min(intensity, 100));
    }

    private static long normalizeInterval(long interval, long fallback) {
        if (interval <= 0)
            return fallback;
        return Math.min(interval, 60_000L);
    }

    private static boolean removeDisabledIntervalUnfreeze(Map<String, Integer> apps) {
        if (apps == null)
            return false;

        boolean changed = false;
        Iterator<Map.Entry<String, Integer>> iterator = apps.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Integer> entry = iterator.next();
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) {
                iterator.remove();
                changed = true;
            }
        }
        return changed;
    }

    private static boolean removeImmutableSystemPackages(Set<String> keys) {
        if (keys == null)
            return false;

        boolean changed = false;
        Iterator<String> iterator = keys.iterator();
        while (iterator.hasNext()) {
            String key = iterator.next();
            if (isImmutableSystemPackageKey(key)) {
                iterator.remove();
                changed = true;
            }
        }
        return changed;
    }

    private static boolean isImmutableSystemPackageKey(String key) {
        if (key == null)
            return true;

        String packageName = key;
        int split = key.indexOf('#');
        if (split >= 0)
            packageName = key.substring(0, split);

        return IMMUTABLE_SYSTEM_PACKAGES.contains(packageName)
                || HardProtectionPolicy.isHardProtectedPackage(packageName);
    }
}
