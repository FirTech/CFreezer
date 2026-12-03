package nep.timeline.cfreezer.ui.page;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;

import java.util.LinkedHashMap;
import java.util.Map;

import nep.timeline.cfreezer.utils.PackageUtils;

/**
 * Resolves the display name and icon for a statistics row.
 *
 * <p>The per-application counters arrive as {@code package#userId} keys, which is not something a
 * person can read. Both lookups go through the caches {@code PackageUtils} already maintains for
 * the application list, so the dashboard adds no new package query path and no new icon cache:
 * the same icon that the list shows is the one the card shows.
 *
 * <p>Results are memoised because the cards recompose on every layout change, and a package query
 * per recomposition would be the one place where a passive dashboard could cost real work.
 */
public final class HomeAppIdentityResolver {
    private static final int EMPTY = 0;
    private static final Map<String, Resolved> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Resolved> eldest) {
            return size() > 128;
        }
    };

    private HomeAppIdentityResolver() {
    }

    /** What a row needs: the name to show and, when available, the icon to draw beside it. */
    public static final class Resolved {
        public final String label;
        public final Drawable icon;

        Resolved(String label, Drawable icon) {
            this.label = label == null || label.isEmpty() ? "" : label;
            this.icon = icon;
        }

        public boolean hasIcon() {
            return icon != null;
        }
    }

    /**
     * A cache lookup that never starts a package query. Used as a composable's initial value so a
     * row that has already been resolved draws its real identity on the first frame.
     */
    public static Resolved peek(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        synchronized (CACHE) {
            return CACHE.get(key);
        }
    }

    /**
     * @param key the {@code package#userId} key the core publishes
     * @return the resolved identity; never null, so the caller can render without a null check
     */
    public static Resolved resolve(Context context, String key) {
        if (context == null || key == null || key.isEmpty()) {
            return new Resolved("", null);
        }
        synchronized (CACHE) {
            Resolved cached = CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        Resolved resolved = lookup(context, key);
        synchronized (CACHE) {
            CACHE.put(key, resolved);
        }
        return resolved;
    }

    /** Formats a row title: the application name when known, the package name otherwise. */
    public static String displayLabel(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        int separator = key.lastIndexOf('#');
        return separator > 0 ? key.substring(0, separator) : key;
    }

    static void clearCacheForTests() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    private static Resolved lookup(Context context, String key) {
        String packageName = displayLabel(key);
        int userId = parseUserId(key);
        String fallback = packageName;
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = PackageUtils.getPackageInfoAsUser(manager, packageName, 0, userId);
            if (info == null) {
                return new Resolved(fallback, null);
            }
            ApplicationInfo applicationInfo = info.applicationInfo;
            String label = fallback;
            if (applicationInfo != null) {
                label = applicationInfo.loadLabel(manager).toString().trim();
                if (label.isEmpty()) {
                    label = fallback;
                }
            }
            Bitmap bitmap = PackageUtils.loadCachedAppIconBitmap(context, info, userId);
            Drawable icon = bitmap != null
                    ? new android.graphics.drawable.BitmapDrawable(context.getResources(), bitmap)
                    : PackageUtils.loadCachedAppIcon(context, info, userId);
            return new Resolved(label, icon);
        } catch (Throwable ignored) {
            return new Resolved(fallback, null);
        }
    }

    static int parseUserId(String key) {
        if (key == null) {
            return 0;
        }
        int separator = key.lastIndexOf('#');
        if (separator < 0 || separator == key.length() - 1) {
            return 0;
        }
        try {
            return Integer.parseInt(key.substring(separator + 1).trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
