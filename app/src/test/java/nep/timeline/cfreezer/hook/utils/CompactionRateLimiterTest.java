package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CompactionRateLimiterTest {
    @Test
    public void limitsDifferentProcessesWithinTheGlobalInterval() {
        CompactionRateLimiter limiter = new CompactionRateLimiter(5_000L);

        assertTrue(limiter.tryAcquire(1_000L));
        assertFalse(limiter.tryAcquire(5_999L));
        assertTrue(limiter.tryAcquire(6_000L));
    }

    @Test
    public void acceptsTheFirstRequestAndRecoversAfterElapsedRealtimeResets() {
        CompactionRateLimiter limiter = new CompactionRateLimiter(5_000L);

        assertTrue(limiter.tryAcquire(9_000L));
        assertTrue(limiter.tryAcquire(100L));
    }
}
