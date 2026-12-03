package nep.timeline.cfreezer.hook.configs.settings;

import com.google.gson.annotations.SerializedName;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class ApplicationSettings {
    public static final int OOM_ADJ_SCHEMA_VERSION = 2;
    @SerializedName("linkSharedUid")
    public java.util.Map<String, Boolean> linkSharedUid = new java.util.HashMap<>();
    @SerializedName("whiteApps")
    public Set<String> whiteApps = new HashSet<>(Set.of("com.tencent.mm#0", "com.tencent.mm#999"));
    @SerializedName("backgroundLevelApps")
    public Map<String, Integer> backgroundLevelApps = new HashMap<>();
    @SerializedName("blackSystemApps")
    public Set<String> blackSystemApps = new HashSet<>();
    @SerializedName("whiteProcessList")
    public Set<String> whiteProcessList = new HashSet<>();
    @SerializedName("killProcessList")
    public Set<String> killProcessList = new HashSet<>();
    @SerializedName("socketApps")
    public Set<String> socketApps = new HashSet<>();
    @SerializedName("netReceiveApps")
    public Set<String> netReceiveApps = new HashSet<>();
    @SerializedName("networkCheckApps")
    public Set<String> networkCheckApps = new HashSet<>();
    @SerializedName("networkSentinelApps")
    public Set<String> networkSentinelApps = new HashSet<>();
    @SerializedName("pushBroadcastOverrides")
    public Map<String, Boolean> pushBroadcastOverrides = new HashMap<>();
    @SerializedName("idleApps")
    public Set<String> idleApps = new HashSet<>();
    @SerializedName("intervalUnfreezeApps")
    public Map<String, Integer> intervalUnfreezeApps = new HashMap<>();
    @SerializedName("binderFreezeApps")
    public Set<String> binderFreezeApps = new HashSet<>();
    @SerializedName("backgroundPlayApps")
    public Set<String> backgroundPlayApps = new HashSet<>();
    @SerializedName("disabledBackgroundPlayApps")
    public Set<String> disabledBackgroundPlayApps = new HashSet<>();
    @SerializedName("forceNoExemptApps")
    public Set<String> forceNoExemptApps = new HashSet<>();
    @SerializedName("backgroundIntentApps")
    public Set<String> backgroundIntentApps = new HashSet<>();
    @SerializedName("notificationKeepApps")
    public Set<String> notificationKeepApps = new HashSet<>();
    @SerializedName("locationCheckApps")
    public Map<String, Integer> locationCheckApps = new HashMap<>();
    @SerializedName("ignoreRecordingApps")
    public Set<String> ignoreRecordingApps = new HashSet<>();
    @SerializedName("oomPriorityApps")
    public Map<String, Integer> oomPriorityApps = new HashMap<>();
    @SerializedName("oomAdjSchemaVersion")
    public int oomAdjSchemaVersion;
    @SerializedName("bluetoothCheckApps")
    public Set<String> bluetoothCheckApps = new HashSet<>();
    @SerializedName("limitedFrozenWakeApps")
    public Set<String> limitedFrozenWakeApps = new HashSet<>();
    @SerializedName("ignoreBinderApps")
    public Set<String> ignoreBinderApps = new HashSet<>();
}
