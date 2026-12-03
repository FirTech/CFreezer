package nep.timeline.cfreezer.utils;

import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.LauncherUserInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;

import java.util.List;

/** Uses the launcher's activity artwork and adds the target profile's badge exactly once. */
final class LauncherProfileIcon {
    private LauncherProfileIcon() {}

    static Drawable activityIcon(Context context, String packageName, UserHandle user) {
        LauncherApps launcher = context.getSystemService(LauncherApps.class);
        try {
            if (launcher != null) {
                List<LauncherActivityInfo> activities = launcher.getActivityList(packageName, user);
                if (!activities.isEmpty()) {
                    return activities.get(0).getIcon(0);
                }
            }
        } catch (RuntimeException ignored) {
            // OEM launchers can access profiles that a normal app cannot query.
        }
        return null;
    }

    static Drawable withBadge(Context context, Drawable icon, UserHandle user, int userId) {
        if (user.equals(Process.myUserHandle())) return icon;
        PackageManager pm = context.getPackageManager();
        Drawable badge = xspaceBadge(pm, context.getSystemService(LauncherApps.class), user, userId);
        if (badge != null) {
            // Xiaomi Home places its single-cell clone mark on the lower left, even in RTL.
            LayerDrawable result = new LayerDrawable(new Drawable[]{
                    icon, new InsetDrawable(badge, 0f, 0.65f, 0.65f, 0f)});
            result.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
            return result;
        }
        try {
            return pm.getUserBadgedIcon(icon, user);
        } catch (RuntimeException ignored) {
            return icon;
        }
    }

    private static Drawable xspaceBadge(PackageManager pm, LauncherApps launcher, UserHandle user, int userId) {
        try {
            ResolveInfo home = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            if (home == null || home.activityInfo == null || !"com.miui.home".equals(home.activityInfo.packageName)
                    || !isXspace(launcher, user, userId)) return null;
            Resources res = pm.getResourcesForApplication(home.activityInfo.applicationInfo);
            int id = res.getIdentifier("ic_corp_icon_xspace_single", "drawable", home.activityInfo.packageName);
            return id == 0 ? null : res.getDrawable(id, null);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isXspace(LauncherApps launcher, UserHandle user, int userId) {
        if (Build.VERSION.SDK_INT >= 35 && launcher != null) {
            try {
                LauncherUserInfo info = launcher.getLauncherUserInfo(user);
                if (info != null) return UserManager.USER_TYPE_PROFILE_CLONE.equals(info.getUserType());
            } catch (RuntimeException ignored) {
                // Some Xiaomi versions expose profile type only to the default launcher.
            }
        }
        // Only used with Xiaomi Home and its own XSpace badge asset.
        return userId == 999;
    }
}
