package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class FreezeCompletionPolicyTest {
    @Test
    public void returnsImmediatelyWhenTheKernelAlreadyReportsFrozen() {
        AtomicInteger reads = new AtomicInteger();

        boolean frozen = FreezeCompletionPolicy.awaitFrozen(() -> {
            reads.incrementAndGet();
            return true;
        });

        assertTrue(frozen);
        assertEquals(1, reads.get());
    }

    @Test
    public void keepsPollingUntilTheCgroupActuallyFreezes() {
        AtomicInteger reads = new AtomicInteger();

        boolean frozen = FreezeCompletionPolicy.awaitFrozen(() -> reads.incrementAndGet() >= 3);

        assertTrue(frozen);
        assertEquals(3, reads.get());
    }

    @Test
    public void givesUpAfterABoundedNumberOfReads() {
        AtomicInteger reads = new AtomicInteger();

        boolean frozen = FreezeCompletionPolicy.awaitFrozen(() -> {
            reads.incrementAndGet();
            return false;
        });

        assertFalse(frozen);
        assertEquals(FreezeCompletionPolicy.ATTEMPTS, reads.get());
    }

    @Test
    public void stopsOnInterruptWithoutSpinning() {
        Thread.currentThread().interrupt();

        AtomicInteger reads = new AtomicInteger();
        boolean frozen = FreezeCompletionPolicy.awaitFrozen(() -> {
            reads.incrementAndGet();
            return false;
        });

        assertFalse(frozen);
        assertEquals(2, reads.get());
        assertTrue(Thread.interrupted());
    }
}
