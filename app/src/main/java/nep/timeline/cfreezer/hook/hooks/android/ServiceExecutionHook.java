package nep.timeline.cfreezer.hook.hooks.android;

import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.ServiceExecutionState;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;

public final class ServiceExecutionHook {
    private static final String SERVICE_RECORD = "com.android.server.am.ServiceRecord";
    private static final ConcurrentHashMap<Object, Pending> AWAITING_ACK = new ConcurrentHashMap<>();
    private static final String ACK_EXTRA = "cfreezer.serviceCallbackAck";
    private static final int MAX_AWAITING_ACK = 128;
    private static final long ACK_OBSERVATION_MS = 60_000L;

    private record Ack(long uptimeMs, String entry) {}

    private record Pending(WakeLogContext wake, long requestedAt, CompletableFuture<Ack> ack) {
        Pending(WakeLogContext wake) {
            this(wake, SystemClock.uptimeMillis(), new CompletableFuture<>());
        }
    }

    public static void install(ClassLoader loader) {
        try {
            Class<?> type = XposedHelpers.findClass("com.android.server.am.ActiveServices", loader);
            int ackCount = installCallbackAcks(type);
            int count = 0;
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!method.getName().equals("bumpServiceExecutingLocked") || params.length < 2
                        || !params[0].getName().equals(SERVICE_RECORD)
                        || params[1] != boolean.class)
                    continue;
                boolean hasReason = params.length > 2 && params[2] == String.class;
                XposedBridge.hookMethod(method, new AbstractMethodHook() {
                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.hasThrowable()) return;
                        String phase = hasReason ? (String) param.args[2] : null;
                        boolean destroying = "destroy".equals(phase);
                        if (!destroying && FrozenUidIndex.isEmpty()) return;
                        Object service = param.args[0];
                        Object pkg = BroadcastReceiverTarget.readField(service, "packageName");
                        Object user = BroadcastReceiverTarget.readField(service, "userId");
                        if (!(pkg instanceof String name) || !(user instanceof Integer userId)) return;
                        AppRecord app = AppService.getCached(name, userId);
                        if (app != null && !app.isFrozen() && destroying
                                && ServiceExecutionState.IDLE_CLEANUP_PACKAGE.equals(name)
                                && ServiceExecutionState.isIdleCleanupService(BroadcastReceiverTarget.readField(service, "name"))
                                && app.getAppState().finishIdleServiceCleanupGrace()) {
                            CFreezerHandler.postOnAppQueue(app,
                                    () -> CFreezerHandler.sendFreezeMessageIgnoreMessages(app, 250L));
                        }
                        if (app != null && app.isFrozen() && FrozenUidIndex.contains(app.getUid())) {
                            Object component = BroadcastReceiverTarget.readField(service, "instanceName");
                            if (!(component instanceof ComponentName))
                                component = BroadcastReceiverTarget.readField(service, "name");
                            String nameOfService = component instanceof ComponentName c ? c.flattenToShortString() : null;
                            var wake = new WakeLogContext(app.getUid(), app.freezeGeneration(),
                                    WakeLogContext.token("service", nameOfService)
                                            + WakeLogContext.token("servicePhase", phase)
                                            + " serviceEntry=ActiveServices.bumpServiceExecutingLocked");
                            if (ackCount == 0 || AWAITING_ACK.size() >= MAX_AWAITING_ACK) {
                                CFreezerHandler.sendServiceRecovery(app, wake, null);
                                return;
                            }
                            Pending pending = new Pending(wake);
                            if (AWAITING_ACK.putIfAbsent(service, pending) != null) {
                                CFreezerHandler.sendServiceRecovery(app, wake, null);
                                return;
                            }
                            CFreezerHandler.sendServiceRecovery(app, wake, recovered -> {
                                if (recovered) observeAck(service, app, pending);
                                else AWAITING_ACK.remove(service, pending);
                            });
                        }
                    }
                });
                count++;
            }
            Log.i("服务派发保护 → 匹配入口=" + count + " 服务回执入口=" + ackCount);
        } catch (Throwable unavailable) {
            Log.w("服务派发保护降级 → " + unavailable.getClass().getSimpleName());
        }
    }

    private static int installCallbackAcks(Class<?> type) {
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            String name = method.getName();
            Class<?>[] params = method.getParameterTypes();
            if (method.getReturnType() != void.class || params.length < 2
                    || !params[0].getName().equals(SERVICE_RECORD)) continue;
            // Use app-response entry points. The private boolean overload is also called to
            // clean up a dead process or a failed dispatch, which is not a callback acknowledgement.
            boolean supported = switch (name) {
                case "serviceDoneExecutingLocked" -> params.length >= 4 && params[1] == int.class
                        && params[2] == int.class && params[3] == int.class;
                case "unbindFinishedLocked" -> params[1] == Intent.class;
                case "publishServiceLocked" -> params.length >= 3 && params[1] == Intent.class
                        && params[2] == IBinder.class;
                default -> false;
            };
            if (!supported) continue;
            try {
                XposedBridge.hookMethod(method, new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        Object service = param.args[0];
                        if (service == null || AWAITING_ACK.isEmpty()) return;
                        Pending pending = AWAITING_ACK.get(service);
                        if (pending != null && nesting(service) > 0)
                            param.setObjectExtra(ACK_EXTRA, pending);
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.hasThrowable()) return;
                        Object service = param.args[0];
                        // Several callbacks may overlap on one ServiceRecord. Only attribute the
                        // reply once AMS has retired all work on this record.
                        if (nesting(service) != 0) return;
                        if (param.getObjectExtra(ACK_EXTRA) instanceof Pending pending
                                && AWAITING_ACK.remove(service, pending))
                            pending.ack().complete(new Ack(SystemClock.uptimeMillis(), name));
                        resumeDeferredFreeze(service);
                    }
                });
                count++;
            } catch (Throwable unavailable) {
                Log.w("服务回执入口降级 → " + name + " " + unavailable.getClass().getSimpleName());
            }
        }
        return count;
    }

    private static void resumeDeferredFreeze(Object service) {
        Object pkg = BroadcastReceiverTarget.readField(service, "packageName");
        Object user = BroadcastReceiverTarget.readField(service, "userId");
        if (!(pkg instanceof String name) || !(user instanceof Integer userId)) return;
        AppRecord app = AppService.getCached(name, userId);
        if (app == null || !app.isWaitingForServiceCompletion()) return;
        CFreezerHandler.postOnAppQueue(app, () -> {
            if (!app.isWaitingForServiceCompletion() || CFreezerService.hasExecutingService(app)) return;
            app.setWaitingForServiceCompletion(false);
            CFreezerHandler.scheduleBackgroundCheck(app, 400L);
        });
    }

    private static int nesting(Object service) {
        Object value = BroadcastReceiverTarget.readField(service, "executeNesting");
        return value instanceof Integer nesting ? nesting : -1;
    }

    private static void observeAck(Object service, AppRecord app, Pending pending) {
        Runnable expire = () -> {
            if (AWAITING_ACK.remove(service, pending))
                Log.i(app.getLogTarget() + " -> 未观察到 AMS 服务回执 -> uid=" + app.getUid()
                        + pending.wake().fields("service_ack_unobserved")
                        + " serviceAckWindowMs=" + ACK_OBSERVATION_MS);
        };
        if (!pending.ack().isDone()) Handlers.log.postDelayed(expire, ACK_OBSERVATION_MS);
        pending.ack().thenAcceptAsync(ack -> {
            Handlers.log.removeCallbacks(expire);
            Log.i(app.getLogTarget() + " -> AMS 服务回调回执 -> uid=" + app.getUid()
                    + pending.wake().fields("service_done")
                    + " serviceDoneEntry=ActiveServices." + ack.entry()
                    + " serviceRequestUptimeMs=" + pending.requestedAt()
                    + " serviceDoneUptimeMs=" + ack.uptimeMs()
                    + " serviceAckDelayMs=" + (ack.uptimeMs() - pending.requestedAt()));
        }, Handlers.log::post);
    }

    private ServiceExecutionHook() {}
}
