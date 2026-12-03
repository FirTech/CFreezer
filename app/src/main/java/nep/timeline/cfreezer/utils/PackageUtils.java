package nep.timeline.cfreezer.utils;

import android.content.Context;
import android.Manifest;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.RemoteException;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

import nep.timeline.cfreezer.shared.local.AdvancedRuntimePolicy;
import nep.timeline.cfreezer.shared.binders.ApplicationInterface;
import nep.timeline.cfreezer.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.configs.checkers.BatteryOptModeChecker;
import nep.timeline.cfreezer.configs.checkers.SettingsConfigChecker;
import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.R;
import nep.timeline.cfreezer.shared.binders.PackageInterface;
import nep.timeline.cfreezer.constant.CommonConstants;
import nep.timeline.cfreezer.entity.AppInfo;
import nep.timeline.cfreezer.entity.AppItem;
import nep.timeline.cfreezer.shared.provide.ApplicationBinder;
import nep.timeline.cfreezer.shared.provide.PackageBinder;
import nep.timeline.cfreezer.shared.util.AppLabelFallbackPolicy;
import nep.timeline.cfreezer.shared.util.MonitorReasonSnapshot;
import nep.timeline.cfreezer.shared.util.PushBroadcastPreference;
import nep.timeline.cfreezer.shared.local.LocalApplicationBinder;
import nep.timeline.cfreezer.shared.util.HardProtectionPolicy;
import nep.timeline.cfreezer.ui.utils.AppContext;

