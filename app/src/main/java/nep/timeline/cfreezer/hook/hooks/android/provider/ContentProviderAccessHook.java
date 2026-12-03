package nep.timeline.cfreezer.hook.hooks.android.provider;

import android.content.pm.ProviderInfo;
import android.os.Binder;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.ProviderAccessResolver;
import nep.timeline.cfreezer.hook.utils.ProviderProcessingPolicy;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.hook.utils.WakeTargetSnapshot;

public class ContentProviderAccessHook extends MethodHook {
    private record Authority(int userId, String name) {}
    private record Owner(String packageName, int uid) {}
    private static final int MAX_AUTHORITIES = 4096;
    private static final ConcurrentHashMap<Authority, Owner> AUTHORITIES = new ConcurrentHashMap<>();

    public static void invalidateAuthorities(int uid) {
        if (uid < 0) AUTHORITIES.clear();
        else AUTHORITIES.entrySet().removeIf(entry -> entry.getValue().uid() == uid);
    }

    public static void cacheAuthorities(AppRecord app, ProviderInfo[] providers) {
        if (providers == null) return;
        for (ProviderInfo info : providers) {
            if (info == null || info.authority == null || info.applicationInfo == null
                    || info.applicationInfo.uid != app.getUid() || !app.getPackageName().equals(info.packageName))
                continue;
            for (String authority : info.authority.split(";")) {
                if (!authority.isEmpty()) cacheAuthority(new Authority(app.getUserId(), authority), app, info);
            }
        }
    }

    private static void cacheAuthority(Authority authority, AppRecord app, ProviderInfo info) {
        if (ProviderProcessingPolicy.isDocumentProvider(info.authority, info.name)
                || info.grantUriPermissions || (info.uriPermissionPatterns != null && info.uriPermissionPatterns.length != 0)) {
            AUTHORITIES.remove(authority);
        } else if (AUTHORITIES.size() < MAX_AUTHORITIES || AUTHORITIES.containsKey(authority)) {
            AUTHORITIES.put(authority, new Owner(app.getPackageName(), app.getUid()));
        }
    }

