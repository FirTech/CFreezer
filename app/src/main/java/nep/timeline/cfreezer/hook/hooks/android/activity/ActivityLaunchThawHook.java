package nep.timeline.cfreezer.hook.hooks.android.activity;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Binder;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.ActivityLaunchTargetResolver;
import nep.timeline.cfreezer.hook.utils.BroadcastUnfreezePolicy;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.LaunchFreezeGuard;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.BuildConfig;

public class ActivityLaunchThawHook extends MethodHook {
    /**
     * How long a launched application stays immune to a queued freeze.
     *
     * <p>Eight seconds covered the normal resume path, but UsageStats' ACTIVITY_RESUMED event (which
     * clears the guard) can arrive late — and until it does, the application counts as background,
     * so the next scheduled freeze re-froze the app while the user was looking at it. The guard only
     * matters when that event is missing, so a longer window costs nothing in the normal case.
     */
    private static final long LAUNCH_PROTECTION_MS = 45_000L;
    private static final Integer START_ABORTED = readStartAborted();
    private static final String SHARE_ATTEMPT = "cf.shareAttempt";
    private final ThreadLocal<ShareAttempt> shareAttempt = new ThreadLocal<>();
    public ActivityLaunchThawHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return android.os.Build.VERSION.SDK_INT <= 28
                ? "com.android.server.am.ActivityStarter" : "com.android.server.wm.ActivityStarter";
    }

    @Override
    public String getTargetMethod() {
        return "execute";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public boolean shouldHookAllMethods() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Object request = field(param.thisObject, "mRequest");
                String pkg = targetPackage(request);
                int userId = intField(request, "userId", -1);
                AppRecord target = userId < 0 ? null : AppService.getCached(pkg, userId);
                Intent intent = value(field(request, "intent"), Intent.class);
                boolean share = ShareChooserSelectionHook.isShare(intent);
                var selection = share ? ShareChooserSelectionHook.consumeSelection(intent) : null;
                if (share && (pkg == null || BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(pkg)
                        || selection != null && selection.directShare())) {
                    int callerUid = directCallerUid(request);
                    String caller = value(field(request, "callingPackage"), String.class);
                    boolean foreground = selection == null && field(request, "originatingPendingIntent") == null
                            && !"startActivityAsCaller".equals(field(request, "reason"))
                            && FrozenWakePolicy.isVisibleCaller(caller, callerUid);
                    var attempt = new ShareAttempt(param.thisObject, shareAttempt.get(), selection, foreground,
                            BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(pkg), userId);
                    shareAttempt.set(attempt);
                    param.setObjectExtra(SHARE_ATTEMPT, attempt);
                    return;
                }
                if (START_ABORTED != null && param.method instanceof java.lang.reflect.Method method
                        && method.getReturnType() == int.class && target != null && field(request, "resultTo") == null
                        && intent != null && intent.getComponent() != null && intent.getSelector() == null
                        && target.getPackageName().equals(intent.getComponent().getPackageName())
                        && intent.getData() == null && intent.getClipData() == null
                        && (intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) == 0
                        && FrozenWakePolicy.canSkipBackgroundWake(target)) {
                    int caller = knownBackgroundCallerUid(request, target);
                    if (caller >= 0 && nep.timeline.cfreezer.hook.utils.PKGUtils.getUserId(caller) == userId) {
                        param.setResult(START_ABORTED);
                        FrozenWakePolicy.noteBlockedBackgroundCall(target, "Activity",
                                intent.getComponent().flattenToShortString(),
                                value(field(request, "callingPackage"), String.class), caller, intent.getAction());
                        return;
                    }
                }
                var scope = UnfreezeTicket.enter(handleLaunch(request));
                if (scope != null)
                    param.setObjectExtra("cf.activityAuthorization", scope);
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra(SHARE_ATTEMPT) instanceof ShareAttempt attempt) {
                    if (attempt.previous == null) shareAttempt.remove();
                    else shareAttempt.set(attempt.previous);
                    if (!attempt.committed && attempt.explicitWechat) {
                        String outcome = param.hasThrowable() ? "exception" : String.valueOf(param.getResult());
                        Handlers.log.post(() -> Log.i("微信分享 -> 未提交微信 Activity requestedUser="
                                + attempt.requestedUser + " startResult=" + outcome));
                    }
                }
                if (param.getObjectExtra("cf.activityAuthorization") instanceof UnfreezeTicket.Scope scope)
                    scope.close();
            }
        };
    }

    /** Implicit intents can acquire their first target only inside execute(). */
    public void installResolvedTargetHook() {
        Class<?> requestClass = XposedHelpers.findClassIfExists(getTargetClass() + "$Request", classLoader);
        if (requestClass == null) return;
        var hooks = de.robv.android.xposed.XposedBridge.hookAllMethods(requestClass, "resolveActivity", new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if (targetPackage(param.thisObject) == null)
                    param.setObjectExtra("cf.unresolved", Boolean.TRUE);
            }
            @Override protected void afterMethod(MethodHookParam param) {
                if (!param.hasThrowable() && Boolean.TRUE.equals(param.getObjectExtra("cf.unresolved")))
                    handleLaunch(param.thisObject);
            }
        });
        nep.timeline.cfreezer.hook.log.Log.i("启动目标解析 -> resolveActivity 命中=" + hooks.size());
    }

    public void installCommittedShareHook() {
        try {
            Class<?> starter = XposedHelpers.findClass(getTargetClass(), classLoader);
            Class<?> record = XposedHelpers.findClass("com.android.server.wm.ActivityRecord", classLoader);
            Class<?> transition = XposedHelpers.findClassIfExists("com.android.server.wm.Transition", classLoader);
            Class<?> remote = XposedHelpers.findClassIfExists("android.window.RemoteTransition", classLoader);
            var method = XposedHelpers.findMethodExactIfExists(starter, "handleStartResult", record, int.class);
            if (method == null && transition != null && remote != null) {
                method = XposedHelpers.findMethodExactIfExists(starter, "handleStartResult",
                        record, ActivityOptions.class, int.class, transition, remote);
                if (method == null) {
                    method = XposedHelpers.findMethodExactIfExists(starter, "handleStartResult",
                            record, ActivityOptions.class, int.class, boolean.class, remote, transition);
                }
            }
            var infoField = XposedHelpers.findFieldIfExists(record, "info");
            var intentField = XposedHelpers.findFieldIfExists(record, "intent");
            if (method == null || infoField == null || infoField.getType() != ActivityInfo.class
                    || intentField == null || intentField.getType() != Intent.class) {
                Log.i("微信分享提交 -> 系统签名不匹配，保留原生派发");
                return;
            }
            int resultIndex = method.getParameterCount() == 2 ? 1 : 2;
            XposedBridge.hookMethod(method, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    int result = (int) param.args[resultIndex];
                    // START_SUCCESS, START_TASK_TO_FRONT, START_DELIVERED_TO_TOP.
                    if (result != 0 && result != 2 && result != 3) return;
                    ShareAttempt attempt = shareAttempt.get();
                    if (attempt == null || attempt.starter != param.thisObject || attempt.committed) return;
                    Object actual = param.args[0];
                    var info = value(field(actual, "info"), ActivityInfo.class);
                    Intent intent = value(field(actual, "intent"), Intent.class);
                    if (info == null || info.applicationInfo == null
                            || !ShareChooserSelectionHook.isShare(intent)) return;
                    var selection = attempt.selection;
                    if (selection != null && selection.directShare()) {
                        if (!selection.directComponent().getPackageName().equals(info.packageName)
                                || !selection.directComponent().getClassName().equals(info.name)) return;
                    } else if (!BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(info.packageName)) {
                        return;
                    }
                    recoverCommittedShare(attempt, info);
                }
            });
            Log.i("微信分享提交 -> 已挂接 handleStartResult 参数数=" + method.getParameterCount());
        } catch (RuntimeException | LinkageError failure) {
            Log.w("微信分享提交 -> 系统方法不可用，保留原生派发", failure);
        }
    }

    private static void recoverCommittedShare(ShareAttempt attempt, ActivityInfo info) {
        int uid = info.applicationInfo.uid;
        String packageName = info.packageName;
        if (uid < 0 || !packageName.equals(info.applicationInfo.packageName)) return;
        int userId = PKGUtils.getUserId(uid);
        var selection = attempt.selection;
        if (selection != null && selection.requestedUser() >= 0 && selection.requestedUser() != userId) {
            Handlers.log.post(() -> Log.i("微信分享 -> 选择与提交用户不一致 selectedUser="
                    + selection.requestedUser() + " targetUid=" + uid));
            return;
        }
        attempt.committed = true;
        LaunchFreezeGuard.protect(LaunchFreezeGuard.keyFor(packageName, userId),
                android.os.SystemClock.uptimeMillis(), LAUNCH_PROTECTION_MS);
        var basis = selection != null ? UnfreezeTicket.Authorization.SHARESHEET_SELECTION
                : attempt.foreground ? UnfreezeTicket.Authorization.FOREGROUND_ACTIVITY : null;
        var app = AppService.getCached(packageName, userId);
        if (app == null || app.getUid() != uid) {
            CFreezerHandler.sendUntrackedLaunchRecovery(packageName, userId, info.applicationInfo, false, basis);
        } else {
            var ticket = UnfreezeTicket.authorize(app, basis);
            String source = selection == null ? (attempt.foreground ? "foreground" : "platform")
                    : selection.directShare() ? "direct_share"
                    : selection.multiApp() ? "coloros_row" : "sharesheet_row";
            String label = BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(packageName) ? "微信分享" : "系统分享";
            Handlers.log.post(() -> Log.i(label + " -> 已提交 targetUid=" + uid + " user=" + userId
                    + " source=" + source + " requestId=" + (ticket == null ? "none" : ticket.requestId())));
            CFreezerHandler.sendLaunchRecoveryMessage(app, false, ticket);
        }
    }

    private static final class ShareAttempt {
        final Object starter;
        final ShareAttempt previous;
        final ShareChooserSelectionHook.Selection selection;
        final boolean foreground;
        final boolean explicitWechat;
        final int requestedUser;
        boolean committed;

        ShareAttempt(Object starter, ShareAttempt previous, ShareChooserSelectionHook.Selection selection,
                     boolean foreground, boolean explicitWechat, int requestedUser) {
            this.starter = starter;
            this.previous = previous;
            this.selection = selection;
            this.foreground = foreground;
            this.explicitWechat = explicitWechat;
            this.requestedUser = requestedUser;
        }
    }

    /** Launcher/notification starts carry MAIN or a launcher category; internal starts don't. */
    private boolean userVisibleLaunch(Intent intent) {
        if (intent == null) {
            return false;
        }
        return intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                || Intent.ACTION_MAIN.equals(intent.getAction());
    }

    private UnfreezeTicket handleLaunch(Object request) {
        if (request == null)
            return null;

        Intent intent = value(field(request, "intent"), Intent.class);
        ActivityInfo activityInfo = value(field(request, "activityInfo"), ActivityInfo.class);
        String packageName = packageName(intent, activityInfo);
        if (packageName == null)
            return null;
        if (BuildConfig.APPLICATION_ID.equals(packageName))
            return null;
        if (BroadcastUnfreezePolicy.WECHAT_PACKAGE.equals(packageName) && ShareChooserSelectionHook.isShare(intent))
            return null;

        int requestUserId = intField(request, "userId", -1);
        int userId = requestUserId >= 0 ? requestUserId :
                activityInfo != null && activityInfo.applicationInfo != null
                        ? nep.timeline.cfreezer.hook.utils.PKGUtils.getUserId(activityInfo.applicationInfo.uid)
                        : currentUserId();
        if (userId < 0) return null;
        boolean launcherInteraction = recentLauncherInteraction(request);
        AppRecord appRecord = AppService.getCached(packageName, userId);
        boolean backgroundTarget = FrozenWakePolicy.canSkipBackgroundWake(appRecord);
        int callerUid = backgroundTarget ? knownBackgroundCallerUid(request, appRecord) : -1;
        if (backgroundTarget && !launcherInteraction && isLauncherPreload(request)) {
            logSkippedLaunch(appRecord, "桌面请求不移到前台 callerUid=" + directCallerUid(request));
            return null;
        }
        if (callerUid >= 0) {
            logSkippedLaunch(appRecord, "已确认后台跨应用调用 callerUid=" + callerUid);
            return null;
        }

        // Protect every accepted launch, including launches without a frozen ledger. A cold
        // start creates its process seconds before the activity is resumed, and the freeze
        // scheduled on process add fired inside that gap: the application came up frozen,
        // showed a white screen and never produced the resumed event that would have
        // cleared the guard. The activity ledger clears the window on resume, so the
        // protection only covers the start-up window.
        LaunchFreezeGuard.protect(
                LaunchFreezeGuard.keyFor(packageName, userId),
                android.os.SystemClock.uptimeMillis(),
                LAUNCH_PROTECTION_MS
        );
        boolean userLaunch = userVisibleLaunch(intent) || launcherInteraction;
        if (userLaunch) {
            nep.timeline.cfreezer.hook.utils.LaunchWatch.markLaunch(packageName, userId);
        }
        if (appRecord == null) {
            if (userLaunch) {
                CFreezerHandler.sendUntrackedLaunchRecovery(packageName, userId,
                        activityInfo == null ? null : activityInfo.applicationInfo, launcherInteraction);
            }
            return null;
        }
        // Deliberately not gated on isFrozen(): when the last tracked process dies the
        // record is reset and the ledger forgets the freeze, while the uid cgroup stays
        // frozen. The next start then happens inside that frozen cgroup and can never
        // reach RESUMED -- observed for MEMI轻音 (freeze 22:16:37, three launches 8s/48s/
        // 12s without a resume, no recovery line because of this gate).
        int initiatorUid = directCallerUid(request);
        String initiator = value(field(request, "callingPackage"), String.class);
        UnfreezeTicket.Authorization basis = null;
        if (launcherInteraction && isTrustedLaunchCaller(initiator, initiatorUid)) {
            basis = UnfreezeTicket.Authorization.USER_ACTIVITY;
        } else if (field(request, "originatingPendingIntent") == null
                && (initiatorUid == 2000 || intField(request, "realCallingUid", -1) == 2000)
                && intent != null && intent.getComponent() != null
                && Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            basis = UnfreezeTicket.Authorization.SHELL_ACTIVITY;
        } else if (FrozenWakePolicy.isVisibleCaller(initiator, initiatorUid)) {
            basis = UnfreezeTicket.Authorization.FOREGROUND_ACTIVITY;
        }
        var authorization = UnfreezeTicket.authorize(appRecord, basis);
        CFreezerHandler.sendLaunchRecoveryMessage(appRecord, launcherInteraction, authorization);
        return authorization;
    }

    private static boolean isTrustedLaunchCaller(String pkg, int uid) {
        if (WakeTargetSnapshot.isHomeCaller(pkg, uid)) return true;
        if (!"com.android.systemui".equals(pkg) || uid < 0) return false;
        var systemUi = AppService.getCached(pkg, nep.timeline.cfreezer.hook.utils.PKGUtils.getUserId(uid));
        return systemUi != null && systemUi.getUid() == uid
                && nep.timeline.cfreezer.hook.utils.PKGUtils.isSystemApp(systemUi.getApplicationInfo());
    }

    private static int knownBackgroundCallerUid(Object request, AppRecord target) {
        String packageName = value(field(request, "callingPackage"), String.class);
        if (packageName == null || field(request, "originatingPendingIntent") != null)
            return -1;
        // At execute() entry a direct app start can still carry only IApplicationThread.
        // Resolve its UID from the live Binder identity before the platform clears it.
        int uid = directCallerUid(request);
        return FrozenWakePolicy.isKnownBackgroundCaller(packageName, uid, target.getUid()) ? uid : -1;
    }

    private static int directCallerUid(Object request) {
        return ActivityLaunchTargetResolver.directCallerUid(intField(request, "callingUid", -1),
                intField(request, "realCallingUid", -1), Binder.getCallingUid(), field(request, "caller") != null);
    }

    private static boolean isLauncherPreload(Object request) {
        if (field(request, "originatingPendingIntent") != null || field(request, "resultTo") != null
                || !WakeTargetSnapshot.isHomeCaller(value(field(request, "callingPackage"), String.class),
                        directCallerUid(request))) return false;
        Object options = field(field(request, "activityOptions"), "mOriginalOptions");
        return Boolean.TRUE.equals(field(options, "mAvoidMoveToFront"));
    }

    private static void logSkippedLaunch(AppRecord app, String reason) {
        String detail = FrozenUidIndex.noteWake(app.getUid(), app.getPackageName(), app.freezeGeneration(),
                FrozenUidIndex.WakeSource.ACTIVITY_SKIPPED, reason);
        if (detail != null)
            Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser() + " 处理=跳过启动解冻 " + detail));
    }

    private static Integer readStartAborted() {
        try {
            return XposedHelpers.getStaticIntField(android.app.ActivityManager.class, "START_ABORTED");
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static String targetPackage(Object request) {
        return packageName(value(field(request, "intent"), Intent.class),
                value(field(request, "activityInfo"), ActivityInfo.class));
    }

    private static String packageName(Intent intent, ActivityInfo activityInfo) {
        ComponentName component = intent == null ? null : intent.getComponent();
        return ActivityLaunchTargetResolver.packageName(
                component == null ? null : component.getPackageName(),
                intent == null ? null : intent.getPackage(),
                activityInfo == null ? null : activityInfo.packageName
        );
    }

    private static final String[] USER_SOURCES = {"TYPE_LAUNCHER", "TYPE_NOTIFICATION", "TYPE_RECENTS_ANIMATION", "TYPE_LOCKSCREEN"};

    // Launcher-provided input timestamp is stronger evidence than MAIN on its own.
    private static boolean recentLauncherInteraction(Object request) {
        Object safe = field(request, "activityOptions");
        Object options = field(safe, "mOriginalOptions");
        Object source = field(options, "mSourceInfo");
        if (source == null)
            return false;
        try {
            int type = intField(source, "type", -1);
            long inputTime = XposedHelpers.getLongField(source, "eventTimeMs");
            long age = android.os.SystemClock.uptimeMillis() - inputTime;
            if (inputTime <= 0 || age < 0 || age > 5000L)
                return false;
            for (String field : USER_SOURCES) {
                try {
                    if (type == XposedHelpers.getStaticIntField(source.getClass(), field))
                        return !"TYPE_LAUNCHER".equals(field) || age <= 800L;
                } catch (Throwable unavailableOnRelease) {
                    // Other source types can still be available.
                }
            }
            return false;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private static Object field(Object target, String name) {
        if (target == null)
            return null;
        try {
            return XposedHelpers.getObjectField(target, name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int intField(Object target, String name, int fallback) {
        try {
            int value = XposedHelpers.getIntField(target, name);
            return value >= 0 ? value : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int currentUserId() {
        try {
            return ActivityManagerService.getCurrentOrTargetUserId();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static <T> T value(Object candidate, Class<T> type) {
        return type.isInstance(candidate) ? type.cast(candidate) : null;
    }
}
