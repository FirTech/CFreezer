package nep.timeline.cfreezer.hook.utils;

import java.util.LinkedHashMap;
import java.util.Map;

/** A bounded window per posted notification. Identical reposts cannot keep a task alive. */
public final class TaskNotificationWindow {
    private static final int MAX_NOTICES = 12;
    private static final long INITIAL_PROGRESS_MS = 12_000L;
    private static final long ADVANCING_PROGRESS_MS = 20_000L;
    private static final long LIVE_UPDATE_MS = 5_000L;
    private static final long LIVE_UPDATE_MIN_INTERVAL_MS = 15_000L;

    public enum Kind { PROGRESS, INDETERMINATE, LIVE_UPDATE }

    public record Evidence(Kind kind, int progress, int max, boolean canStart, long revision) {}

    private record Entry(Evidence evidence, long until, long lastGrant) {}

    private final Map<String, Entry> notices = new LinkedHashMap<>(MAX_NOTICES, 0.75f, true);
    private volatile long latestUntil;

    public long remainingMs(long now) {
        return Math.max(0, latestUntil - now);
    }

    /** Returns true on entry or exit. Progress refreshes reuse the scheduled expiry check. */
    public synchronized boolean update(String key, Evidence evidence, long now) {
        if (evidence == null) {
            if (notices.remove(key) == null) return false;
        } else {
            Entry old = notices.get(key);
            if (old != null && old.evidence().equals(evidence)) return false;
            notices.put(key, next(old, evidence, now));
            if (notices.size() > MAX_NOTICES)
                notices.remove(notices.keySet().iterator().next());
        }
        long until = 0;
        for (Entry notice : notices.values())
            until = Math.max(until, notice.until());
        boolean changed = (latestUntil > now) != (until > now);
        latestUntil = until;
        return changed;
    }

    private static Entry next(Entry old, Evidence evidence, long now) {
        if (old == null || old.evidence().kind() != evidence.kind()) {
            long duration = evidence.canStart()
                    ? (evidence.kind() == Kind.LIVE_UPDATE ? LIVE_UPDATE_MS : INITIAL_PROGRESS_MS)
                    : 0;
            return new Entry(evidence, duration == 0 ? 0 : now + duration, now);
        }
        if (evidence.kind() == Kind.PROGRESS) {
            Evidence previous = old.evidence();
            if (previous.max() != evidence.max() || evidence.progress() < previous.progress())
                return new Entry(evidence, 0, old.lastGrant());
            if (evidence.progress() > previous.progress())
                return new Entry(evidence, now + ADVANCING_PROGRESS_MS, now);
        }
        if (evidence.kind() == Kind.LIVE_UPDATE && evidence.revision() != old.evidence().revision()
                && now - old.lastGrant() >= LIVE_UPDATE_MIN_INTERVAL_MS)
            return new Entry(evidence, now + LIVE_UPDATE_MS, now);
        return new Entry(evidence, old.until(), old.lastGrant());
    }
}
