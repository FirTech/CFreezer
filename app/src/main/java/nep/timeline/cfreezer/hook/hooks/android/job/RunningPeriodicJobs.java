package nep.timeline.cfreezer.hook.hooks.android.job;

import android.app.job.JobInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;

/** A periodic job can start directly, without ever passing through the deferral ledger.
 * Track the actual scheduler slot from a successful bind until the platform ends that run. */
final class RunningPeriodicJobs {
    private static final class Run {
        final Object status;
        final AppRecord app;
        final int id;
        volatile boolean refreeze;

        Run(Object status, AppRecord app, int id) {
            this.status = status;
            this.app = app;
            this.id = id;
        }
    }

    private static final ConcurrentHashMap<Object, Run> slots = new ConcurrentHashMap<>();
    private RunningPeriodicJobs() {}

    static void install(ClassLoader loader, Class<?> status, Method uidMethod, Method jobMethod) {
        try {
            Class<?> type = XposedHelpers.findClass("com.android.server.job.JobServiceContext", loader);
            Field current = XposedHelpers.findField(type, "mRunningJob");
            if (current.getType() != status) throw new IllegalStateException("mRunningJob");
            Method start = XposedHelpers.findMethodExactIfExists(type, "executeRunnableJob", status, int.class);
            if (start == null) start = XposedHelpers.findMethodExact(type, "executeRunnableJob", status);
            if (start.getReturnType() != boolean.class) throw new IllegalStateException("executeRunnableJob");
            XposedBridge.hookMethod(start, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam p) throws ReflectiveOperationException {
                    if (!Boolean.TRUE.equals(p.getResult()) || current.get(p.thisObject) != p.args[0]) return;
                    Object slot = p.thisObject, status = p.args[0];
                    Run previous = slots.get(slot);
                    if (previous != null) {
                        if (previous.status == status) return;
                        if (slots.remove(slot, previous)) release(previous, "时隙已复用");
                    }
                    JobInfo job = (JobInfo) jobMethod.invoke(status);
                    if (job == null || !job.isPeriodic() || job.getService() == null) return;
                    int uid = (int) uidMethod.invoke(status);
                    String pkg = job.getService().getPackageName();
                    AppRecord app = AppService.getCached(pkg, PKGUtils.getUserId(uid));
                    if (app == null || app.getUid() != uid) return;
                    Run run = new Run(status, app, job.getId());
                    slots.put(slot, run);
                    if (app.isFrozen()) {
                        run.refreeze = true;
                        CFreezerHandler.postOnAppQueue(app, () -> {
                            if (slots.get(slot) == run && app.isFrozen())
                                CFreezerService.recoverFrozenApp(app, "周期任务解冻");
                        });
                    }
                }
            });
            Log.i("周期任务 → 已接入运行期保护");
        } catch (RuntimeException | LinkageError ex) {
            Log.w("周期任务运行期保护不可用 → " + ex);
        }
    }

    static boolean hasRuns() { return !slots.isEmpty(); }

    static boolean protects(AppRecord app) {
        for (var entry : slots.entrySet()) {
            Run run = entry.getValue();
            if (run.app == app) {
                run.refreeze = true;
                // A completion callback may have raced the mark. If it removed the run before
                // seeing the mark, the caller must continue its current policy evaluation.
                if (slots.get(entry.getKey()) == run) return true;
            }
        }
        return false;
    }

    static void finished(Object status, String outcome, int reason) {
        for (var entry : slots.entrySet()) {
            Run run = entry.getValue();
            if (run.status == status && slots.remove(entry.getKey(), run)) {
                release(run, outcome + " stopReason=" + reason);
                return;
            }
        }
    }

    private static void release(Run run, String outcome) {
        if (!run.refreeze) return;
        CFreezerHandler.postOnAppQueue(run.app, () -> {
            if (JobSchedulerWakeDeferral.isExecutionProtected(run.app)) return;
            JobSchedulerWakeDeferral.recordRunningRefreeze(run.status, run.app, run.id);
            Log.i("后台唤醒 -> " + run.app.getPackageNameWithUser() + " 来源=周期Job jobId=" + run.id
                    + " 结果=" + outcome + " 处理=按原策略补冻");
            CFreezerHandler.scheduleBackgroundCheck(run.app, FrozenWakePolicy.taskRefreezeDelay());
        });
    }
}
