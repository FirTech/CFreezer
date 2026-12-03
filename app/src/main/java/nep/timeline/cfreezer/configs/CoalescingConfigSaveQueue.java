package nep.timeline.cfreezer.configs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Moves config persistence off the Compose event path and merges bursts of saves.
 *
 * Callers serialize on their own thread (cheap, a few KB) so the persisted payload is a consistent
 * snapshot taken at request time; only the binder/su write, the core refresh and any follow-up
 * binder actions run on the background poster. Follow-ups run after the write so the core always
 * reads the new config before it is asked to freeze/thaw.
 */
public final class CoalescingConfigSaveQueue {
    public interface Poster {
        void postDelayed(Runnable task, long delayMs);
    }

    public interface Writer {
        boolean write(String globalJson, String applicationJson, boolean refresh);
    }

    private final Poster poster;
    private final Writer writer;
    private final long delayMs;
    private final Object lock = new Object();
    private final Object flushLock = new Object();
    private boolean scheduled;
    private boolean lastFlushSucceeded = true;
    private String pendingGlobal;
    private String pendingApplication;
    private boolean pendingRefresh;
    private static final class FollowUp {
        final String key;
        final Runnable action;
        final long generation;

        FollowUp(String key, Runnable action, long generation) {
            this.key = key;
            this.action = action;
            this.generation = generation;
        }
    }

    private long generation;

    private final List<FollowUp> pendingFollowUps = new ArrayList<>();
    private final Map<String, FollowUp> latestFollowUps = new HashMap<>();

    public CoalescingConfigSaveQueue(Poster poster, Writer writer, long delayMs) {
        this.poster = poster;
        this.writer = writer;
        this.delayMs = delayMs;
    }

    public void request(String globalJson, String applicationJson, boolean refresh, Runnable followUp) {
        request(globalJson, applicationJson, refresh, null, followUp);
    }

    /** A newer change to the same setting supersedes its old action, including a null action. */
    public void request(String globalJson, String applicationJson, boolean refresh,
                        String followUpKey, Runnable followUp) {
        boolean schedule;
        synchronized (lock) {
            if (globalJson != null)
                pendingGlobal = globalJson;
            if (applicationJson != null)
                pendingApplication = applicationJson;
            pendingRefresh |= refresh;
            if (followUpKey != null) {
                latestFollowUps.remove(followUpKey);
                pendingFollowUps.removeIf(action -> Objects.equals(action.key, followUpKey));
            }
            if (followUp != null) {
                FollowUp action = new FollowUp(followUpKey, followUp, generation);
                pendingFollowUps.add(action);
                if (followUpKey != null)
                    latestFollowUps.put(followUpKey, action);
            }
            schedule = !scheduled;
            scheduled = true;
        }
        if (schedule)
            poster.postDelayed(this::flush, delayMs);
    }

    /**
     * Writes any pending payload on the calling thread. Used by synchronous paths (config read,
     * restore, explicit refresh) so a queued save can never be overwritten by a stale file read.
     * The already-posted task then finds nothing pending and returns.
     */
    public boolean drain() {
        return flush();
    }

    /** A full replacement (import) makes all actions from previously queued edits obsolete. */
    public boolean replaceAndDrain(String globalJson, String applicationJson, boolean refresh) {
        synchronized (lock) {
            generation++;
            pendingFollowUps.clear();
            latestFollowUps.clear();
            pendingGlobal = globalJson;
            pendingApplication = applicationJson;
            pendingRefresh = refresh;
            scheduled = true;
        }
        return drain();
    }

    private boolean flush() {
        // Serializes whole flushes: a drain() issued while the background thread is mid-write
        // blocks until that write lands, then finds nothing pending.
        synchronized (flushLock) {
            return flushLocked();
        }
    }

    private boolean flushLocked() {
        String global;
        String application;
        boolean refresh;
        List<FollowUp> followUps;
        long writeGeneration;
        synchronized (lock) {
            if (!scheduled)
                return lastFlushSucceeded;
            global = pendingGlobal;
            application = pendingApplication;
            refresh = pendingRefresh;
            writeGeneration = generation;
            followUps = new ArrayList<>(pendingFollowUps);
            pendingGlobal = null;
            pendingApplication = null;
            pendingRefresh = false;
            pendingFollowUps.clear();
            scheduled = false;
        }
        boolean saved;
        try {
            saved = writer.write(global, application, refresh);
        } catch (Exception ignored) {
            saved = false;
        }
        if (!saved) {
            // Keep the unsaved files for the next explicit save. A newer queued edit always wins.
            // Follow-ups belong to the failed operation and are never replayed.
            synchronized (lock) {
                if (writeGeneration == generation) {
                    if (pendingGlobal == null)
                        pendingGlobal = global;
                    if (pendingApplication == null)
                        pendingApplication = application;
                    pendingRefresh |= refresh;
                }
            }
        }
        lastFlushSucceeded = saved;
        for (FollowUp followUp : followUps) {
            synchronized (lock) {
                if (followUp.generation != generation)
                    continue;
                if (followUp.key != null) {
                    // Identity also distinguishes two requests using the same Runnable instance.
                    if (latestFollowUps.get(followUp.key) != followUp)
                        continue;
                    latestFollowUps.remove(followUp.key);
                }
            }
            if (saved) {
                try {
                    followUp.action.run();
                } catch (Exception ignored) {
                    // A failed action must not skip unrelated actions from the same save.
                }
            }
        }
        return saved;
    }
}
