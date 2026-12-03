
package nep.timeline.cfreezer.hook.hooks.android.alarm;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AlarmRearmHistoryTest {
    @Test public void bindsAQuickRearmToItsActualScheduledAlarm() {
        var history = new AlarmRearmHistory<String>();
        Object first = new Object();
        Object rearmed = new Object();
        history.scheduled("app", first, 200, 8000, true);
        assertFalse(history.isRearmed("app", first));
        history.delivered("app", 8000);
        history.scheduled("app", rearmed, 8010, 40010, true);
        assertTrue(history.isRearmed("app", rearmed));
        assertFalse(history.isRearmed("app", first));
        assertFalse(history.isRearmed("other", rearmed));
        history.forget("app");
        assertFalse(history.isRearmed("app", rearmed));
    }

    @Test public void foregroundAndLongerTimersDoNotInheritRearmEvidence() {
        var history = new AlarmRearmHistory<String>();
        Object alarm = new Object();
        history.delivered("app", 100);
        history.scheduled("app", alarm, 150, 30000, false);
        assertFalse(history.isRearmed("app", alarm));
        history.delivered("app", 100);
        history.scheduled("app", alarm, 101, 100000, true);
        assertFalse(history.isRearmed("app", alarm));
        history.delivered("app", 100);
        history.scheduled("app", alarm, 7000, 30000, true);
        assertFalse(history.isRearmed("app", alarm));
    }
}

