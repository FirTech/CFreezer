package nep.timeline.cfreezer.hook.services;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

public class AppService {
    private static final Map<Integer, Map<String, AppRecord>> APP_RECORD_MAP = new ConcurrentHashMap<>();
    private static final Map<Integer, List<AppRecord>> UID_RECORD_MAP = new ConcurrentHashMap<>();
    private static final List<AppRecord> NO_RECORDS = Collections.emptyList();

    public static AppRecord get(String packageName, int userId) {
        if (packageName == null || packageName.equals("android"))
            return null;

        Map<String, AppRecord> appRecords = APP_RECORD_MAP.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());

        if (appRecords.containsKey(packageName))
            return appRecords.get(packageName);

        ApplicationInfo applicationInfo = ActivityManagerService.getApplicationInfo(packageName, userId);
        if (applicationInfo == null)
            return null;

        return cacheRecord(appRecords, packageName, applicationInfo);
    }

    /**
     * Process-path lookup that also validates the cached record against the live ApplicationInfo.
     * An uninstall + reinstall assigns a new UID under the same package name; without this check the
     * cached record keeps the old UID and every new process fails shouldManageProcessUid(), so the
     * app is never frozen again until reboot (observed on API 36: UID 10159 -> 10160).
     */
    public static AppRecord get(String packageName, int userId, ApplicationInfo liveInfo) {
        if (packageName == null || packageName.equals("android"))
            return null;
        if (liveInfo == null)
            return get(packageName, userId);
        Map<String, AppRecord> appRecords = APP_RECORD_MAP.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());
        return resolveForUid(appRecords, packageName, liveInfo.uid,
                AppRecord::getUid,
                () -> new AppRecord(liveInfo),
                staleUid -> {
                    // Drop both UID-index entries: the old UID is gone, and the new UID may already
                    // have been indexed against the stale record via getByUid().
                    UID_RECORD_MAP.remove(staleUid);
                    UID_RECORD_MAP.remove(liveInfo.uid);
                });
    }

    interface UidOf<T> {
        int uid(T entry);
    }

    interface Creator<T> {
        T create();
    }

    interface StaleUidListener {
        void onStale(int staleUid);
    }

    static <T> T resolveForUid(Map<String, T> entries, String key, int liveUid,
                               UidOf<T> uidOf, Creator<T> creator, StaleUidListener onStale) {
        T cached = entries.get(key);
        if (cached != null && uidOf.uid(cached) == liveUid)
            return cached;
        T created = creator.create();
        if (cached == null) {
            T raced = entries.putIfAbsent(key, created);
            if (raced == null)
                return created;
            if (uidOf.uid(raced) == liveUid)
                return raced;
            cached = raced;
        }
        if (entries.replace(key, cached, created)) {
            onStale.onStale(uidOf.uid(cached));
            return created;
        }
        T current = entries.get(key);
        return current != null ? current : created;
    }

    public static AppRecord getCached(String packageName, int userId) {
        if (packageName == null || packageName.equals("android"))
            return null;
        Map<String, AppRecord> appRecords = APP_RECORD_MAP.get(userId);
        return appRecords == null ? null : appRecords.get(packageName);
    }

    public static List<AppRecord> getByUid(int uid) {
        if (!UID_RECORD_MAP.containsKey(uid))
            putAppToCacheByUid(uid);
        return getCachedByUid(uid);
    }

    public static List<AppRecord> getCachedByUid(int uid) {
        List<AppRecord> records = UID_RECORD_MAP.get(uid);
        return records == null ? NO_RECORDS : records;
    }

    public static List<AppRecord> getCachedRecords() {
        List<AppRecord> result = new ArrayList<>();
        for (Map<String, AppRecord> records : APP_RECORD_MAP.values()) {
            if (records == null)
                continue;
            Collection<AppRecord> values = records.values();
            for (AppRecord record : values) {
                if (record != null)
                    result.add(record);
            }
        }
        return result;
    }

    static AppRecord cacheRecord(Map<String, AppRecord> appRecords, String packageName, ApplicationInfo applicationInfo) {
        // Map.put returns the previous value. Returning it here made the first process of every
        // package untracked, so no delayed freezer message was ever scheduled for that record.
        return cacheEntry(appRecords, packageName, new AppRecord(applicationInfo));
    }

    static <T> T cacheEntry(Map<String, T> entries, String key, T created) {
        return entries.computeIfAbsent(key, ignored -> created);
    }

    private static synchronized void putAppToCacheByUid(int uid) {
        if (uid <= Process.SYSTEM_UID) {
            UID_RECORD_MAP.put(uid, NO_RECORDS);
            return;
        }

        String[] keys = ActivityManagerService.getPackagesForUid(uid);
        if (keys == null || keys.length == 0) {
            UID_RECORD_MAP.put(uid, NO_RECORDS);
            return;
        }

        List<AppRecord> appRecords = new ArrayList<>();
        for (String key : keys) {
            String[] split = key.split(":");
            int userId = split.length == 1 ? PKGUtils.getUserId(uid) : Integer.parseInt(split[1].trim());
            AppRecord appRecord = get(split[0], userId);
            if (appRecord != null)
                appRecords.add(appRecord);
        }

        UID_RECORD_MAP.put(uid, appRecords.isEmpty() ? NO_RECORDS : Collections.unmodifiableList(appRecords));
    }
}
