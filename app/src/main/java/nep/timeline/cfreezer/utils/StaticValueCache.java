package nep.timeline.cfreezer.utils;

import java.util.LinkedHashMap;
import java.util.Map;

/** Small synchronized cache for immutable package metadata. */
final class StaticValueCache<T> {
    interface Loader<T> {
        T load(String key);
    }

    private final Map<String, T> values = new LinkedHashMap<String, T>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, T> eldest) {
            return size() > 512;
        }
    };

    synchronized T getOrLoad(String key, Loader<T> loader) {
        if (values.containsKey(key)) {
            return values.get(key);
        }
        T value = loader == null ? null : loader.load(key);
        values.put(key, value);
        return value;
    }

    synchronized void invalidate() {
        values.clear();
    }
}
