package nep.timeline.cfreezer.hook.services;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import de.robv.android.xposed.XposedHelpers;
import lombok.Setter;

public class ActivityManagerService {
    @Setter
    public static volatile Object instance;

    public static Context getContext() {
        try {
            if (instance != null) {
                Context context = (Context) XposedHelpers.getObjectField(instance, "mContext");
                if (context != null) {
                    return context;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object current = XposedHelpers.callStaticMethod(activityThread, "currentActivityThread");
            return current == null ? null : (Context) XposedHelpers.callMethod(current, "getSystemContext");
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isReady() {
        return instance != null;
    }

    public static ApplicationInfo getApplicationInfo(String packageName, int userId) {
        try {
            Context context = getContext();
            if (context == null)
                return null;
            PackageManager packageManager = context.getPackageManager();
            if (packageManager == null)
                return null;
            return (ApplicationInfo) XposedHelpers.callMethod(packageManager, "getApplicationInfoAsUser", packageName, PackageManager.GET_META_DATA | PackageManager.GET_SIGNING_CERTIFICATES, userId);
        } catch (Throwable ignored) {

        }
        return null;
    }

    public static PackageInfo getPackageInfo(String packageName, int flags, int userId) {
        try {
            Context context = getContext();
            if (context == null)
                return null;
            PackageManager packageManager = context.getPackageManager();
            if (packageManager == null)
                return null;
            return (PackageInfo) XposedHelpers.callMethod(packageManager, "getPackageInfoAsUser", packageName, flags, userId);
        } catch (Throwable ignored) {

        }
        return null;
    }

    public static int getCurrentOrTargetUserId() {
        return (int) XposedHelpers.callMethod(XposedHelpers.getObjectField(instance, "mUserController"), "getCurrentOrTargetUserId");
    }

    public static String[] getPackagesForUid(int uid) {
        Context context = getContext();

        if (context == null)
            return null;

        PackageManager packageManager = context.getPackageManager();
        return packageManager.getPackagesForUid(uid);
    }

    /**
     * The live pid → ProcessRecord map, across the field moves this has seen.
     *
     * <p>Android 14 moved {@code mPidsSelfLocked} from {@code ActivityManagerService} into
     * {@code ProcessList}. Reading the old location throws, and because every caller treats that
     * as "nothing to do", process reconciliation silently became a no-op on newer builds — which is
     * how a dead process stayed in the published counts forever.
     */
    public static Object getPidsSelfLocked() {
        if (instance != null) {
            try {
                Object direct = XposedHelpers.getObjectField(instance, "mPidsSelfLocked");
                if (direct != null) {
                    return direct;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object processList = XposedHelpers.getObjectField(instance, "mProcessList");
                if (processList != null) {
                    Object moved = XposedHelpers.getObjectField(processList, "mPidsSelfLocked");
                    if (moved != null) {
                        return moved;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
