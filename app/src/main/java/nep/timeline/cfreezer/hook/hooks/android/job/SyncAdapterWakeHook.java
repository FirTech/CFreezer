package nep.timeline.cfreezer.hook.hooks.android.job;

import android.app.job.JobInfo;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.os.IBinder;
import android.os.PersistableBundle;
import android.os.Process;
import android.util.ArraySet;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.ScreenOffForegroundPolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Keeps a deferred sync in JobScheduler until its native readiness is reevaluated. */
public final class SyncAdapterWakeHook {
    private static final String SYNC_SERVICE = "com.android.server.content.SyncJobService";
    private static final int UNKNOWN_POWER = -1;
    private static final int UNPLUGGED = 0;
    private static final int SOURCE_OTHER = 0;
    private static final int SOURCE_POLL = 2;
    private static final int SOURCE_PERIODIC = 4;
    private static final int MAX_TRACKED_JOBS = 128;
    private static final WeakHashMap<Object, Object> HELD = new WeakHashMap<>();
    private static volatile int plugged = UNKNOWN_POWER;
    private static volatile Method refresh;

    private SyncAdapterWakeHook() {}

    static void install(ClassLoader loader, Method readiness, Method changed, Method sourceUid,
                        Method targetUid, Method sourcePackage, Method jobInfo,
                        JobSchedulerWakeDeferral.BatchReadiness batch) {
        try {
            installBinding(loader);
            XposedBridge.hookMethod(readiness, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!Boolean.TRUE.equals(param.getResult()) || !inStandby() || FrozenUidIndex.isEmpty()) return;
                    try {
                        Object status = param.args[0];
                        if ((int) targetUid.invoke(status) != Process.SYSTEM_UID) return;
                        JobInfo job = (JobInfo) jobInfo.invoke(status);
                        ComponentName service = job.getService();
                        if (service == null || !"android".equals(service.getPackageName())
                                || !SYNC_SERVICE.equals(service.getClassName())) return;
                        int uid = (int) sourceUid.invoke(status);
                        if (!FrozenUidIndex.contains(uid)) return;
                        String pkg = (String) sourcePackage.invoke(status);
                        PersistableBundle extras = job.getExtras();
                        int user = PKGUtils.getUserId(uid);
                        if (!matchesAutomaticSync(extras, pkg, uid, user, job.getId())) return;
                        var target = AppService.getCached(pkg, user);
                        if (target == null || target.getUid() != uid
                                || PKGUtils.isSystemApp(target.getApplicationInfo())
                                || !FrozenWakePolicy.canHoldOrdinaryWork(target)) return;
                        if (!Boolean.TRUE.equals(param.args[1])
                                && (batch == null || !batch.notStarted(param.thisObject, status))) return;
                        boolean admitted;
                        synchronized (HELD) {
                            if (!inStandby()) return;
                            admitted = !HELD.containsKey(status);
                            if (admitted && HELD.size() >= MAX_TRACKED_JOBS) return;
                            HELD.put(status, param.thisObject);
                            param.setResult(false);
                        }
                        if (admitted) Handlers.log.post(() -> Log.i("后台唤醒 -> " + target.getPackageNameWithUser()
                                + " 来源=账户同步 处理=暂缓调度 原因=息屏且未充电 jobId=" + job.getId()));
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                        // Keep native readiness when the platform's sync/job attribution is unavailable.
                    }
                }
            });
            refresh = changed;
            Log.i("账户同步 -> 已挂接系统调度与目标绑定");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.i("账户同步 -> 签名不匹配，沿用系统调度");
        }
    }

    static boolean matchesAutomaticSync(PersistableBundle extras, String pkg, int uid, int user, int jobId) {
        if (extras == null || pkg == null || !extras.getBoolean("SyncManagerJob", false)
                || uid < Process.FIRST_APPLICATION_UID || user < 0 || jobId < 0
                || extras.getInt("owningUid", -1) != uid || !pkg.equals(extras.getString("owningPackage"))
                || extras.getInt("userId", -1) != user || extras.getInt("jobId", -1) != jobId
                || extras.getInt("syncExemptionFlag", -1) != 0) return false;
        PersistableBundle options = extras.getPersistableBundle("syncExtras");
        if (options == null || options.getBoolean(ContentResolver.SYNC_EXTRAS_MANUAL)
                || options.getBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_SETTINGS)
                || options.getBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_BACKOFF)
                || options.getBoolean(ContentResolver.SYNC_EXTRAS_INITIALIZE)
                || options.getBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED)) return false;
        return isAutomaticSource(extras.getInt("source", -1), extras.getBoolean("isPeriodic"),
                extras.getInt("sourcePeriodicId", -1));
    }

    static boolean isAutomaticSource(int source, boolean periodic, int parentId) {
        // A manual or unknown source cannot borrow a periodic job's authorization.
        return source == SOURCE_POLL || source == SOURCE_PERIODIC
                || (source == SOURCE_OTHER && (periodic || parentId >= 0));
    }

    private static void installBinding(ClassLoader loader) throws ReflectiveOperationException {
        var type = XposedHelpers.findClass("com.android.server.content.SyncManager$ActiveSyncContext", loader);
        var opType = XposedHelpers.findClass("com.android.server.content.SyncOperation", loader);
        var operation = XposedHelpers.findField(type, "mSyncOperation");
        var adapterUid = XposedHelpers.findField(type, "mSyncAdapterUid");
        var owningUid = XposedHelpers.findField(opType, "owningUid");
        var owningPackage = XposedHelpers.findField(opType, "owningPackage");
        var opExtras = XposedHelpers.findMethodExact(opType, "toJobInfoExtras");
        var bind = XposedHelpers.findMethodExact(type, "bindToSyncAdapter", ComponentName.class, int.class);
        var connected = XposedHelpers.findMethodExact(type, "onServiceConnected", ComponentName.class, IBinder.class);
        var close = XposedHelpers.findMethodExact(type, "close");
        if (bind.getReturnType() != boolean.class || operation.getType() != opType
                || connected.getReturnType() != void.class || close.getReturnType() != void.class
                || adapterUid.getType() != int.class || owningUid.getType() != int.class
                || owningPackage.getType() != String.class || opExtras.getReturnType() != PersistableBundle.class)
            throw new NoSuchMethodException("SyncAdapter binding signature");
        XposedBridge.hookMethod(bind, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                if (FrozenUidIndex.isEmpty() || !(param.args[0] instanceof ComponentName component)) return;
                int uid = adapterUid.getInt(param.thisObject);
                int user = (int) param.args[1];
                Object op = operation.get(param.thisObject);
                String pkg = component.getPackageName();
                if (op == null || user != PKGUtils.getUserId(uid) || !FrozenUidIndex.contains(uid)
                        || owningUid.getInt(op) != uid || !pkg.equals(owningPackage.get(op))) return;
                var target = AppService.getCached(pkg, user);
                if (target == null || target.getUid() != uid || !FrozenUidIndex.matchesExclusiveOwner(
                        uid, pkg, target.freezeGeneration())) return;
                var extras = (PersistableBundle) opExtras.invoke(op);
                if (extras == null || extras.getInt("userId", -1) != user) return;
                boolean automatic = matchesAutomaticSync(extras, pkg, uid, user, extras.getInt("jobId", -1));
                // Manual extras are caller-supplied. Preserve dispatch without using them as proof.
                if (!automatic || plugged == UNKNOWN_POWER || inStandby()) return;
                var ticket = UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.ACCOUNT_SYNC);
                if (ticket == null) return;
                var request = new SyncBinding(ticket, UnfreezeTicket.enter(ticket), component, target);
                param.setObjectExtra("cf.syncBind", request);
                XposedHelpers.setAdditionalInstanceField(param.thisObject, "cf.syncRequest", request);
                ticket.log("dispatch", request.detail());
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (!(param.getObjectExtra("cf.syncBind") instanceof SyncBinding request)) return;
                request.scope().close();
                boolean accepted = !param.hasThrowable() && Boolean.TRUE.equals(param.getResult());
                request.ticket().log("bind_return", request.detail() + " accepted=" + accepted);
                if (!accepted) {
                    XposedHelpers.removeAdditionalInstanceField(param.thisObject, "cf.syncRequest");
                    return;
                }
                request.app().getAppState().beginAccountSync();
                if (request.app().freezeGeneration() == request.ticket().generation()) {
                    CFreezerHandler.postAuthorizedComponentWake(request.app(), "账户同步",
                            GlobalConfigs.temporaryInterval(), request.ticket());
                }
            }
        });
        XposedBridge.hookMethod(connected, new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam param) {
                if (!param.hasThrowable() && param.args[1] != null
                        && XposedHelpers.getAdditionalInstanceField(param.thisObject, "cf.syncRequest") instanceof SyncBinding request
                        && request.component().equals(param.args[0])) {
                    request.ticket().log("connected", request.detail());
                }
            }
        });
        XposedBridge.hookMethod(close, new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam param) {
                if (!(XposedHelpers.removeAdditionalInstanceField(param.thisObject, "cf.syncRequest")
                        instanceof SyncBinding request)) return;
                request.app().getAppState().endAccountSync();
                request.ticket().log("connection_closed", request.detail());
                CFreezerHandler.scheduleBackgroundCheck(request.app(), GlobalConfigs.freezeInterval());
            }
        });
    }

    public static void updatePlugged(int state) {
        if (plugged == state) return;
        plugged = state;
        if (state != UNPLUGGED) recheck();
    }

    public static void recheck() {
        Method method = refresh;
        if (method == null) return;
        synchronized (HELD) {
            if (HELD.isEmpty()) return;
        }
        Handlers.jobDeferral.post(() -> {
            var groups = new java.util.IdentityHashMap<Object, ArraySet<Object>>();
            synchronized (HELD) {
                HELD.forEach((job, scheduler) -> groups.computeIfAbsent(scheduler, key -> new ArraySet<>()).add(job));
                HELD.clear();
            }
            groups.forEach((scheduler, jobs) -> {
                try {
                    if (method.getParameterCount() == 0) method.invoke(scheduler);
                    else method.invoke(scheduler, jobs);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    Log.w("账户同步 -> 系统调度复查不可用", failure);
                }
            });
        });
    }

    private static boolean inStandby() {
        return plugged == UNPLUGGED && !ScreenOffForegroundPolicy.isScreenOn();
    }

    private record SyncBinding(UnfreezeTicket ticket, UnfreezeTicket.Scope scope, ComponentName component, AppRecord app) {
        String detail() {
            return " component=" + component.flattenToShortString();
        }
    }
}
