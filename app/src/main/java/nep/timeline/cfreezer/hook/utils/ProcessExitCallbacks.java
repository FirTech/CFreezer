package nep.timeline.cfreezer.hook.utils;

import android.content.ComponentName;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.util.ArrayMap;
import android.util.ArraySet;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ProcessService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;

import static nep.timeline.cfreezer.hook.utils.ProcessExitAttribution.accessor;
import static nep.timeline.cfreezer.hook.utils.ProcessExitAttribution.exactParent;
import static nep.timeline.cfreezer.hook.utils.ProcessExitAttribution.field;

/** Preserves death callbacks that do not request an optimizer thaw on these AOSP versions. */
final class ProcessExitCallbacks {
    private static final String EXTRA = "cfProcessExitCallbacks";
    private static final int MAX_COMPONENTS = 16;

    private record Target(ProcessRecord process, AppRecord app, int pid, int generation, String detail) {}
    private record Pending(int uid, int pid, IBinder thread, List<Target> targets) {}
    private record ProviderDeath(Object owner, int uid, int pid, HashSet<Integer> recovered) {}
    private record ProviderClient(Object connection, Object process, IBinder thread, Target target) {}
    private record ProviderRemoval(ProviderDeath death, List<?> connections, List<ProviderClient> clients) {}

    private final Field pid;
    private final Field uid;
    private final Field legacyThread;
    private final Method thread;
    private final ServiceLinks services;
    private final ProviderLinks providers;

    private ProcessExitCallbacks(ClassLoader loader, Class<?> process, Class<?> appThread, boolean legacy) {
        pid = ProcessPidField.resolve(process);
        if (pid == null) throw new IllegalArgumentException("ProcessRecord PID");
        uid = field(process, "uid", int.class);
        legacyThread = legacy ? field(process, "thread", appThread) : null;
        thread = legacy ? null : accessor(process, "getThread", appThread);
        services = resolveServices(loader, process, legacy);
        providers = legacy ? null : resolveProviders(loader, process);
    }

