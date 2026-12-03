package nep.timeline.cfreezer.hook.log;

import java.util.LinkedHashMap;
import java.util.Map;

final class CoreLogDeduplicator {
    private final long windowMs;
    private final Map<String, Long> recentLines;

    CoreLogDeduplicator(long windowMs, int maxEntries) {
        this.windowMs = windowMs;
        this.recentLines = new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > maxEntries;
            }
        };
    }

    synchronized boolean shouldLog(String line, long nowMs) {
        return shouldLog(line, nowMs, windowMs);
    }

    synchronized boolean shouldLog(String line, long nowMs, long overrideWindowMs) {
        Long previousAt = recentLines.get(line);
        long effectiveWindowMs = Math.max(0L, overrideWindowMs);
        if (previousAt != null && nowMs - previousAt < effectiveWindowMs)
            return false;
        recentLines.put(line, nowMs);
        return true;
    }
}
