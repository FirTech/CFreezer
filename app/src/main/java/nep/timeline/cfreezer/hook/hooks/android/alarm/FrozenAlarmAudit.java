package nep.timeline.cfreezer.hook.hooks.android.alarm;

import android.os.Binder;
import android.os.Build;
import android.app.PendingIntent;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import android.content.Intent;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/** Tracks alarm dispatch and holds eligible repeats when the ROM supports safe replay. */
public final class FrozenAlarmAudit {
    private static final int MAX_BATCH = 32;
    private static final int MAX_DEFERRED = 64;
    private static volatile boolean enabled;
    private record Deferred(Object tracker, Object alarm, Object lock, AppRecord app, int generation) {}
    private static final ConcurrentHashMap<PendingIntent, Deferred> DEFERRED = new ConcurrentHashMap<>();
    private static final AtomicBoolean RECHECK_POSTED = new AtomicBoolean();
    private static volatile Method deferredDelivery;
    public record Delivery(int creatorUid, String packageName, boolean ordinaryRepeating) {
        public boolean matches(int uid, String pkg) {
            return creatorUid == uid && packageName.equals(pkg);
        }
    }

    private static final ThreadLocal<Delivery> DELIVERY = new ThreadLocal<>();
    private static final String NETDISK = "com.baidu.netdisk";
    private static final AlarmRearmHistory<PendingIntent> SINGLE_ALARMS = new AlarmRearmHistory<>();

    // FLAG_STANDALONE denotes an exact alarm. Other flags can carry system or idle privileges.
    private static final int STANDALONE_ALARM_FLAG = 1;

    private record AlarmIntent(Field target, Field key, Field type, Field request, Field ownerUid) {
        static AlarmIntent resolve(ClassLoader loader) {
            Class<?> record = XposedHelpers.findClassIfExists("com.android.server.am.PendingIntentRecord", loader);
            if (record == null) return null;
            Field target = XposedHelpers.findFieldIfExists(PendingIntent.class, "mTarget");
            Field key = XposedHelpers.findFieldIfExists(record, "key");
            Field ownerUid = XposedHelpers.findFieldIfExists(record, "uid");
            if (target == null || key == null || ownerUid == null || ownerUid.getType() != int.class) return null;
            Field type = XposedHelpers.findFieldIfExists(key.getType(), "type");
            Field request = XposedHelpers.findFieldIfExists(key.getType(), "requestIntent");
            return type != null && type.getType() == int.class && request != null && request.getType() == Intent.class
                    ? new AlarmIntent(target, key, type, request, ownerUid) : null;
        }

        Intent broadcastRequest(PendingIntent pending, int uid) {
            try {
                Object sender = target.get(pending);
                if (!key.getDeclaringClass().isInstance(sender) || ownerUid.getInt(sender) != uid) return null;
                Object value = key.get(sender);
                return value != null && type.getInt(value) == 1
                        && request.get(value) instanceof Intent intent ? intent : null;
            } catch (IllegalAccessException | RuntimeException unavailable) {
                return null;
            }
        }

        String selfBroadcastAction(PendingIntent pending, int uid, String pkg) {
            Intent intent = broadcastRequest(pending, uid);
            if (intent == null || intent.getAction() == null || intent.getData() != null || intent.getClipData() != null
                    || intent.getSelector() != null || (intent.getPackage() != null && !pkg.equals(intent.getPackage())))
                return null;
            boolean self = intent.getComponent() == null ? pkg.equals(intent.getPackage())
                    : pkg.equals(intent.getComponent().getPackageName());
            return self && !BroadcastUnfreezePolicy.isPushAction(intent.getAction()) ? intent.getAction() : null;
        }
    }

    static boolean isSelfHeartbeatRequest(Intent intent) {
        if (intent == null || !BroadcastUnfreezePolicy.isNetdiskHeartbeatAction(intent.getAction(), NETDISK)
                || intent.getSelector() != null || intent.getData() != null || intent.getClipData() != null
                || (intent.getFlags() & (Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)) != 0) return false;
        if (intent.getPackage() != null && !NETDISK.equals(intent.getPackage())) return false;
        return intent.getComponent() != null ? NETDISK.equals(intent.getComponent().getPackageName())
                : NETDISK.equals(intent.getPackage());
    }

