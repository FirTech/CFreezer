package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

final class LocalPackageTools {
    private static final Map<String, String> LABEL_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 128;
                }
            }
    );

    private LocalPackageTools() {
    }

    static int getPackageUid(Context context, String packageName, int userId) {
        PackageManager packageManager = context.getPackageManager();
        int publicUid = -1;
        try {
            ApplicationInfo info = packageManager.getApplicationInfo(packageName, 0);
            publicUid = info.uid;
            if (uidUserId(publicUid) == userId) {
                return publicUid;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }

        try {
            Method method = packageManager.getClass().getMethod("getPackageUidAsUser", String.class, int.class);
            Object result = method.invoke(packageManager, packageName, userId);
            if (result instanceof Integer) {
                return (Integer) result;
            }
        } catch (Throwable ignored) {
        }

        return publicUid;
    }

    static String getApplicationLabel(Context context, String packageName, int userId) {
        if (context == null || packageName == null) {
            return packageName;
        }
        String key = packageName + "#" + userId;
        String cached = LABEL_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            PackageManager packageManager = context.getPackageManager();
            ApplicationInfo info = packageManager.getApplicationInfo(packageName, 0);
            CharSequence label = info.loadLabel(packageManager);
            String value = label == null ? packageName : label.toString().trim();
            if (value.isEmpty()) {
                value = packageName;
            }
            LABEL_CACHE.put(key, value);
            return value;
        } catch (Throwable ignored) {
            LABEL_CACHE.put(key, packageName);
            return packageName;
        }
    }

    private static int uidUserId(int uid) {
        return uid / 100000;
    }
}
