package nep.timeline.cfreezer.hook.utils;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.services.ActivityManagerService;

public final class SpecialServicePolicy {
    private static final String NONE = "";
    private static final long CACHE_TTL_MS = 5000L;
    private static final long TEMPORARY_SERVICE_CACHE_TTL_MS = 300_000L;
    private static final Map<String, TimedReason> CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, EnabledAccessibilityCache> ACCESSIBILITY_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, TimedString> AUTOFILL_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, TimedReason> TEMPORARY_SERVICE_CACHE = new ConcurrentHashMap<>();

    private SpecialServicePolicy() {
    }

    public static String protectionReason(String packageName, int userId) {
        if (packageName == null)
            return null;
        // Checked before the cache: a session can open and close inside the cache TTL.
        if (AutofillSessionRegistry.hasActiveSession(packageName, userId))
            return "自动填充";
        long now = android.os.SystemClock.elapsedRealtime();
        String key = packageName + "#" + userId;
        TimedReason cached = CACHE.get(key);
        if (cached != null && isCacheFresh(cached.updatedAtMs, now))
            return NONE.equals(cached.reason) ? null : cached.reason;

        PackageInfo packageInfo = ActivityManagerService.getPackageInfo(packageName, PackageManager.GET_SERVICES, userId);
        String reason = protectionReason(packageInfo, enabledAccessibilityPackages(userId));
        CACHE.put(key, new TimedReason(now, reason == null ? NONE : reason));
        return reason;
    }

    static boolean isCacheFresh(long updatedAtMs, long nowMs) {
        return nowMs >= updatedAtMs && nowMs - updatedAtMs < CACHE_TTL_MS;
    }

    public static String protectionReason(PackageInfo packageInfo, Set<String> enabledAccessibilityPackages) {
        if (packageInfo == null || enabledAccessibilityPackages == null || packageInfo.packageName == null
                || !enabledAccessibilityPackages.contains(packageInfo.packageName))
            return null;
        return declaresAccessibilityService(packageInfo) ? "无障碍" : null;
    }

    static boolean declaresAccessibilityService(PackageInfo packageInfo) {
        if (packageInfo == null || packageInfo.services == null) return false;
        for (ServiceInfo service : packageInfo.services) {
            if (service != null && Manifest.permission.BIND_ACCESSIBILITY_SERVICE.equals(service.permission))
                return true;
        }
        return false;
    }

    /**
     * Returns a short-lived service-session reason. This is deliberately not part of the static
     * freezer protection list: a configured autofill or credential provider is thawed only when
     * the framework actually reaches one of its providers.
     */
    public static String temporaryServiceReason(PackageInfo packageInfo, int userId) {
        if (packageInfo == null || packageInfo.packageName == null) {
            return null;
        }
        if (packageInfo.packageName.equals(activeAutofillPackage(userId))) {
            return "Autofill";
        }
        if (packageInfo.services == null) {
            return null;
        }
        for (ServiceInfo service : packageInfo.services) {
            if (service != null && "android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE".equals(service.permission)) {
                return "Credential";
            }
        }
        return null;
    }

    /**
     * Provider access is a system-server hot path. Resolve the dynamic autofill package cheaply,
     * then cache the static credential-provider classification instead of re-reading package
     * services for every provider call.
     */
    public static String temporaryServiceReason(String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        if (packageName.equals(activeAutofillPackage(userId))) {
            return "Autofill";
        }

        long now = android.os.SystemClock.elapsedRealtime();
        String key = packageName + "#" + userId;
        TimedReason cached = TEMPORARY_SERVICE_CACHE.get(key);
        if (cached != null && now >= cached.updatedAtMs
                && now - cached.updatedAtMs < TEMPORARY_SERVICE_CACHE_TTL_MS) {
            return NONE.equals(cached.reason) ? null : cached.reason;
        }

        PackageInfo packageInfo = ActivityManagerService.getPackageInfo(
                packageName,
                PackageManager.GET_SERVICES,
                userId
        );
        String reason = credentialProviderReason(packageInfo);
        TEMPORARY_SERVICE_CACHE.put(key, new TimedReason(now, reason == null ? NONE : reason));
        return reason;
    }

