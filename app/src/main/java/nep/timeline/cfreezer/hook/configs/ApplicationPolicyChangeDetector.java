package nep.timeline.cfreezer.hook.configs;

import java.util.Map;
import java.util.Set;

import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;

/** Identifies per-app changes that require an immediate freeze policy re-evaluation. */
final class ApplicationPolicyChangeDetector {
    private ApplicationPolicyChangeDetector() {
    }

    static boolean hasRuntimeFreezePolicyChanged(
            ApplicationSettings before,
            ApplicationSettings after,
            String packageName,
            int userId
    ) {
        return hasRuntimeFreezePolicyChanged(before, after, packageName, userId, null);
    }

    static boolean hasRuntimeFreezePolicyChanged(
            ApplicationSettings before,
            ApplicationSettings after,
            String packageName,
            int userId,
            String[] packagesForUid
    ) {
        if (hasRuntimeFreezePolicyChangedForPackage(before, after, packageName, userId)) {
            return true;
        }
        if (packagesForUid == null) {
            return false;
        }
        for (String packageForUid : packagesForUid) {
            if (packageForUid != null
                    && !packageForUid.equals(packageName)
                    && hasRuntimeFreezePolicyChangedForPackage(before, after, packageForUid, userId)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasProcessPolicyChanged(
            ApplicationSettings before,
            ApplicationSettings after,
            String processName,
            int userId
    ) {
        if (processName == null || processName.isEmpty()) {
            return false;
        }
        String key = processName + "#" + userId;
        return setValueChanged(before == null ? null : before.whiteProcessList,
                after == null ? null : after.whiteProcessList, key)
                || setValueChanged(before == null ? null : before.killProcessList,
                after == null ? null : after.killProcessList, key);
    }

    private static boolean hasRuntimeFreezePolicyChangedForPackage(
            ApplicationSettings before,
            ApplicationSettings after,
            String packageName,
            int userId
    ) {
        if (packageName == null) {
            return false;
        }
        String key = packageName + "#" + userId;
        return setValueChanged(before == null ? null : before.whiteApps, after == null ? null : after.whiteApps, key)
                || setValueChanged(before == null ? null : before.blackSystemApps, after == null ? null : after.blackSystemApps, key)
                || setValueChanged(before == null ? null : before.disabledBackgroundPlayApps, after == null ? null : after.disabledBackgroundPlayApps, key)
                || setValueChanged(before == null ? null : before.forceNoExemptApps, after == null ? null : after.forceNoExemptApps, key)
                || mapValueChanged(before == null ? null : before.locationCheckApps, after == null ? null : after.locationCheckApps, key)
                || setValueChanged(before == null ? null : before.ignoreRecordingApps, after == null ? null : after.ignoreRecordingApps, key)
                || mapValueChanged(before == null ? null : before.backgroundLevelApps, after == null ? null : after.backgroundLevelApps, key)
                || mapValueChanged(before == null ? null : before.intervalUnfreezeApps, after == null ? null : after.intervalUnfreezeApps, key);
    }

    private static boolean setValueChanged(Set<String> before, Set<String> after, String key) {
        return contains(before, key) != contains(after, key);
    }

    private static boolean mapValueChanged(Map<String, Integer> before, Map<String, Integer> after, String key) {
        Integer beforeValue = before == null ? null : before.get(key);
        Integer afterValue = after == null ? null : after.get(key);
        return beforeValue == null ? afterValue != null : !beforeValue.equals(afterValue);
    }

    private static boolean contains(Set<String> values, String key) {
        return values != null && values.contains(key);
    }
}
