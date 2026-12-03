package nep.timeline.cfreezer.hook.utils;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** One hold per platform JobStatus object. A full ledger leaves the job alone. */
public final class JobDeferralLedger {
    private static final int CAPACITY = 128;
    private static final int MAX_PROBES = 8;
    private final AtomicReferenceArray<Hold> holds = new AtomicReferenceArray<>(CAPACITY);

    public record JobThaw(int jobId, UnfreezeTicket.ConfirmedThaw thaw) {}

    public static final class Hold {
        private static final int DEFERRED = 0;
        private static final int HANDOFF = 1;
        private static final int RELEASED = 2;
        private final WeakReference<Object> job;
        public final long admittedAt;
        private final AtomicInteger phase = new AtomicInteger(DEFERRED);
        private final AtomicInteger loggedPaths = new AtomicInteger();
        private final AtomicBoolean startAcknowledged = new AtomicBoolean();
        private volatile JobThaw jobThaw;

        private Hold(Object job, long admittedAt) {
            this.job = new WeakReference<>(job);
            this.admittedAt = admittedAt;
        }

        public Object job() { return job.get(); }


        public boolean isDeferred() { return phase.get() == DEFERRED; }

        public boolean isHandingOff() { return phase.get() == HANDOFF; }

        public boolean blocksDispatch() { return phase.get() != RELEASED; }

        public boolean beginHandoff() { return phase.compareAndSet(DEFERRED, HANDOFF); }
        public void resumeDeferral() { phase.compareAndSet(HANDOFF, DEFERRED); }

        public boolean release() { return phase.getAndSet(RELEASED) != RELEASED; }

        public boolean firstReadinessDecision(boolean rejectActive) {
            int path = rejectActive ? 1 : 2;
            return (loggedPaths.getAndUpdate(previous -> previous | path) & path) == 0;
        }

        public boolean firstStartAcknowledgment() { return startAcknowledged.compareAndSet(false, true); }

        public boolean hasStarted() { return startAcknowledged.get(); }

        public void linkConfirmedThaw(int jobId, UnfreezeTicket.ConfirmedThaw thaw) {
            jobThaw = new JobThaw(jobId, thaw);
        }

        public JobThaw jobThaw() { return jobThaw; }
    }

    public record Admission(Hold hold, boolean first) {}

    public Hold find(Object job) {
        if (job == null)
            return null;
        int start = System.identityHashCode(job) & (CAPACITY - 1);
        // Cleared references can appear before a matching hold in a crowded probe range.
        for (int offset = 0; offset < MAX_PROBES; offset++) {
            Hold existing = holds.get((start + offset) & (CAPACITY - 1));
            if (existing != null && existing.job() == job)
                return existing;
        }
        return null;
    }

    public Admission admit(Object job, long now) {
        Hold matched = find(job);
        if (matched != null)
            return new Admission(matched, false);
        int start = System.identityHashCode(job) & (CAPACITY - 1);
        for (int offset = 0; offset < MAX_PROBES; offset++) {
            int index = (start + offset) & (CAPACITY - 1);
            Hold existing = holds.get(index);
            if (existing != null && existing.job() != null)
                continue;
            Hold next = new Hold(job, now);
            if (holds.compareAndSet(index, existing, next))
                return new Admission(next, true);
            // JobScheduler serializes admission under its own lock. Fail open if a vendor doesn't.
            Hold raced = holds.get(index);
            if (raced != null && raced.job() == job)
                return new Admission(raced, false);
            return null;
        }
        return null;
    }
}
