
package nep.timeline.cfreezer.hook.hooks.android.alarm;

import java.util.LinkedHashMap;

/** Evidence that a short one-shot alarm replaces the same PendingIntent just delivered. */
final class AlarmRearmHistory<K> {
    private static final int MAX_ENTRIES = 128;
    private static final long CALLBACK_WINDOW_MS = 5_000L;
    private static final long MAX_REARM_DELAY_MS = 60_000L;

    private record Delivery(long elapsed, Object rearmedAlarm) {}
    private final LinkedHashMap<K, Delivery> deliveries = new LinkedHashMap<>(16, .75f, true);

    synchronized void delivered(K operation, long now) {
        deliveries.put(operation, new Delivery(now, null));
        if (deliveries.size() > MAX_ENTRIES) {
            var keys = deliveries.keySet().iterator();
            keys.next();
            keys.remove();
        }
    }

    synchronized void scheduled(K operation, Object alarm, long now, long due, boolean background) {
        Delivery previous = deliveries.remove(operation);
        if (previous == null || !background || now < previous.elapsed()
                || now - previous.elapsed() > CALLBACK_WINDOW_MS || due < now || due - now > MAX_REARM_DELAY_MS)
            return;
        deliveries.put(operation, new Delivery(previous.elapsed(), alarm));
    }

    synchronized boolean isRearmed(K operation, Object alarm) {
        Delivery previous = deliveries.get(operation);
        return previous != null && previous.rearmedAlarm() == alarm;
    }

    synchronized void forget(K operation) {
        deliveries.remove(operation);
    }
}

