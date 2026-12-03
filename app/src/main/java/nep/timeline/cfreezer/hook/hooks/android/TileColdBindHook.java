package nep.timeline.cfreezer.hook.hooks.android;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.util.HashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Relates a permitted QS dialog token from a click to the matching, possibly asynchronous bind. */
final class TileColdBindHook {
    static final String TILE_ACTION = "android.service.quicksettings.action.QS_TILE";
    private static final String COMPONENT = "nep.timeline.cfreezer.tile.component";
    private static final String USER = "nep.timeline.cfreezer.tile.user";
    private static final String WAS_NULL = "nep.timeline.cfreezer.tile.wasNull";
    private static final long CLICK_BIND_MS = 800L;
    private static final ThreadLocal<Target> CLICK = new ThreadLocal<>();
    private static final HashMap<Target, Binding> PENDING = new HashMap<>();
    private static volatile boolean serverReady;

    private TileColdBindHook() {}

    static boolean installSystemUi(ClassLoader loader) {
        try {
            var tile = XposedHelpers.findClass("com.android.systemui.qs.external.CustomTile", loader);
            var expandable = XposedHelpers.findClassIfExists("com.android.systemui.animation.Expandable", loader);
            var click = expandable == null ? null : XposedHelpers.findMethodExactIfExists(tile, "handleClick", expandable);
            var component = XposedHelpers.findField(tile, "mComponent");
            var user = XposedHelpers.findField(tile, "mUser");
            var proxy = XposedHelpers.findClass("android.view.IWindowManager$Stub$Proxy", loader);
            int dialog = dialogType();
            if (click == null || click.getReturnType() != void.class || component.getType() != ComponentName.class
                    || user.getType() != int.class) return false;
            XposedBridge.hookMethod(addToken(proxy), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    var selected = CLICK.get();
                    if (selected == null || (int) param.args[1] != dialog) return;
                    Bundle original = (Bundle) param.args[3];
                    Bundle options = original == null ? new Bundle() : new Bundle(original);
                    options.putString(COMPONENT, selected.component().flattenToString());
                    options.putInt(USER, selected.user());
                    options.putBoolean(WAS_NULL, original == null);
                    param.args[3] = options;
                }
            });
            XposedBridge.hookMethod(click, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws IllegalAccessException {
                    param.setObjectExtra("cf.tilePreBind", new ClickScope(CLICK.get()));
                    CLICK.remove();
                    if (component.get(param.thisObject) instanceof ComponentName name)
                        CLICK.set(new Target(name, user.getInt(param.thisObject)));
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.getObjectExtra("cf.tilePreBind") instanceof ClickScope previous)) return;
                    if (previous.value() == null) CLICK.remove();
                    else CLICK.set(previous.value());
                }
            });
            XposedBridge.log("CFreezer: Tile pre-bind observer installed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            XposedBridge.log("CFreezer: Tile pre-bind observer unavailable: " + unavailable);
            return false;
        }
    }

    static void installSystemServer(ClassLoader loader) {
        try {
            var wms = XposedHelpers.findClass("com.android.server.wm.WindowManagerService", loader);
            int dialog = dialogType();
            XposedBridge.hookMethod(addToken(wms), new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    if (!(param.args[3] instanceof Bundle options) || !options.containsKey(COMPONENT)) return;
                    var component = ComponentName.unflattenFromString(options.getString(COMPONENT, ""));
                    int user = options.getInt(USER, -1);
                    Bundle clean = new Bundle(options);
                    boolean originallyNull = clean.getBoolean(WAS_NULL);
                    clean.remove(COMPONENT);
                    clean.remove(USER);
                    clean.remove(WAS_NULL);
                    param.args[3] = originallyNull && clean.isEmpty() ? null : clean;
                    int uid = Binder.getCallingUid();
                    if ((int) param.args[1] != dialog || component == null || user < 0
                            || !TileClickWakeHook.isSystemUiCaller(uid, Binder.getCallingPid())) return;
                    var app = AppService.getCached(component.getPackageName(), user);
                    if (app == null || !FrozenUidIndex.matchesExclusiveOwner(app.getUid(),
                            component.getPackageName(), app.freezeGeneration())) return;
                    param.setObjectExtra("cf.tileBinding", new Binding(new Target(component, user),
                            uid, app, app.freezeGeneration(), SystemClock.uptimeMillis() + CLICK_BIND_MS));
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.hasThrowable() || !(param.getObjectExtra("cf.tileBinding") instanceof Binding candidate)) return;
                    synchronized (PENDING) {
                        long now = SystemClock.uptimeMillis();
                        PENDING.values().removeIf(binding -> binding.expiresAt() <= now);
                        if (PENDING.size() < 32) PENDING.put(candidate.target(), candidate);
                    }
                }
            });
            serverReady = true;
            Log.i("快捷设置磁贴 -> 已挂接冷绑定凭证入口");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            Log.i("快捷设置磁贴 -> 冷绑定入口不可用，沿用系统绑定");
        }
    }

    static boolean isServerReady() {
        return serverReady;
    }

    static UnfreezeTicket take(Intent intent, AppRecord app, String caller, int uid) {
        var target = new Target(intent.getComponent(), app.getUserId());
        Binding binding;
        synchronized (PENDING) {
            binding = PENDING.get(target);
            if (binding == null || binding.callerUid() != uid) return null;
            PENDING.remove(target);
        }
        if (binding.app() != app || binding.generation() != app.freezeGeneration()
                || binding.expiresAt() <= SystemClock.uptimeMillis()) return null;
        var ticket = UnfreezeTicket.authorize(app, UnfreezeTicket.Authorization.QUICK_SETTINGS_TILE);
        if (ticket != null) ticket.log("bind", " component=" + target.component().flattenToShortString()
                + " caller=" + caller);
        return ticket;
    }

    static boolean isSystemUiTileBind(Intent intent, String caller, int uid) {
        return TILE_ACTION.equals(intent.getAction()) && intent.getComponent() != null
                && TileClickWakeHook.SYSTEM_UI.equals(caller)
                && TileClickWakeHook.isSystemUiCaller(uid, Binder.getCallingPid());
    }

    private static Method addToken(Class<?> type) {
        var method = XposedHelpers.findMethodExact(type, "addWindowToken",
                IBinder.class, int.class, int.class, Bundle.class);
        if (method.getReturnType() != void.class) throw new IllegalStateException("WindowManager signature");
        return method;
    }

    private static int dialogType() throws ReflectiveOperationException {
        return WindowManager.LayoutParams.class.getField("TYPE_QS_DIALOG").getInt(null);
    }

    private record Target(ComponentName component, int user) {}
    private record ClickScope(Target value) {}
    private record Binding(Target target, int callerUid, AppRecord app, int generation, long expiresAt) {}
}
