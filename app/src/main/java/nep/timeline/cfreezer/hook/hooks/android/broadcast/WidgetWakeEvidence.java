package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;

/** A snapshot of instances actually assigned to a widget host. All updates follow framework events. */
public final class WidgetWakeEvidence {
    private static final String SERVICE = "com.android.server.appwidget.AppWidgetServiceImpl";
    private static final int MAX_BINDINGS = 2_048;
    private static final int MAX_UPDATE_IDS = 64;
    private static final ConcurrentHashMap<Object, Binding> BINDINGS = new ConcurrentHashMap<>();
    private static volatile boolean available;

    enum UpdateEvidence { BOUND, NOT_BOUND, UNKNOWN }

    private record Binding(int id, ComponentName component, int providerUid, int hostUid, String hostPackage) {}

    private WidgetWakeEvidence() {}

    public static void install(ClassLoader loader) {
        try {
            Class<?> service = XposedHelpers.findClass(SERVICE, loader);
            Class<?> widget = XposedHelpers.findClass(SERVICE + "$Widget", loader);
            Class<?> provider = XposedHelpers.findClass(SERVICE + "$Provider", loader);
            Class<?> host = XposedHelpers.findClass(SERVICE + "$Host", loader);
            Field id = field(widget, "appWidgetId", int.class);
            Field providerField = field(widget, "provider", provider);
            Field hostField = field(widget, "host", host);
            Field providerId = XposedHelpers.findField(provider, "id");
            Field hostId = XposedHelpers.findField(host, "id");
            Field component = field(providerId.getType(), "componentName", ComponentName.class);
            Field providerUid = field(providerId.getType(), "uid", int.class);
            Field hostUid = field(hostId.getType(), "uid", int.class);
            Field hostPackage = field(hostId.getType(), "packageName", String.class);
            Method assigned = method(service, "onWidgetProviderAddedOrChangedLocked", widget);
            Method removed = method(service, "removeWidgetLocked", widget);
            Method cleared = method(service, "clearWidgetsLocked");

            XposedBridge.hookMethod(assigned, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!available || param.hasThrowable()) return;
                    Object instance = param.args[0];
                    try {
                        Object source = providerField.get(instance);
                        Object targetHost = hostField.get(instance);
                        if (source == null || targetHost == null) {
                            BINDINGS.remove(instance);
                            return;
                        }
                        Object sourceId = providerId.get(source);
                        Object targetId = hostId.get(targetHost);
                        if (sourceId == null || targetId == null) {
                            BINDINGS.remove(instance);
                            return;
                        }
                        if (BINDINGS.size() >= MAX_BINDINGS && !BINDINGS.containsKey(instance)) {
                            disable("实例数超过上限");
                            return;
                        }
                        BINDINGS.put(instance, new Binding(id.getInt(instance),
                                (ComponentName) component.get(sourceId), providerUid.getInt(sourceId),
                                hostUid.getInt(targetId), (String) hostPackage.get(targetId)));
                    } catch (IllegalAccessException | RuntimeException | LinkageError failure) {
                        disable(failure.getClass().getSimpleName());
                    }
                }
            });
            XposedBridge.hookMethod(removed, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) BINDINGS.remove(param.args[0]);
                }
            });
            XposedBridge.hookMethod(cleared, new AbstractMethodHook() {
                @Override protected void afterMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) BINDINGS.clear();
                }
            });
            available = true;
            Log.i("后台唤醒 -> 桌面组件绑定观察已加载");
        } catch (RuntimeException | LinkageError failure) {
            disable(failure.getClass().getSimpleName());
        }
    }

    static UpdateEvidence updateEvidence(Intent intent, AppRecord target) {
        if (!available || target == null) return UpdateEvidence.UNKNOWN;
        ComponentName component = intent.getComponent();
        if (component == null || !target.getPackageName().equals(component.getPackageName()))
            return UpdateEvidence.UNKNOWN;
        if (AppWidgetManager.ACTION_APPWIDGET_ENABLED.equals(intent.getAction())) {
            for (Binding binding : BINDINGS.values()) {
                if (binding.providerUid() == target.getUid() && component.equals(binding.component()))
                    return UpdateEvidence.BOUND;
            }
            // The enabled broadcast has no ID. Missing evidence can be an initial restore
            // or a vendor callback that did not publish the binding yet.
            return UpdateEvidence.UNKNOWN;
        }
        int[] ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS);
        if (ids == null || ids.length == 0 || ids.length > MAX_UPDATE_IDS) return UpdateEvidence.UNKNOWN;
        for (Binding binding : BINDINGS.values()) {
            if (binding.providerUid() != target.getUid() || !component.equals(binding.component())) continue;
            for (int id : ids) {
                if (id == binding.id()) return UpdateEvidence.BOUND;
            }
        }
        return UpdateEvidence.NOT_BOUND;
    }

    public static boolean isVisibleHostRequest(int hostUid, Intent request, AppRecord target) {
        if (!available || hostUid == target.getUid() || request == null || request.getSourceBounds() == null)
            return false;
        for (Binding binding : BINDINGS.values()) {
            if (binding.hostUid() == hostUid && binding.providerUid() == target.getUid()
                    && binding.component() != null
                    && target.getPackageName().equals(binding.component().getPackageName())
                    && FrozenWakePolicy.isUserFacingCaller(binding.hostPackage(), hostUid))
                return true;
        }
        return false;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) {
        Field field = XposedHelpers.findField(owner, name);
        if (field.getType() != type) throw new IllegalStateException(name);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?>... types) {
        Method method = XposedHelpers.findMethodExact(owner, name, types);
        if (method.getReturnType() != void.class) throw new IllegalStateException(name);
        return method;
    }

    private static void disable(String reason) {
        available = false;
        BINDINGS.clear();
        Log.w("后台唤醒 -> 桌面组件交回系统 原因=" + reason);
    }
}
