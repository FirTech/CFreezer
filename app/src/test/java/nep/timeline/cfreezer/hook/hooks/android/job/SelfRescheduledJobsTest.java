package nep.timeline.cfreezer.hook.hooks.android.job;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SelfRescheduledJobsTest {
    @Test public void requiresTwoDistinctCompletionsWithCloseRequeueEvidence() {
        var evidence = new SelfRescheduledJobs();
        var key = new SelfRescheduledJobs.Key(10315, null, "example/.Worker", 2050, 270_000, 270_000);
        assertFalse(evidence.finished(key, 1_000, 275_000));
        assertFalse(evidence.finished(key, 1_000, 276_000));
        assertFalse(evidence.isChained(key, 275_500, 545_500));
        assertTrue(evidence.finished(key, 275_500, 550_000));
        assertTrue(evidence.isChained(key, 549_800, 820_000));
        assertFalse(evidence.isChained(key, 615_000, 885_000));
        assertFalse(evidence.isChained(key, 549_800, 3_000_000));
        var clone = new SelfRescheduledJobs.Key(99910315, null, "example/.Worker", 2050, 270_000, 270_000);
        assertFalse(evidence.isChained(clone, 549_800, 820_000));
    }
}
