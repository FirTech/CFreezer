package nep.timeline.cfreezer.shared.util;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.AlarmClock;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Clock apps that should keep their alarms and timers while the freezer manages the device. */
public final class AlarmAppProtection {
    private static final Set<String> CLOCK_PACKAGES = Set.of(
            "com.android.deskclock", "com.google.android.deskclock", "com.miui.deskclock",
            "com.coloros.alarmclock", "com.oplus.alarmclock", "com.vivo.alarmclock",
            "com.huawei.deskclock", "com.sec.android.app.clockpackage"
    );
    private static volatile Set<String> installedPackages = Collections.emptySet();

    private AlarmAppProtection() {
    }

    public static boolean isProtected(String packageName) {
        return packageName != null
                && (CLOCK_PACKAGES.contains(packageName) || installedPackages.contains(packageName));
    }

    public static Set<String> installedPackages() {
        return installedPackages;
    }

    /** Query on policy application, so the freeze path only reads the cached set. */
    public static synchronized void refresh(Context context) {
        if (context == null) return;
        PackageManager manager = context.getPackageManager();
        if (manager == null) return;
        Set<String> packages = new LinkedHashSet<>();
        for (String name : CLOCK_PACKAGES) {
            try {
                if (manager.getApplicationInfo(name, 0).enabled) {
                    packages.add(name);
                }
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                // Firmware variants ship different clock packages.
            }
        }
        for (String action : new String[]{
                AlarmClock.ACTION_SET_ALARM, AlarmClock.ACTION_SET_TIMER, AlarmClock.ACTION_SHOW_ALARMS
        }) {
            try {
                for (ResolveInfo match : manager.queryIntentActivities(new Intent(action),
                        PackageManager.MATCH_SYSTEM_ONLY | PackageManager.MATCH_DEFAULT_ONLY)) {
                    ActivityInfo activity = match.activityInfo;
                    if (activity != null && activity.exported && !"android".equals(activity.packageName)
                            && DozeWhitelistRestorePolicy.isSafePackageName(activity.packageName)) {
                        packages.add(activity.packageName);
                    }
                }
            } catch (RuntimeException ignored) {
                // Known installed clock packages remain protected if the ROM rejects the query.
            }
        }
        installedPackages = Collections.unmodifiableSet(packages);
    }
}
