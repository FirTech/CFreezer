package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/**
 * The Doze card only ever shows what this class accumulates, so the counting rules are what decide
 * whether the numbers mean anything: time is credited to the state that was in effect during the
 * interval, "dozing" is natural deep idle only, and a per-application row needs that application to
 * have been frozen for the whole interval.
 */
public class DozeIntervalAccumulatorTest {
    private static final long STEP = 2000L;

    private static DozeIntervalAccumulator.Kind natural() {
        return DozeIntervalAccumulator.Kind.NATURAL_DEEP;
    }

    private static DozeIntervalAccumulator.Kind forced() {
        return DozeIntervalAccumulator.Kind.FORCED_DEEP;
    }

    @Test public void naturalDozeCountsAsDozeTime() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of());
        acc.update(STEP, natural(), Set.of());
        acc.update(2 * STEP, natural(), Set.of());

        assertEquals(2 * STEP, acc.naturalDeepMs());
        assertEquals(0L, acc.forcedDeepMs());
        assertEquals(1L, acc.naturalEntries());
    }

    @Test public void forcedDozeIsCountedSeparatelyAndNeverAsDozeTime() {
        // The module's force-idle keeps the device in deep idle with the screen on. Counting it as
        // "打盹" is what made the number grow while the phone was being used.
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, forced(), Set.of("a#0"));
        acc.update(STEP, forced(), Set.of("a#0"));
        acc.update(2 * STEP, forced(), Set.of("a#0"));

        assertEquals(0L, acc.naturalDeepMs());
        assertEquals(2 * STEP, acc.forcedDeepMs());
        assertEquals(1L, acc.forcedEntries());
        assertTrue("forced idle must not produce per-application doze rows", acc.rankedApps().isEmpty());
    }

    @Test public void lightDozeHasItsOwnBucket() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, DozeIntervalAccumulator.Kind.LIGHT, Set.of());
        acc.update(STEP, DozeIntervalAccumulator.Kind.LIGHT, Set.of());

        assertEquals(STEP, acc.lightMs());
        assertEquals(0L, acc.naturalDeepMs());
    }

    @Test public void aLongGapIsCreditedToTheStateThatWasInEffect() {
        // The sampler cannot run while the device is suspended. A tick that arrives an hour later
        // must credit that hour to the state the device parked in, or the session starts an hour late.
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        long hour = 60L * 60L * 1000L;
        acc.update(0L, natural(), Set.of());
        acc.update(hour, natural(), Set.of());

        assertEquals(hour, acc.naturalDeepMs());
    }

    @Test public void theTransitionTickStillCreditsThePreviousInterval() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of());
        acc.update(STEP, natural(), Set.of());
        acc.update(2 * STEP, DozeIntervalAccumulator.Kind.NONE, Set.of());

        // Only the interval [STEP, 2*STEP) was doze; [2*STEP, ...) is active.
        assertEquals(2 * STEP, acc.naturalDeepMs());
        assertEquals(0L, acc.forcedDeepMs());
    }

    @Test public void aNonsensicalClockJumpIsIgnored() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of());
        acc.update(DozeIntervalAccumulator.MAX_INTERVAL_MS * 2, natural(), Set.of());

        assertEquals(0L, acc.naturalDeepMs());
    }

    @Test public void perApplicationTimeGoesOnlyToApplicationsFrozenForTheWholeInterval() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of("a#0", "b#0"));
        acc.update(STEP, natural(), Set.of("a#0", "b#0"));   // both were frozen
        acc.update(2 * STEP, natural(), Set.of("a#0"));      // b left, a stays
        acc.update(3 * STEP, natural(), Set.of("a#0"));

        Map<String, Long> rows = asMap(acc);
        // a was frozen for all three intervals; b for the two before it left.
        assertEquals(Long.valueOf(3 * STEP), rows.get("a#0"));
        assertEquals(Long.valueOf(2 * STEP), rows.get("b#0"));
    }

    @Test public void anApplicationThatFreezesMidIntervalIsNotCreditedWithTheWholeInterval() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of());
        acc.update(STEP, natural(), Set.of("late#0"));       // freezes here
        acc.update(2 * STEP, natural(), Set.of("late#0"));

        Map<String, Long> rows = asMap(acc);
        assertEquals("only the interval after it froze counts", Long.valueOf(STEP), rows.get("late#0"));
    }

    @Test public void perApplicationRowsCanOverlapBecauseFreezingIsConcurrent() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, natural(), Set.of("a#0", "b#0"));
        acc.update(STEP, natural(), Set.of("a#0", "b#0"));

        Map<String, Long> rows = asMap(acc);
        // Both were frozen for the same second. These measure "time frozen while dozing", not a
        // partition of the total, so the sum is allowed to exceed it.
        assertEquals(Long.valueOf(STEP), rows.get("a#0"));
        assertEquals(Long.valueOf(STEP), rows.get("b#0"));
        assertEquals(STEP, acc.naturalDeepMs());
    }

    @Test public void everyKindChangeIsRecordedAsAnEvent() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        acc.update(0L, DozeIntervalAccumulator.Kind.NONE, Set.of());
        acc.update(STEP, natural(), Set.of());

        assertTrue(acc.lastEvent().contains("自然打盹"));
        assertEquals(STEP, acc.lastEventMs());
    }

    @Test public void aFreshAccumulatorReportsNothing() {
        DozeIntervalAccumulator acc = new DozeIntervalAccumulator();
        assertEquals(0L, acc.naturalDeepMs());
        assertEquals(0L, acc.forcedDeepMs());
        assertEquals(0L, acc.lightMs());
        assertTrue(acc.rankedApps().isEmpty());
        assertEquals("no event yet", -1L, acc.lastEventMs());
    }

    private static Map<String, Long> asMap(DozeIntervalAccumulator acc) {
        Map<String, Long> rows = new LinkedHashMap<>();
        acc.rankedApps().forEach(entry -> rows.put(entry.getKey(), entry.getValue()));
        return rows;
    }
}
