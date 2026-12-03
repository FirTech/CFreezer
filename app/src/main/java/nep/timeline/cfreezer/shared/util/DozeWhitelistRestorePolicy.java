package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Which packages the module must put back on the device-idle whitelist after a reboot.
 *
 * <p>MIUI rebuilds the whitelist while booting and silently drops entries written before that
 * rebuild, so the list has to be re-applied more than once, from a process that is alive at boot.
 * The set itself is small and purely derived:
 *
 * The manager and core restore network-wake apps and the installed clock and alarm apps
 * discovered on this device.
 */
public final class DozeWhitelistRestorePolicy {
    private DozeWhitelistRestorePolicy() {
    }

    /** The packages the module restores on this device. */
    public static List<String> plan(Collection<String> networkReceiveKeys) {
        return plan(networkReceiveKeys, AlarmAppProtection.installedPackages());
    }

    static List<String> plan(Collection<String> networkReceiveKeys, Collection<String> clockPackages) {
        Set<String> packages = new LinkedHashSet<>();
        packages.addAll(packagesFromKeys(networkReceiveKeys));
        packages.addAll(clockPackages);
        packages.removeIf(name -> !isSafePackageName(name));
        return new ArrayList<>(packages);
    }

    public static Set<String> packagesFromKeys(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> packages = new LinkedHashSet<>();
        for (String key : keys) {
            String packageName = packageNameFromKey(key);
            if (packageName != null) {
                packages.add(packageName);
            }
        }
        return packages;
    }

    static String packageNameFromKey(String key) {
        if (key == null) {
            return null;
        }
        String packageName = key;
        int separator = packageName.indexOf('#');
        if (separator >= 0) {
            packageName = packageName.substring(0, separator);
        }
        packageName = packageName.trim();
        return packageName.isEmpty() ? null : packageName;
    }

    /** Two or more dot-separated segments of letters, digits and underscores. */
    public static boolean isSafePackageName(String candidate) {
        if (candidate == null) {
            return false;
        }
        String name = candidate.trim();
        if (name.isEmpty() || name.length() > 255 || !name.contains(".")) {
            return false;
        }
        boolean segmentStart = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '.') {
                if (segmentStart) {
                    return false;
                }
                segmentStart = true;
                continue;
            }
            boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
            boolean digit = c >= '0' && c <= '9';
            if (!letter && !digit) {
                return false;
            }
            if (segmentStart && digit) {
                return false;
            }
            segmentStart = false;
        }
        return !segmentStart;
    }
}
