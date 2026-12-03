package nep.timeline.cfreezer.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable per-user package snapshots shared by the user and system application lists. */
final class PackageCatalogCache<T> {
    interface Loader<T> {
        List<T> load(int userId);
    }

    private final Map<Integer, List<T>> snapshots = new LinkedHashMap<>();

    synchronized List<T> getOrLoad(int userId, Loader<T> loader) {
        List<T> cached = snapshots.get(userId);
        if (cached != null) {
            return cached;
        }

        List<T> loaded = loader == null ? null : loader.load(userId);
        if (loaded == null) {
            return Collections.emptyList();
        }
        List<T> snapshot = Collections.unmodifiableList(new ArrayList<>(loaded));
        snapshots.put(userId, snapshot);
        return snapshot;
    }

    synchronized void invalidate() {
        snapshots.clear();
    }
}
