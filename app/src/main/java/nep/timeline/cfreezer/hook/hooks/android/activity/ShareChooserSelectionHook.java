package nep.timeline.cfreezer.hook.hooks.android.activity;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/** Carries a synchronous Sharesheet selection to the existing shadow authorization path. */
public final class ShareChooserSelectionHook {
    public static final String RESOLVER_PACKAGE = "com.android.intentresolver";
    public static final String MULTI_APP_PACKAGE = "com.oplus.multiapp";
    private static final String MULTI_APP_CHOOSER = MULTI_APP_PACKAGE + ".chooser.MultiAppResolverActivity";
    private static final String MULTI_APP_ACTION = "oplus.intent.action.CHOOSER_MULTI_APP";
    private static final String SELECTION = "nep.timeline.cfreezer.sharesheet.selection";
    private static final String SCOPE = "cf.shareSelectionScope";
    private static final String DIRECT_SCOPE = "cf.directShareScope";
    private static final String DIRECT_USER = SELECTION + ".user";
    private static final int NO_OPTIONS = 1;
    private static final int WITH_OPTIONS = 2;
    private static final int DIRECT_NO_OPTIONS = 3;
    private static final int DIRECT_WITH_OPTIONS = 4;
    private static final ThreadLocal<Activity> CHOOSER_SELECTION = new ThreadLocal<>();
    private static final ThreadLocal<DirectSelection> DIRECT_SELECTION = new ThreadLocal<>();
    private static final ThreadLocal<Selection> DELEGATED_REQUEST = new ThreadLocal<>();

    private ShareChooserSelectionHook() {}

