package nep.timeline.cfreezer.hook.configs.checkers;

import java.util.Set;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.utils.OomPriorityPolicy;
import nep.timeline.cfreezer.shared.util.PushBroadcastPreference;

public class AppConfigs {
    public static final int BACKGROUND_OOM_ADJ_DEFAULT = Integer.MIN_VALUE;
    public static final int BACKGROUND_OOM_ADJ_MIN = 0;
    public static final int BACKGROUND_OOM_ADJ_MAX = 999;
    public static final int BACKGROUND_LEVEL_VISIBLE = 0;
    public static final int BACKGROUND_LEVEL_FORCE = 1;
    public static final int BACKGROUND_LEVEL_FOREGROUND_SERVICE = 2;

    public static boolean isWhiteApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.whiteApps, key(pkg, userId));
    }

    public static boolean isBlackSystemApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.blackSystemApps, key(pkg, userId));
    }

    public static boolean hasFrozenWakeRestrictions() {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && settings.limitedFrozenWakeApps != null
                && !settings.limitedFrozenWakeApps.isEmpty();
    }

    public static boolean limitsFrozenWake(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.limitedFrozenWakeApps, key(pkg, userId));
    }

    public static boolean isIgnoreRecordingApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.ignoreRecordingApps, key(pkg, userId));
    }

    public static boolean isIgnoreBinderApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.ignoreBinderApps, key(pkg, userId));
    }

    public static boolean isBinderFreezeApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (GlobalVars.globalSettings != null && GlobalVars.globalSettings.binderFreeze)
            return true;

        return settings != null && contains(settings.binderFreezeApps, key(pkg, userId));
    }

    public static boolean isSocketApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        String key = key(pkg, userId);
        // Either legacy opt-in enables the combined background network protection.
        return settings != null
                && (contains(settings.socketApps, key) || contains(settings.networkCheckApps, key));
    }

    public static boolean isNetworkReceiveApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.netReceiveApps, key(pkg, userId));
    }

    public static boolean isNetworkSentinelApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.networkSentinelApps, key(pkg, userId));
    }

    /**
     * Whether the user enabled network detection for this application. The detection is a global
     * switch plus a per-application opt-in: with the global switch off, no application is watched.
     */
    public static boolean isNetworkSpeedAllowed(String pkg, int userId) {
        return GlobalVars.globalSettings != null
                && GlobalVars.globalSettings.networkSpeedCheck
                && isSocketApp(pkg, userId);
    }

    /** Whether any application currently opts in; lets the detector skip all work when idle. */
    public static boolean hasAnyNetworkSpeedApps() {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (settings == null || GlobalVars.globalSettings == null || !GlobalVars.globalSettings.networkSpeedCheck)
            return false;
        return (settings.socketApps != null && !settings.socketApps.isEmpty())
                || (settings.networkCheckApps != null && !settings.networkCheckApps.isEmpty());
    }

    public static boolean isPushBroadcastUnfreezeApp(String pkg, int userId) {
        GlobalSettings global = GlobalVars.globalSettings;
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return PushBroadcastPreference.enabled(global != null && global.pushBroadcastUnfreeze,
                GlobalConfigs.ignorePushBroadcasts(), settings == null ? null : settings.networkSentinelApps,
                settings == null ? null : settings.pushBroadcastOverrides, key(pkg, userId));
    }

    /**
     * An application entry reverses the global default: opt in while the global switch is off,
     * and opt out while it is on. This preserves the original Freezer configuration semantics.
     */
    public static boolean shouldTemporaryUnfreezeForExplicitIntent(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        boolean globalDefault = GlobalVars.globalSettings != null
                && GlobalVars.globalSettings.backgroundIntent;
        boolean applicationOverride = settings != null
                && contains(settings.backgroundIntentApps, key(pkg, userId));
        return globalDefault != applicationOverride;
    }

    public static boolean isBackgroundPlayDisabled(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && contains(settings.disabledBackgroundPlayApps, key(pkg, userId));
    }

    public static boolean isForceNoExemptApp(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null
                && (contains(settings.forceNoExemptApps, key(pkg, userId))
                || isForceFreezeBackgroundLevel(pkg, userId));
    }

    public static boolean shouldRespectBackgroundAudio(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null
                && !contains(settings.disabledBackgroundPlayApps, key(pkg, userId));
    }

    public static boolean shouldRespectLocation(String pkg, int userId) {
        return locationCheckMode(pkg, userId) > 0;
    }

    public static int locationCheckMode(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (settings == null || settings.locationCheckApps == null)
            return 0;

        Integer mode = settings.locationCheckApps.get(key(pkg, userId));
        if (mode == null)
            return 0;

        return Math.max(0, Math.min(3, mode));
    }

    public static int backgroundLevel(String pkg, int userId) {
        return backgroundLevel(GlobalVars.applicationSettings, pkg, userId);
    }

    private static int backgroundLevel(ApplicationSettings settings, String pkg, int userId) {
        if (settings == null || settings.backgroundLevelApps == null)
            return BACKGROUND_LEVEL_VISIBLE;

        Integer level = settings.backgroundLevelApps.get(key(pkg, userId));
        if (level == null)
            return BACKGROUND_LEVEL_VISIBLE;

        if (level == BACKGROUND_LEVEL_FORCE || level == BACKGROUND_LEVEL_FOREGROUND_SERVICE)
            return level;
        return BACKGROUND_LEVEL_VISIBLE;
    }

    /**
     * One consistent read of the lists a freeze decision consults. Reading them through separate
     * accessors lets a config reload land between two lookups, so the same package could be seen as
     * both listed and not listed in a single decision. The reload swaps the settings object whole,
     * so holding that reference once is enough.
     */
    public static ListState listState(String pkg, int userId, String[] packagesForUid) {
        return listState(GlobalVars.applicationSettings, pkg, userId, packagesForUid);
    }

    static ListState listState(ApplicationSettings settings, String pkg, int userId, String[] packagesForUid) {
        if (settings == null || pkg == null)
            return new ListState(false, false, false);

        boolean whitelisted = contains(settings.whiteApps, key(pkg, userId));
        boolean blacklisted = contains(settings.blackSystemApps, key(pkg, userId));
        boolean forceNoExempt = isForceNoExempt(settings, pkg, userId);

        if (packagesForUid != null) {
            for (String sharedPackage : packagesForUid) {
                if (sharedPackage == null || sharedPackage.equals(pkg))
                    continue;
                // A shared UID is frozen as a whole, so any member carrying the declaration decides.
                blacklisted |= contains(settings.blackSystemApps, key(sharedPackage, userId));
                forceNoExempt |= isForceNoExempt(settings, sharedPackage, userId);
            }
        }

        return new ListState(whitelisted, blacklisted, forceNoExempt);
    }

    private static boolean isForceNoExempt(ApplicationSettings settings, String pkg, int userId) {
        return contains(settings.forceNoExemptApps, key(pkg, userId))
                || backgroundLevel(settings, pkg, userId) == BACKGROUND_LEVEL_FORCE;
    }

    public static boolean isForceFreezeBackgroundLevel(String pkg, int userId) {
        return backgroundLevel(pkg, userId) == BACKGROUND_LEVEL_FORCE;
    }

    /**
     * 无前台服务：确认目标没有前台服务后，才继续检查其他豁免。
     */
    public static boolean requiresNoForegroundService(String pkg, int userId) {
        return backgroundLevel(pkg, userId) == BACKGROUND_LEVEL_FOREGROUND_SERVICE;
    }

    public static long intervalUnfreezeDelayMs(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (settings == null || settings.intervalUnfreezeApps == null)
            return 0L;

        Integer delayMinutes = settings.intervalUnfreezeApps.get(key(pkg, userId));
        if (delayMinutes == null || delayMinutes <= 0)
            return 0L;

        return delayMinutes * 60_000L;
    }

    public static boolean isIntervalUnfreezeApp(String pkg, int userId) {
        return intervalUnfreezeDelayMs(pkg, userId) > 0L;
    }

    public static boolean isWhiteProcess(String processName, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && containsProcess(settings.whiteProcessList, processName, userId);
    }

    public static boolean isKillProcess(String processName, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings != null && containsProcess(settings.killProcessList, processName, userId);
    }

    public static int appBackgroundOomAdj(String pkg, int userId) {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        if (settings == null || settings.oomPriorityApps == null) {
            return BACKGROUND_OOM_ADJ_DEFAULT;
        }
        Integer adj = settings.oomPriorityApps.get(key(pkg, userId));
        if (adj == null) {
            return BACKGROUND_OOM_ADJ_DEFAULT;
        }
        if (settings.oomAdjSchemaVersion < ApplicationSettings.OOM_ADJ_SCHEMA_VERSION) {
            if (adj == 1) {
                adj = 799;
            } else if (adj == 2) {
                adj = 699;
            }
        }
        return isValidBackgroundOomAdj(adj) ? adj : BACKGROUND_OOM_ADJ_DEFAULT;
    }

    public static int backgroundOomAdj(String pkg, int userId) {
        GlobalSettings settings = GlobalVars.globalSettings;
        int globalAdj = settings == null
                ? BACKGROUND_OOM_ADJ_DEFAULT
                : settings.globalBackgroundOomAdj;
        return OomPriorityPolicy.resolveEffectiveAdj(
                appBackgroundOomAdj(pkg, userId),
                globalAdj
        );
    }

    public static boolean isValidBackgroundOomAdj(int adj) {
        return adj >= BACKGROUND_OOM_ADJ_MIN && adj <= BACKGROUND_OOM_ADJ_MAX;
    }

    private static boolean contains(Set<String> values, String key) {
        return values != null && values.contains(key);
    }

    private static boolean containsProcess(Set<String> values, String processName, int userId) {
        return contains(values, key(processName, userId)) || contains(values, processName);
    }

    private static String key(String pkg, int userId) {
        return pkg + "#" + userId;
    }

    /** The list membership a single freeze decision was made from. */
    public static final class ListState {
        public final boolean whitelisted;
        public final boolean blacklisted;
        public final boolean forceNoExempt;

        ListState(boolean whitelisted, boolean blacklisted, boolean forceNoExempt) {
            this.whitelisted = whitelisted;
            this.blacklisted = blacklisted;
            this.forceNoExempt = forceNoExempt;
        }
    }
}
