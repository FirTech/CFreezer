package nep.timeline.cfreezer.hook.utils;

import android.content.pm.ApplicationInfo;
import android.content.pm.ProviderInfo;
import android.os.Build;
import android.util.ArrayMap;
import android.util.ArraySet;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;

/** Attribution is synchronous with AMS removal and never survives onto a later handler pass. */
final class ProcessExitAttribution {
    private static final int MAX_COMPONENTS = 16;
    private static final ThreadLocal<Exit> CURRENT = new ThreadLocal<>();

    private static final class Exit {
        final String pkg;
        final int uid;
        boolean removed;
        boolean ambiguous;
        String removalBlock;
        int removing;
        final Set<Integer> peers = new HashSet<>();
        final Set<String> packages = new HashSet<>();

        Exit(String pkg, int uid) {
            this.pkg = pkg;
            this.uid = uid;
        }
    }

    private final Field uid;
    private final Field info;
    private final Field services;
    private final Method runningServices;
    private final Method serviceConnections;
    private final Method connectionAt;
    private final Field connectionBinding;
    private final Field bindingService;
    private final Field bindingClient;
    private final Field serviceHost;
    private final Method serviceHostGetter;
    private final Field serviceInfo;
    private final Method serviceAt;
    private final Field serviceClients;
    private final Field serviceForeground;
    private final Method executingServices;
    private final BroadcastReceiverState.ActivityReader receiving;
    private final Field providers;
    private final Method providerConnections;
    private final Method providerConnectionAt;
    private final Field connectedProvider;
    private final Field providerHost;
    private final Field providerInfo;
    private final Field providerClient;
    private final Method publishedProviders;
    private final Method providerAt;
    private final Field providerClients;
    private final Method externalClients;
    private final Method packageDependencies;

    private ProcessExitAttribution(ClassLoader loader, Class<?> process) {
        boolean psc = Build.VERSION.SDK_INT == 37;
        uid = field(process, "uid", int.class);
        info = field(process, "info", ApplicationInfo.class);
        services = XposedHelpers.findField(process, "mServices");
        Class<?> serviceCounts = psc ? exactParent(services.getType(), "ProcessServiceRecordInternal")
                : services.getType();
        runningServices = accessor(serviceCounts, "numberOfRunningServices", int.class);
        serviceConnections = accessor(serviceCounts, "numberOfConnections", int.class);
        Class<?> connection = XposedHelpers.findClass("com.android.server.am.ConnectionRecord", loader);
        Class<?> binding = XposedHelpers.findClass("com.android.server.am.AppBindRecord", loader);
        Class<?> service = XposedHelpers.findClass("com.android.server.am.ServiceRecord", loader);
        connectionAt = accessor(services.getType(), "getConnectionAt", connection, int.class);
        connectionBinding = field(connection, "binding", binding);
        bindingService = field(binding, "service", service);
        bindingClient = field(binding, "client", process);
        serviceHost = psc ? null : field(service, "app", process);
        serviceHostGetter = psc ? accessor(service, "getHostProcess", process) : null;
        serviceInfo = field(service, "appInfo", ApplicationInfo.class);
        serviceAt = accessor(services.getType(), "getRunningServiceAt", service, int.class);
        serviceClients = field(service, "connections", ArrayMap.class);
        serviceForeground = field(service, psc ? "mIsForeground" : "isForeground", boolean.class);
        executingServices = accessor(serviceCounts, "numberOfExecutingServices", int.class);
        receiving = BroadcastReceiverState.ActivityReader.resolve(process);
        if (receiving == null) throw new IllegalStateException("AMS receiver activity signature");
        providers = XposedHelpers.findField(process, "mProviders");
        Class<?> providerCounts = psc ? exactParent(providers.getType(), "ProcessProviderRecordInternal")
                : providers.getType();
        providerConnections = accessor(providerCounts, "numberOfProviderConnections", int.class);
        publishedProviders = accessor(providerCounts, "numberOfProviders", int.class);
        Class<?> provider = XposedHelpers.findClass("com.android.server.am.ContentProviderRecord", loader);
        Class<?> providerConnection = XposedHelpers.findClass("com.android.server.am.ContentProviderConnection", loader);
        providerConnectionAt = accessor(providers.getType(), "getProviderConnectionAt", providerConnection, int.class);
        connectedProvider = field(providerConnection, "provider", provider);
        providerHost = field(provider, psc ? "mProc" : "proc", process);
        providerInfo = field(provider, psc ? "mProviderInfo" : "info", ProviderInfo.class);
        providerClient = field(providerConnection, "client", process);
        providerAt = accessor(providers.getType(), "getProviderAt", provider, int.class);
        providerClients = XposedHelpers.findField(provider, psc ? "mConnections" : "connections");
        externalClients = accessor(provider, "hasExternalProcessHandles", boolean.class);
        packageDependencies = accessor(process, "getPkgDeps", ArraySet.class);
    }

