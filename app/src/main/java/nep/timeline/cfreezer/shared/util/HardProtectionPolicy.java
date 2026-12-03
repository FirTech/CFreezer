package nep.timeline.cfreezer.shared.util;

import java.util.Set;

/** Packages whose suspension can break framework availability or emergency telephony. */
public final class HardProtectionPolicy {
    private static final Set<String> PACKAGES = Set.of(
            "nep.timeline.cfreezer",
            "android",
            "com.android.shell",
            "com.android.systemui",
            "miui.systemui.plugin",
            "com.android.phone",
            "com.android.server.telecom"
    );

    private HardProtectionPolicy() {
    }

    public static boolean isHardProtectedPackage(String packageName) {
        return packageName != null
                && (PACKAGES.contains(packageName) || AlarmAppProtection.isProtected(packageName));
    }
}
