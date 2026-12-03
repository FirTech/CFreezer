package nep.timeline.cfreezer.hook.utils;

import android.content.ComponentName;
import android.util.ArraySet;
import java.util.Collection;

public final class ServiceExecutionState {
    public static final String IDLE_CLEANUP_PACKAGE = "com.yongyou.youpu";
    private static final String IDLE_CLEANUP_SERVICE = "com.yonyou.sns.im.core.YYIMService";

    public static boolean active(Object process) {
        return activeCount(process) > 0;
    }

    static int activeCount(Object process) {
        Object services = BroadcastReceiverTarget.readField(process, "mServices");
        Object executing = BroadcastReceiverTarget.readField(services, "mExecutingServices");
        if (executing == null)
            executing = BroadcastReceiverTarget.readField(process, "executingServices");
        return executing instanceof Collection<?> current ? current.size() : -1;
    }

    public static boolean isIdleCleanupService(Object component) {
        return component instanceof ComponentName name && IDLE_CLEANUP_PACKAGE.equals(name.getPackageName())
                && IDLE_CLEANUP_SERVICE.equals(name.getClassName());
    }

    public static boolean hasStartedIdleCleanupService(Object process) {
        Object services = BroadcastReceiverTarget.readField(process, "mServices");
        Object running = BroadcastReceiverTarget.readField(services, "mServices");
        if (!(running instanceof ArraySet<?> records)) return false;
        try {
            int limit = Math.min(records.size(), 16);
            for (int i = 0; i < limit; i++) {
                Object record = records.valueAt(i);
                Object component = BroadcastReceiverTarget.readField(record, "name");
                if (isIdleCleanupService(component)
                        && Boolean.TRUE.equals(BroadcastReceiverTarget.readField(record, "startRequested"))
                        && Boolean.FALSE.equals(BroadcastReceiverTarget.readField(record, "isForeground")))
                    return true;
            }
        } catch (IndexOutOfBoundsException changedDuringRead) {
            // AMS removed a ServiceRecord while the freeze worker was reading.
        }
        return false;
    }

    private ServiceExecutionState() {}
}
