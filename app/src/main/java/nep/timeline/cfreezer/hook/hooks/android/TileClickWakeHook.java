package nep.timeline.cfreezer.hook.hooks.android;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.UserHandle;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;

/** Adds the selected component to SystemUI's existing, permission-checked onClick call. */
public final class TileClickWakeHook {
    public static final String SYSTEM_UI = "com.android.systemui";
    private static final String PLATFORM_REASON = "tile onclick";
    private static final String CLICK_PREFIX = "tile onclick cf:";
    private static final ThreadLocal<Click> CLICK = new ThreadLocal<>();

    private TileClickWakeHook() {}

    public static void installSystemUi(ClassLoader loader) {
        if (TileColdBindHook.installSystemUi(loader)) TilePassiveBindHook.installSystemUi(loader);
        try {
            var lifecycle = XposedHelpers.findClass("com.android.systemui.qs.external.TileLifecycleManager", loader);
            var click = XposedHelpers.findMethodExact(lifecycle, "onClick", IBinder.class);
            var intent = XposedHelpers.findField(lifecycle, "mIntent");
            var user = XposedHelpers.findField(lifecycle, "mUser");
            var proxy = XposedHelpers.findClass("android.os.IDeviceIdleController$Stub$Proxy", loader);
            // SystemUI's optimized builds can inline getComponent(), but use these fields to bind.
            if (click.getReturnType() != void.class || intent.getType() != Intent.class
                    || user.getType() != UserHandle.class)
                throw new IllegalStateException("TileLifecycleManager signature");
            int reason = tileReasonCode(loader);
            XposedBridge.hookMethod(allowlistMethod(proxy), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    Click target = CLICK.get();
                    if (target != null && target.component().getPackageName().equals(param.args[0])
                            && target.user() == (int) param.args[2]
                            && (int) param.args[3] == reason && PLATFORM_REASON.equals(param.args[4])) {
                        param.args[4] = CLICK_PREFIX + target.component().flattenToString();
                    }
                }
            });
            XposedBridge.hookMethod(click, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                    param.setObjectExtra("cf.tileClick", new ClickScope(CLICK.get()));
                    CLICK.remove();
                    if (intent.get(param.thisObject) instanceof Intent bindIntent
                            && bindIntent.getComponent() != null
                            && user.get(param.thisObject) instanceof UserHandle owner) {
                        CLICK.set(new Click(bindIntent.getComponent(), owner.hashCode()));
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.getObjectExtra("cf.tileClick") instanceof ClickScope scope)) return;
                    if (scope.previous() == null) CLICK.remove();
                    else CLICK.set(scope.previous());
                }
            });
            XposedBridge.log("CFreezer: Tile click observer installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            XposedBridge.log("CFreezer: Tile click signature unavailable: " + failure);
        }
    }

    public static void installSystemServer(ClassLoader loader) {
        TileColdBindHook.installSystemServer(loader);
        try {
            var binder = XposedHelpers.findClass("com.android.server.DeviceIdleController$BinderService", loader);
            int reason = tileReasonCode(loader);
            XposedBridge.hookMethod(allowlistMethod(binder), new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    if (!(param.args[4] instanceof String detail) || !detail.startsWith(CLICK_PREFIX)) return;
                    // Restore Android's argument even if the marker cannot be authenticated.
                    param.args[4] = PLATFORM_REASON;
                    if ((int) param.args[3] != reason) return;
                    if (!isSystemUiCaller(Binder.getCallingUid(), Binder.getCallingPid())) return;
                    var component = ComponentName.unflattenFromString(detail.substring(CLICK_PREFIX.length()));
                    if (component == null || !component.getPackageName().equals(param.args[0])) return;
                    int user = (int) param.args[2];
                    var target = AppService.getCached(component.getPackageName(), user);
                    if (target != null && target.getUserId() == user && FrozenUidIndex.matchesExclusiveOwner(
                            target.getUid(), component.getPackageName(), target.freezeGeneration())) {
                        param.setObjectExtra("cf.tileTarget", new TileTarget(component, target, target.freezeGeneration()));
                    }
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.hasThrowable() || !(param.getObjectExtra("cf.tileTarget") instanceof TileTarget click)
                            || click.app().freezeGeneration() != click.generation()) return;
                    var ticket = UnfreezeTicket.authorize(click.app(), UnfreezeTicket.Authorization.QUICK_SETTINGS_TILE);
                    if (ticket == null) return;
                    ticket.log("dispatch", " component=" + click.component().flattenToShortString()
                            + " caller=" + SYSTEM_UI);
                    CFreezerHandler.postAuthorizedComponentWake(click.app(), "快捷设置磁贴点击",
                            FrozenWakePolicy.taskRefreezeDelay(), ticket);
                }
            });
            Log.i("快捷设置磁贴 -> 已挂接点击凭证入口");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.i("快捷设置磁贴 -> 点击凭证入口不可用，交回系统");
        }
    }

    static boolean isSystemUiCaller(int uid, int pid) {
        var sender = AppService.getCached(SYSTEM_UI, PKGUtils.getUserId(uid));
        return pid > 0 && sender != null && sender.getUid() == uid && PKGUtils.isSystemApp(sender.getApplicationInfo())
                && sender.getProcessRecords().stream().anyMatch(process -> process.getRunningUid() == uid
                && process.getPid() == pid && SYSTEM_UI.equals(process.getProcessName()));
    }

    private static java.lang.reflect.Method allowlistMethod(Class<?> type) {
        var method = XposedHelpers.findMethodExact(type, "addPowerSaveTempWhitelistApp",
                String.class, long.class, int.class, int.class, String.class);
        if (method.getReturnType() != void.class) throw new IllegalStateException("DeviceIdle signature");
        return method;
    }

    private static int tileReasonCode(ClassLoader loader) throws ReflectiveOperationException {
        var type = Class.forName("android.os.PowerExemptionManager", false, loader);
        return type.getField("REASON_TILE_ONCLICK").getInt(null);
    }

    private record Click(ComponentName component, int user) {}
    private record ClickScope(Click previous) {}
    private record TileTarget(ComponentName component, AppRecord app, int generation) {}
}
