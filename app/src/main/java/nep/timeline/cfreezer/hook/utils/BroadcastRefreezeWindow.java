package nep.timeline.cfreezer.hook.utils;

import java.util.concurrent.atomic.AtomicReference;

/** One app's broadcast recovery. Uses elapsed time and never schedules work from an AMS callback. */
public final class BroadcastRefreezeWindow {
    public static final long QUICK_WAKE_MS = 10_000L;
    private static final long SINGLE_MS = 5_000L;
    private static final long UNCONFIRMED_FRAMEWORK_MS = 15_000L;
    private record State(long due, long fallbackDue, long refrozenAt, long startedAt, int record, boolean burst) {}
    private static final State EMPTY = new State(0, 0, -1, 0, 0, false);
    private final AtomicReference<State> state = new AtomicReference<>(EMPTY);

    public void recovered(long now) {
        recovered(now, false);
    }

    public void recoveredByFramework(long now) {
        recovered(now, true);
    }

    private void recovered(long now, boolean needsConfirmation) {
        state.updateAndGet(old -> {
            boolean burst = old.refrozenAt >= 0 && now - old.refrozenAt <= QUICK_WAKE_MS;
            long fallbackDue = needsConfirmation ? now + UNCONFIRMED_FRAMEWORK_MS : 0L;
            return new State(now + (burst ? QUICK_WAKE_MS : SINGLE_MS), fallbackDue, -1, now, 0, burst);
        });
    }

    public boolean active() {
        State s = state.get();
        return s.due > 0;
    }

    public boolean progress(int record, long now) {
        State s;
        do {
            s = state.get();
            if (s.due == 0) return false;
            boolean burst = s.burst || (s.record != 0 && s.record != record);
            long due = Math.max(s.due, now + (burst ? QUICK_WAKE_MS : SINGLE_MS));
            if (due == s.due && s.record == record) return true;
            if (state.compareAndSet(s, new State(due, s.fallbackDue, -1, s.startedAt, record, burst))) return true;
        } while (true);
    }

    /** A remote acknowledgment can release the fallback. A stale delivery cannot. */
    public boolean acknowledge(int record, long dispatchedAt) {
        State current;
        do {
            current = state.get();
            if (current.fallbackDue == 0L || current.record != record || dispatchedAt < current.startedAt)
                return false;
        } while (!state.compareAndSet(current, new State(current.due, 0, -1,
                current.startedAt, current.record, current.burst)));
        return true;
    }

    public long remaining(long now) {
        State current = state.get();
        return Math.max(0L, Math.max(current.due, current.fallbackDue) - now);
    }
    public void refrozen(long now) {
        state.updateAndGet(s -> s.due > 0
                ? new State(0, 0, now, 0, 0, false) : EMPTY);
    }
    public void clear() { state.set(EMPTY); }
}
