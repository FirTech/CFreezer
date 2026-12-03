package nep.timeline.cfreezer.hook.hooks.android.job;

import java.util.LinkedHashMap;

/** Bounded evidence of distinct one-shot jobs chained from successful background completions. */
final class SelfRescheduledJobs {
    private static final int MAX_ENTRIES = 128;
    private static final long SCHEDULE_WINDOW_MS = 30_000L;
    private static final long MAX_EVIDENCE_AGE_MS = 30 * 60_000L;

    record Key(int uid, String namespace, String component, int id, long delay, long deadline) {}
    private record Completed(long enqueuedAt, long completedAt, boolean chained) {}
    private final LinkedHashMap<Key, Completed> history = new LinkedHashMap<>(16, 0.75f, true);

    synchronized boolean finished(Key key, long enqueuedAt, long now) {
        Completed previous = history.get(key);
        if (previous != null && previous.enqueuedAt() == enqueuedAt) return false;
        boolean chained = follows(previous, enqueuedAt, now);
        history.put(key, new Completed(enqueuedAt, now, chained));
        if (history.size() > MAX_ENTRIES) {
            var keys = history.keySet().iterator();
            keys.next();
            keys.remove();
        }
        return chained && !previous.chained();
    }

    synchronized boolean isChained(Key key, long enqueuedAt, long now) {
        Completed previous = history.get(key);
        return previous != null && previous.chained() && follows(previous, enqueuedAt, now);
    }

    private static boolean follows(Completed previous, long enqueuedAt, long now) {
        if (previous == null || enqueuedAt <= previous.enqueuedAt()
                || now < previous.completedAt() || now - previous.completedAt() > MAX_EVIDENCE_AGE_MS) return false;
        long interval = enqueuedAt - previous.completedAt();
        return interval >= -SCHEDULE_WINDOW_MS && interval <= SCHEDULE_WINDOW_MS;
    }
}