    public ContentProviderAccessHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.am.ContentProviderHelper";
    }

    @Override
    public String getTargetMethod() {
        return "getContentProvider";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return null;
    }

    @Override
    public void startHook() {
        hookPublishedProviders();
        hookProviderMethods("com.android.server.am.ContentProviderHelper");
        hookProviderMethods("com.android.server.am.ActivityManagerService");
    }

    private void hookPublishedProviders() {
        Class<?> map = XposedHelpers.findClassIfExists("com.android.server.am.ProviderMap", classLoader);
        Class<?> record = XposedHelpers.findClassIfExists("com.android.server.am.ContentProviderRecord", classLoader);
        if (map == null || record == null) return;
        Method publish = XposedHelpers.findMethodExactIfExists(map, "putProviderByName", String.class, record);
        if (publish == null || publish.getReturnType() != void.class) return;
        XposedBridge.hookMethod(publish, new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable() || !(param.args[0] instanceof String name)
                        || !(BroadcastReceiverTarget.readField(param.args[1], "info") instanceof ProviderInfo info)
                        || info.applicationInfo == null || info.multiprocess
                        || PKGUtils.isSystemApp(info.applicationInfo)) return;
                int uid = info.applicationInfo.uid;
                int userId = PKGUtils.getUserId(uid);
                var target = AppService.getCached(info.packageName, userId);
                if (target != null && target.getUid() == uid)
                    cacheAuthority(new Authority(userId, name), target, info);
            }
        });
    }

    @Override
    public boolean isIgnoreError() {
        return true;
    }

    private void hookProviderMethods(String className) {
        Class<?> targetClass = XposedHelpers.findClassIfExists(className, classLoader);
        if (targetClass == null)
            return;

        boolean hooked = false;
        for (Method method : targetClass.getDeclaredMethods()) {
            String name = method.getName();
            if (!"getContentProvider".equals(name) && !"getContentProviderImpl".equals(name))
                continue;
            Class<?>[] types = method.getParameterTypes();
            XposedBridge.hookMethod(method, new ProviderHook(hasDirectProviderSignature(types),
                    "getContentProvider".equals(name) && types.length == 5
                            && "android.app.IApplicationThread".equals(types[0].getName())
                            && types[1] == String.class && types[2] == String.class
                            && types[3] == int.class && types[4] == boolean.class));
            hooked = true;
        }
        if (hooked)
            Log.i("Provider access hook installed: " + className);
    }

    private static boolean hasDirectProviderSignature(Class<?>[] types) {
        return types.length == 8 && "android.app.IApplicationThread".equals(types[0].getName())
                && types[1] == String.class && types[2] == IBinder.class && types[3] == int.class
                && types[4] == String.class && types[5] == String.class
                && types[6] == boolean.class && types[7] == int.class;
    }

    private static final class ProviderHook extends AbstractMethodHook {
        private final boolean direct;
        private final boolean entry;

        ProviderHook(boolean direct, boolean entry) {
            this.direct = direct;
            this.entry = entry;
        }

        @Override
        protected void beforeMethod(MethodHookParam param) {
            if ((!direct && !entry) || param.args[0] == null || FrozenUidIndex.isEmpty() || AUTHORITIES.isEmpty())
                return;
            int uid = Binder.getCallingUid();
            if (direct && (int) param.args[3] != uid)
                return;
            var authority = new Authority((int) param.args[direct ? 7 : 3], (String) param.args[direct ? 1 : 2]);
            Owner owner = AUTHORITIES.get(authority);
            if (owner == null) return;
            AppRecord target = AppService.getCached(owner.packageName(), authority.userId());
            if (target == null || target.getUid() != owner.uid()) return;
            String caller = (String) param.args[direct ? 4 : 1];
            if (FrozenWakePolicy.shouldBlockProviderCall(target, authority.name(), caller, uid)) {
                param.setResult(null);
            } else if (target.getUid() != uid && FrozenWakePolicy.isVisibleCaller(caller, uid)
                    && UnfreezeTicket.scoped(target.getUid(), target.freezeGeneration()) == null) {
                var scope = UnfreezeTicket.enter(
                        UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.FOREGROUND_PROVIDER));
                if (scope != null)
                    param.setObjectExtra("cf.providerAuthorization", scope);
            }
        }

        @Override
        protected void afterMethod(MethodHookParam param) {
            // getContentProvider is on the caller's start-up path and runs inside AMS: nothing here
            // may wait on PackageManager. The record is looked up cached-only for that reason; a
            // package we have never tracked simply gets no decision from this hook.
            try {
                decide(param);
            } finally {
                if (param.getObjectExtra("cf.providerAuthorization") instanceof UnfreezeTicket.Scope scope)
                    scope.close();
            }
        }

        private void decide(MethodHookParam param) {
            ProviderInfo providerInfo = ProviderAccessResolver.providerInfoFromResult(param.getResult());
            if (providerInfo == null || providerInfo.applicationInfo == null)
                return;

            int userId = PKGUtils.getUserId(providerInfo.applicationInfo.uid);
            int mode = GlobalConfigs.getProviderProcessingMode();
            AppRecord providerApp = AppService.getCached(providerInfo.packageName, userId);
            if (providerApp == null || providerApp.getUid() != providerInfo.applicationInfo.uid) return;
            var authorization = UnfreezeTicket.scoped(providerApp.getUid(), providerApp.freezeGeneration());
            if (authorization == null && (direct || entry) && param.args[0] != null) {
                int callerUid = Binder.getCallingUid();
                if (callerUid != providerApp.getUid() && (!direct || (int) param.args[3] == callerUid)
                        && FrozenWakePolicy.isVisibleCaller((String) param.args[direct ? 4 : 1], callerUid))
                    authorization = UnfreezeTicket.authorize(providerApp, UnfreezeTicket.Authorization.FOREGROUND_PROVIDER);
            }
            boolean documentProvider = ProviderProcessingPolicy.isDocumentProvider(providerInfo.authority, providerInfo.name);
            boolean restricted = AppConfigs.limitsFrozenWake(providerInfo.packageName, userId);
            if ((direct || entry) && userId == (int) param.args[direct ? 7 : 3]) {
                cacheAuthority(new Authority(userId, (String) param.args[direct ? 1 : 2]), providerApp, providerInfo);
            }
            // After the framework authorizes the request, recover the provider before the first
            // query. In particular, a holder returned on Android 11 can still refer to frozen IPC.
            if ((direct || entry) && mode == ProviderProcessingPolicy.MODE_IGNORE
                    && providerApp.isFrozen() && param.args[0] != null) {
                int callerUid = Binder.getCallingUid();
                String caller = (String) param.args[direct ? 4 : 1];
                boolean trustedDocuments = "com.android.documentsui".equals(caller)
                        || "com.google.android.documentsui".equals(caller);
                AppRecord callerApp = trustedDocuments ? AppService.getCached(caller, PKGUtils.getUserId(callerUid)) : null;
                if (callerUid != providerApp.getUid() && (!direct || (int) param.args[3] == callerUid)
                        && (FrozenWakePolicy.isUserFacingCaller(caller, callerUid)
                        || (callerApp != null && callerApp.getUid() == callerUid
                        && PKGUtils.isSystemApp(callerApp.getApplicationInfo())
                        && (documentProvider || providerInfo.grantUriPermissions)))) {
                    CFreezerHandler.sendTemporaryUnfreezeMessage(
                            providerApp, "Provider 前台访问", 2_500L, authorization);
                    return;
                }
            }
            var decision = WakeTargetSnapshot.cached(providerApp);
            if (decision == null) {
                if (providerApp.isFrozen())
                    CFreezerHandler.sendTemporaryUnfreezeMessage(providerApp, "Provider", GlobalConfigs.temporaryInterval(),
                            authorization);
                return;
            }
            String serviceReason = decision.temporaryReason();
            if (decision.protectedTarget())
                return;
            if (serviceReason != null) {
                CFreezerHandler.sendTemporaryUnfreezeMessage(providerApp, serviceReason, GlobalConfigs.temporaryInterval(),
                        authorization);
                return;
            }

            if (providerApp.isFrozen() && restricted) {
                FrozenWakePolicy.observe(providerApp, "Provider", false);
                CFreezerHandler.sendTemporaryUnfreezeMessage(providerApp, "Provider", GlobalConfigs.temporaryInterval(),
                        authorization);
                return;
            }
            if (ProviderProcessingPolicy.shouldBlockFrozenProvider(mode, documentProvider, providerApp.isFrozen())) {
                param.setResult(null);
                Log.d("Block provider access: " + providerInfo.packageName + "/" + providerInfo.authority);
                return;
            }

            if (ProviderProcessingPolicy.shouldUnfreeze(mode, documentProvider)) {
                CFreezerHandler.sendTemporaryUnfreezeMessage(providerApp, "Provider", GlobalConfigs.temporaryInterval(),
                        authorization);
            }
        }
    }
}