    static ProcessExitAttribution install(ClassLoader loader, Class<?> ams, Class<?> process, Field pid) {
        try {
            ProcessExitAttribution attribution = new ProcessExitAttribution(loader, process);
            Class<?> list = XposedHelpers.findClass("com.android.server.am.ProcessList", loader);
            Class<?> thread = XposedHelpers.findClass("android.app.IApplicationThread", loader);
            Method death = XposedHelpers.findMethodExactIfExists(ams, "appDiedLocked", process, int.class,
                    thread, boolean.class, String.class);
            Method kill = XposedHelpers.findMethodExactIfExists(list, "killPackageProcessesLSP",
                    String.class, int.class, int.class, int.class, boolean.class, boolean.class,
                    boolean.class, boolean.class, boolean.class, boolean.class, int.class, int.class, String.class);
            Method remove = XposedHelpers.findMethodExactIfExists(list, "removeProcessLocked", process,
                    boolean.class, boolean.class, int.class, int.class, String.class, boolean.class);
            if (remove == null)
                remove = XposedHelpers.findMethodExactIfExists(list, "removeProcessLocked", process,
                        boolean.class, boolean.class, int.class, int.class, String.class);
            boolean installed = false;
            if (instanceMethod(death, void.class)) {
                attribution.traceDeath(death, pid);
                installed = true;
            }
            if (instanceMethod(kill, boolean.class) && instanceMethod(remove, boolean.class)) {
                attribution.traceRemoval(remove);
                attribution.tracePackageKill(kill);
                installed = true;
            }
            return installed ? attribution : null;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private void traceDeath(Method method, Field pid) {
        XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if (FrozenUidIndex.isEmpty() && CURRENT.get() == null) return;
                Exit exit = null;
                try {
                    Object process = param.args[0];
                    ApplicationInfo app = (ApplicationInfo) info.get(process);
                    int processUid = uid.getInt(process);
                    int exitingPid = (int) param.args[1];
                    if (app != null && app.uid == processUid && exitingPid > 0 && pid.getInt(process) == exitingPid
                            && isApplicationUid(processUid) && app.packageName != null) {
                        Exit candidate = new Exit(app.packageName, processUid);
                        if (collectPeers(process, candidate) == null) {
                            candidate.removed = true;
                            exit = candidate;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException unavailable) {
                    // Mask a parent attribution when this exit cannot be verified.
                }
                enter(param, exit);
            }

            @Override protected void afterMethod(MethodHookParam param) {
                leave(param);
            }
        });
    }

    private void tracePackageKill(Method method) {
        XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if (FrozenUidIndex.isEmpty() && CURRENT.get() == null) return;
                String pkg = (String) param.args[0];
                int expectedUid = packageUid((int) param.args[1], (int) param.args[2]);
                enter(param, pkg != null && expectedUid > 0 && Boolean.TRUE.equals(param.args[6])
                        ? new Exit(pkg, expectedUid) : null);
            }

            @Override protected void afterMethod(MethodHookParam param) {
                leave(param);
            }
        });
    }

    private void traceRemoval(Method method) {
        XposedBridge.hookMethod(method, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                Exit exit = CURRENT.get();
                if (exit == null) return;
                param.setObjectExtra("cfrExitRemoval", exit);
                exit.removing++;
                try {
                    Object process = param.args[0];
                    String block = !belongsTo(process, exit.uid, exit.pkg)
                            ? "移除范围包含归属不可确认的进程" : collectPeers(process, exit);
                    if (block != null) {
                        exit.ambiguous = true;
                        exit.removalBlock = block;
                    }
                } catch (ReflectiveOperationException | RuntimeException unavailable) {
                    exit.ambiguous = true;
                    exit.removalBlock = "退出组件字段不可读取";
                }
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (!(param.getObjectExtra("cfrExitRemoval") instanceof Exit exit)) return;
                exit.ambiguous |= param.hasThrowable();
                exit.removing--;
                exit.removed = true;
            }
        });
    }

    private static void enter(AbstractMethodHook.MethodHookParam param, Exit exit) {
        param.setObjectExtra("cfrExitEntered", Boolean.TRUE);
        param.setObjectExtra("cfrExitPrevious", CURRENT.get());
        if (exit == null) CURRENT.remove(); else CURRENT.set(exit);
    }

    private static void leave(AbstractMethodHook.MethodHookParam param) {
        if (!Boolean.TRUE.equals(param.getObjectExtra("cfrExitEntered"))) return;
        if (param.getObjectExtra("cfrExitPrevious") instanceof Exit previous) CURRENT.set(previous);
        else CURRENT.remove();
    }

    static int exitingUid() {
        Exit exit = CURRENT.get();
        return exit != null && exit.removed && !exit.ambiguous && exit.removing == 0 ? exit.uid : -1;
    }

    static boolean hasProvenDependency(AppRecord target) {
        Exit exit = CURRENT.get();
        return exit != null && target != null && isOtherApplication(exitingUid(), target.getUid())
                && (exit.peers.contains(target.getUid()) || exit.packages.contains(target.getPackageName()));
    }

    String targetBlock(AppRecord app) {
        Exit exit = CURRENT.get();
        if (app == null || !isOtherApplication(exitingUid(), app.getUid()))
            return exit != null && exit.removalBlock != null ? exit.removalBlock : "退出 UID 未确认或目标属于退出应用";
        var processes = app.getProcessRecords();
        if (processes.isEmpty() || processes.size() > MAX_COMPONENTS) return "目标进程范围不可确认";
        if (exit.peers.contains(app.getUid()) || exit.packages.contains(app.getPackageName()))
            return "退出应用与目标存在依赖";
        try {
            Exit target = new Exit(app.getPackageName(), app.getUid());
            for (var record : processes) {
                if (!belongsTo(record.getInstance(), target.uid, target.pkg)) return "目标进程归属不可确认";
                String block = collectPeers(record.getInstance(), target);
                if (block != null) return block;
            }
            return target.peers.contains(exit.uid) || target.packages.contains(exit.pkg)
                    ? "目标仍引用退出应用" : null;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return "组件字段不可读取";
        }
    }

    private boolean belongsTo(Object process, int ownerUid, String ownerPackage) throws IllegalAccessException {
        if (process == null) return false;
        ApplicationInfo app = (ApplicationInfo) info.get(process);
        int processUid = uid.getInt(process);
        return app != null && app.uid == ownerUid && ownerPackage.equals(app.packageName)
                && (processUid == ownerUid || FrozenWakePolicy.mayIgnoreIsolatedProcess(true, ownerUid, processUid));
    }

    private int ownerUid(Object process, ApplicationInfo declared) throws IllegalAccessException {
        if (process == null) return declared == null ? -1 : declared.uid;
        int actualUid = uid.getInt(process);
        ApplicationInfo app = (ApplicationInfo) info.get(process);
        if (app != null && FrozenWakePolicy.mayIgnoreIsolatedProcess(true, app.uid, actualUid))
            return app.uid;
        return actualUid;
    }

    private static boolean addPeer(Exit graph, int peer) {
        if (peer < 0) return false;
        if (peer != graph.uid) graph.peers.add(peer);
        return graph.peers.size() <= MAX_COMPONENTS * 2;
    }

    private String collectPeers(Object process, Exit graph) throws ReflectiveOperationException {
        Object serviceState = services.get(process);
        Object providerState = providers.get(process);
        if ((int) executingServices.invoke(serviceState) != 0 || receiving.read(process) != 0)
            return "服务回调或广播执行中";
        int outgoing = (int) serviceConnections.invoke(serviceState);
        if (outgoing < 0 || outgoing > MAX_COMPONENTS) return "服务连接范围不可确认";
        for (int i = 0; i < outgoing; i++) {
            Object connection = connectionAt.invoke(serviceState, i);
            Object service = bindingService.get(connectionBinding.get(connection));
            Object host = serviceHostGetter == null ? serviceHost.get(service) : serviceHostGetter.invoke(service);
            if (!addPeer(graph, ownerUid(host, (ApplicationInfo) serviceInfo.get(service))))
                return "服务宿主不可确认";
        }
        int running = (int) runningServices.invoke(serviceState);
        if (running < 0 || running > MAX_COMPONENTS) return "运行服务范围不可确认";
        int checked = 0;
        for (int i = 0; i < running; i++) {
            Object service = serviceAt.invoke(serviceState, i);
            if (serviceForeground.getBoolean(service)) return "存在前台服务";
            if (!(serviceClients.get(service) instanceof ArrayMap<?, ?> clients) || clients.size() > MAX_COMPONENTS)
                return "服务客户端范围不可确认";
            for (int j = 0; j < clients.size(); j++) {
                if (!(clients.valueAt(j) instanceof List<?> connections) || connections.size() > MAX_COMPONENTS - checked)
                    return "服务客户端范围不可确认";
                for (Object connection : connections) {
                    Object client = bindingClient.get(connectionBinding.get(connection));
                    if (!addPeer(graph, ownerUid(client, null))) return "服务客户端不可确认";
                    checked++;
                }
            }
        }
        int outgoingProviders = (int) providerConnections.invoke(providerState);
        if (outgoingProviders < 0 || outgoingProviders > MAX_COMPONENTS) return "Provider 连接范围不可确认";
        for (int i = 0; i < outgoingProviders; i++) {
            Object connection = providerConnectionAt.invoke(providerState, i);
            Object provider = connectedProvider.get(connection);
            ProviderInfo declared = (ProviderInfo) providerInfo.get(provider);
            ApplicationInfo app = declared == null || declared.multiprocess ? null : declared.applicationInfo;
            if (!addPeer(graph, ownerUid(providerHost.get(provider), app))) return "Provider 宿主不可确认";
        }
        int published = (int) publishedProviders.invoke(providerState);
        if (published < 0 || published > MAX_COMPONENTS) return "已发布 Provider 范围不可确认";
        checked = 0;
        for (int i = 0; i < published; i++) {
            Object provider = providerAt.invoke(providerState, i);
            if ((boolean) externalClients.invoke(provider)) return "Provider 有无法归因的外部客户端";
            if (!(providerClients.get(provider) instanceof List<?> clients) || clients.size() > MAX_COMPONENTS - checked)
                return "Provider 客户端范围不可确认";
            for (Object client : clients) {
                if (!addPeer(graph, ownerUid(providerClient.get(client), null))) return "Provider 客户端不可确认";
                checked++;
            }
        }
        Object dependencies = packageDependencies.invoke(process);
        if (dependencies instanceof ArraySet<?> names) {
            if (names.size() > MAX_COMPONENTS) return "依赖应用范围不可确认";
            for (Object name : names) if (name instanceof String pkg) graph.packages.add(pkg);
            if (graph.packages.size() > MAX_COMPONENTS * 2) return "依赖应用范围不可确认";
        }
        return null;
    }

    static boolean isOtherApplication(int exitedUid, int targetUid) {
        return isApplicationUid(exitedUid) && isApplicationUid(targetUid) && exitedUid != targetUid;
    }

    private static boolean isApplicationUid(int uid) {
        return uid >= 0 && uid % 100_000 >= 10_000 && uid % 100_000 <= 19_999;
    }

    static int packageUid(int appId, int userId) {
        long uid = (long) userId * 100_000 + appId;
        return userId >= 0 && appId >= 10_000 && appId <= 19_999 && uid <= Integer.MAX_VALUE ? (int) uid : -1;
    }

    static Class<?> exactParent(Class<?> owner, String simpleName) {
        Class<?> parent = owner.getSuperclass();
        if (parent == null || !parent.getName().equals("com.android.server.am.psc." + simpleName))
            throw new IllegalArgumentException(simpleName);
        return parent;
    }

    static Field field(Class<?> owner, String name, Class<?> type) {
        Field field = XposedHelpers.findField(owner, name);
        if (field.getType() != type || Modifier.isStatic(field.getModifiers()))
            throw new IllegalArgumentException(name);
        return field;
    }

    static Method accessor(Class<?> owner, String name, Class<?> result, Class<?>... args) {
        Method method = XposedHelpers.findMethodExact(owner, name, args);
        if (!instanceMethod(method, result)) throw new IllegalArgumentException(name);
        return method;
    }

    private static boolean instanceMethod(Method method, Class<?> result) {
        return method != null && method.getReturnType() == result && !Modifier.isStatic(method.getModifiers());
    }
}
