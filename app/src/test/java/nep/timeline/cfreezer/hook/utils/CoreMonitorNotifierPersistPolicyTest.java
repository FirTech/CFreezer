package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.shared.util.MonitorReasonSnapshot;

/**
 * Exemption reasons reach the UI only through the {@code Settings.Global} snapshot written here, and
 * that write is rate limited. The limit is needed: an application switch adds and removes VISIBLE, so
 * bypassing it for every change would mean a settings write per switch, which is what the bound is
 * there to prevent. But a reason that exists for only an instant must not be held back by it - in
 * either direction, since a tag added late never appears at all and one removed late claims an
 * exemption the application no longer has. These tests pin both halves of that policy.
 */
public class CoreMonitorNotifierPersistPolicyTest {
    @Test
    public void transientReasonIsWrittenWithoutWaitingForTheRateLimit() {
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(0L, true, false));
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(4_999L, true, false));
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(9_999L, true, false));
    }

    @Test
    public void transientReasonPullsForwardAnAlreadyScheduledFlush() {
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(0L, true, true));
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(9_999L, true, true));
    }

    @Test
    public void scheduledFlushIsLeftAloneWhileOnlyLastingReasonsMoved() {
        assertEquals(
                CoreMonitorNotifier.PERSIST_ALREADY_SCHEDULED,
                CoreMonitorNotifier.persistDelayMs(0L, false, true));
        assertEquals(
                CoreMonitorNotifier.PERSIST_ALREADY_SCHEDULED,
                CoreMonitorNotifier.persistDelayMs(9_999L, false, true));
    }

    @Test
    public void lastingReasonsChangeKeepTheBoundedRate() {
        assertEquals(10_000L, CoreMonitorNotifier.persistDelayMs(0L, false, false));
        assertEquals(6_000L, CoreMonitorNotifier.persistDelayMs(4_000L, false, false));
        assertEquals(1L, CoreMonitorNotifier.persistDelayMs(9_999L, false, false));
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(10_000L, false, false));
        assertEquals(0L, CoreMonitorNotifier.persistDelayMs(25_000L, false, false));
    }

    /**
     * A monotonic uptime reading should not run backwards; if it does, the window must read as
     * unelapsed rather than as "long overdue", which would publish ahead of the bounded rate.
     */
    @Test
    public void aBackwardsClockDelaysTheWriteRatherThanPublishingEarly() {
        long delay = CoreMonitorNotifier.persistDelayMs(-1_000L, false, false);
        assertTrue("expected a full window to remain, got " + delay, delay >= 10_000L);
    }

    /**
     * Only a reason whose lifetime is shorter than the rate limit may bypass it. An application switch
     * moves VISIBLE, and a foreground service keeps FORE_GROUND for minutes: waiting out the limit for
     * those costs at most a late tag, whereas a broadcast receiver exists for about as long as the
     * freeze interval, so waiting out the limit would usually publish it after it had gone.
     */
    @Test
    public void onlyAReasonThatOutlivesTheRateLimitCountsAsTransient() {
        assertTrue(MonitorReasonSnapshot.isTransientReason("BROADCASTING"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("VISIBLE"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("FORE_GROUND"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("AUDIO"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("LOCATION"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("INPUT"));
        assertFalse(MonitorReasonSnapshot.isTransientReason("WINDOW"));
        assertFalse(MonitorReasonSnapshot.isTransientReason(""));
        assertFalse(MonitorReasonSnapshot.isTransientReason(null));
        assertFalse(MonitorReasonSnapshot.isTransientReason("NOT_A_REASON"));
    }

    @Test
    public void aSnapshotInvolvesATransientReasonOnlyWhileItListsOne() {
        assertFalse(MonitorReasonSnapshot.containsTransientReason(null));
        assertFalse(MonitorReasonSnapshot.containsTransientReason(""));
        assertFalse(MonitorReasonSnapshot.containsTransientReason("com.example.music#0=AUDIO"));
        assertFalse(MonitorReasonSnapshot.containsTransientReason("not-an-entry"));
        assertFalse(
                "an entry that encode/decode drops must not count",
                MonitorReasonSnapshot.containsTransientReason("missing-hash=BROADCASTING"));
        assertTrue(MonitorReasonSnapshot.containsTransientReason("com.example.game#0=BROADCASTING"));
        assertTrue(
                MonitorReasonSnapshot.containsTransientReason(
                        "com.example.music#0=AUDIO;com.example.game#0=BROADCASTING"));
    }

    /**
     * The scheduling decision itself: what matters is that a transient reason arrived or departed, not
     * that one is present. While one lingers, unrelated notifications keep arriving (every application
     * switch one), and treating each of those as urgent would let them push the bounded rate out for
     * the reasons that do not need bypassing it.
     */
    @Test
    public void involvementIsComparedAgainstTheLastWrittenSnapshot() {
        String without = "com.example.music#0=AUDIO";
        String with = "com.example.music#0=AUDIO;com.example.game#0=BROADCASTING";

        assertTrue(CoreMonitorNotifier.transientReasonInvolvementChanged(with, without));
        assertTrue(CoreMonitorNotifier.transientReasonInvolvementChanged(without, with));
        assertTrue(CoreMonitorNotifier.transientReasonInvolvementChanged(with, null));

        assertFalse(CoreMonitorNotifier.transientReasonInvolvementChanged(with, with));
        assertFalse(CoreMonitorNotifier.transientReasonInvolvementChanged(without, without));
        assertFalse(CoreMonitorNotifier.transientReasonInvolvementChanged(without, null));
    }

    /**
     * A transient reason that {@code encode} filters out would make the bypass pointless: the code
     * would be treated as urgent but never reach the UI.
     */
    @Test
    public void transientReasonSurvivesTheSnapshotEncoding() {
        assertTrue(
                MonitorReasonSnapshot.containsTransientReason(
                        MonitorReasonSnapshot.encode(java.util.Map.of("com.example.game#0", "BROADCASTING"))));
    }
}
