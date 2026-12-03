package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The network detection must not turn into a permanent exemption: an application that once
 * transferred data has to become freezable again as soon as the throughput drops. These cases
 * pin the rate arithmetic and the threshold comparison, including the counter-reset trap.
 */
public class NetworkSpeedPolicyTest {
    @Test
    public void establishedTransferSurvivesLowOrUnknownSamplesAndEventuallyExpires() {
        int threshold = 100 * 1024;
        var hold = NetworkSpeedPolicy.TransferHold.NONE.sample(1000, true, 0, 150 * 1024, threshold);
        hold = hold.sample(6000, true, 200, 180, threshold);
        assertTrue(hold.isActive(6000));
        var unknown = hold.sample(11000, false, 0, 0, threshold);
        assertEquals(hold, unknown);
        assertFalse(unknown.sample(16000, false, 0, 0, threshold).isActive(16000));
        assertTrue(unknown.sample(12000, true, 0, 30 * 1024, threshold).isActive(22000));
        assertFalse(NetworkSpeedPolicy.TransferHold.NONE.sample(1000, true, 30 * 1024, 0, threshold).isActive(1000));
    }

    @Test
    public void rateIsBytesPerSecond() {
        // 2048 bytes over 1000 ms = 2048 B/s
        assertEquals(2048L, NetworkSpeedPolicy.bytesPerSecond(0L, 2048L, 1000L));
        // 2048 bytes over 500 ms = 4096 B/s
        assertEquals(4096L, NetworkSpeedPolicy.bytesPerSecond(0L, 2048L, 500L));
    }

    @Test
    public void rateIsZeroWhenIntervalIsUnusable() {
        assertEquals(0L, NetworkSpeedPolicy.bytesPerSecond(100L, 200L, 0L));
        assertEquals(0L, NetworkSpeedPolicy.bytesPerSecond(100L, 200L, -5L));
    }

    @Test
    public void counterResetDoesNotProduceARate() {
        // A reboot or a stats flush can move the counter backwards; that must read as idle.
        assertEquals(0L, NetworkSpeedPolicy.bytesPerSecond(5000L, 10L, 1000L));
        assertEquals(0L, NetworkSpeedPolicy.bytesPerSecond(5000L, 5000L, 1000L));
    }

    @Test
    public void eitherDirectionCountsTowardsTheThreshold() {
        assertTrue(NetworkSpeedPolicy.exceedsThreshold(150L, 0L, 100));
        assertTrue(NetworkSpeedPolicy.exceedsThreshold(0L, 150L, 100));
        assertTrue(NetworkSpeedPolicy.exceedsThreshold(60L, 60L, 100));
    }

    @Test
    public void equalToThresholdIsNotActive() {
        assertFalse(NetworkSpeedPolicy.exceedsThreshold(100L, 0L, 100));
        assertFalse(NetworkSpeedPolicy.exceedsThreshold(0L, 100L, 100));
    }

    @Test
    public void nonPositiveThresholdDisablesTheDetection() {
        assertFalse(NetworkSpeedPolicy.exceedsThreshold(1_000_000L, 1_000_000L, 0));
        assertFalse(NetworkSpeedPolicy.exceedsThreshold(1_000_000L, 1_000_000L, -1));
    }
}
