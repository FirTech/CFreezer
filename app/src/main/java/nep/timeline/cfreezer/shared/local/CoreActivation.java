package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import java.util.List;

/**
 * Whether the system-server core has registered a live monitor Binder.
 *
 * <p>This is the only honest answer to "is the module working". The manager process always publishes
 * its own local binders ({@link LocalBinderRegistry}), so the presence of a {@code Data} binder says
 * nothing about the core.
 *
 * <p>The {@code xposed_active} marker is deliberately <em>not</em> used for the decision. It carries
 * the boot id of the process that wrote it, and on this ROM {@code /proc/sys/kernel/random/boot_id}
 * does not stay constant for one boot — repeated reads inside the same boot returned different
 * values. Comparing it produced false "not activated" answers while the core was demonstrably
 * running.
 */
public final class CoreActivation {
    private static final String MONITOR_AUTHORITY = "nep.timeline.cfreezer.monitor";
    private static final String KEY_MONITOR_SERVICE = "monitor_service";

    private CoreActivation() {
    }

    public static boolean isActive(Context context) {
        return monitorBinderPublished(context);
    }

    /**
     * True when system_server has registered its monitor binder with the manager's provider.
     *
     * <p>This is the same binder the application list uses, so a positive answer also means the
     * dashboard's data will be the core's rather than the local fallback's.
     */
    static boolean monitorBinderPublished(Context context) {
        if (context == null) {
            return false;
        }
        try {
            // Built here rather than in a static field: a static Uri.parse needs an Android runtime,
            // which made this class unusable from a JVM test.
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://" + MONITOR_AUTHORITY), "get", null, null);
            IBinder binder = result == null ? null : result.getBinder(KEY_MONITOR_SERVICE);
            return binder != null && binder.isBinderAlive() && binder.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** The marker line the core writes at boot; still used for its version field. */
    static String readXposedActiveMarker() {
        try {
            List<String> lines = RootCommandExecutor.runQuiet(
                    "cat " + LocalFileBinder.quote(nep.timeline.cfreezer.GlobalVars.CONFIG_DIR + "/xposed_active")
                            + " 2>/dev/null").getOut();
            return lines.isEmpty() ? "" : lines.get(0).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    static String parseXposedMarkerValue(String marker, String key) {
        if (marker == null || key == null || key.isEmpty()) {
            return "";
        }
        String prefix = key + "=";
        String[] parts = marker.trim().split("\\s+");
        for (String part : parts) {
            if (part.startsWith(prefix)) {
                return part.substring(prefix.length());
            }
        }
        return "";
    }
}
