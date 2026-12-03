package nep.timeline.cfreezer.hook.utils;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.hooks.android.provider.ContentProviderAccessHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.threads.Handlers;

/** Package and secure-settings facts for synchronous system callbacks. A miss allows delivery. */
public final class WakeTargetSnapshot {
    private static final ConcurrentHashMap<Integer, Home> HOME = new ConcurrentHashMap<>();
    private record Home(String packageName, int uid) {}
    private record Facts(int uid, String[] siblings, boolean declaresAccessibility,
                         String accessibility, String temporary, long expires) {}
    private static final class Generation {
        final ConcurrentHashMap<String, Facts> facts = new ConcurrentHashMap<>();
        final Set<String> pending = ConcurrentHashMap.newKeySet();
    }

    private static volatile Generation generation = new Generation();
    private static volatile boolean watchesChanges;
    private static boolean registered;

    private WakeTargetSnapshot() {}

    public record Decision(String protectionReason, String temporaryReason) {
        public boolean protectedTarget() { return protectionReason != null; }
    }

    public static boolean isHomeCaller(String pkg, int uid) {
        if (uid < 0) return false;
        Home home = HOME.get(PKGUtils.getUserId(uid));
        return home != null && home.uid() == uid && home.packageName().equals(pkg);
    }

    public static Decision cached(AppRecord app) {
        String key = app.getPackageNameWithUser();
        Generation current = generation;
        Facts facts = current.facts.get(key);
        if (facts == null || facts.uid != app.getUid() || SystemClock.uptimeMillis() >= facts.expires) {
            if (current.pending.add(key) && !Handlers.config.post(() -> refresh(current, app, key)))
                current.pending.remove(key);
            return null;
        }
        if (facts.siblings == null) return null;
        String pkg = app.getPackageName();
        int user = app.getUserId();
        String reason = AutofillSessionRegistry.hasActiveSession(pkg, user) ? "自动填充" : facts.accessibility;
        String protection = AppRecord.protectedReason(pkg, user, app.getUid(),
                PKGUtils.isSystemApp(app.getApplicationInfo()), InputMethodData.isCurrentInputMethod(pkg, user),
                reason, facts.siblings);
        return new Decision(protection, facts.temporary);
    }

    private static void refresh(Generation current, AppRecord app, String key) {
        int uid = app.getUid(), user = app.getUserId();
        String pkg = app.getPackageName();
        try {
            if (current != generation) return;
            Context context = ActivityManagerService.getContext();
            if (context == null) return;
            HOME.computeIfAbsent(user, ignored -> resolveHome(context, user));
            int flags = PackageManager.GET_SERVICES | PackageManager.GET_PROVIDERS;
            PackageInfo info = ActivityManagerService.getPackageInfo(pkg, flags, user);
            String[] siblings = ActivityManagerService.getPackagesForUid(uid);
            if (info == null || info.applicationInfo == null || info.applicationInfo.uid != uid
                    || siblings == null || !java.util.Arrays.asList(siblings).contains(pkg)) return;
            ContentProviderAccessHook.cacheAuthorities(app, info.providers);
            boolean declaresAccessibility = SpecialServicePolicy.declaresAccessibilityService(info);
            String accessibility = declaresAccessibility && isAccessibilityEnabled(context, pkg, user) ? "无障碍" : null;
            String autofill = SpecialServicePolicy.readSecureStringForUser(context, "autofill_service", user);
            ComponentName service = autofill == null ? null : ComponentName.unflattenFromString(autofill);
            String temporary = service != null && pkg.equals(service.getPackageName()) ? "Autofill"
                    : SpecialServicePolicy.credentialProviderReason(info);
            current.facts.put(key, new Facts(uid, siblings, declaresAccessibility, accessibility,
                    temporary, watchesChanges ? Long.MAX_VALUE : SystemClock.uptimeMillis() + 5_000L));
        } catch (RuntimeException failure) {
            Log.d("唤醒策略快照读取失败 -> " + pkg, failure);
        } finally {
            current.facts.compute(key, (ignored, value) -> value != null && value.uid == uid
                    && value.expires > SystemClock.uptimeMillis() ? value
                    : new Facts(uid, null, false, null, null, SystemClock.uptimeMillis() + 5_000L));
            current.pending.remove(key);
        }
    }

    private static Home resolveHome(Context context, int userId) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            Object result = XposedHelpers.callMethod(context.getPackageManager(), "resolveActivityAsUser",
                    home, PackageManager.MATCH_DEFAULT_ONLY, userId);
            if (result instanceof ResolveInfo info && info.activityInfo != null
                    && info.activityInfo.applicationInfo != null)
                return new Home(info.activityInfo.packageName, info.activityInfo.applicationInfo.uid);
        } catch (RuntimeException | LinkageError ignored) {
            // ROM without this signature leaves the launcher-specific rule inactive.
        }
        return new Home("", -1);
    }

    private static boolean isAccessibilityEnabled(Context context, String pkg, int user) {
        String enabled = SpecialServicePolicy.readSecureStringForUser(context,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, user);
        if (enabled == null) return false;
        for (String name : enabled.split(":")) {
            ComponentName component = ComponentName.unflattenFromString(name);
            if (component != null && pkg.equals(component.getPackageName())) return true;
        }
        return false;
    }

    /** Runs on the config thread after AMS systemReady. No polling or package enumeration. */
    public static synchronized void register(Context context) {
        if (registered || context == null) return;
        registered = true;
        try {
            ContentObserver autofill = new ContentObserver(Handlers.config) {
                @Override public void onChange(boolean selfChange) { generation = new Generation(); }
            };
            ContentObserver accessibility = new ContentObserver(Handlers.config) {
                @Override public void onChange(boolean selfChange) {
                    generation.facts.values().removeIf(Facts::declaresAccessibility);
                }
            };
            XposedHelpers.callMethod(context.getContentResolver(), "registerContentObserver",
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibility, -1);
            XposedHelpers.callMethod(context.getContentResolver(), "registerContentObserver",
                    Settings.Secure.getUriFor("autofill_service"), false, autofill, -1);
            IntentFilter packages = new IntentFilter();
            packages.addAction(Intent.ACTION_PACKAGE_ADDED);
            packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
            packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
            packages.addDataScheme("package");
            XposedHelpers.callMethod(context, "registerReceiverAsUser", new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    int changedUid = intent.getIntExtra(Intent.EXTRA_UID, -1);
                    ContentProviderAccessHook.invalidateAuthorities(changedUid);
                    if (changedUid < 0) {
                        generation = new Generation();
                        HOME.clear();
                        return;
                    }
                    // Package broadcasts and refreshes run on the same config handler. Invalidate
                    // the whole affected UID, since its package ownership can also have changed.
                    generation.facts.entrySet().removeIf(entry -> entry.getValue().uid == changedUid);
                    HOME.remove(PKGUtils.getUserId(changedUid));
                }
            }, XposedHelpers.getStaticObjectField(android.os.UserHandle.class, "ALL"), packages, null, Handlers.config);
            XposedHelpers.callMethod(context, "registerReceiverAsUser", new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    HOME.clear();
                    generation = new Generation();
                }
            }, XposedHelpers.getStaticObjectField(android.os.UserHandle.class, "ALL"),
                    new IntentFilter("android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED"), null, Handlers.config);
            watchesChanges = true;
            generation = new Generation();
        } catch (Throwable failure) {
            Log.w("唤醒策略变更监听不可用，按需异步更新", failure);
        }
    }
}
