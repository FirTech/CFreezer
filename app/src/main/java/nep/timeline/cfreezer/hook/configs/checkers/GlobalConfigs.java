package nep.timeline.cfreezer.hook.configs.checkers;

import android.location.LocationManager;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.backend.BackendSelectionDecision;
import nep.timeline.cfreezer.hook.backend.FreezeBackendType;
import nep.timeline.cfreezer.hook.backend.FreezeBackendRegistry;
import nep.timeline.cfreezer.hook.backend.NetworkUnfreezeCapability;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;

public class GlobalConfigs {
    private static final long DEFAULT_FREEZE_INTERVAL = 5000L;
    private static final long DEFAULT_TEMPORARY_INTERVAL = 3000L;

    public static long freezeInterval() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return positiveOrDefault(settings == null ? 0 : settings.freezeInterval, DEFAULT_FREEZE_INTERVAL);
    }

    public static long temporaryInterval() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return positiveOrDefault(settings == null ? 0 : settings.temporaryInterval, DEFAULT_TEMPORARY_INTERVAL);
    }

    public static long binderInterval() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return positiveOrDefault(settings == null ? 0 : settings.binderInterval, DEFAULT_TEMPORARY_INTERVAL);
    }

    public static boolean blockBackgroundAutostart() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.blockBackgroundAutostart;
    }

    public static boolean ignorePushBroadcasts() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.ignorePushBroadcasts;
    }

    public static boolean isAllowedBroadcastIntent(String action) {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.allowBroadcastIntents != null && settings.allowBroadcastIntents.contains(action);
    }

    public static boolean shouldTemporaryUnfreezeBroadcast(String action) {
        GlobalSettings settings = GlobalVars.globalSettings;
        return BroadcastUnfreezePolicy.shouldTemporaryUnfreeze(
                action,
                settings != null && settings.ignorePushBroadcasts,
                settings == null ? null : settings.allowBroadcastIntents
        );
    }

    public static boolean disableClearTask() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.disableClearTask;
    }

    public static boolean foregroundLastAppWhenScreenOff() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.foregroundLastAppWhenScreenOff;
    }

    /**
     * Whether the module should hold the device in Doze.
     *
     * <p>This reads the {@code useDoze} switch the UI offers ("使用 Freezer 的 Doze"). While it is on,
     * the device is kept in Doze unconditionally -- screen state and charger state are deliberately
     * not consulted, because the switch means "the device stays in Doze", not "the platform may
     * decide when to doze". The core re-arms the force on screen and charger events, and the Doze
     * card's growing idle time is the visible sign that it is in effect.
     */
    public static boolean dozeForcedWhileScreenOff() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && settings.useDoze;
    }

    public static int getProviderProcessingMode() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings == null ? 0 : settings.getProviderProcessingMode;
    }

    public static boolean shouldComputeOom() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null
                && settings.proMode
                && !settings.liteMode
                && !settings.fullyAutomatic;
    }

    public static boolean shouldPreFreezeMemoryTrim() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null
                && settings.preFreezeMemoryTrim
                && settings.proMode
                && !settings.liteMode
                && !settings.fullyAutomatic;
    }

    public static boolean shouldKeepLocationProvider(String provider) {
        if (provider == null)
            return false;

        GlobalSettings settings = GlobalVars.globalSettings;
        return LocationManager.GPS_PROVIDER.equals(provider)
                || settings == null
                || settings.allowNonHighAccuracyLocation;
    }

    public static boolean shouldStartAndroidBinderHooks() {
        FreezeBackendType backend = eventBackend();
        return backend == FreezeBackendType.MILLET || backend == FreezeBackendType.HANS;
    }

    public static boolean shouldStartKernelBinderService() {
        return eventBackend() == FreezeBackendType.REKERNEL_KERNEL;
    }

    /** The backend the event pipeline actually honours, for diagnostics. */
    public static String eventBackendName() {
        return eventBackendDecision().active().name();
    }

    public static boolean shouldHandleAndroidBinderEvent() {
        FreezeBackendType backend = eventBackend();
        return backend == FreezeBackendType.MILLET || backend == FreezeBackendType.HANS;
    }

    public static boolean shouldHandleKernelBinderEvent() {
        return eventBackend() == FreezeBackendType.REKERNEL_KERNEL;
    }

    /** Packet events are optional and only active while a supported selected backend is live. */
    public static boolean shouldHandleNetworkUnfreeze() {
        return NetworkUnfreezeCapability.supports(eventBackendDecision().active());
    }

    public static boolean shouldHandleKernelNetworkEvent() {
        return shouldHandleNetworkUnfreeze() && eventBackend() == FreezeBackendType.REKERNEL_KERNEL;
    }

    public static boolean shouldHandleMilletEvent() {
        return eventBackend() == FreezeBackendType.MILLET;
    }

    public static boolean shouldHandleMilletNetworkEvent() {
        return shouldHandleNetworkUnfreeze() && eventBackend() == FreezeBackendType.MILLET;
    }

    public static boolean shouldHandleHansEvent() {
        return eventBackend() == FreezeBackendType.HANS;
    }

    public static boolean shouldHandleHansNetworkEvent() {
        return shouldHandleNetworkUnfreeze() && eventBackend() == FreezeBackendType.HANS;
    }

    public static boolean shouldHandleVivoEvent() {
        return eventBackend() == FreezeBackendType.VIVO;
    }

    public static boolean shouldHandleVivoNetworkEvent() {
        return shouldHandleNetworkUnfreeze() && eventBackend() == FreezeBackendType.VIVO;
    }

    private static FreezeBackendType eventBackend() {
        return eventBackendDecision().configured();
    }

    private static BackendSelectionDecision eventBackendDecision() {
        GlobalSettings settings = GlobalVars.globalSettings;
        int persistedBackend = settings == null
                ? FreezeBackendType.AUTO.persistedValue()
                : settings.advancedFreezeBackend;
        FreezeBackendType requested = FreezeBackendType.fromAdvancedPersisted(persistedBackend);
        boolean available = FreezeBackendRegistry
                .capabilityOf(requested, FreezeBackendRegistry.capabilities())
                .available();
        return BackendSelectionDecision.resolve(
                persistedBackend,
                settings != null && settings.proMode,
                settings != null && settings.liteMode,
                settings != null && settings.fullyAutomatic,
                available
        );
    }

    private static long positiveOrDefault(long value, long defaultValue) {
        return value > 0 ? value : defaultValue;
    }
}
