package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import nep.timeline.cfreezer.shared.util.DozeIntervalAccumulator;

import org.junit.Test;

/**
 * Which bucket a deep-idle stretch lands in.
 *
 * <p>The screen decides it, not the module's force flag: while the switch is on every deep-idle
 * stretch is platform-forced, so keying on the flag would leave "natural Doze" permanently at zero.
 * Screen-off is the Doze the user asked for; screen-on is the module holding the device down while it
 * is being used, which must never be reported as doze time.
 */
public class DozeStateKindTest {

    @Test public void deepIdleWithTheScreenOnIsForcedHolding() {
        assertEquals(DozeIntervalAccumulator.Kind.FORCED_DEEP,
                new DozeController.DeviceIdleState(true, false, true, true).kind());
    }

    @Test public void deepIdleWithTheScreenOffIsNaturalDozeEvenWhenForced() {
        // force-idle makes every deep stretch platform-forced; counting by the flag would hide the
        // screen-off time the card exists to show.
        assertEquals(DozeIntervalAccumulator.Kind.NATURAL_DEEP,
                new DozeController.DeviceIdleState(true, false, true, false).kind());
    }

    @Test public void lightIdleIsItsOwnBucket() {
        assertEquals(DozeIntervalAccumulator.Kind.LIGHT,
                new DozeController.DeviceIdleState(false, true, false, false).kind());
    }

    @Test public void neitherStateIsNotDoze() {
        assertEquals(DozeIntervalAccumulator.Kind.NONE,
                new DozeController.DeviceIdleState(false, false, false, false).kind());
    }
}
