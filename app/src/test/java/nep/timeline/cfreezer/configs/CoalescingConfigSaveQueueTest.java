package nep.timeline.cfreezer.configs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class CoalescingConfigSaveQueueTest {
    private static final class ManualPoster implements CoalescingConfigSaveQueue.Poster {
        final List<Runnable> posted = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();

        @Override
        public void postDelayed(Runnable task, long delayMs) {
            posted.add(task);
            delays.add(delayMs);
        }

        void runAll() {
            List<Runnable> snapshot = new ArrayList<>(posted);
            posted.clear();
            for (Runnable task : snapshot)
                task.run();
        }
    }

    private static final class RecordingWriter implements CoalescingConfigSaveQueue.Writer {
        final List<String> events;

        RecordingWriter(List<String> events) {
            this.events = events;
        }

        @Override
        public boolean write(String globalJson, String applicationJson, boolean refresh) {
            events.add("write:" + globalJson + "|" + applicationJson + "|" + refresh);
            return true;
        }
    }

    @Test
    public void burstOfRequestsIsWrittenOnceWithLatestPayload() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", false, null);
        queue.request("g2", "a2", false, null);
        queue.request("g3", "a3", false, null);

        assertEquals(1, poster.posted.size());
        assertEquals(Long.valueOf(150L), poster.delays.get(0));
        assertTrue(events.isEmpty());

        poster.runAll();

        assertEquals(List.of("write:g3|a3|false"), events);
    }

    @Test
    public void refreshIsRequestedIfAnyCoalescedCallerAskedForIt() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", true, null);
        queue.request("g2", "a2", false, null);
        poster.runAll();

        assertEquals(List.of("write:g2|a2|true"), events);
    }

    @Test
    public void followUpActionsRunAfterTheWriteInRequestOrder() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", true, () -> events.add("thaw"));
        queue.request("g2", "a2", true, () -> events.add("freeze"));
        poster.runAll();

        assertEquals(List.of("write:g2|a2|true", "thaw", "freeze"), events);
    }

    @Test
    public void aFailedWriteNeverRunsFreezeOrThawFollowUps() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, (g, a, refresh) -> {
            throw new IllegalStateException("storage unavailable");
        }, 150L);

        queue.request("global", "applications", true, () -> events.add("thaw"));
        poster.runAll();

        assertTrue(events.isEmpty());
        org.junit.Assert.assertFalse(queue.drain());
    }

    @Test
    public void independentFileUpdatesKeepThePendingSnapshotOfTheOtherFile() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);
        queue.request(null, "changed-apps", true, null);
        queue.request("hints-off", null, false, null);
        poster.runAll();

        assertEquals(List.of("write:hints-off|changed-apps|true"), events);
    }

    @Test
    public void sameSettingRunsOnlyTheLatestActionAndKeepsIndependentActions() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);
        queue.request(null, "allow", true, "uid-123", () -> events.add("thaw"));
        queue.request(null, "unrelated", true, "uid-456", () -> events.add("other"));
        queue.request(null, "deny", true, "uid-123", () -> events.add("freeze"));
        poster.runAll();

        assertEquals(List.of("write:null|deny|true", "other", "freeze"), events);
    }

    @Test
    public void replacingASettingDuringTheWriteSuppressesItsOldActionEvenWithoutANewAction() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue[] holder = new CoalescingConfigSaveQueue[1];
        holder[0] = new CoalescingConfigSaveQueue(poster, (g, a, refresh) -> {
            events.add(a);
            if ("whitelist".equals(a))
                holder[0].request(null, "kill", true, "process-123", null);
            return true;
        }, 150L);
        holder[0].request(null, "whitelist", true, "process-123", () -> events.add("thaw"));
        poster.runAll();
        poster.runAll();

        assertEquals(List.of("whitelist", "kill"), events);
    }

    @Test
    public void refusedWriteSuppressesActionsAndTheNextSuccessfulWriteCanRecover() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster,
                (g, a, refresh) -> "ok".equals(a), 150L);
        queue.request(null, "failed", true, "app", () -> events.add("stale thaw"));
        org.junit.Assert.assertFalse(queue.drain());
        queue.request(null, "ok", true, "app", () -> events.add("freeze"));
        assertTrue(queue.drain());

        assertEquals(List.of("freeze"), events);
    }

    @Test
    public void importingAWholeConfigDropsAllPendingActions() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);
        queue.request(null, "whitelist", true, "app", () -> events.add("stale thaw"));
        queue.request("old-global", null, true, () -> events.add("stale refresh"));

        assertTrue(queue.replaceAndDrain("imported-global", "imported-apps", true));
        poster.runAll();

        assertEquals(List.of("write:imported-global|imported-apps|true"), events);
    }

    @Test
    public void theNextSaveRetriesTheFailedFileWithoutReplayingItsAction() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, (g, a, refresh) -> {
            events.add("write:" + g + "|" + a + "|" + refresh);
            return g != null;
        }, 150L);
        queue.request(null, "edited-apps", true, "app", () -> events.add("stale thaw"));
        org.junit.Assert.assertFalse(queue.drain());
        queue.request("hints-off", null, false, null);
        assertTrue(queue.drain());

        assertEquals(List.of(
                "write:null|edited-apps|true",
                "write:hints-off|edited-apps|true"
        ), events);
    }

    @Test
    public void failingFollowUpDoesNotSkipLaterOnes() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", true, () -> {
            throw new IllegalStateException("binder died");
        });
        queue.request("g2", "a2", true, () -> events.add("after"));
        poster.runAll();

        assertEquals(List.of("write:g2|a2|true", "after"), events);
    }

    @Test
    public void drainWritesPendingImmediatelyAndLeavesTheScheduledTaskEmpty() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", true, () -> events.add("follow"));
        queue.drain();

        assertEquals(List.of("write:g1|a1|true", "follow"), events);

        poster.runAll();
        assertEquals(List.of("write:g1|a1|true", "follow"), events);
    }

    @Test
    public void drainWithNothingPendingDoesNotWrite() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.drain();

        assertTrue(events.isEmpty());
        assertTrue(poster.posted.isEmpty());
    }

    @Test
    public void requestAfterDrainSchedulesANewWrite() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", false, null);
        queue.drain();
        poster.runAll();
        queue.request("g2", "a2", false, null);

        assertEquals(1, poster.posted.size());
        poster.runAll();
        assertEquals(List.of("write:g1|a1|false", "write:g2|a2|false"), events);
    }

    @Test(timeout = 5000)
    public void drainWaitsForAWriteAlreadyInProgressOnTheBackgroundThread() throws Exception {
        java.util.concurrent.CountDownLatch writeStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseWrite = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean writeFinished = new java.util.concurrent.atomic.AtomicBoolean();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, (g, a, r) -> {
            writeStarted.countDown();
            try {
                releaseWrite.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            writeFinished.set(true);
            return true;
        }, 150L);

        queue.request("g1", "a1", false, null);
        Thread background = new Thread(poster::runAll);
        background.start();
        writeStarted.await();

        java.util.concurrent.atomic.AtomicBoolean finishedWhenDrainReturned = new java.util.concurrent.atomic.AtomicBoolean();
        Thread reader = new Thread(() -> {
            queue.drain();
            finishedWhenDrainReturned.set(writeFinished.get());
        });
        reader.start();
        Thread.sleep(200);
        releaseWrite.countDown();
        reader.join();
        background.join();

        assertTrue(finishedWhenDrainReturned.get());
    }

    @Test
    public void requestAfterFlushSchedulesANewWrite() {
        List<String> events = new ArrayList<>();
        ManualPoster poster = new ManualPoster();
        CoalescingConfigSaveQueue queue = new CoalescingConfigSaveQueue(poster, new RecordingWriter(events), 150L);

        queue.request("g1", "a1", false, null);
        poster.runAll();
        queue.request("g2", "a2", true, null);

        assertEquals(1, poster.posted.size());
        poster.runAll();
        assertEquals(List.of("write:g1|a1|false", "write:g2|a2|true"), events);
    }
}
