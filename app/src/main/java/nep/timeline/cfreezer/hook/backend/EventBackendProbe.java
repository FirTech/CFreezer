package nep.timeline.cfreezer.hook.backend;

import android.os.Build;

import java.io.File;
import java.util.EnumMap;
import java.util.Map;

import de.robv.android.xposed.XposedHelpers;

/** Boot-time capability checks only. No backend is probed repeatedly from the UI. */
public final class EventBackendProbe {
    private EventBackendProbe() {
    }

    public static Map<FreezeBackendType, BackendCapability> probe(ClassLoader classLoader) {
        Map<FreezeBackendType, BackendCapability> result = new EnumMap<>(FreezeBackendType.class);
        result.put(FreezeBackendType.REKERNEL_KERNEL, probeRekernel(classLoader));
        result.put(FreezeBackendType.REKERNEL_EBPF,
                BackendCapability.unavailable(FreezeBackendType.REKERNEL_EBPF, "当前版本未集成独立 eBPF 驱动"));
        result.put(FreezeBackendType.MILLET,
                MilletBackendDiagnostics.detect(classLoader)
                        ? BackendCapability.available(FreezeBackendType.MILLET)
                        : BackendCapability.unavailable(FreezeBackendType.MILLET, "未匹配 Millet 事件回调签名"));
        result.put(FreezeBackendType.HANS,
                XposedHelpers.findClassIfExists("com.android.server.am.OplusHansManager", classLoader) != null
                        ? BackendCapability.available(FreezeBackendType.HANS)
                        : BackendCapability.unavailable(FreezeBackendType.HANS, "未检测到 Oplus Hans 服务"));
        result.put(FreezeBackendType.NKBINDER,
                BackendCapability.unavailable(FreezeBackendType.NKBINDER, "当前版本未集成 nkBinder 驱动"));
        result.put(FreezeBackendType.VIVO,
                XposedHelpers.findClassIfExists("com.vivo.services.freezer.FreezeStateSupervisor", classLoader) != null
                        ? BackendCapability.available(FreezeBackendType.VIVO)
                        : BackendCapability.unavailable(FreezeBackendType.VIVO, "未检测到 vivo 冻结服务"));
        return result;
    }

    /**
     * ReKernel comes in two shapes: the original publishes {@code /proc/rekernel/<unit>} and speaks a
     * custom netlink protocol; ReKernel-X publishes no node and registers a generic-netlink family.
     *
     * <p>The family lookup is the honest test. A module that is loaded but failed to register (seen
     * on this device after a boot-time init warning) answers nothing, and reporting it as "not
     * detected" sends the user looking for a missing install instead of a module that needs a reload.
     */
    private static BackendCapability probeRekernel(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            return BackendCapability.unavailable(FreezeBackendType.REKERNEL_KERNEL, "ReKernel 事件后端需要 API 29 或更高版本");
        if (new File("/proc/rekernel").isDirectory()) {
            return BackendCapability.available(FreezeBackendType.REKERNEL_KERNEL);
        }
        if (nep.timeline.cfreezer.hook.netlink.GenlRekernel.resolve(classLoader) != null) {
            return BackendCapability.available(FreezeBackendType.REKERNEL_KERNEL);
        }
        if (new File("/sys/module/rekernel_x").isDirectory()) {
            return BackendCapability.unavailable(FreezeBackendType.REKERNEL_KERNEL,
                    "已加载 ReKernel-X 模块，但内核未注册 genl family（重载模块后重试）");
        }
        return BackendCapability.unavailable(FreezeBackendType.REKERNEL_KERNEL, "未检测到 ReKernel");
    }
}
