package nep.timeline.cfreezer.hook.backend;

import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.hooks.android.binder.MilletBinderTransHook;
import nep.timeline.cfreezer.hook.hooks.android.xiaomi.MilletMonitorHook;
import nep.timeline.cfreezer.hook.hooks.android.xiaomi.MilletNetworkReceiveHook;
import nep.timeline.cfreezer.hook.hooks.android.xiaomi.MilletReportSignalHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Channel;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot.Status;

public final class MilletBackendDiagnostics {
    public static final String SERVICE = "com.miui.server.greeze.GreezeManagerService";
    private static final Channel[] CHANNELS = Channel.values();
    private static final AtomicReferenceArray<Status> statuses = new AtomicReferenceArray<>(CHANNELS.length);

    private MilletBackendDiagnostics() {}

    public static boolean detect(ClassLoader loader) {
        boolean eventFound = false;
        for (Channel channel : CHANNELS) {
            boolean present = signature(loader, channel) != null;
            statuses.set(channel.ordinal(), present ? Status.DETECTED : Status.MISSING);
            eventFound |= present && channel != Channel.MONITOR;
        }
        return eventFound;
    }

    public static void install(ClassLoader loader) {
        if (detected(Channel.NETWORK))
            installed(Channel.NETWORK, new MilletNetworkReceiveHook(loader).isInstalled());
        if (detected(Channel.BINDER))
            installed(Channel.BINDER, new MilletBinderTransHook(loader).isInstalled());
        if (detected(Channel.SIGNAL))
            installed(Channel.SIGNAL, new MilletReportSignalHook(loader).isInstalled());
        if (detected(Channel.MONITOR))
            installed(Channel.MONITOR, new MilletMonitorHook(loader).isInstalled());
    }

    private static boolean detected(Channel channel) {
        return statuses.get(channel.ordinal()) == Status.DETECTED;
    }

    private static void installed(Channel channel, boolean success) {
        statuses.compareAndSet(channel.ordinal(), Status.DETECTED, success ? Status.WAITING : Status.FAILED);
    }

    public static Class<?>[] signature(ClassLoader loader, Channel channel) {
        try {
            Class<?> service = XposedHelpers.findClassIfExists(SERVICE, loader);
            if (service == null) return null;
            return switch (channel) {
                case NETWORK -> match(service, "reportNet", int.class, long.class);
                case SIGNAL -> {
                    Class<?>[] extended = match(service, "reportSignal", int.class, int.class, long.class, int.class);
                    yield extended != null ? extended : match(service, "reportSignal", int.class, int.class, long.class);
                }
                case BINDER -> {
                    Class<?>[] extended = match(service, "reportBinderTrans", int.class, int.class, int.class,
                            int.class, int.class, boolean.class, long.class, int.class, int.class);
                    yield extended != null ? extended : match(service, "reportBinderTrans", int.class, int.class,
                            int.class, int.class, int.class, boolean.class, long.class, int.class);
                }
                case MONITOR -> {
                    Class<?> token = XposedHelpers.findClassIfExists("miui.greeze.IMonitorToken", loader);
                    yield token == null ? null : match(service, "registerMonitor", token, int.class);
                }
            };
        } catch (LinkageError | RuntimeException unsupported) {
            return null;
        }
    }

    private static Class<?>[] match(Class<?> service, String name, Class<?>... parameters) {
        Method method = XposedHelpers.findMethodExactIfExists(service, name, (Object[]) parameters);
        return method == null ? null : parameters;
    }

    public static void received(Channel channel) {
        firstReceipt(channel, null);
    }

    public static void monitorResult(Object result, int mask) {
        if (Boolean.FALSE.equals(result)) return;
        firstReceipt(Channel.MONITOR, " monitorMask=" + (mask < 0 ? "unknown" : "0x" + Integer.toHexString(mask)));
    }

    private static void firstReceipt(Channel channel, String detail) {
        Status previous = statuses.get(channel.ordinal());
        if ((previous != Status.WAITING && previous != Status.DETECTED)
                || !statuses.compareAndSet(channel.ordinal(), previous, Status.RECEIVED)) return;
        Handlers.config.post(() -> {
            Log.i("Millet 自检 -> " + channel + " 已收到回调" + (detail == null ? "" : detail));
            EventBackendStatusPublisher.publish(FreezeBackendRegistry.capabilities());
        });
    }

    static Map<Channel, Status> snapshot() {
        Map<Channel, Status> result = new EnumMap<>(Channel.class);
        for (Channel channel : CHANNELS) {
            Status status = statuses.get(channel.ordinal());
            if (status != null) result.put(channel, status);
        }
        return result;
    }
}