public class PackageUtils {
    private static SigningInfo SYSTEM_SIGNATURE;
    private static final Object MONITOR_STATE_LOCK = new Object();
    private static final Map<String, RunningAppState> LAST_MONITOR_STATES = new LinkedHashMap<>();
    private static final Map<String, PackageInfo> MONITOR_PACKAGE_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, PackageInfo>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, PackageInfo> eldest) {
                    // A busy Android system can have more than 128 visible application packages.
                    // Re-querying PackageManager every monitor tick causes avoidable binder work.
                    return size() > 256;
                }
            }
    );
    private static final Map<String, Drawable> APP_ICON_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, Drawable>(IconCachePolicy.maxEntries(), 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Drawable> eldest) {
                    return size() > IconCachePolicy.maxEntries();
                }
            }
    );
    /**
     * Pre-rendered icons for the list. A resolved adaptive-icon Drawable re-runs its layers on
     * every draw; a fixed-size bitmap is a single texture the GPU can sample directly.
     */
    private static final Map<String, android.graphics.Bitmap> APP_ICON_BITMAP_CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, android.graphics.Bitmap>(IconCachePolicy.maxEntries(), 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, android.graphics.Bitmap> eldest) {
                            return size() > IconCachePolicy.maxEntries();
                        }
                    }
            );
    /**
     * {@code lastUpdateTime} of the APK each cached bitmap was rendered from. Package name and user
     * do not change across an update, so this is what tells a current bitmap apart from one drawn
     * against the previous APK (which keeps the generic placeholder icon).
     */
    private static final Map<String, Long> ICON_SOURCE_STAMP = Collections.synchronizedMap(
            new LinkedHashMap<String, Long>(IconCachePolicy.maxEntries(), 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                    return size() > IconCachePolicy.maxEntries();
                }
            }
    );
    private static final Map<String, String> APP_LABEL_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 256;
                }
            }
    );
    // The list only classifies applications and reads labels. Component details are loaded by
    // getProcessSet when the user opens an application's detail page.
    private static final int APPLICATION_CATALOG_FLAGS = PackageManager.GET_META_DATA
            | PackageManager.GET_SIGNING_CERTIFICATES;
    private static final PackageCatalogCache<PackageInfo> APPLICATION_CATALOG_CACHE = new PackageCatalogCache<>();
    private static final StaticValueCache<Boolean> SYSTEM_APP_CACHE = new StaticValueCache<>();
    private static final StaticValueCache<Boolean> XPOSED_MODULE_CACHE = new StaticValueCache<>();

    public static SigningInfo getSystemSignature(Context context) {
        if (SYSTEM_SIGNATURE == null) {
            PackageManager manager = context.getPackageManager();
            if (manager == null)
                return null;

            try {
                SYSTEM_SIGNATURE = manager.getPackageInfo(CommonConstants.SHELL, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return SYSTEM_SIGNATURE;
    }

    public static PackageInfo getPackageInfoAsUser(PackageManager packageManager, String packageName, int flags, int userId)
    {
        try {
            PackageInterface packageInterface = PackageBinder.getInstance();
            if (packageInterface != null)
                return packageInterface.getPackageInfoAsUser(packageName, flags, userId);
            else
                return packageManager.getPackageInfo(packageName, flags);
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static boolean isSystemSignature(Context context, PackageInfo packageInfo) {
        if (context == null)
            return false;

        return PackageUtils.isSameSigner(getSystemSignature(context), packageInfo.signingInfo);
    }

    public static boolean isSameSigner(SigningInfo signingInfo, SigningInfo signingInfo2) {
        if (signingInfo == null || signingInfo2 == null)
            return false;

        Signature[] apkContentsSigners = signingInfo.getApkContentsSigners();
        Signature[] apkContentsSigners2 = signingInfo2.getApkContentsSigners();

        if (apkContentsSigners == null || apkContentsSigners.length == 0 || apkContentsSigners2 == null || apkContentsSigners2.length == 0)
            return false;

        return apkContentsSigners[0].toCharsString().equals(apkContentsSigners2[0].toCharsString());
    }

    public static List<PackageInfo> getInstalledPackagesAsUser(Context context, int flags, int userId)
    {
        try {
            PackageInterface packageInterface = PackageBinder.getInstance();
            if (packageInterface == null)
                packageInterface = new nep.timeline.cfreezer.shared.local.LocalPackageBinder(context);
            var packages = packageInterface.getInstalledPackagesAsUser(flags, userId);
            return packages == null ? null : packages.getList();
        } catch (Throwable ignored) {

        }

        return null;
    }

    static boolean isForceNoExemptPolicy(String key) {
        if (GlobalVars.applicationSettings == null) {
            return false;
        }
        if (GlobalVars.applicationSettings.forceNoExemptApps != null
                && GlobalVars.applicationSettings.forceNoExemptApps.contains(key)) {
            return true;
        }
        if (GlobalVars.applicationSettings.backgroundLevelApps == null) {
            return false;
        }
        return Objects.requireNonNullElse(
                GlobalVars.applicationSettings.backgroundLevelApps.get(key),
                0
        ) == 1;
    }

    public static List<AppItem> getFrozenApplication(Context context) throws RemoteException {
        return getFrozenApplication(context, GlobalVars.globalSettings.appListIgnoreSystem);
    }

    /**
     * @param ignoreSystem true keeps the original filtered monitor (system apps and built-in
     *                     protections hidden); false is the "all running" monitor.
     */
    public static List<AppItem> getFrozenApplication(Context context, boolean ignoreSystem) throws RemoteException {
        List<AppItem> appItemList = new ArrayList<>();

        PackageManager packageManager = context.getPackageManager();

        Map<String, RunningAppState> runningApplication = stabilizeMonitorStates(loadMonitorStates(context));
        Set<String> enabledAccessibilityPackages = enabledAccessibilityPackages(context);
        String currentInputMethodPackage = currentInputMethodPackage(context);
        for (RunningAppState runningState : runningApplication.values()) {
            int userId = runningState.userId;
            String packageName = runningState.packageName;
            PackageInfo installedPackage = getCachedMonitorPackageInfo(packageManager, packageName, userId);
            if (installedPackage == null)
                continue;

            ApplicationInfo applicationInfo = installedPackage.applicationInfo;
            if (applicationInfo == null || !applicationInfo.enabled)
                continue;

            if (CommonConstants.NATIVE_PACKAGE_NAME.equals(packageName))
                continue;

            String appName = loadCachedApplicationLabel(packageManager, installedPackage, userId);

            Drawable appIcon = packageManager.getDefaultActivityIcon();

            boolean isFrozen = runningState.frozenProcessCount > 0;
            // A frozen application must never be rendered without a tag. The core reports the
            // method that verified the freeze; when an older snapshot (or a freeze performed
            // before the method was tracked) omits it, the freeze is still real, so it is shown
            // as a plain freeze rather than dropped to the "unfrozen" branch.
            // Partial freezes get their own tag: "V2冻结" on an application whose
            // player is still running reads as a lie. See MonitorFrozenTag.typeFor.
            String frozenType = nep.timeline.cfreezer.shared.util.MonitorFrozenTag.typeFor(
                    runningState.frozenProcessCount, runningState.processCount, runningState.frozenType);
            String key = toConfigKey(userId, packageName, true);
            boolean isForceNoExempt = isForceNoExemptPolicy(key);
            String notFrozenReason = isFrozen ? null : monitorNotFrozenReason(installedPackage,
                    enabledAccessibilityPackages, currentInputMethodPackage, isForceNoExempt, runningState.reason);
            // The core snapshot is event-driven and can briefly contain the previous audio
            // state after the user disables background playback. Never present that stale
            // state as an active music exemption.
            boolean backgroundPlaybackDisabled = GlobalVars.applicationSettings != null
                    && GlobalVars.applicationSettings.disabledBackgroundPlayApps != null
                    && GlobalVars.applicationSettings.disabledBackgroundPlayApps.contains(key);
            boolean locationDisabled = GlobalVars.applicationSettings == null
                    || GlobalVars.applicationSettings.locationCheckApps == null
                    || !GlobalVars.applicationSettings.locationCheckApps.containsKey(key)
                    || Objects.requireNonNullElse(GlobalVars.applicationSettings.locationCheckApps.get(key), 0) <= 0;
            boolean recordingIgnored = GlobalVars.applicationSettings != null
                    && GlobalVars.applicationSettings.ignoreRecordingApps != null
                    && GlobalVars.applicationSettings.ignoreRecordingApps.contains(key);
            notFrozenReason = suppressDisabledDynamicReason(
                    notFrozenReason,
                    backgroundPlaybackDisabled,
                    locationDisabled,
                    recordingIgnored
            );
            int applicationProcessCount = runningState.processCount;
            if (applicationProcessCount <= 0)
                continue;

            int rss = (int) runningState.rssKb;

            int frozenProcessCount = runningState.frozenProcessCount;

            boolean isWhite = AppConfigs.isWhiteApp(packageName, userId);
            boolean isBlack = AppConfigs.isBlackSystemApp(packageName, userId);
            boolean isSystem = isSystemUIChecker(context, installedPackage);
            notFrozenReason = monitorDisplayReason(notFrozenReason, isSystem,
                    HardProtectionPolicy.isHardProtectedPackage(packageName) || (isSystem && !isBlack));
            if (ignoreSystem && (installedPackage.activities == null || installedPackage.activities.length == 0))
                continue;
            if (ignoreSystem) {
                boolean ignoredXposedModule = isXposed(applicationInfo) && SettingsConfigChecker.isIgnoreXposedModule();
                if (shouldHideFromMonitorFilter(packageName, isSystem, isWhite, isBlack, ignoredXposedModule))
                    continue;
            }

            AppItem appItem = AppItem.createFrozen(appName, packageName, userId, appIcon, installedPackage, isFrozen, frozenType, notFrozenReason, rss, applicationProcessCount, frozenProcessCount, isWhite, isBlack, isForceNoExempt);
            appItemList.add(appItem);
        }

        if (!appItemList.isEmpty())
            appItemList = appItemList.stream().sorted(
                    Comparator.<AppItem>comparingInt(PackageUtils::monitorStateOrder)
                            .thenComparing(AppItem::getAppName, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(AppItem::getPackageName)
                            .thenComparingInt(AppItem::getUserId)
            ).collect(Collectors.toList());

        return appItemList;
    }

    private static PackageInfo getCachedMonitorPackageInfo(PackageManager packageManager, String packageName, int userId) {
        if (packageManager == null || packageName == null)
            return null;
        String key = toKey(userId, packageName);
        PackageInfo cached = MONITOR_PACKAGE_CACHE.get(key);
        if (cached != null)
            return cached;

        PackageInfo packageInfo = getPackageInfoAsUser(
                packageManager,
                packageName,
                PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES | PackageManager.GET_META_DATA | PackageManager.GET_SIGNING_CERTIFICATES,
                userId
        );
        if (packageInfo != null)
            MONITOR_PACKAGE_CACHE.put(key, packageInfo);
        return packageInfo;
    }

    /**
     * Incremented whenever the package metadata is invalidated, so composables can key their icon
     * load on it: an icon that was cached for the old APK must be re-read after an install or an
     * update, and the row's (package, user) keys do not change in that case.
     */
    private static final java.util.concurrent.atomic.AtomicInteger CATALOG_GENERATION =
            new java.util.concurrent.atomic.AtomicInteger();

    public static int catalogGeneration() {
        return CATALOG_GENERATION.get();
    }

    public static void clearMonitorPackageCache() {
        MONITOR_PACKAGE_CACHE.clear();
    }

    /** Clears static package metadata after an install, uninstall, or user initiated refresh. */
    public static void invalidateApplicationCatalog() {
        CATALOG_GENERATION.incrementAndGet();
        APPLICATION_CATALOG_CACHE.invalidate();
        // Dropped, not recycled: a Compose row can still hold one of these bitmaps and draw from
        // it on the next frame. Recycling here blanked the icons of rows that were already on
        // screen after an install (PACKAGE_ADDED triggers this while the list is visible).
        APP_ICON_CACHE.clear();
        APP_ICON_BITMAP_CACHE.clear();
        ICON_SOURCE_STAMP.clear();
        APP_LABEL_CACHE.clear();
        SYSTEM_APP_CACHE.invalidate();
        XPOSED_MODULE_CACHE.invalidate();
        clearMonitorPackageCache();
    }

    private static List<PackageInfo> getCachedApplicationCatalog(
            Context context,
            int userId
    ) {
        return APPLICATION_CATALOG_CACHE.getOrLoad(
                userId,
                ignored -> getInstalledPackagesAsUser(context, APPLICATION_CATALOG_FLAGS, userId)
        );
    }

    private static String loadCachedApplicationLabel(
            PackageManager packageManager,
            PackageInfo installedPackage,
            int userId
    ) {
        if (packageManager == null || installedPackage == null || installedPackage.applicationInfo == null) {
            return "";
        }
        ApplicationInfo applicationInfo = installedPackage.applicationInfo;
        String packageName = applicationInfo.packageName != null
                ? applicationInfo.packageName
                : installedPackage.packageName;
        if (packageName == null) {
            return "";
        }
        String key = toKey(userId, packageName);
        String cached = APP_LABEL_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        String label = applicationInfo.loadLabel(packageManager).toString().trim();
        if (!AppLabelFallbackPolicy.isUsable(label, packageName, applicationInfo.name)) {
            // The APK declares no label, or the package is still being installed. The launcher
            // activity label is the last place a name can come from before giving up.
            label = launcherActivityLabel(packageManager, packageName);
        }
        if (!AppLabelFallbackPolicy.isUsable(label, packageName, applicationInfo.name)) {
            // Unresolved on purpose: an unusable label is not cached, so the next refresh after the
            // package finishes installing resolves the real name instead of keeping this one.
            return packageName;
        }
        APP_LABEL_CACHE.put(key, label);
        return label;
    }

    private static String launcherActivityLabel(PackageManager packageManager, String packageName) {
        try {
            android.content.Intent launchIntent = packageManager.getLaunchIntentForPackage(packageName);
            if (launchIntent == null || launchIntent.getComponent() == null) {
                return null;
            }
            ActivityInfo activityInfo = packageManager.getActivityInfo(launchIntent.getComponent(), 0);
            return activityInfo == null ? null : activityInfo.loadLabel(packageManager).toString().trim();
        } catch (Throwable ignored) {
            return null;
        }
    }


    public static String monitorFrozenType(int freezeMethod) {
        return switch (AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod)) {
            case AdvancedRuntimePolicy.FREEZE_METHOD_V2 -> "V2";
            case AdvancedRuntimePolicy.FREEZE_METHOD_V1 -> "V1";
            case AdvancedRuntimePolicy.FREEZE_METHOD_SIGSTOP -> "SIGSTOP";
            default -> "AUTO";
        };
    }

    public static String monitorNotFrozenReason(PackageInfo packageInfo, Set<String> enabledAccessibilityPackages, String currentInputMethodPackage) {
        return monitorNotFrozenReason(packageInfo, enabledAccessibilityPackages, currentInputMethodPackage, false);
    }

    public static String monitorNotFrozenReason(PackageInfo packageInfo, Set<String> enabledAccessibilityPackages, String currentInputMethodPackage, boolean forceNoExempt) {
        return monitorNotFrozenReason(packageInfo, enabledAccessibilityPackages, currentInputMethodPackage, forceNoExempt, 0, Collections.emptyMap());
    }

    public static String monitorNotFrozenReason(PackageInfo packageInfo, Set<String> enabledAccessibilityPackages, String currentInputMethodPackage, boolean forceNoExempt, int userId, Map<String, String> dynamicCoreReasons) {
        String reason = packageInfo == null || dynamicCoreReasons == null ? null
                : dynamicCoreReasons.get(MonitorReasonSnapshot.key(packageInfo.packageName, userId));
        return monitorNotFrozenReason(packageInfo, enabledAccessibilityPackages, currentInputMethodPackage,
                forceNoExempt, reason);
    }

    private static String monitorNotFrozenReason(PackageInfo packageInfo, Set<String> enabledAccessibilityPackages,
                                                 String currentInputMethodPackage, boolean forceNoExempt, String reason) {
        if (packageInfo == null)
            return "RUNNING";
        if (forceNoExempt)
            return "VISIBLE".equals(reason) || "WAITING_FROZEN".equals(reason) ? reason : "RUNNING";
        String packageName = packageInfo.packageName;
        if (packageInfo.services != null) {
            for (ServiceInfo service : packageInfo.services) {
                if (service == null || service.permission == null)
                    continue;
                if (Manifest.permission.BIND_INPUT_METHOD.equals(service.permission)) {
                    if (packageName != null && packageName.equals(currentInputMethodPackage))
                        return "INPUT";
                } else if (Manifest.permission.BIND_ACCESSIBILITY_SERVICE.equals(service.permission)) {
                    if (enabledAccessibilityPackages != null && enabledAccessibilityPackages.contains(packageName))
                        return "ACCESSIBILITY";
                }
            }
        }
        return reason == null || "FREEZE_VERIFY_FAILED".equals(reason) ? "RUNNING" : reason;
    }

    /**
     * The core snapshot is event driven, so switching a policy off can leave the state it produced
     * in the last snapshot. Only reasons the freeze path re-checks itself may be rewritten here.
     * The foreground service deferral is decided from the live process state alone
     * (CFreezerService.shouldDeferForegroundServiceForFreeze consults the per-application
     * background level only), so rewriting FORE_GROUND would hide an exemption the core
     * really did apply.
     */
    static String suppressDisabledDynamicReason(
            String reason,
            boolean backgroundPlaybackDisabled,
            boolean locationDisabled,
            boolean recordingIgnored
    ) {
        if (("AUDIO".equals(reason) && backgroundPlaybackDisabled)
                || ("LOCATION".equals(reason) && locationDisabled)
                || ("RECORDING".equals(reason) && recordingIgnored)) {
            return "RUNNING";
        }
        return reason;
    }

    private static int monitorStateOrder(AppItem app) {
        if (app.isFrozen())
            return 0;
        return monitorStateOrder(app.isWhite(), app.notFrozenReason);
    }

    static int monitorStateOrder(boolean white, String reason) {
        if (white)
            return 1;
        return switch (reason == null ? "RUNNING" : reason) {
            case "INPUT", "VPN", "ACCESSIBILITY", "AUDIO", "LOCATION", "RECORDING", "CAMERA", "TASK",
                    "VISIBLE", "WINDOW", "FORE_GROUND", "BROADCASTING", "NETWORK", "WAITING_PUSH",
                    "LAUNCH_GUARD" -> 1;
            case "WAITING_FROZEN" -> 2;
            default -> 3;
        };
    }

    static String monitorDisplayReason(String reason, boolean system, boolean freezeProtected) {
        if ("SYSTEM_PROTECTED".equals(reason)
                || (freezeProtected && "WAITING_FROZEN".equals(reason))
                || ((system || freezeProtected) && monitorStateOrder(false, reason) == 3)) {
            return null;
        }
        return reason;
    }

    private static String currentInputMethodPackage(Context context) {
        try {
            String flattened = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            ComponentName componentName = ComponentName.unflattenFromString(flattened);
            return componentName == null ? null : componentName.getPackageName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Set<String> enabledAccessibilityPackages(Context context) {
        Set<String> packages = new HashSet<>();
        try {
            String flattenedServices = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flattenedServices == null || flattenedServices.isEmpty())
                return packages;
            for (String service : flattenedServices.split(":")) {
                ComponentName componentName = ComponentName.unflattenFromString(service);
                if (componentName != null)
                    packages.add(componentName.getPackageName());
            }
        } catch (Throwable ignored) {
        }
        return packages;
    }

    public static boolean shouldHideFromMonitorFilter(String packageName, boolean isSystem, boolean isWhite, boolean isBlack, boolean ignoredXposedModule) {
        if (CommonConstants.NATIVE_PACKAGE_NAME.equals(packageName))
            return true;

        if (isWhite || isBlack)
            return false;

        if (CommonConstants.isWhitelistApps(packageName) || CommonConstants.isImportantSystemApps(packageName))
            return true;

        // The switch text promises to hide xposed modules in the application list; the installed
        // list already honours it (see getApplicationList). The monitor list is another view of
        // the same set, so it must hide them too -- the parameter used to be ignored here.
        if (ignoredXposedModule)
            return true;

        if (isSystem)
            return true;

        return false;
    }

    private static Map<String, RunningAppState> runningAppStateMap(List<String> rows) {
        Map<String, RunningAppState> result = new LinkedHashMap<>();
        if (rows == null)
            return result;

        for (String row : rows) {
            RunningAppState state = RunningAppState.parse(row);
            if (state != null)
                result.put(state.packageName + ":" + state.userId, state);
        }
        return result;
    }

    private static Map<String, RunningAppState> loadMonitorStates(Context context) throws RemoteException {
        ApplicationInterface binder = ApplicationBinder.getInstance();
        if (binder != null && binder.asBinder().isBinderAlive()) {
            try {
                Map<String, RunningAppState> live = runningAppStateMap(binder.getRunningApplicationState());
                if (!live.isEmpty() || binder instanceof LocalApplicationBinder)
                    return live;
            } catch (RemoteException ignored) {
                // A disconnected system process cannot extend the lifetime of its old snapshot.
            }
        }
        return runningAppStateMap(new LocalApplicationBinder(context).getRunningApplicationState());
    }

    private static boolean hasOnlyZeroRss(Map<String, RunningAppState> states) {
        if (states == null || states.isEmpty()) {
            return false;
        }
        for (RunningAppState state : states.values()) {
            if (state != null && state.processCount > 0 && state.rssKb > 0L) {
                return false;
            }
        }
        return true;
    }

    /**
     * A root /proc snapshot can briefly report a live process with zero RSS while its
     * command is being restarted. Keep the last valid RSS only for the same live key;
     * never reintroduce a process that is absent from the current snapshot.
     */
    static Map<String, RunningAppState> stabilizeMonitorStates(Map<String, RunningAppState> currentStates) {
        Map<String, RunningAppState> stabilized = new LinkedHashMap<>();
        if (currentStates == null || currentStates.isEmpty()) {
            return stabilized;
        }
        synchronized (MONITOR_STATE_LOCK) {
            for (Map.Entry<String, RunningAppState> entry : currentStates.entrySet()) {
                RunningAppState current = entry.getValue();
                if (current == null) {
                    continue;
                }
                RunningAppState previous = LAST_MONITOR_STATES.get(entry.getKey());
                if (current.processCount > 0
                        && current.rssKb <= 0L
                        && previous != null
                        && previous.processCount > 0
                        && previous.rssKb > 0L) {
                    current = current.withRssKb(previous.rssKb);
                }
                stabilized.put(entry.getKey(), current);
            }
            LAST_MONITOR_STATES.clear();
            LAST_MONITOR_STATES.putAll(stabilized);
        }
        return stabilized;
    }

    static void clearMonitorStateCacheForTests() {
        synchronized (MONITOR_STATE_LOCK) {
            LAST_MONITOR_STATES.clear();
        }
    }

    static final class RunningAppState {
        final String packageName;
        final int userId;
        final int processCount;
        final int frozenProcessCount;
        final long rssKb;
        final String frozenType;
        final String reason;

        RunningAppState(String packageName, int userId, int processCount, int frozenProcessCount, long rssKb) {
            this(packageName, userId, processCount, frozenProcessCount, rssKb, null);
        }

        RunningAppState(String packageName, int userId, int processCount, int frozenProcessCount, long rssKb, String frozenType) {
            this(packageName, userId, processCount, frozenProcessCount, rssKb, frozenType, null);
        }

        private RunningAppState(String packageName, int userId, int processCount, int frozenProcessCount,
                                long rssKb, String frozenType, String reason) {
            this.reason = reason;
            this.packageName = packageName;
            this.userId = userId;
            this.processCount = processCount;
            this.frozenProcessCount = frozenProcessCount;
            this.rssKb = rssKb;
            this.frozenType = frozenType == null || frozenType.isEmpty() ? null : frozenType;
        }

        private RunningAppState withRssKb(long rssKb) {
            return new RunningAppState(packageName, userId, processCount, frozenProcessCount, rssKb, frozenType, reason);
        }

        static RunningAppState parse(String row) {
            if (row == null)
                return null;
            String[] parts = row.split(":");
            if (parts.length < 6)
                return null;
            return new RunningAppState(
                    parts[0],
                    StringUtils.StringToInteger(parts[1]),
                    StringUtils.StringToInteger(parts[3]),
                    StringUtils.StringToInteger(parts[4]),
                    StringUtils.StringToInteger(parts[5]),
                    parts.length > 6 ? parts[6] : null,
                    parts.length > 7 ? parts[7] : null
            );
        }
    }

    public static Drawable loadCachedAppIcon(Context context, PackageInfo packageInfo, int userId) {
        if (context == null || packageInfo == null || packageInfo.applicationInfo == null) {
            return null;
        }
        String key = packageInfo.packageName + "#" + userId;
        PackageManager packageManager = context.getPackageManager();
        // An update replaces the APK under us while the row keys stay the same. The ApplicationInfo
        // (and therefore the icon resource table) then belongs to the old APK: loadUnbadgedIcon keeps
        // returning the generic placeholder and the list shows the Android robot until the process
        // restarts. lastUpdateTime is the cheapest identity of "this APK".
        packageInfo = refreshIfReplaced(packageManager, packageInfo, userId);
        Drawable cached = APP_ICON_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        // The catalog may only expose owner metadata. The monitor row carries the actual user.
        if (userId < 0 || userId > Integer.MAX_VALUE / 100000) return null;
        UserHandle user = UserHandle.getUserHandleForUid(userId * 100000);
        Drawable icon = LauncherProfileIcon.activityIcon(context, packageInfo.packageName, user);
        Throwable failure = null;
        if (icon == null) {
            try {
                icon = packageInfo.applicationInfo.loadUnbadgedIcon(packageManager);
            } catch (Throwable throwable) {
                failure = throwable;
            }
        }
        if (icon == null) {
            // A freshly installed package can hand back metadata whose resources are not readable
            // yet (adaptive icon XML resolved against a path the installer is still finalising).
            // Ask the PackageManager by name: it builds a fresh ApplicationInfo and loads the icon
            // through the normal resource path.
            try {
                ApplicationInfo fresh = packageManager.getApplicationInfo(packageInfo.packageName, 0);
                icon = fresh.loadUnbadgedIcon(packageManager);
            } catch (Throwable throwable) {
                if (failure == null) {
                    failure = throwable;
                }
            }
        }
        if (icon == null) {
            android.util.Log.w("CFreezerIcon", "icon load failed: " + packageInfo.packageName
                    + " icon=" + packageInfo.applicationInfo.icon
                    + " src=" + packageInfo.applicationInfo.sourceDir
                    + (failure == null ? "" : " err=" + failure.getClass().getSimpleName()));
            MONITOR_PACKAGE_CACHE.remove(toKey(userId, packageInfo.packageName));
            return null;
        }
        icon = LauncherProfileIcon.withBadge(context, icon, user, userId);
        APP_ICON_CACHE.put(key, icon);
        return icon;
    }

    /**
     * Re-reads the metadata when the installed APK is newer than the object the caller holds.
     *
     * <p>Both icon caches are keyed by package and user, which an update does not change, so the
     * stale entry has to be dropped explicitly. The refreshed object is returned for this call; the
     * catalog is rebuilt on the next invalidation or process start.
     */
    private static PackageInfo refreshIfReplaced(PackageManager packageManager, PackageInfo packageInfo, int userId) {
        String packageName = packageInfo.packageName;
        PackageInfo current;
        try {
            current = getPackageInfoAsUser(packageManager, packageName, 0, userId);
        } catch (Throwable ignored) {
            return packageInfo;
        }
        if (current == null || !IconCachePolicy.isReplaced(packageInfo.lastUpdateTime, current.lastUpdateTime)) {
            return packageInfo;
        }
        String key = packageName + "#" + userId;
        APP_ICON_CACHE.remove(key);
        APP_ICON_BITMAP_CACHE.remove(key);
        MONITOR_PACKAGE_CACHE.remove(toKey(userId, packageName));
        return current;
    }

    /**
     * Cached icon only — never touches PackageManager.
     *
     * <p>Used as a composable's initial value so a row that has already been drawn starts with its
     * real icon instead of an empty box that the async load replaces one frame later.
     */
    public static Drawable peekCachedAppIcon(String packageName, int userId) {
        if (packageName == null) {
            return null;
        }
        return APP_ICON_CACHE.get(packageName + "#" + userId);
    }

    /** Bitmap variant of {@link #peekCachedAppIcon(String, int)}. */
    public static android.graphics.Bitmap peekCachedAppIconBitmap(String packageName, int userId) {
        if (packageName == null) {
            return null;
        }
        android.graphics.Bitmap cached = APP_ICON_BITMAP_CACHE.get(packageName + "#" + userId);
        return cached == null || cached.isRecycled() ? null : cached;
    }

    /**
     * Raster icon for the application list, downscaled once and cached.
     * Layered and vector icons use the caller's Drawable rendering path.
     * Must be called off the main thread on a cache miss.
     */
    public static android.graphics.Bitmap loadCachedAppIconBitmap(Context context, PackageInfo packageInfo, int userId) {
        if (context == null || packageInfo == null || packageInfo.applicationInfo == null) {
            return null;
        }
        String key = packageInfo.packageName + "#" + userId;
        android.graphics.Bitmap cachedBitmap = APP_ICON_BITMAP_CACHE.get(key);
        if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
            Long stamped = ICON_SOURCE_STAMP.get(key);
            if (stamped == null || !IconCachePolicy.isReplaced(stamped, packageInfo.lastUpdateTime)) {
                return cachedBitmap;
            }
            // The bitmap was rendered from an APK that has since been replaced: drop it and draw the
            // current icon. Both caches are keyed by package and user, which an update never changes.
            APP_ICON_BITMAP_CACHE.remove(key);
            APP_ICON_CACHE.remove(key);
        }

        int target = Math.round(IconCachePolicy.targetPixels(context.getResources().getDisplayMetrics().density));
        if (target <= 0) {
            return null;
        }

        try {
            Drawable drawable = loadCachedAppIcon(context, packageInfo, userId);
            // Some ROMs duplicate adaptive icon layers when drawn to a software bitmap.
            if (!(drawable instanceof BitmapDrawable)) {
                return null;
            }
            int width = drawable.getIntrinsicWidth();
            int height = drawable.getIntrinsicHeight();
            int bitmapWidth = target;
            int bitmapHeight = target;
            if (width > 0 && height > 0 && IconCachePolicy.shouldResample(width, height, target)) {
                float scale = Math.min((float) target / width, (float) target / height);
                bitmapWidth = Math.max(1, Math.round(width * scale));
                bitmapHeight = Math.max(1, Math.round(height * scale));
            } else if (width > 0 && height > 0) {
                bitmapWidth = width;
                bitmapHeight = height;
            }
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    bitmapWidth, bitmapHeight, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
            drawable.setBounds(0, 0, bitmapWidth, bitmapHeight);
            drawable.draw(canvas);
            APP_ICON_BITMAP_CACHE.put(key, bitmap);
            ICON_SOURCE_STAMP.put(key, packageInfo.lastUpdateTime);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static List<AppItem> filter(int type) {
        return filter(type, "");
    }

    public static List<AppItem> filter(int type, String text) {
        Context context = AppContext.context;

        Set<String> blackAppSet = GlobalVars.applicationSettings.blackSystemApps;
        Set<String> whiteAppSet = GlobalVars.applicationSettings.whiteApps;
        Map<String, Integer> backgroundLevelAppMap = GlobalVars.applicationSettings.backgroundLevelApps;
        Set<String> socketAppSet = GlobalVars.applicationSettings.socketApps;
        Set<String> netReceiveAppSet = GlobalVars.applicationSettings.netReceiveApps;
        Set<String> networkCheckAppSet = GlobalVars.applicationSettings.networkCheckApps;
        Set<String> idleAppSet = GlobalVars.applicationSettings.idleApps;
        Set<String> killProcessSet = GlobalVars.applicationSettings.killProcessList;
        Set<String> whiteProcessSet = GlobalVars.applicationSettings.whiteProcessList;
        Map<String, Integer> intervalUnfreezeAppSet = GlobalVars.applicationSettings.intervalUnfreezeApps;
        Set<String> backgroundPlayAppSet = GlobalVars.applicationSettings.backgroundPlayApps;
        Set<String> disabledBackgroundPlayAppSet = GlobalVars.applicationSettings.disabledBackgroundPlayApps;
        Set<String> backgroundIntentAppSet = GlobalVars.applicationSettings.backgroundIntentApps;
        Set<String> notificationKeepAppSet = GlobalVars.applicationSettings.notificationKeepApps;
        Map<String, Integer> locationCheckAppMap = GlobalVars.applicationSettings.locationCheckApps;
        Set<String> ignoreRecordingAppSet = GlobalVars.applicationSettings.ignoreRecordingApps;
        Set<String> bluetoothCheckAppSet = GlobalVars.applicationSettings.bluetoothCheckApps;
        Set<String> ignoreBinderAppSet = GlobalVars.applicationSettings.ignoreBinderApps;
        Set<String> binderFreezeAppSet = GlobalVars.applicationSettings.binderFreezeApps;
        Map<String, Integer> oomAppMap = GlobalVars.applicationSettings.oomPriorityApps;
        Map<String, List<String>> killProcessMap = killProcessSet.stream().collect(Collectors.groupingBy(proc -> proc.contains(":") ? proc.split(":")[0] + "#" + proc.split("#")[1] : proc));
        Map<String, List<String>> whiteProcessMap = whiteProcessSet.stream().collect(Collectors.groupingBy(proc -> proc.contains(":") ? proc.split(":")[0] + "#" + proc.split("#")[1] : proc));
        List<AppItem> appItemList = new ArrayList<>();

        PackageManager packageManager = context.getPackageManager();

        UserManager userManager = (UserManager) context.getSystemService(Context.USER_SERVICE);

        for (UserHandle userHandle : userManager.getUserProfiles()) {
            int userId = userHandle.hashCode();

            List<PackageInfo> installedPackages = getCachedApplicationCatalog(context, userId);

            for (PackageInfo installedPackage : installedPackages) {
                ApplicationInfo applicationInfo = installedPackage.applicationInfo;
                if (applicationInfo == null || !applicationInfo.enabled || isImportantSystemApp(applicationInfo))
                    continue;

                if (SettingsConfigChecker.isIgnoreXposedModule() && isXposed(applicationInfo))
                    continue;

                String packageName = installedPackage.packageName;
                if (CommonConstants.isWhitelistApps(packageName) || CommonConstants.isImportantSystemApps(packageName))
                    continue;

                boolean isSystem = PackageUtils.isSystemUIChecker(context, installedPackage);
                if ((type == 1 && isSystem) || (type == 2 && !isSystem))
                    continue;

                String appName = loadCachedApplicationLabel(packageManager, installedPackage, userId);
                if (text != null && !text.isEmpty() && !appName.toLowerCase().contains(text.toLowerCase()) && !packageName.toLowerCase().contains(text.toLowerCase()))
                    continue;

                // Icons are decoded lazily only for visible Compose rows. Decoding every installed
                // app here makes the first list frame and mode switches unnecessarily expensive.
                Drawable appIcon = packageManager.getDefaultActivityIcon();

                String key = toConfigKey(userId, packageName, true);
                boolean isWhite = whiteAppSet.contains(key);
                boolean isBlack = blackAppSet.contains(key);
                boolean isSocket = socketAppSet.contains(key);
                boolean isNetReceive = netReceiveAppSet.contains(key);
                boolean isNetworkCheck = networkCheckAppSet.contains(key);
                boolean isNetworkSentinel = isPushBroadcastUnfreezeEnabled(key);
                boolean isIdle = idleAppSet.contains(key);
                boolean isIntervalUnfreeze = intervalUnfreezeAppSet.containsKey(key);
                int intervalUnfreezeDelay = isIntervalUnfreeze ? Objects.requireNonNullElse(intervalUnfreezeAppSet.get(key), 0) : 0;
                boolean isBinder = binderFreezeAppSet.contains(key);
                boolean isBackgroundIntent = backgroundIntentAppSet.contains(key);
                boolean isBackgroundPlay = backgroundPlayAppSet.contains(key);
                boolean isDisabledBackgroundPlay = disabledBackgroundPlayAppSet.contains(key);
                boolean isForceNoExempt = isForceNoExemptPolicy(key);
                boolean isNotificationKeep = notificationKeepAppSet.contains(key);
                boolean isIgnoreRecording = ignoreRecordingAppSet.contains(key);
                boolean isBluetoothCheck = bluetoothCheckAppSet.contains(key);
                boolean isIgnoreBinder = ignoreBinderAppSet.contains(key);

                int oom = configuredOomAdj(oomAppMap, key);

                int backgroundLevel = 0;
                if (backgroundLevelAppMap.containsKey(key)) {
                    Integer level = backgroundLevelAppMap.get(key);
                    backgroundLevel = Objects.requireNonNullElse(level, 0);
                }

                int locationCheck = 0;
                if (locationCheckAppMap.containsKey(key)) {
                    Integer level = locationCheckAppMap.get(key);
                    locationCheck = Objects.requireNonNullElse(level, 0);
                }

                int killProcCount = killProcessMap.computeIfAbsent(key, k -> new ArrayList<>()).size();
                int whiteProcCount = whiteProcessMap.computeIfAbsent(key, k -> new ArrayList<>()).size();
                AppItem appItem = AppItem.createApp(appName, packageName, userId, appIcon, installedPackage, oom, isWhite, isBlack, backgroundLevel, isIntervalUnfreeze, intervalUnfreezeDelay, isBinder, isBackgroundPlay, isDisabledBackgroundPlay, isForceNoExempt, isBackgroundIntent, isNotificationKeep, locationCheck, isIgnoreRecording, isBluetoothCheck, isIgnoreBinder, isSocket, isNetReceive, isNetworkCheck, isNetworkSentinel, isIdle, killProcCount, whiteProcCount);
                appItem.setCustomSettingLabels(customSettingLabels(appItem, key, isSystem));
                appItemList.add(appItem);
            }
        }

        if (!appItemList.isEmpty()) {
            boolean isGlobalBinderFreeze = SettingsConfigChecker.isBinderFreeze();
            boolean isGlobalBackgroundIntent = SettingsConfigChecker.isBackgroundIntent();
            boolean isProMode = SettingsConfigChecker.isProMode();
            boolean isLiteMode = SettingsConfigChecker.isLiteMode();
            
            Comparator<AppItem> comparator = SettingsConfigChecker.isFullyAutomatic() ? Comparator.comparing(AppItem::isNo)
                    .thenComparing(item -> !isSystemUIChecker(context, item.getPackageInfo()) && item.isWhite())
                    .thenComparing(item -> isSystemUIChecker(context, item.getPackageInfo()) && item.isBlack())
                    .thenComparing(AppItem::isBluetoothCheck)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Game)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Music)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Map)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Accessibility)
                    .thenComparing(item -> item.getCategory() != AppItem.Category.Undefined)
                    .thenComparing(item -> item.getUserId() == getUserId(Process.myUid()))
                    : Comparator.comparing(AppItem::isNo)
                    .thenComparing(item -> !isSystemUIChecker(context, item.getPackageInfo()) && item.isWhite())
                    .thenComparing(item -> isSystemUIChecker(context, item.getPackageInfo()) && item.isBlack())
                    .thenComparing(item -> item.getBackgroundLevel() != 0 && isProMode)
                    .thenComparing(item -> item.isIntervalUnfreeze() && isProMode)
                    .thenComparing(AppItem::isDisabledBackgroundPlay)
                    .thenComparing(item -> item.isBackgroundPlay() && isProMode)
                    .thenComparing(item -> item.isNotificationKeep() && !isLiteMode)
                    .thenComparing(AppItem::isBluetoothCheck)
                    .thenComparing(item -> item.isNetworkCheck() && !isLiteMode)
                    .thenComparing(AppItem::isNetworkSentinel)
                    .thenComparing(item -> item.getLocationCheck() != 0 && isProMode)
                    .thenComparing(item -> item.isIgnoreRecording() && isProMode)
                    .thenComparing(AppItem::isIgnoreBinder)
                    .thenComparing(AppItem::isSocket)
                    .thenComparing(item -> item.isIdle() && (BatteryOptModeChecker.getBatteryOptMode() == BatteryOptModeChecker.BatteryOptMode.AUTO || BatteryOptModeChecker.getBatteryOptMode() == BatteryOptModeChecker.BatteryOptMode.FULL))
                    .thenComparing(item -> item.getOomLevel() != 0 && isProMode)
                    .thenComparing(item -> isLiteMode ? 0 : item.getWhiteProcCount())
                    .thenComparing(item -> isLiteMode ? 0 : item.getKillProcCount())
                    .thenComparing(item -> !isGlobalBinderFreeze && item.isBinderFreeze())
                    .thenComparing(item -> !isGlobalBackgroundIntent && item.isBackgroundIntent())
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Game)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Music)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Map)
                    .thenComparing(item -> item.getCategory() == AppItem.Category.Accessibility)
                    .thenComparing(item -> item.getCategory() != AppItem.Category.Undefined)
                    .thenComparing(item -> item.getUserId() == getUserId(Process.myUid()));

            Comparator<AppItem> customFirst = Comparator.comparing(item -> !item.getCustomSettingLabels().isEmpty());
            appItemList.sort(customFirst.thenComparing(comparator).reversed());
        }
        return appItemList;
    }

    private static boolean isPushBroadcastUnfreezeEnabled(String key) {
        var global = GlobalVars.globalSettings;
        var apps = GlobalVars.applicationSettings;
        return PushBroadcastPreference.enabled(global.pushBroadcastUnfreeze, global.ignorePushBroadcasts,
                apps.networkSentinelApps, apps.pushBroadcastOverrides, key);
    }

    private static List<Integer> customSettingLabels(AppItem app, String key, boolean system) {
        var global = GlobalVars.globalSettings;
        var apps = GlobalVars.applicationSettings;
        var labels = new ArrayList<Integer>();
        if (app.isBlack() && system) labels.add(R.string.black_app);
        if (app.isWhite() && !system) labels.add(R.string.white_app);
        if (app.isForceNoExempt()) labels.add(R.string.force_no_exempt);
        else if (app.getBackgroundLevel() == 2) labels.add(R.string.foreground_service);
        if (app.isDisabledBackgroundPlay()) labels.add(R.string.disable_background_play);
        else if (app.isBackgroundPlay()) labels.add(R.string.background_play);
        if (app.isNetworkSentinel() != global.pushBroadcastUnfreeze)
            labels.add(app.isNetworkSentinel() ? R.string.network_sentinel : R.string.disable_push_broadcast_unfreeze);
        if (apps.limitedFrozenWakeApps.contains(key)) labels.add(R.string.limit_frozen_background_wakes);
        if (app.isNetReceive()) labels.add(R.string.netreceive_unfreeze);
        if (app.isSocket() || app.isNetworkCheck()) labels.add(R.string.app_background_network_protection);
        if (app.isIntervalUnfreeze()) labels.add(R.string.interval_unfreeze);
        if (app.isBackgroundIntent()) labels.add(global.backgroundIntent
                ? R.string.background_intent_ignore_process : R.string.background_intent_process);
        if (app.getLocationCheck() != 0) labels.add(R.string.location_check);
        if (app.isIgnoreRecording()) labels.add(R.string.ignore_recording);
        if (app.isIgnoreBinder()) labels.add(R.string.ignore_binder);
        if (app.isBinderFreeze() && !global.binderFreeze) labels.add(R.string.binder_freeze_process);
        if (app.isBluetoothCheck()) labels.add(R.string.bluetooth_check);
        if (app.isNotificationKeep()) labels.add(R.string.notification_keep_ignore);
        var batteryMode = BatteryOptModeChecker.getBatteryOptMode();
        if (app.isIdle() && (batteryMode == BatteryOptModeChecker.BatteryOptMode.AUTO
                || batteryMode == BatteryOptModeChecker.BatteryOptMode.FULL)) labels.add(R.string.battery_opt);
        if (app.getOomLevel() != Integer.MIN_VALUE && app.getOomLevel() != global.globalBackgroundOomAdj)
            labels.add(R.string.oom_level);
        Boolean linked = apps.linkSharedUid.get(key);
        if (app.getWhiteProcCount() > 0 || app.getKillProcCount() > 0
                || (linked != null && linked != global.compatibleMode)) labels.add(R.string.other_config);
        return List.copyOf(labels);
    }

    public static AppInfo getProcessSet(Context context, String packageName, String userIdStr) {
        AppInfo appInfo = new AppInfo();
        try {
            int userId = Integer.parseInt(userIdStr);
            PackageManager packageManager = context.getPackageManager();
            PackageInfo packageInfo = getPackageInfoAsUser(packageManager, packageName, PackageManager.GET_SIGNING_CERTIFICATES |
                    PackageManager.GET_ACTIVITIES |
                    PackageManager.GET_SERVICES |
                    PackageManager.GET_RECEIVERS |
                    PackageManager.GET_PROVIDERS, userId);
            if (packageInfo == null)
                return null;
            appInfo.setPackageInfo(packageInfo);
            Set<String> processSet = new LinkedHashSet<>();
            List<ComponentInfo> componentInfoList = new ArrayList<>();
            if (packageInfo.activities != null) {
                componentInfoList.addAll(Arrays.asList(packageInfo.activities));
            }
            if (packageInfo.services != null) {
                componentInfoList.addAll(Arrays.asList(packageInfo.services));
            }
            if (packageInfo.receivers != null) {
                componentInfoList.addAll(Arrays.asList(packageInfo.receivers));
            }
            if (packageInfo.providers != null) {
                componentInfoList.addAll(Arrays.asList(packageInfo.providers));
            }
            for (ComponentInfo componentInfo : componentInfoList) {
                String processName = componentInfo.processName;
                if (processName != null) {
                    processSet.add(absoluteProcessName(packageName, processName));
                }
            }
            String key = toConfigKey(userId, packageName, true);
            appInfo.setProcessSet(processSet);
            boolean isSystem = PackageUtils.isSystemUIChecker(context, packageInfo);
            appInfo.setSystem(isSystem);
            if (isSystem) {
                Set<String> blackSystemAppConfig = GlobalVars.applicationSettings.blackSystemApps;
                appInfo.setBlack(blackSystemAppConfig.contains(key));
            }
            Map<String, Integer> oomPriorityAppMap = GlobalVars.applicationSettings.oomPriorityApps;
            Set<String> whiteAppConfig = GlobalVars.applicationSettings.whiteApps;
            Map<String, Integer> backgroundLevelAppMap = GlobalVars.applicationSettings.backgroundLevelApps;
            Set<String> socketAppConfig = GlobalVars.applicationSettings.socketApps;
            Set<String> netReceiveAppSet = GlobalVars.applicationSettings.netReceiveApps;
            Set<String> networkCheckAppSet = GlobalVars.applicationSettings.networkCheckApps;
            Set<String> idleAppConfig = GlobalVars.applicationSettings.idleApps;
            Set<String> backgroundPlayAppSet = GlobalVars.applicationSettings.backgroundPlayApps;
            Set<String> disabledBackgroundPlayAppSet = GlobalVars.applicationSettings.disabledBackgroundPlayApps;
            Map<String, Integer> intervalUnfreezeAppSet = GlobalVars.applicationSettings.intervalUnfreezeApps;
            Set<String> backgroundIntentAppSet = GlobalVars.applicationSettings.backgroundIntentApps;
            Set<String> notificationKeepAppSet = GlobalVars.applicationSettings.notificationKeepApps;
            Map<String, Integer> locationCheckAppMap = GlobalVars.applicationSettings.locationCheckApps;
            Set<String> ignoreRecordingAppSet = GlobalVars.applicationSettings.ignoreRecordingApps;
            Set<String> bluetoothCheckAppSet = GlobalVars.applicationSettings.bluetoothCheckApps;
            Set<String> ignoreBinderAppSet = GlobalVars.applicationSettings.ignoreBinderApps;
            Set<String> binderFreezeAppSet = GlobalVars.applicationSettings.binderFreezeApps;

            int oom = configuredOomAdj(oomPriorityAppMap, key);
            appInfo.setOomLevel(oom);

            int backgroundLevel = 0;
            if (backgroundLevelAppMap.containsKey(key)) {
                Integer level = backgroundLevelAppMap.get(key);
                backgroundLevel = Objects.requireNonNullElse(level, 0);
            }
            appInfo.setBackgroundLevel(backgroundLevel);

            int locationCheck = 0;
            if (locationCheckAppMap.containsKey(key)) {
                Integer level = locationCheckAppMap.get(key);
                locationCheck = Objects.requireNonNullElse(level, 0);
            }
            appInfo.setLocationCheck(locationCheck);
            appInfo.setBackgroundPlay(backgroundPlayAppSet.contains(key));
            appInfo.setDisabledBackgroundPlay(disabledBackgroundPlayAppSet.contains(key));
            appInfo.setForceNoExempt(isForceNoExemptPolicy(key));
            appInfo.setWhite(whiteAppConfig.contains(key));
            appInfo.setSocket(socketAppConfig.contains(key));
            appInfo.setNetReceive(netReceiveAppSet.contains(key));
            appInfo.setNetworkCheck(networkCheckAppSet.contains(key));
            appInfo.setNetworkSentinel(isPushBroadcastUnfreezeEnabled(key));
            appInfo.setIdle(idleAppConfig.contains(key));
            boolean intervalUnfreeze = intervalUnfreezeAppSet.containsKey(key);
            appInfo.setIntervalUnfreeze(intervalUnfreeze);
            if (intervalUnfreeze)
                appInfo.setIntervalUnfreezeDelay(Objects.requireNonNullElse(intervalUnfreezeAppSet.get(key), 0));
            appInfo.setBinderFreeze(binderFreezeAppSet.contains(key));
            appInfo.setBackgroundIntent(backgroundIntentAppSet.contains(key));
            appInfo.setNotificationKeep(notificationKeepAppSet.contains(key));
            appInfo.setIgnoreRecording(ignoreRecordingAppSet.contains(key));
            appInfo.setBluetoothCheck(bluetoothCheckAppSet.contains(key));
            appInfo.setIgnoreBinder(ignoreBinderAppSet.contains(key));
            Set<String> whiteProcessConfig = GlobalVars.applicationSettings.whiteProcessList;
            appInfo.setWhiteProcessSet(whiteProcessConfig);
            Set<String> killProcessConfig = GlobalVars.applicationSettings.killProcessList;
            appInfo.setKillProcessSet(killProcessConfig);
        } catch (NullPointerException ignored) {
        }
        return appInfo;
    }

    /**
     * 绝对进程名
     *
     * @param packageName 包名
     * @param processName 进程名
     */
    public static String absoluteProcessName(String packageName, String processName) {
        // 相对进程名
        if (processName.startsWith(".")) {
            // 拼成绝对进程名
            return packageName + ":" + processName.substring(1);
        } else {
            // 是绝对进程直接返回
            return processName;
        }
    }

    private static int configuredOomAdj(Map<String, Integer> settings, String key) {
        if (settings == null || key == null) {
            return Integer.MIN_VALUE;
        }
        Integer value = settings.get(key);
        if (value == null) {
            return Integer.MIN_VALUE;
        }
        int adj = value;
        if (GlobalVars.applicationSettings.oomAdjSchemaVersion
                < nep.timeline.cfreezer.configs.settings.ApplicationSettings.OOM_ADJ_SCHEMA_VERSION) {
            if (adj == 1) {
                adj = 799;
            } else if (adj == 2) {
                adj = 699;
            }
        }
        return adj >= 0 && adj <= 999 ? adj : Integer.MIN_VALUE;
    }

    /**
     * 转换成Key
     *
     * @param userId 用户ID
     * @param packageNameOrProcessName 包/进程名
     */
    public static String toKey(int userId, String packageNameOrProcessName) {
        return toKey(userId, packageNameOrProcessName, false);
    }

    public static String toKey(int userId, String packageNameOrProcessName, boolean keepUserId) {
        if (userId == 0 && !keepUserId)
            return packageNameOrProcessName;
        return packageNameOrProcessName + ":" + userId;
    }

    /**
     * 转换成配置文件Key
     *
     * @param userId 用户ID
     * @param packageNameOrProcessName 包/进程名
     */
    public static String toConfigKey(int userId, String packageNameOrProcessName, boolean keepUserId) {
        if (userId == 0 && !keepUserId)
            return packageNameOrProcessName;
        return packageNameOrProcessName + "#" + userId;
    }

    public static String toConfigKey(String userId, String packageNameOrProcessName, boolean keepUserId) {
        if (Integer.parseInt(userId) == 0 && !keepUserId)
            return packageNameOrProcessName;
        return packageNameOrProcessName + "#" + userId;
    }

    public static int getUserId(int uid) {
        return UserHandle.getUserHandleForUid(uid).hashCode();
    }

    public static boolean isSystemApp(ApplicationInfo applicationInfo) {
        return applicationInfo == null || (applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    public static boolean isImportantSystemApp(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return true;
        return applicationInfo.uid < Process.FIRST_APPLICATION_UID;
    }

    private static boolean hasModernModuleEntry(ApplicationInfo info) {
        if (info == null || info.sourceDir == null) {
            return false;
        }
        String[] apks;
        if (info.splitSourceDirs != null) {
            apks = Arrays.copyOf(info.splitSourceDirs, info.splitSourceDirs.length + 1);
            apks[info.splitSourceDirs.length] = info.sourceDir;
        } else apks = new String[]{info.sourceDir};
        for (var apk : apks) {
            try (ZipFile zip = new ZipFile(apk)) {
                if (zip.getEntry("META-INF/xposed/java_init.list") != null) {
                    return true;
                }
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    public static boolean isXposed(ApplicationInfo applicationInfo) {
        if (applicationInfo == null || CommonConstants.NATIVE_PACKAGE_NAME.equals(applicationInfo.packageName))
            return false;
        String packageName = applicationInfo.packageName;
        Boolean cached = XPOSED_MODULE_CACHE.getOrLoad(packageName, ignored -> {
            if (hasModernModuleEntry(applicationInfo))
                return true;
            Bundle metaData = applicationInfo.metaData;
            return metaData != null && metaData.containsKey("xposedminversion");
        });
        return Boolean.TRUE.equals(cached);
    }

    public static boolean categoryUndefined(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;
        return applicationInfo.category == ApplicationInfo.CATEGORY_UNDEFINED && !isGame(applicationInfo);
    }

    public static boolean isGame(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;
        return applicationInfo.category == ApplicationInfo.CATEGORY_GAME || (applicationInfo.flags & ApplicationInfo.FLAG_IS_GAME) != 0;
    }

    public static boolean isAudioOrVideo(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;
        return applicationInfo.category == ApplicationInfo.CATEGORY_AUDIO || applicationInfo.category == ApplicationInfo.CATEGORY_VIDEO;
    }

    public static boolean isMap(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;
        return applicationInfo.category == ApplicationInfo.CATEGORY_MAPS;
    }

    public static boolean isAccessibility(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || applicationInfo.category == ApplicationInfo.CATEGORY_ACCESSIBILITY;
    }

    public static boolean isSystemUIChecker(Context context, PackageInfo packageInfo) {
        if (context == null || packageInfo == null || packageInfo.applicationInfo == null)
            return false;
        String packageName = packageInfo.applicationInfo.packageName;
        Boolean cached = SYSTEM_APP_CACHE.getOrLoad(packageName, ignored -> {
            if (isSystemApp(packageInfo.applicationInfo) || CommonConstants.isSystemApps(packageName))
                return true;
            try {
                return isSystemSignature(context, packageInfo);
            } catch (Throwable throwable) {
                return false;
            }
        });
        return Boolean.TRUE.equals(cached);
    }

    public static String[] getPackagesForUidBinder(Context context, int uid) {
        try {
            return PackageBinder.getInstance().getPackagesForUid(uid);
        } catch (Throwable ignored) {
        }

        if (context == null)
            return null;

        PackageManager packageManager = context.getPackageManager();
        return packageManager.getPackagesForUid(uid);
    }
}
