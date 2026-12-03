package nep.timeline.cfreezer.hook.utils;

/** Serializes expensive per-process reclaim requests across all frozen apps. */
public final class CompactionRateLimiter {
    private final long minimumIntervalMs;
    private long lastGrantedAt = -1L;

    public CompactionRateLimiter(long minimumIntervalMs) {
        this.minimumIntervalMs = Math.max(0L, minimumIntervalMs);
    }

    public synchronized boolean tryAcquire(long now) {
        if (lastGrantedAt < 0L || now < lastGrantedAt || now - lastGrantedAt >= minimumIntervalMs) {
            lastGrantedAt = now;
            return true;
        }
        return false;
    }
}
