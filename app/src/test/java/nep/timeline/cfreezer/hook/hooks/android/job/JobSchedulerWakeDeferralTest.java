package nep.timeline.cfreezer.hook.hooks.android.job;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JobSchedulerWakeDeferralTest {
    public static final class Scheduler {
        public final Object lock = new Object();
        Object running;

        public boolean isCurrentlyRunningLocked(Object job) {
            assertTrue(Thread.holdsLock(lock));
            return job == running;
        }
    }

    @Test public void batchCanHoldAWaitingJobOnlyWithItsSchedulerLockAndNeverHoldsARunningOne() throws Exception {
        Field lock = Scheduler.class.getField("lock");
        Method running = Scheduler.class.getMethod("isCurrentlyRunningLocked", Object.class);
        var batch = new JobSchedulerWakeDeferral.BatchReadiness(lock, running);
        Scheduler scheduler = new Scheduler();
        Object waiting = new Object();
        scheduler.running = new Object();

        assertFalse(batch.notStarted(scheduler, waiting));
        synchronized (scheduler.lock) {
            assertTrue(batch.notStarted(scheduler, waiting));
            assertFalse(batch.notStarted(scheduler, scheduler.running));
        }
    }
}
