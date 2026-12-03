package nep.timeline.cfreezer.hook.hooks.android;

import android.content.Intent;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Identifies passive tile binds that the SystemUI click path can resume. */
final class TilePassiveBindHook {
    private static final String BIND_MARKER = "nep.timeline.cfreezer.tile.deferCapable";
    private static final String DEFERRED = "cfreezer.tile.deferred";
    private static final String PREVIOUS = "cfreezer.tile.previousBind";
    private static final ThreadLocal<BindAttempt> CURRENT = new ThreadLocal<>();

    private TilePassiveBindHook() {}

    static boolean stripMarker(Intent intent, XC_MethodHook.MethodHookParam param, int index) {
        if (!TileColdBindHook.TILE_ACTION.equals(intent.getAction())
                || !intent.hasExtra(BIND_MARKER)) return false;
        var clean = new Intent(intent);
        clean.removeExtra(BIND_MARKER);
        param.args[index] = clean;
        return true;
    }

    static void installSystemUi(ClassLoader loader) {
        try {
            var lifecycle = XposedHelpers.findClass("com.android.systemui.qs.external.TileLifecycleManager", loader);
            var proxy = XposedHelpers.findClass("android.app.IActivityManager$Stub$Proxy", loader);
            var setBind = XposedHelpers.findMethodExact(lifecycle, "setBindService", boolean.class);
            var onClick = XposedHelpers.findMethodExact(lifecycle, "onClick", IBinder.class);
            var pending = XposedHelpers.findMethodExact(lifecycle, "hasPendingClick");
            var intent = XposedHelpers.findField(lifecycle, "mIntent");
            var bound = XposedHelpers.findField(lifecycle, "mIsBound");
            var executor = XposedHelpers.findField(lifecycle, "mExecutor");
            var tries = XposedHelpers.findField(lifecycle, "mBindTryCount");
            if (setBind.getReturnType() != void.class || onClick.getReturnType() != void.class
                    || pending.getReturnType() != boolean.class || intent.getType() != Intent.class
                    || bound.getType() != AtomicBoolean.class || tries.getType() != int.class
                    || !Executor.class.isAssignableFrom(executor.getType())) return;

            int entries = 0;
            for (Method method : proxy.getDeclaredMethods()) {
                if (!"bindService".equals(method.getName()) && !"bindServiceInstance".equals(method.getName())) continue;
                if (BackgroundServiceStartHook.bindPackageIndex(method, method.getParameterTypes()) < 0) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        var attempt = CURRENT.get();
                        if (attempt == null || !(param.args[2] instanceof Intent call)
                                || !attempt.intent.filterEquals(call)) return;
                        param.setObjectExtra(BIND_MARKER, attempt);
                        param.args[2] = new Intent(call).putExtra(BIND_MARKER, true);
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (param.getObjectExtra(BIND_MARKER) instanceof BindAttempt attempt
                                && param.getResult() instanceof Integer result) attempt.denied = result == 0;
                    }
                });
                entries++;
            }
            if (entries == 0) return;

            XposedBridge.hookMethod(onClick, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                    Object manager = param.thisObject;
                    if (param.hasThrowable() || !Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(manager, DEFERRED))
                            || !Boolean.TRUE.equals(pending.invoke(manager))) return;
                    ((Executor) executor.get(manager)).execute(() -> {
                        try {
                            if (((AtomicBoolean) bound.get(manager)).get()
                                    || !Boolean.TRUE.equals(XposedHelpers.removeAdditionalInstanceField(manager, DEFERRED)))
                                return;
                            // Android already queued the real click. Reuse its binding and delivery once.
                            setBind.invoke(manager, true);
                        } catch (ReflectiveOperationException | RuntimeException failure) {
                            XposedBridge.log("CFreezer: Tile click bind retry unavailable: " + failure);
                        }
                    });
                }
            });
            XposedBridge.hookMethod(setBind, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws IllegalAccessException {
                    BindAttempt previous = CURRENT.get();
                    param.setObjectExtra(PREVIOUS, new BindScope(previous));
                    CURRENT.remove();
                    if (!Boolean.TRUE.equals(param.args[0])) return;
                    if (intent.get(param.thisObject) instanceof Intent tile
                            && TileColdBindHook.TILE_ACTION.equals(tile.getAction())
                            && tile.getComponent() != null) {
                        CURRENT.set(new BindAttempt(tile, tries.getInt(param.thisObject)));
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam param) throws IllegalAccessException {
                    if (!(param.getObjectExtra(PREVIOUS) instanceof BindScope scope)) return;
                    BindAttempt attempt = CURRENT.get();
                    if (scope.previous() == null) CURRENT.remove();
                    else CURRENT.set(scope.previous());
                    if (attempt == null) return;
                    if (attempt.denied && !((AtomicBoolean) bound.get(param.thisObject)).get()) {
                        tries.setInt(param.thisObject, attempt.previousTries);
                        XposedHelpers.setAdditionalInstanceField(param.thisObject, DEFERRED, true);
                    } else if (((AtomicBoolean) bound.get(param.thisObject)).get()) {
                        XposedHelpers.removeAdditionalInstanceField(param.thisObject, DEFERRED);
                    }
                }
            });
            XposedBridge.log("CFreezer: Tile passive bind observer installed, Binder entries=" + entries);
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("CFreezer: Tile passive bind observer unavailable: " + unavailable);
        }
    }

    private record BindScope(BindAttempt previous) {}

    private static final class BindAttempt {
        final Intent intent;
        final int previousTries;
        boolean denied;

        BindAttempt(Intent intent, int previousTries) {
            this.intent = intent;
            this.previousTries = previousTries;
        }
    }
}