    public static void installResolver(ClassLoader loader) {
        Class<?> chooser = XposedHelpers.findClassIfExists(RESOLVER_PACKAGE + ".ChooserActivity", loader);
        if (chooser == null) return;
        var oneArgument = XposedHelpers.findMethodExactIfExists(chooser, "startSelected", int.class);
        var threeArguments = XposedHelpers.findMethodExactIfExists(chooser, "startSelected",
                int.class, boolean.class, boolean.class);
        Class<?> miuiAdapter = XposedHelpers.findClassIfExists(
                RESOLVER_PACKAGE + ".adapter.MiuiChooserGridAdapter", loader);
        Class<?> targetInfo = XposedHelpers.findClassIfExists(RESOLVER_PACKAGE + ".chooser.TargetInfo", loader);
        var miuiChooser = miuiAdapter == null ? null : XposedHelpers.findFieldIfExists(miuiAdapter, "mChooserActivity");
        var miuiSelection = miuiChooser != null && miuiChooser.getType() == chooser && targetInfo != null
                ? XposedHelpers.findMethodExactIfExists(miuiAdapter, "startSelected", targetInfo) : null;
        boolean supportsMiuiSelection = miuiSelection != null && miuiSelection.getReturnType() == void.class;
        if (oneArgument == null && threeArguments == null && !supportsMiuiSelection) return;

        // The resolver's single-target auto-launch uses a separate path and never enters this scope.
        var selection = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                enterResolverSelection(param, (Activity) param.thisObject);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                leaveResolverSelection(param);
            }
        };
        try {
            if (!installCallerMarker()) return;
            if (oneArgument != null) XposedBridge.hookMethod(oneArgument, selection);
            if (threeArguments != null) XposedBridge.hookMethod(threeArguments, selection);
            if (supportsMiuiSelection) {
                // The MIUI app, Direct Share and stacked-menu click listeners enter this overload.
                XposedBridge.hookMethod(miuiSelection, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) throws IllegalAccessException {
                        if (miuiChooser.get(param.thisObject) instanceof Activity activity)
                            enterResolverSelection(param, activity);
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        leaveResolverSelection(param);
                    }
                });
            }
            installDirectSelection(loader, chooser);
            XposedBridge.log("CFreezer: Sharesheet selection observer installed");
        } catch (RuntimeException | LinkageError failure) {
            XposedBridge.log("CFreezer: Sharesheet selection observer unavailable");
        }
    }

    private static void installDirectSelection(ClassLoader loader, Class<?> chooser) {
        Class<?> selectable = XposedHelpers.findClassIfExists(
                RESOLVER_PACKAGE + ".chooser.SelectableTargetInfo", loader);
        if (selectable == null) return;
        var shortcutMethod = XposedHelpers.findMethodExactIfExists(selectable, "getDirectShareShortcutInfo");
        var componentMethod = XposedHelpers.findMethodExactIfExists(selectable, "getChooserTargetComponentName");
        var userIdMethod = XposedHelpers.findMethodExactIfExists(UserHandle.class, "getIdentifier");
        if (shortcutMethod == null || shortcutMethod.getReturnType() != ShortcutInfo.class
                || componentMethod == null || componentMethod.getReturnType() != ComponentName.class
                || userIdMethod == null || userIdMethod.getReturnType() != int.class) return;
        var dispatch = XposedHelpers.findMethodExactIfExists(selectable, "startAsCaller",
                chooser, Bundle.class, int.class);
        if (dispatch == null) {
            Class<?> fragmentActivity = XposedHelpers.findClassIfExists("androidx.fragment.app.FragmentActivity", loader);
            if (fragmentActivity != null)
                dispatch = XposedHelpers.findMethodExactIfExists(selectable, "startAsCaller",
                        fragmentActivity, Bundle.class, int.class);
        }
        if (dispatch == null || dispatch.getReturnType() != boolean.class) return;

        // A selectable row can also come from caller-supplied chooser targets. Require a
        // platform ShortcutInfo, the active click scope and the component that was selected.
        XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                if (CHOOSER_SELECTION.get() != param.args[0]) return;
                var shortcut = (ShortcutInfo) shortcutMethod.invoke(param.thisObject);
                var component = (ComponentName) componentMethod.invoke(param.thisObject);
                if (shortcut == null || component == null
                        || !component.getPackageName().equals(shortcut.getPackage())) return;
                var user = shortcut.getUserHandle();
                if (user == null) return;
                int userId = (int) userIdMethod.invoke(user);
                param.setObjectExtra(DIRECT_SCOPE, new DirectScope(DIRECT_SELECTION.get()));
                DIRECT_SELECTION.set(new DirectSelection(component, userId));
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.getObjectExtra(DIRECT_SCOPE) instanceof DirectScope scope)
                    restore(DIRECT_SELECTION, scope.previous());
            }
        });
        XposedBridge.log("CFreezer: Direct Share shortcut selection observer installed");
    }

    private static void enterResolverSelection(XC_MethodHook.MethodHookParam param, Activity chooserActivity) {
        Intent launch = chooserActivity.getIntent();
        if (launch == null || !Intent.ACTION_CHOOSER.equals(launch.getAction())) return;
        param.setObjectExtra(SCOPE, new ChooserScope(CHOOSER_SELECTION.get()));
        CHOOSER_SELECTION.set(chooserActivity);
    }

    private static void leaveResolverSelection(XC_MethodHook.MethodHookParam param) {
        if (param.getObjectExtra(SCOPE) instanceof ChooserScope scope)
            restore(CHOOSER_SELECTION, scope.previous());
    }

    public static void installMultiAppResolver(ClassLoader loader) {
        Class<?> chooser = XposedHelpers.findClassIfExists(MULTI_APP_CHOOSER, loader);
        Class<?> listener = XposedHelpers.findClassIfExists(MULTI_APP_CHOOSER + "$5", loader);
        if (chooser == null || listener == null) return;
        var onItemClick = XposedHelpers.findMethodExactIfExists(listener, "onItemClick", View.class, int.class);
        var outer = XposedHelpers.findFieldIfExists(listener, "this$0");
        var dispatch = XposedHelpers.findMethodExactIfExists(chooser, "startActivityAsCaller", int.class);
        if (onItemClick == null || onItemClick.getReturnType() != void.class
                || outer == null || outer.getType() != chooser
                || dispatch == null || dispatch.getReturnType() != void.class) return;

        try {
            if (!installCallerMarker()) return;
            // The OEM also calls its dispatch method when no picker is shown. Only a row click is a selection.
            XposedBridge.hookMethod(onItemClick, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws IllegalAccessException {
                    if (!(outer.get(param.thisObject) instanceof Activity activity)) return;
                    Intent launch = activity.getIntent();
                    if (launch == null || !MULTI_APP_ACTION.equals(launch.getAction())) return;
                    param.setObjectExtra(SCOPE, new ChooserScope(CHOOSER_SELECTION.get()));
                    CHOOSER_SELECTION.set(activity);
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getObjectExtra(SCOPE) instanceof ChooserScope scope)
                        restore(CHOOSER_SELECTION, scope.previous());
                }
            });
            XposedBridge.log("CFreezer: ColorOS multi-app selection observer installed");
        } catch (RuntimeException | LinkageError failure) {
            XposedBridge.log("CFreezer: ColorOS multi-app selection observer unavailable");
        }
    }

    private static boolean installCallerMarker() {
        var startAsCaller = XposedHelpers.findMethodExactIfExists(Activity.class, "startActivityAsCaller",
                Intent.class, Bundle.class, boolean.class, int.class);
        if (startAsCaller == null) return false;
        XposedBridge.hookMethod(startAsCaller, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (CHOOSER_SELECTION.get() != param.thisObject
                        || !(param.args[0] instanceof Intent intent) || !isExplicitShare(intent)) return;
                var direct = DIRECT_SELECTION.get();
                if (direct != null && !direct.component().equals(intent.getComponent())) return;
                if (direct == null && !isExplicitWechatShare(intent)) return;
                CHOOSER_SELECTION.remove();
                Bundle original = (Bundle) param.args[1];
                Bundle options = original == null ? new Bundle() : new Bundle(original);
                if (direct != null) {
                    options.putInt(SELECTION, original == null ? DIRECT_NO_OPTIONS : DIRECT_WITH_OPTIONS);
                    options.putInt(DIRECT_USER, direct.userId());
                } else {
                    options.putInt(SELECTION, original == null ? NO_OPTIONS : WITH_OPTIONS);
                }
                param.args[1] = options;
            }
        });
        return true;
    }

    public static void installSystemServer(ClassLoader loader) {
        try {
            Class<?> atms = XposedHelpers.findClassIfExists("com.android.server.wm.ActivityTaskManagerService", loader);
            Class<?> appThread = XposedHelpers.findClassIfExists("android.app.IApplicationThread", loader);
            Class<?> profiler = XposedHelpers.findClassIfExists("android.app.ProfilerInfo", loader);
            if (atms == null || appThread == null || profiler == null) return;
            var method = XposedHelpers.findMethodExactIfExists(atms, "startActivityAsCaller",
                    appThread, String.class, Intent.class, String.class, IBinder.class, String.class,
                    int.class, int.class, profiler, Bundle.class, boolean.class, int.class);
            if (method == null || method.getReturnType() != int.class) {
                Log.i("系统分享凭证 -> 系统方法签名不匹配，沿用启动流程");
                return;
            }
            XposedBridge.hookMethod(method, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    String pkg = param.args[1] instanceof String name ? name : "";
                    boolean multiApp = MULTI_APP_PACKAGE.equals(pkg);
                    if ((!RESOLVER_PACKAGE.equals(pkg) && !multiApp)
                            || !(param.args[2] instanceof Intent intent) || !isExplicitShare(intent)
                            || !(param.args[4] instanceof IBinder) || !(param.args[9] instanceof Bundle options))
                        return;
                    int uid = Binder.getCallingUid();
                    var resolver = AppService.getCached(pkg, PKGUtils.getUserId(uid));
                    if (resolver == null || resolver.getUid() != uid || !PKGUtils.isSystemApp(resolver.getApplicationInfo()))
                        return;
                    int marker = options.getInt(SELECTION, 0);
                    boolean direct = marker == DIRECT_NO_OPTIONS || marker == DIRECT_WITH_OPTIONS;
                    if (direct && multiApp) return;
                    if (!direct && ((marker != NO_OPTIONS && marker != WITH_OPTIONS)
                            || !isExplicitWechatShare(intent))) return;
                    // Restore the exact presence or absence of ActivityOptions before platform dispatch.
                    Bundle clean = new Bundle(options);
                    clean.remove(SELECTION);
                    if (direct) clean.remove(DIRECT_USER);
                    param.args[9] = (marker == NO_OPTIONS || marker == DIRECT_NO_OPTIONS) && clean.isEmpty()
                            ? null : clean;
                    int requestedUser = (int) param.args[11];
                    ComponentName directComponent = null;
                    if (direct) {
                        int shortcutUser = options.getInt(DIRECT_USER, -1);
                        if (shortcutUser < 0 || (requestedUser >= 0 && requestedUser != shortcutUser)) return;
                        requestedUser = shortcutUser;
                        directComponent = intent.getComponent();
                    } else if (multiApp && requestedUser < 0) {
                        return;
                    }
                    param.setObjectExtra(SCOPE, new RequestScope(DELEGATED_REQUEST.get()));
                    DELEGATED_REQUEST.set(new Selection(intent, requestedUser, multiApp, directComponent));
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.getObjectExtra(SCOPE) instanceof RequestScope scope)
                        restore(DELEGATED_REQUEST, scope.previous());
                }
            });
            Log.i("系统分享凭证 -> 已挂接 startActivityAsCaller");
        } catch (RuntimeException | LinkageError failure) {
            Log.w("系统分享凭证 -> 系统方法不可用，沿用启动流程", failure);
        }
    }

    private static boolean isExplicitWechatShare(Intent intent) {
        return isExplicitShare(intent)
                && BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(intent.getComponent().getPackageName());
    }

    private static boolean isExplicitShare(Intent intent) {
        return isShare(intent) && intent.getComponent() != null && intent.getSelector() == null;
    }

    static boolean isShare(Intent intent) {
        return intent != null && (Intent.ACTION_SEND.equals(intent.getAction())
                || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()));
    }

    static Selection consumeSelection(Intent intent) {
        Selection selection = DELEGATED_REQUEST.get();
        if (selection == null || selection.intent() != intent) return null;
        DELEGATED_REQUEST.remove();
        return selection;
    }

    private static <T> void restore(ThreadLocal<T> slot, T previous) {
        if (previous == null) slot.remove();
        else slot.set(previous);
    }

    private record ChooserScope(Activity previous) {}
    private record RequestScope(Selection previous) {}
    private record DirectSelection(ComponentName component, int userId) {}
    private record DirectScope(DirectSelection previous) {}
    record Selection(Intent intent, int requestedUser, boolean multiApp, ComponentName directComponent) {
        boolean directShare() {
            return directComponent != null;
        }
    }
}
