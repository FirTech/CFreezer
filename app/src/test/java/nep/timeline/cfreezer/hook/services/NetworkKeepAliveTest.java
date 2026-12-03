package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NetworkKeepAliveTest {
    @Test
    public void onlyAFrozenApplicationSilentForTheFullThresholdIsWoken() {
        assertTrue(NetworkKeepAlive.shouldWake(true, NetworkKeepAlive.BASE_IDLE_MS, NetworkKeepAlive.BASE_IDLE_MS));
        assertTrue(NetworkKeepAlive.shouldWake(true, NetworkKeepAlive.BASE_IDLE_MS + 1, NetworkKeepAlive.BASE_IDLE_MS));
        assertFalse(NetworkKeepAlive.shouldWake(true, NetworkKeepAlive.BASE_IDLE_MS - 1, NetworkKeepAlive.BASE_IDLE_MS));
        // An awake application is already running; waking it would only add work.
        assertFalse(NetworkKeepAlive.shouldWake(false, Long.MAX_VALUE, NetworkKeepAlive.BASE_IDLE_MS));
    }

    @Test
    public void theFirstSweepAfterFreezingDoesNotWakeAnythingEarly() {
        // The clock starts at freeze time, so a fresh freeze reports a small idle value.
        assertFalse(NetworkKeepAlive.shouldWake(true, 0L, NetworkKeepAlive.BASE_IDLE_MS));
    }

    @Test
    public void aSilentWakeGetsTimeToReconnect() {
        assertEquals("a healthy application only needs the heartbeat window",
                NetworkKeepAlive.HOLD_MS, NetworkKeepAlive.wakeHoldMs(0));
        assertEquals("one silent wake is presumed dead and gets a reconnect window",
                NetworkKeepAlive.RECOVERY_HOLD_MS, NetworkKeepAlive.wakeHoldMs(1));
        assertEquals(NetworkKeepAlive.DEEP_RECOVERY_HOLD_MS,
                NetworkKeepAlive.wakeHoldMs(NetworkKeepAlive.DEEP_RECOVERY_AFTER_SILENT_CYCLES));
        assertTrue("reconnecting needs more than the four-second heartbeat window",
                NetworkKeepAlive.DEEP_RECOVERY_HOLD_MS >= 30_000L);
    }

    @Test
    public void theCadenceStaysAtTheBaseInterval() {
        // An earlier version widened the interval for quiet applications. That delayed exactly the
        // recovery a dead connection needs, so the cadence is fixed now; only the hold adapts.
        assertTrue(NetworkKeepAlive.shouldWake(true, NetworkKeepAlive.BASE_IDLE_MS,
                NetworkKeepAlive.BASE_IDLE_MS));
        assertFalse(NetworkKeepAlive.shouldWake(true, NetworkKeepAlive.BASE_IDLE_MS - 1,
                NetworkKeepAlive.BASE_IDLE_MS));
        assertTrue("the base interval must stay well inside the server's timeout",
                NetworkKeepAlive.BASE_IDLE_MS + NetworkKeepAlive.SWEEP_INTERVAL_MS < 9 * 60_000L);
    }

    @Test
    public void settingsKeysAreParsedWithoutTouchingTheLiveRecords() {
        assertNull(NetworkKeepAlive.resolve(null));
        assertNull(NetworkKeepAlive.resolve(""));
        assertNull(NetworkKeepAlive.resolve("com.example.app"));
        assertNull(NetworkKeepAlive.resolve("#0"));
    }
}