    static void install(ClassLoader loader, Class<?> process) {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk != 30 && sdk != 33 && sdk != 36 && sdk != 37) return;
        try {
            Class<?> ams = find(loader, "ActivityManagerService");
            Class<?> appThread = XposedHelpers.findClass("android.app.IApplicationThread", loader);
            Method death = accessor(ams, "appDiedLocked", void.class, process, int.class, appThread,
                    boolean.class, String.class);
            if (sdk == 33 || sdk == 36) {
                installProviderRemoval(loader, process, appThread, death);
                return;
            }
            var callbacks = new ProcessExitCallbacks(loader, process, appThread, sdk == 30);
            XposedBridge.hookMethod(death, callbacks.callback());
            Log.i("AMS 退出回调挂接 -> SDK=" + sdk + " Service=true Provider=" + (callbacks.providers != null));
        } catch (RuntimeException | LinkageError unsupported) {
            Log.i("AMS 退出回调降级 -> SDK=" + sdk + " 原因=" + unsupported.getClass().getSimpleName());
        }
    }

    private IBinder currentThread(Object process) throws ReflectiveOperationException {
        return binderOf(legacyThread == null ? thread.invoke(process) : legacyThread.get(process));
    }

    private static IBinder binderOf(Object thread) {
        return thread instanceof IInterface endpoint ? endpoint.asBinder() : null;
    }

    private AbstractMethodHook callback() {
        return new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if (FrozenUidIndex.isEmpty() || !Boolean.TRUE.equals(param.args[3])) return;
                Object dying = param.args[0];
                try {
                    int exitingPid = (int) param.args[1];
                    IBinder reportedThread = binderOf(param.args[2]);
                    if (dying == null || exitingPid <= 0 || pid.getInt(dying) != exitingPid
                            || reportedThread == null || currentThread(dying) != reportedThread) return;
                    int exitingUid = uid.getInt(dying);
                    List<Target> targets = new ArrayList<>();
                    services.capture(dying, exitingUid, targets);
                    if (providers != null) providers.capture(dying, exitingUid, targets);
                    if (!targets.isEmpty())
                        param.setObjectExtra(EXTRA, new Pending(exitingUid, exitingPid, reportedThread, targets));
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // An unverified dependency does not authorize a recovery.
                }
            }

            @Override protected void afterMethod(MethodHookParam param) throws ReflectiveOperationException {
                if (param.hasThrowable() || !(param.getObjectExtra(EXTRA) instanceof Pending pending)
                        || currentThread(param.args[0]) == pending.thread()) return;
                for (Target target : pending.targets()) {
                    recover(target, pending.uid(), pending.pid());
                }
            }
        };
    }

    private static void add(List<Target> targets, Object endpoint, int exitingUid, String detail) {
        if (targets.size() >= MAX_COMPONENTS) return;
        Target target = frozenTarget(endpoint, exitingUid, detail);
        if (target == null) return;
        for (Target other : targets) {
            if (other.app().getUid() == target.app().getUid()) return;
        }
        targets.add(target);
    }

    private static Target frozenTarget(Object endpoint, int exitingUid, String detail) {
        ProcessRecord record = ProcessService.getProcessRecord(endpoint);
        AppRecord app = record == null ? null : record.getAppRecord();
        if (app == null || !ProcessExitAttribution.isOtherApplication(exitingUid, app.getUid())
                || !record.isFrozen() || !app.isFrozen()) return null;
        int pid = record.getPid();
        int generation = app.freezeGeneration();
        if (pid <= 0 || !FrozenUidIndex.matchesExclusiveOwner(app.getUid(), app.getPackageName(), generation)) return null;
        return new Target(record, app, pid, generation, detail);
    }

    private static boolean recover(Target target, int exitingUid, int exitingPid) {
        if (target.app().freezeGeneration() != target.generation()
                || ProcessService.getProcessRecord(target.process().getInstance()) != target.process()
                || target.process().getPid() != target.pid() || !target.app().isFrozen()
                || !target.process().claimFrameworkWake(target.generation())) return false;
        CFreezerHandler.sendFrameworkRecoveryMessage(target.app(), target.generation(), target.pid(), -1,
                "AMS 进程退出回调",
                "amsReason=-1 amsSource=PROCESS_END exitingUid=" + exitingUid
                        + " exitingPid=" + exitingPid + target.detail(),
                UnfreezeTicket.authorize(target.app(), UnfreezeTicket.Authorization.VERIFIED_EXIT_DEPENDENCY));
        return true;
    }

    private static void installProviderRemoval(ClassLoader loader, Class<?> process, Class<?> appThread, Method death) {
        Class<?> provider = find(loader, "ContentProviderRecord");
        Class<?> connection = find(loader, "ContentProviderConnection");
        Method removal = accessor(find(loader, "ContentProviderHelper"), "removeDyingProviderLocked",
                boolean.class, process, provider, boolean.class);
        Field processPid = java.util.Objects.requireNonNull(ProcessPidField.resolve(process));
        Field processUid = field(process, "uid", int.class);
        Method getThread = accessor(process, "getThread", appThread);
        Field publicationHost = field(provider, "proc", process);
        Field publication = field(provider, "provider", XposedHelpers.findClass("android.content.IContentProvider", loader));
        Field clients = field(provider, "connections", ArrayList.class);
        Field info = field(provider, "info", android.content.pm.ProviderInfo.class);
        Field client = field(connection, "client", process);
        Field dead = field(connection, "dead", boolean.class);
        Field waiting = field(connection, "waiting", boolean.class);
        Field countsLock = field(connection, "mLock", Object.class);
        Field stable = field(connection, "mStableCount", int.class);
        Field unstable = field(connection, "mUnstableCount", int.class);
        ThreadLocal<ProviderDeath> activeDeath = new ThreadLocal<>();
        XposedBridge.hookMethod(death, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                var previous = activeDeath.get();
                if (previous == null && FrozenUidIndex.isEmpty()) return;
                param.setObjectExtra("cfPreviousProviderDeath", previous);
                param.setObjectExtra("cfEnteredProviderDeath", Boolean.TRUE);
                activeDeath.remove();
                Object dying = param.args[0];
                int dyingPid = (int) param.args[1];
                IBinder reported = binderOf(param.args[2]);
                if (dying != null && Boolean.TRUE.equals(param.args[3]) && dyingPid > 0
                        && processPid.getInt(dying) == dyingPid && reported != null
                        && binderOf(getThread.invoke(dying)) == reported)
                    activeDeath.set(new ProviderDeath(dying, processUid.getInt(dying), dyingPid, new HashSet<>()));
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra("cfEnteredProviderDeath") == null) return;
                if (param.getObjectExtra("cfPreviousProviderDeath") instanceof ProviderDeath previous)
                    activeDeath.set(previous);
                else activeDeath.remove();
            }
        });
        XposedBridge.hookMethod(removal, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                var scope = activeDeath.get();
                if (scope == null || scope.owner() != param.args[0]) return;
                Object published = param.args[1];
                if (published == null || publicationHost.get(published) != scope.owner()
                        || publication.get(published) == null || !(clients.get(published) instanceof List<?> links)
                        || links.size() > MAX_COMPONENTS
                        || !(info.get(published) instanceof android.content.pm.ProviderInfo declared)
                        || declared.multiprocess || declared.authority == null) return;
                List<ProviderClient> pending = new ArrayList<>();
                String detail = " exitCallback=UNSTABLE_PROVIDER_DIED"
                        + WakeLogContext.token("authority", declared.authority);
                for (Object link : links) {
                    if (dead.getBoolean(link) || waiting.getBoolean(link)) continue;
                    synchronized (countsLock.get(link)) {
                        if (stable.getInt(link) != 0 || unstable.getInt(link) <= 0) continue;
                    }
                    Object endpoint = client.get(link);
                    Target target = frozenTarget(endpoint, scope.uid(), detail);
                    if (target == null || scope.recovered().contains(target.app().getUid())) continue;
                    IBinder endpointThread = binderOf(getThread.invoke(endpoint));
                    if (endpointThread != null) pending.add(new ProviderClient(link, endpoint, endpointThread, target));
                }
                if (!pending.isEmpty()) param.setObjectExtra(EXTRA, new ProviderRemoval(scope, links, pending));
            }

            @Override protected void afterMethod(MethodHookParam param) throws ReflectiveOperationException {
                if (param.hasThrowable() || !(param.getObjectExtra(EXTRA) instanceof ProviderRemoval pending)) return;
                var scope = pending.death();
                for (var callback : pending.clients()) {
                    var target = callback.target();
                    int targetUid = target.app().getUid();
                    if (scope.recovered().contains(targetUid) || !dead.getBoolean(callback.connection())
                            || pending.connections().contains(callback.connection())
                            || binderOf(getThread.invoke(callback.process())) != callback.thread()) continue;
                    // AMS marked this unstable connection dead and removed it after sending the callback.
                    if (recover(target, scope.uid(), scope.pid())) scope.recovered().add(targetUid);
                }
            }
        });
        Log.i("AMS Provider 退出回调挂接 -> SDK=" + Build.VERSION.SDK_INT + " " + removal.toGenericString());
    }

    private record ServiceLinks(Field state, Method count, Method at, Field host, Method hostMethod,
                                Field connections, Field serviceDead, Field binding, Field client, Field intent,
                                Field received, Field binder, Field name) {
        void capture(Object dying, int exitingUid, List<Target> targets) throws ReflectiveOperationException {
            Object serviceState = state.get(dying);
            if (serviceState == null) return;
            int size = count == null ? ((ArraySet<?>) serviceState).size() : (int) count.invoke(serviceState);
            if (size < 0 || size > MAX_COMPONENTS) return;
            int examined = 0;
            for (int i = 0; i < size; i++) {
                Object service = at == null ? ((ArraySet<?>) serviceState).valueAt(i) : at.invoke(serviceState, i);
                if (service == null || (hostMethod == null ? host.get(service) : hostMethod.invoke(service)) != dying
                        || !(connections.get(service) instanceof ArrayMap<?, ?> clients)) continue;
                if (clients.size() > MAX_COMPONENTS) return;
                for (int j = 0; j < clients.size(); j++) {
                    if (!(clients.valueAt(j) instanceof List<?> records) || records.size() > MAX_COMPONENTS - examined)
                        return;
                    examined += records.size();
                    for (Object record : records) {
                        if (serviceDead.getBoolean(record)) continue;
                        Object bind = binding.get(record);
                        Object published = intent.get(bind);
                        if (published == null || !received.getBoolean(published) || binder.get(published) == null)
                            continue;
                        Object component = name.get(service);
                        if (!(component instanceof ComponentName value)) continue;
                        add(targets, client.get(bind), exitingUid,
                                " exitCallback=SERVICE_DISCONNECTED"
                                        + WakeLogContext.token("component", value.flattenToShortString()));
                    }
                }
            }
        }
    }

    private static ServiceLinks resolveServices(ClassLoader loader, Class<?> process, boolean legacy) {
        Class<?> service = find(loader, "ServiceRecord");
        Class<?> connection = find(loader, "ConnectionRecord");
        Class<?> binding = find(loader, "AppBindRecord");
        Class<?> intent = find(loader, "IntentBindRecord");
        Field state = legacy ? field(process, "mServices", ArraySet.class) : XposedHelpers.findField(process, "mServices");
        Class<?> stateType = state.getType();
        Method count = legacy ? null : accessor(exactParent(stateType, "ProcessServiceRecordInternal"),
                "numberOfRunningServices", int.class);
        Method at = legacy ? null : accessor(stateType, "getRunningServiceAt", service, int.class);
        return new ServiceLinks(state, count, at, legacy ? field(service, "app", process) : null,
                legacy ? null : accessor(service, "getHostProcess", process),
                field(service, "connections", ArrayMap.class), field(connection, "serviceDead", boolean.class),
                field(connection, "binding", binding), field(binding, "client", process),
                field(binding, "intent", intent), field(intent, "received", boolean.class), field(intent, "binder", IBinder.class),
                field(service, "name", ComponentName.class));
    }

    private record ProviderLinks(Field state, Method count, Method at, Field host, Field publication, Field clients,
                                 Method stable, Method unstable, Field client, Field info) {
        void capture(Object dying, int exitingUid, List<Target> targets) throws ReflectiveOperationException {
            Object providerState = state.get(dying);
            if (providerState == null) return;
            int size = (int) count.invoke(providerState);
            if (size < 0 || size > MAX_COMPONENTS) return;
            int examined = 0;
            for (int i = 0; i < size; i++) {
                Object provider = at.invoke(providerState, i);
                if (provider == null || host.get(provider) != dying || publication.get(provider) == null
                        || !(clients.get(provider) instanceof List<?> records)) continue;
                if (records.size() > MAX_COMPONENTS - examined) return;
                examined += records.size();
                if (!(info.get(provider) instanceof android.content.pm.ProviderInfo declared)
                        || declared.multiprocess || declared.authority == null) continue;
                for (Object connection : records) {
                    if ((int) stable.invoke(connection) != 0 || (int) unstable.invoke(connection) <= 0) continue;
                    add(targets, client.get(connection), exitingUid,
                            " exitCallback=UNSTABLE_PROVIDER_DIED" + WakeLogContext.token("authority", declared.authority));
                }
            }
        }
    }

    private static ProviderLinks resolveProviders(ClassLoader loader, Class<?> process) {
        Class<?> provider = find(loader, "ContentProviderRecord");
        Class<?> connection = find(loader, "ContentProviderConnection");
        Field state = XposedHelpers.findField(process, "mProviders");
        return new ProviderLinks(state, accessor(exactParent(state.getType(), "ProcessProviderRecordInternal"),
                "numberOfProviders", int.class), accessor(state.getType(), "getProviderAt", provider, int.class),
                field(provider, "mProc", process), field(provider, "mProvider",
                XposedHelpers.findClass("android.content.IContentProvider", loader)),
                field(provider, "mConnections", ArrayList.class), accessor(connection, "stableCount", int.class),
                accessor(connection, "unstableCount", int.class), field(connection, "client", process),
                field(provider, "mProviderInfo", android.content.pm.ProviderInfo.class));
    }

    private static Class<?> find(ClassLoader loader, String name) {
        return XposedHelpers.findClass("com.android.server.am." + name, loader);
    }
}