    private FrozenAlarmAudit() {}

    public static Delivery currentDelivery() {
        return DELIVERY.get();
    }

    public static void install(ClassLoader loader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            return;
        boolean legacy = Build.VERSION.SDK_INT == Build.VERSION_CODES.R;
        try {
            String schedulerName = legacy ? "com.android.server.AlarmManagerService"
                    : "com.android.server.alarm.AlarmManagerService";
            Class<?> scheduler = XposedHelpers.findClass(schedulerName, loader);
            Class<?> alarm = XposedHelpers.findClass(legacy ? schedulerName + "$Alarm"
                    : "com.android.server.alarm.Alarm", loader);
            Field creatorUid = XposedHelpers.findField(alarm, "creatorUid");
            Field sourcePackage = XposedHelpers.findField(alarm, "sourcePackage");
            Method deliver = XposedHelpers.findMethodExact(scheduler, "deliverAlarmsLocked", ArrayList.class, long.class);
            if (creatorUid.getType() != int.class || sourcePackage.getType() != String.class
                    || deliver.getReturnType() != void.class)
                throw new IllegalStateException("AlarmManager delivery signature");
            XposedBridge.hookMethod(deliver, new AbstractMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!enabled || FrozenUidIndex.isEmpty() || !(param.args[0] instanceof ArrayList<?> batch))
                        return;
                    try {
                        int size = Math.min(batch.size(), MAX_BATCH);
                        for (int index = 0; index < size; index++) {
                            Object item = batch.get(index);
                            if (!alarm.isInstance(item))
                                continue;
                            int uid = creatorUid.getInt(item);
                            if (!FrozenUidIndex.contains(uid))
                                continue;
                            AppRecord app = AppService.getCached((String) sourcePackage.get(item), PKGUtils.getUserId(uid));
                            if (app != null && app.getUid() == uid)
                                FrozenWakePolicy.observe(app, "AlarmManager 派发", false);
                        }
                    } catch (IllegalAccessException | RuntimeException failure) {
                        enabled = false;
                        nep.timeline.cfreezer.hook.threads.Handlers.log.post(() ->
                                Log.w("后台唤醒 -> 停止观察 AlarmManager " + failure.getClass().getSimpleName()));
                    }
                }
            });
            enabled = true;
            installDeliveryScope(loader, scheduler, alarm, creatorUid, sourcePackage, legacy);
            String capability = deferredDelivery == null ? "观察派发" : "支持延期和回交";
            Log.i("后台唤醒 -> AlarmManager " + capability + " SDK=" + Build.VERSION.SDK_INT);
        } catch (RuntimeException | LinkageError failure) {
            Log.i("后台唤醒 -> AlarmManager 由系统处理 SDK=" + Build.VERSION.SDK_INT + " 原因=" + failure);
        }
    }

    private static void installDeliveryScope(ClassLoader loader, Class<?> scheduler, Class<?> alarm, Field uid, Field pkg,
                                             boolean legacy) {
        Class<?> tracker = XposedHelpers.findClassIfExists(scheduler.getName() + "$DeliveryTracker", loader);
        if (tracker == null) return;
        Method deliver = legacy
                ? XposedHelpers.findMethodExactIfExists(tracker, "deliverLocked", alarm, long.class, boolean.class)
                : XposedHelpers.findMethodExactIfExists(tracker, "deliverLocked", alarm, long.class);
        Field operation = XposedHelpers.findFieldIfExists(alarm, "operation");
        Field repeat = XposedHelpers.findFieldIfExists(alarm, "repeatInterval");
        Field clock = XposedHelpers.findFieldIfExists(alarm, "alarmClock");
        Field window = XposedHelpers.findFieldIfExists(alarm, "windowLength");
        Field flags = XposedHelpers.findFieldIfExists(alarm, "flags");
        if (deliver == null || deliver.getReturnType() != void.class
                || operation == null || operation.getType() != PendingIntent.class
                || repeat == null || repeat.getType() != long.class || clock == null || window == null
                || window.getType() != long.class)
            return;
        AlarmIntent alarmIntent = AlarmIntent.resolve(loader);
        boolean observesRearm = alarmIntent != null && installRearmObservation(
                scheduler, alarm, uid, pkg, operation, repeat, clock, flags, alarmIntent, legacy);
        XposedBridge.hookMethod(deliver, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) throws IllegalAccessException {
                Object target = param.args[0];
                int creator = uid.getInt(target);
                if (!(operation.get(target) instanceof PendingIntent pending))
                    return;
                String source = (String) pkg.get(target);
                if (source == null) return;
                if (observesRearm && isOrdinarySingle(target, repeat, clock, flags)) {
                    String action = alarmIntent.selfBroadcastAction(pending, creator, source);
                    boolean rearmed = SINGLE_ALARMS.isRearmed(pending, target);
                    if (action != null && rearmed && FrozenUidIndex.contains(creator)
                            && !GlobalConfigs.shouldTemporaryUnfreezeBroadcast(action)) {
                        AppRecord app = AppService.getCached(source, PKGUtils.getUserId(creator));
                        if (app != null && app.getUid() == creator && FrozenWakePolicy.canHoldOrdinaryWork(app)) {
                            SINGLE_ALARMS.forget(pending);
                            int generation = app.freezeGeneration();
                            Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                                    + " 来源=AlarmManager action=" + action
                                    + " 处理=拦截 原因=冻结应用自行重排的单次闹钟"
                                    + " wakeId=" + creator + "/" + generation));
                            param.setResult(null);
                            return;
                        }
                    }
                    if (action != null) SINGLE_ALARMS.delivered(pending, SystemClock.elapsedRealtime());
                }
                if (legacy) {
                    if (clock.get(target) instanceof android.app.AlarmManager.AlarmClockInfo)
                        openAlarmAuthorization(param, alarmIntent, pending, creator, source);
                    return;
                }
                if (!FrozenUidIndex.contains(creator)) {
                    DEFERRED.remove(pending);
                    return;
                }
                // Skip before the platform creates in-flight bookkeeping or grants a temporary
                // allowlist through PendingIntentRecord. No completion callback has been registered yet.
                if (NETDISK.equals(source) && clock.get(target) == null && alarmIntent != null
                        && isSelfHeartbeatRequest(alarmIntent.broadcastRequest(pending, creator))
                        && !GlobalConfigs.shouldTemporaryUnfreezeBroadcast(BroadcastUnfreezePolicy.NETDISK_HEARTBEAT_ACTION)) {
                    AppRecord app = AppService.getCached(source, PKGUtils.getUserId(creator));
                    if (app != null && app.getUid() == creator && FrozenWakePolicy.canHoldOrdinaryWork(app)) {
                        int generation = app.freezeGeneration();
                        Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                                + " 来源=AlarmManager action=" + BroadcastUnfreezePolicy.NETDISK_HEARTBEAT_ACTION
                                + " 处理=拦截 原因=冻结应用自身心跳，发送前跳过 wakeId=" + creator + "/" + generation));
                        param.setResult(null);
                        return;
                    }
                }
                boolean ordinary = clock.get(target) == null && repeat.getLong(target) > 0 && window.getLong(target) > 0
                        && flags != null && flags.getType() == int.class && flags.getInt(target) == 0;
                if (ordinary && deferredDelivery != null && defer(param.thisObject, target, pending, creator, source)) {
                    param.setResult(null);
                    return;
                }
                DEFERRED.remove(pending);
                if (clock.get(target) instanceof android.app.AlarmManager.AlarmClockInfo)
                    openAlarmAuthorization(param, alarmIntent, pending, creator, source);
                param.setObjectExtra("cf.alarmScope", Boolean.TRUE);
                param.setObjectExtra("cf.previousAlarm", DELIVERY.get());
                DELIVERY.set(new Delivery(creator, source, ordinary));
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra("cf.alarmAuthorization") instanceof UnfreezeTicket.Scope scope)
                    scope.close();
                if (!Boolean.TRUE.equals(param.getObjectExtra("cf.alarmScope"))) return;
                Object previous = param.getObjectExtra("cf.previousAlarm");
                if (previous instanceof Delivery saved) DELIVERY.set(saved);
                else DELIVERY.remove();
            }
        });
        Log.i("后台唤醒 -> 百度网盘心跳发送前判定=" + (!legacy && alarmIntent != null)
                + " 单次闹钟重排判定=" + observesRearm + " SDK=" + Build.VERSION.SDK_INT);
        if (!legacy) installDeferredDelivery(loader, scheduler, deliver);
    }

    private static void openAlarmAuthorization(MethodHookParam param, AlarmIntent alarmIntent, PendingIntent pending,
                                               int uid, String pkg) {
        // Use the same local PendingIntentRecord fields as the existing alarm dispatch probe.
        Intent request = alarmIntent == null ? null : alarmIntent.broadcastRequest(pending, uid);
        if (request == null) return;
        String target = request.getComponent() == null
                ? request.getPackage() : request.getComponent().getPackageName();
        if (!pkg.equals(target)) return;
        AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        if (app == null || app.getUid() != uid) return;
        var scope = UnfreezeTicket.enter(UnfreezeTicket.authorize(app, UnfreezeTicket.Authorization.ALARM_CLOCK));
        if (scope != null)
            param.setObjectExtra("cf.alarmAuthorization", scope);
    }

    private static boolean isOrdinarySingle(Object alarm, Field repeat, Field clock, Field flags)
            throws IllegalAccessException {
        return clock.get(alarm) == null && repeat.getLong(alarm) == 0
                && flags != null && flags.getType() == int.class
                && (flags.getInt(alarm) & ~STANDALONE_ALARM_FLAG) == 0;
    }

    private static boolean installRearmObservation(Class<?> scheduler, Class<?> alarm, Field uid, Field source,
                                                    Field operation, Field repeat, Field clock, Field flags,
                                                    AlarmIntent alarmIntent, boolean legacy) {
        Method set = legacy
                ? XposedHelpers.findMethodExactIfExists(scheduler, "setImplLocked", alarm, boolean.class, boolean.class)
                : XposedHelpers.findMethodExactIfExists(scheduler, "setImplLocked", alarm);
        Method requested = legacy ? null : XposedHelpers.findMethodExactIfExists(alarm, "getRequestedElapsed");
        Field expected = legacy ? XposedHelpers.findFieldIfExists(alarm, "expectedWhenElapsed") : null;
        boolean validTime = legacy ? expected != null && expected.getType() == long.class
                : requested != null && requested.getReturnType() == long.class;
        if (set == null || set.getReturnType() != void.class || !validTime || flags == null || flags.getType() != int.class)
            return false;
        try {
            XposedBridge.hookMethod(set, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!enabled || param.hasThrowable() || (legacy && Boolean.TRUE.equals(param.args[1]))) return;
                    Object alarm = param.args[0];
                    try {
                        int creator = uid.getInt(alarm);
                        if (creator < android.os.Process.FIRST_APPLICATION_UID || Binder.getCallingUid() != creator
                                || !(operation.get(alarm) instanceof PendingIntent pending))
                            return;
                        String pkg = (String) source.get(alarm);
                        if (pkg == null) return;
                        if (isOrdinarySingle(alarm, repeat, clock, flags)
                                && alarmIntent.selfBroadcastAction(pending, creator, pkg) != null) {
                            boolean background = !FrozenWakePolicy.isUserFacingCaller(pkg, creator);
                            long due = legacy ? expected.getLong(alarm) : (long) requested.invoke(alarm);
                            SINGLE_ALARMS.scheduled(pending, alarm, SystemClock.elapsedRealtime(), due, background);
                        } else {
                            SINGLE_ALARMS.forget(pending);
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                        // Unsupported variants keep platform delivery behavior.
                    }
                }
            });
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static Field trackerOwner;
    private static Field alarmLock;

    private static void installDeferredDelivery(ClassLoader loader, Class<?> scheduler, Method deliver) {
        Field enclosing = XposedHelpers.findFieldIfExists(deliver.getDeclaringClass(), "this$0");
        Field lock = XposedHelpers.findFieldIfExists(scheduler, "mLock");
        Class<?> listener = XposedHelpers.findClassIfExists("android.app.IAlarmListener", loader);
        if (enclosing == null || enclosing.getType() != scheduler || lock == null || lock.getType().isPrimitive()
                || listener == null || XposedHelpers.findMethodExactIfExists(
                        scheduler, "removeLocked", PendingIntent.class, listener, int.class) == null
                || XposedHelpers.findMethodExactIfExists(scheduler, "removeLocked", int.class, int.class) == null
                || XposedHelpers.findMethodExactIfExists(scheduler, "removeLocked", String.class, int.class) == null)
            return;
        for (Method method : scheduler.getDeclaredMethods()) {
            if (!"removeLocked".equals(method.getName()) || method.getParameterCount() == 0)
                continue;
            Class<?> first = method.getParameterTypes()[0];
            if (first != PendingIntent.class && first != int.class && first != String.class)
                continue;
            XposedBridge.hookMethod(method, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    if (DEFERRED.isEmpty()) return;
                    Object key = param.args[0];
                    if (key instanceof PendingIntent pending) DEFERRED.remove(pending);
                    else if (key instanceof Integer appUid)
                        DEFERRED.entrySet().removeIf(entry -> entry.getValue().app().getUid() == appUid);
                    else if (key instanceof String packageName)
                        DEFERRED.entrySet().removeIf(entry -> packageName.equals(entry.getValue().app().getPackageName()));
                }
            });
        }
        trackerOwner = enclosing;
        alarmLock = lock;
        deferredDelivery = deliver;
    }

    private static boolean defer(Object tracker, Object alarm, PendingIntent operation, int uid, String pkg)
            throws IllegalAccessException {
        if (DEFERRED.size() >= MAX_DEFERRED && !DEFERRED.containsKey(operation))
            return false;
        AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(uid));
        if (app == null || app.getUid() != uid || !FrozenWakePolicy.canHoldOrdinaryWork(app))
            return false;
        Object lock = alarmLock.get(trackerOwner.get(tracker));
        if (lock == null || !Thread.holdsLock(lock))
            return false;
        // The platform has already scheduled the next occurrence. Keep only the latest due delivery.
        DEFERRED.put(operation, new Deferred(tracker, alarm, lock, app, app.freezeGeneration()));
        FrozenWakePolicy.observe(app, "AlarmManager 普通周期闹钟", true);
        if (!FrozenWakePolicy.canHoldOrdinaryWork(app)) recheck();
        return true;
    }

    public static void recheck() {
        if (DEFERRED.isEmpty() || !RECHECK_POSTED.compareAndSet(false, true)) return;
        if (!Handlers.jobDeferral.post(() -> {
            RECHECK_POSTED.set(false);
            DEFERRED.forEach((operation, held) -> {
                synchronized (held.lock()) {
                    AppRecord app = held.app();
                    if (AppService.getCached(app.getPackageName(), app.getUserId()) != app) {
                        DEFERRED.remove(operation, held);
                        return;
                    }
                    if (held.generation() == app.freezeGeneration()
                            && FrozenWakePolicy.canHoldOrdinaryWork(app))
                        return;
                    if (!DEFERRED.remove(operation, held)) return;
                    try {
                        deferredDelivery.invoke(held.tracker(), held.alarm(), SystemClock.elapsedRealtime());
                    } catch (ReflectiveOperationException | RuntimeException failure) {
                        Handlers.log.post(() ->
                                Log.w("后台唤醒 -> 周期闹钟交回系统失败 " + failure.getClass().getSimpleName()));
                    }
                }
            });
        })) RECHECK_POSTED.set(false);
    }
}
