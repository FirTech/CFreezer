package nep.timeline.cfreezer.hook.backend;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Owns advanced-backend availability. AUTO is intentionally limited to the verified standard
 * backend chain and can never silently activate an OEM or kernel integration.
 */
public final class FreezeBackendRegistry {
    private static volatile Map<FreezeBackendType, BackendCapability> capabilities = emptyCapabilities();

    private FreezeBackendRegistry() {
    }

    public static FreezeBackendType select(
            FreezeBackendType requested,
            boolean professionalMode,
            Map<FreezeBackendType, BackendCapability> currentCapabilities
    ) {
        FreezeBackendType candidate = requested == null ? FreezeBackendType.AUTO : requested;
        if (!candidate.isAdvanced()) {
            return candidate;
        }
        BackendCapability capability = capabilityOf(candidate, currentCapabilities);
        return BackendSelectionDecision.resolve(
                candidate.persistedValue(),
                professionalMode,
                false,
                false,
                capability.available()
        ).active();
    }

    public static BackendCapability capabilityOf(
            FreezeBackendType type,
            Map<FreezeBackendType, BackendCapability> currentCapabilities
    ) {
        FreezeBackendType target = type == null ? FreezeBackendType.AUTO : type;
        BackendCapability capability = currentCapabilities == null ? null : currentCapabilities.get(target);
        if (capability != null) {
            return capability;
        }
        return BackendCapability.unavailable(target, "未检测到兼容服务");
    }

    public static Map<FreezeBackendType, BackendCapability> capabilities() {
        return capabilities;
    }

    public static void publishCapabilities(Map<FreezeBackendType, BackendCapability> updatedCapabilities) {
        EnumMap<FreezeBackendType, BackendCapability> copy =
                new EnumMap<>(FreezeBackendType.class);
        if (updatedCapabilities != null) {
            copy.putAll(updatedCapabilities);
        }
        capabilities = Collections.unmodifiableMap(copy);
    }

    private static Map<FreezeBackendType, BackendCapability> emptyCapabilities() {
        EnumMap<FreezeBackendType, BackendCapability> result =
                new EnumMap<>(FreezeBackendType.class);
        for (FreezeBackendType type : FreezeBackendType.values()) {
            if (type.isAdvanced()) {
                result.put(type, BackendCapability.unavailable(type, "未检测到兼容服务"));
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
