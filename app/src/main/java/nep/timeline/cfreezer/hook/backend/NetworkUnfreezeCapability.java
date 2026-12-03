package nep.timeline.cfreezer.hook.backend;

import java.util.Map;

/** Optional packet-event support, distinct from the selected freeze method. */
public final class NetworkUnfreezeCapability {
    private NetworkUnfreezeCapability() {
    }

    public static boolean supports(FreezeBackendType backend) {
        return backend == FreezeBackendType.REKERNEL_KERNEL
                || backend == FreezeBackendType.MILLET
                || backend == FreezeBackendType.HANS
                || backend == FreezeBackendType.VIVO;
    }

    public static boolean isAvailable(FreezeBackendType backend, Map<Integer, Boolean> availability) {
        return supports(backend)
                && availability != null
                && Boolean.TRUE.equals(availability.get(backend.persistedValue()));
    }

    public static boolean hasAvailableBackend(Map<Integer, Boolean> availability) {
        return isAvailable(FreezeBackendType.REKERNEL_KERNEL, availability)
                || isAvailable(FreezeBackendType.MILLET, availability)
                || isAvailable(FreezeBackendType.HANS, availability)
                || isAvailable(FreezeBackendType.VIVO, availability);
    }

    public static String unavailableReason(
            boolean professionalMode,
            FreezeBackendType backend,
            Map<Integer, Boolean> availability
    ) {
        if (!professionalMode) {
            return "\u4ec5\u4e13\u4e1a\u6a21\u5f0f\u53ef\u7528";
        }
        if (!supports(backend)) {
            return hasAvailableBackend(availability)
                    ? "\u8bf7\u9009\u62e9\u5df2\u68c0\u6d4b\u5230\u7684 ReKernel\u3001Millet\u3001Hans \u6216 Vivo \u540e\u7aef"
                    : "ReKernel\u3001Millet\u3001Hans \u4e0e Vivo \u4e0d\u53ef\u7528\uff0c\u7f51\u7edc\u89e3\u51bb\u529f\u80fd\u4e0d\u53ef\u7528";
        }
        if (!isAvailable(backend, availability)) {
            return switch (backend) {
                case REKERNEL_KERNEL -> "\u672a\u68c0\u6d4b\u5230 ReKernel \u7f51\u7edc\u4e8b\u4ef6\u540e\u7aef";
                case MILLET -> "\u672a\u68c0\u6d4b\u5230 MIUI Millet \u7f51\u7edc\u4e8b\u4ef6\u540e\u7aef";
                case HANS -> "\u672a\u68c0\u6d4b\u5230 Oplus Hans \u7f51\u7edc\u4e8b\u4ef6\u540e\u7aef";
                case VIVO -> "\u672a\u68c0\u6d4b\u5230 vivo \u7f51\u7edc\u4e8b\u4ef6\u540e\u7aef";
                default -> "\u7f51\u7edc\u4e8b\u4ef6\u540e\u7aef\u4e0d\u53ef\u7528";
            };
        }
        return "";
    }
}