    static String credentialProviderReason(PackageInfo packageInfo) {
        if (packageInfo == null || packageInfo.services == null) {
            return null;
        }
        for (ServiceInfo service : packageInfo.services) {
            if (service != null && "android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE".equals(service.permission)) {
                return "Credential";
            }
        }
        return null;
    }

    private static Set<String> enabledAccessibilityPackages(int userId) {
        long now = android.os.SystemClock.elapsedRealtime();
        EnabledAccessibilityCache cached = ACCESSIBILITY_CACHE.get(userId);
        if (cached != null && isCacheFresh(cached.updatedAtMs, now))
            return cached.packages;

        Set<String> packages = readEnabledAccessibilityPackages(userId);
        ACCESSIBILITY_CACHE.put(userId, new EnabledAccessibilityCache(now, packages));
        CACHE.clear();
        return packages;
    }

    /** The autofill provider configured for this user, or null when none is selected. */
    public static String configuredAutofillPackage(int userId) {
        return activeAutofillPackage(userId);
    }

    private static String activeAutofillPackage(int userId) {
        long now = android.os.SystemClock.elapsedRealtime();
        TimedString cached = AUTOFILL_CACHE.get(userId);
        if (cached != null && isCacheFresh(cached.updatedAtMs, now)) {
            return cached.value;
        }
        String packageName = null;
        try {
            Context context = ActivityManagerService.getContext();
            String flattened = context == null ? null : readSecureStringForUser(
                    context,
                    "autofill_service",
                    userId
            );
            ComponentName component = ComponentName.unflattenFromString(flattened);
            if (component != null) {
                packageName = component.getPackageName();
            }
        } catch (Throwable ignored) {
        }
        AUTOFILL_CACHE.put(userId, new TimedString(now, packageName));
        return packageName;
    }

    private static Set<String> readEnabledAccessibilityPackages(int userId) {
        Set<String> packages = new HashSet<>();
        try {
            Context context = ActivityManagerService.getContext();
            if (context == null)
                return packages;
            String enabledServices = readSecureStringForUser(
                    context,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    userId
            );
            if (enabledServices == null || enabledServices.isEmpty())
                return packages;
            for (String service : enabledServices.split(":")) {
                ComponentName componentName = ComponentName.unflattenFromString(service);
                if (componentName != null)
                    packages.add(componentName.getPackageName());
            }
        } catch (Throwable ignored) {
        }
        return packages;
    }

    static String readSecureStringForUser(Context context, String name, int userId) {
        try {
            Method method = Settings.Secure.class.getDeclaredMethod(
                    "getStringForUser",
                    android.content.ContentResolver.class,
                    String.class,
                    int.class
            );
            Object value = method.invoke(null, context.getContentResolver(), name, userId);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return Settings.Secure.getString(context.getContentResolver(), name);
        }
    }

    private static final class EnabledAccessibilityCache {
        private final long updatedAtMs;
        private final Set<String> packages;

        private EnabledAccessibilityCache(long updatedAtMs, Set<String> packages) {
            this.updatedAtMs = updatedAtMs;
            this.packages = packages;
        }
    }

    private static final class TimedReason {
        private final long updatedAtMs;
        private final String reason;

        private TimedReason(long updatedAtMs, String reason) {
            this.updatedAtMs = updatedAtMs;
            this.reason = reason;
        }
    }

    private static final class TimedString {
        private final long updatedAtMs;
        private final String value;

        private TimedString(long updatedAtMs, String value) {
            this.updatedAtMs = updatedAtMs;
            this.value = value;
        }
    }
}
