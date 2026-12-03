package nep.timeline.cfreezer.hook.services;

import android.content.Context;
import android.provider.Settings;

import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.shared.util.MemoryCompactionPolicy;
import nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot;

/** Publishes the selected real compaction backend for the UI process. */
public final class MemoryMaintenanceStatusPublisher {
    private MemoryMaintenanceStatusPublisher() {
    }

    public static void publish(ClassLoader classLoader) {
        Context context = ActivityManagerService.getContext();
        if (context == null) {
            return;
        }
        String amsBackend = SystemServerCompactionBackend.initialize(classLoader);
        String backend = MemoryCompactionPolicy.isAvailable(amsBackend)
                ? amsBackend
                : PostFreezeMemoryMaintenance.isPidReclaimAvailable()
                ? MemoryCompactionPolicy.BACKEND_PROC
                : MemoryCompactionPolicy.BACKEND_NONE;
        try {
            Settings.Global.putString(
                    context.getContentResolver(),
                    MemoryMaintenanceSnapshot.PID_RECLAIM_AVAILABLE_KEY,
                    PostFreezeMemoryMaintenance.isPidReclaimAvailable() ? "1" : "0"
            );
            Settings.Global.putString(
                    context.getContentResolver(),
                    MemoryMaintenanceSnapshot.COMPACTION_BACKEND_KEY,
                    backend
            );
        } catch (Throwable ignored) {
            return;
        }
        // The bridge stays reported as available so the settings UI remains functional: it is the
        // manager application that repairs the platform flag (see AdvancedRuntimeController),
        // and a "none" report would disable the very switch that triggers the repair.
        if (SystemServerCompactionBackend.isDisabledBySystem()) {
            Log.w("CFreezer -> 系统 -> 压缩被系统关闭 -> ROM 将 use_compaction 设为 false，管理器打开时将尝试修复");
        } else if (!MemoryCompactionPolicy.isAvailable(backend)) {
            Log.i("CFreezer -> 系统 -> 进程压缩不可用 -> 未检测到AMS压缩接口或/proc/<pid>/reclaim");
        }
    }
}
