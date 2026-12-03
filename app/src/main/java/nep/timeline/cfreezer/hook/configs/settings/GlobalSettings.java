package nep.timeline.cfreezer.hook.configs.settings;

import com.google.gson.annotations.SerializedName;

import java.util.HashSet;
import java.util.Set;

public class GlobalSettings {
    /** Framework=0, file=1, close=2. The default is the file journal: single sink, so no
     * cross-process logging lands on system_server hot paths. */
    public static final int LOG_PRINT_MODE_FRAMEWORK = 0;
    public static final int LOG_PRINT_MODE_FILE = 1;
    public static final int LOG_PRINT_MODE_CLOSE = 2;

    @SerializedName("bootSafeMigrationVersion")
    public int bootSafeMigrationVersion;
    @SerializedName("mainType")
    public int mainType;
    @SerializedName("appListIgnoreSystem")
    public boolean appListIgnoreSystem;
    /** Whether the one-line "what does this do" hints are drawn under settings and list menus. */
    @SerializedName("showSettingHints")
    public boolean showSettingHints = true;
    @SerializedName("enablePredictiveBack")
    public boolean enablePredictiveBack = true;
    @SerializedName("navigationStyle")
    public int navigationStyle;
    @SerializedName("blurUI")
    public boolean blurUI;
    @SerializedName("blurIntensity")
    public int blurIntensity = 50;
    @SerializedName("themeMode")
    public int themeMode;
    @SerializedName("fullyAutomatic")
    public boolean fullyAutomatic;
    @SerializedName("preferV2Mode")
    public int preferV2Mode;
    @SerializedName("freezeMethod")
    public int freezeMethod;
    @SerializedName("freezeMethodSchemaVersion")
    public int freezeMethodSchemaVersion;
    @SerializedName("advancedFreezeBackend")
    public int advancedFreezeBackend;
    @SerializedName("logPrintMode")
    public int logPrintMode = LOG_PRINT_MODE_FILE;
    @SerializedName("logLevelMode")
    public int logLevelMode;
    @SerializedName("logLanguageMode")
    public int logLanguageMode;
    @SerializedName("bootFreeze")
    public boolean bootFreeze;
    @SerializedName("liveUpdate")
    public boolean liveUpdate;
    @SerializedName("commandInject")
    public boolean commandInject;
    @SerializedName("allowNonHighAccuracyLocation")
    public boolean allowNonHighAccuracyLocation = true;
    @SerializedName("ignoreXposedModule")
    public boolean ignoreXposedModule = true;
    @SerializedName("notificationKeep")
    public boolean notificationKeep = true;
    @SerializedName("foregroundLastAppWhenScreenOff")
    public boolean foregroundLastAppWhenScreenOff;
    @SerializedName("binderFreeze")
    public boolean binderFreeze;
    @SerializedName("binderMode")
    public int binderMode;
    @SerializedName("blockBackgroundAutostart")
    public boolean blockBackgroundAutostart;
    @SerializedName("pushBroadcastUnfreeze")
    public boolean pushBroadcastUnfreeze;
    // Legacy global stop, used only to retain the effective status of legacy push entries.
    @SerializedName("ignorePushBroadcasts")
    public boolean ignorePushBroadcasts;
    @SerializedName("getProviderProcessingMode")
    public int getProviderProcessingMode;
    @SerializedName("useDoze")
    public boolean useDoze;
    /**
     * Re-applies the user's Doze whitelist after boot. MIUI rebuilds the list on every boot and
     * drops the entries added by hand, so a manual whitelist only lasted until the next restart.
     */
    @SerializedName("fcmfix")
    public boolean fcmfix;
    @SerializedName("blockAutoClear")
    public boolean blockAutoClear;
    @SerializedName("relaunchOnNotificationClick")
    public boolean relaunchOnNotificationClick;
    @SerializedName("disableClearTask")
    public boolean disableClearTask;
    @SerializedName("memoryCompact")
    public boolean memoryCompact;
    @SerializedName("memoryCompactionCapabilityVersion")
    public int memoryCompactionCapabilityVersion;
    @SerializedName("preFreezeMemoryTrim")
    public boolean preFreezeMemoryTrim;
    @SerializedName("memoryManagement")
    public boolean memoryManagement;
    @SerializedName("keepAllProcessAlive")
    public boolean keepAllProcessAlive;
    @SerializedName("compactMode")
    public int compactMode;
    @SerializedName("compactDelay")
    public int compactDelay = 8;
    @SerializedName("compactThrottle")
    public int compactThrottle = 30;
    @SerializedName("memoryThreshold")
    public int memoryThreshold = 75;
    @SerializedName("memoryReclaimThreshold")
    public int memoryReclaimThreshold = 60;
    @SerializedName("memoryThresholdWhitelistApp")
    public Set<String> memoryThresholdWhitelistApp = new HashSet<>(Set.of("com.tencent.mm", "com.tencent.mobileqq"));
    @SerializedName("batteryOptControlMode")
    public int batteryOptControlMode;
    @SerializedName("suExecute")
    public boolean suExecute;
    @SerializedName("disableForceTotalFreeze")
    public boolean disableForceTotalFreeze;
    @SerializedName("backgroundIntent")
    public boolean backgroundIntent;
    @SerializedName("computeOOM")
    public boolean computeOOM;
    @SerializedName("globalBackgroundOomAdj")
    public int globalBackgroundOomAdj = Integer.MIN_VALUE;
    @SerializedName("compatibleMode")
    public boolean compatibleMode = true;
    @SerializedName("disablePowerSaveMode")
    public boolean disablePowerSaveMode;
    @SerializedName("extremeStandbyMode")
    public boolean extremeStandbyMode;
    @SerializedName("superStandbyMode")
    public boolean superStandbyMode;
    @SerializedName("dumpThaw")
    public boolean dumpThaw;
    @SerializedName("freezeInterval")
    public long freezeInterval = 5000;
    @SerializedName("temporaryInterval")
    public long temporaryInterval = 3000;
    @SerializedName("binderInterval")
    public long binderInterval = 3000;
    @SerializedName("flymeInterval")
    public long flymeInterval = 5000;
    @SerializedName("batteryOptIgnoreProMode")
    public boolean batteryOptIgnoreProMode;
    @SerializedName("proMode")
    public boolean proMode;
    @SerializedName("liteMode")
    public boolean liteMode = true;
    @SerializedName("netlinkUnit")
    public int netlinkUnit;
    @SerializedName("searchNetlinkUnit")
    public boolean searchNetlinkUnit = true;
    @SerializedName("allowBroadcastIntents")
    public Set<String> allowBroadcastIntents = new HashSet<>();
    @SerializedName("networkSpeedCheck")
    public boolean networkSpeedCheck;
    @SerializedName("networkSpeedThreshold")
    public int networkSpeedThreshold = 102400;
    /** Comma-separated home card ids; see {@code HomeCardLayout}. A string rather than a list so
     * the shared config schema stays on already-round-tripped types. */
    @SerializedName("homeCardOrder")
    public String homeCardOrder = "";
}
