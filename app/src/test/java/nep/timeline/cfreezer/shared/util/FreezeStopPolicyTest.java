package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class FreezeStopPolicyTest {
    @Test
    public void returnsImmediatelyWhenTheProcessIsAlreadyStopped() {
        AtomicInteger reads = new AtomicInteger();

        boolean stopped = FreezeStopPolicy.awaitStopped(() -> {
            reads.incrementAndGet();
            return true;
        });

        assertTrue(stopped);
        assertEquals(1, reads.get());
    }

    @Test
    public void keepsPollingUntilTheStopLands() {
        AtomicInteger reads = new AtomicInteger();

        boolean stopped = FreezeStopPolicy.awaitStopped(() -> reads.incrementAndGet() >= 3);

        assertTrue(stopped);
        assertEquals(3, reads.get());
    }

    @Test
    public void givesUpAfterABoundedNumberOfReads() {
        AtomicInteger reads = new AtomicInteger();

        boolean stopped = FreezeStopPolicy.awaitStopped(() -> {
            reads.incrementAndGet();
            return false;
        });

        assertFalse(stopped);
        assertEquals(FreezeStopPolicy.ATTEMPTS, reads.get());
    }
}
