package nep.timeline.cfreezer.ui.page

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class HomeDashboardRefreshTest {
    private open class Source : HomeDashboardDataLoader.Sources {
        val reads = AtomicInteger()
        override fun dashboard(): String? { reads.incrementAndGet(); return null }
        override fun meminfo(): String? = error("Memory disabled")
        override fun legacyStats(): HomeStatsDataLoader.Snapshot = error("Legacy disabled")
        override fun elapsedRealtimeMs() = 100L
        override fun wallTimeMs() = 100100L
    }

    @Test fun entersImmediatelyThenWaitsExactlyTwoSecondsAfterEachCompletedSample() = runBlocking {
        val source = Source()
        val events = mutableListOf<String>()
        var state = HomeDashboardDataLoader.State.empty()
        try {
            refreshHomeDashboard(source, true, false, false, { state }, {
                state = it
                events += "sample:${source.reads.get()}"
            }, { interval ->
                events += "delay:$interval"
                if (source.reads.get() == 2) throw CancellationException("finished")
            })
        } catch (_: CancellationException) { }
        assertEquals(listOf("sample:1", "delay:2000", "sample:2", "delay:2000"), events)
    }

    @Test fun cancelledBlockingReadCannotPublishLateOrOverlapNewGeneration() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val source = object : Source() {
            override fun dashboard(): String? {
                val active = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { maxOf(it, active) }
                try {
                    if (reads.incrementAndGet() == 1) {
                        entered.complete(Unit)
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return null
                } finally { inFlight.decrementAndGet() }
            }
        }
        var oldPublications = 0
        val newPublished = CompletableDeferred<Unit>()
        val old = launch {
            refreshHomeDashboard(source, true, false, false,
                { HomeDashboardDataLoader.State.empty() }, { oldPublications++ })
        }
        var newer: kotlinx.coroutines.Job? = null
        try {
            withTimeout(5000) { entered.await() }
            old.cancel()
            newer = launch {
                refreshHomeDashboard(source, true, false, false,
                    { HomeDashboardDataLoader.State.empty() }, { newPublished.complete(Unit) })
            }
            release.countDown()
            withTimeout(5000) { newPublished.await() }
            old.join()
            assertEquals(0, oldPublications)
            assertEquals(1, maxInFlight.get())
            assertEquals(2, source.reads.get())
        } finally {
            release.countDown()
            old.cancelAndJoin()
            newer?.cancelAndJoin()
        }
    }

    @Test fun cancellationDuringBinderPreventsEveryFollowingSource() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val memoryReads = AtomicInteger()
        val statsReads = AtomicInteger()
        var published = 0
        val source = object : Source() {
            override fun dashboard(): String? {
                reads.incrementAndGet()
                entered.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                return null
            }
            override fun meminfo(): String? { memoryReads.incrementAndGet(); return null }
            override fun legacyStats(): HomeStatsDataLoader.Snapshot {
                statsReads.incrementAndGet()
                return HomeStatsDataLoader.Snapshot.empty()
            }
        }
        val job = launch {
            refreshHomeDashboard(source, true, true, true,
                { HomeDashboardDataLoader.State.empty() }, { published++ })
        }
        try {
            withTimeout(5000) { entered.await() }
            job.cancel()
            release.countDown()
            job.join()
            assertEquals(1, source.reads.get())
            assertEquals("cancelled Binder continued into meminfo", 0, memoryReads.get())
            assertEquals("cancelled Binder continued into Settings", 0, statsReads.get())
            assertEquals(0, published)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun cancelledQueueFromAnotherCompositionNeverStartsItsBinder() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val first = object : Source() {
            override fun dashboard(): String? {
                reads.incrementAndGet()
                entered.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                return null
            }
        }
        val cancelledSource = Source()
        val replacementSource = Source()
        val replacementPublished = CompletableDeferred<Unit>()
        val blocker = launch {
            refreshHomeDashboard(first, true, false, false,
                { HomeDashboardDataLoader.State.empty() }, {}, { throw CancellationException() })
        }
        var queued: kotlinx.coroutines.Job? = null
        var replacement: kotlinx.coroutines.Job? = null
        try {
            withTimeout(5000) { entered.await() }
            queued = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                refreshHomeDashboard(cancelledSource, true, false, false,
                    { HomeDashboardDataLoader.State.empty() }, { fail("cancelled queue published") })
            }
            queued.cancel()
            withTimeout(2000) { queued.join() }
            assertEquals(0, cancelledSource.reads.get())
            replacement = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                refreshHomeDashboard(replacementSource, true, false, false,
                    { HomeDashboardDataLoader.State.empty() }, { replacementPublished.complete(Unit) })
            }
            release.countDown()
            withTimeout(5000) { replacementPublished.await(); queued.join(); blocker.join() }
            assertEquals("cancelled cross-composition queue started Binder", 0, cancelledSource.reads.get())
            assertEquals(1, replacementSource.reads.get())
        } finally {
            release.countDown()
            blocker.cancelAndJoin()
            queued?.cancelAndJoin()
            replacement?.cancelAndJoin()
        }
    }

    @Test fun cancellationBetweenSettingsKeysStopsRemainingProductionReads() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val settingsReads = AtomicInteger()
        var published = 0
        val source = object : Source() {
            override fun legacyStats(checkActive: Runnable): HomeStatsDataLoader.Snapshot {
                return HomeStatsDataLoader.loadSettings({ _ ->
                    settingsReads.incrementAndGet()
                    entered.complete(Unit)
                    check(release.await(5, TimeUnit.SECONDS))
                    ""
                }, checkActive)
            }
        }
        val job = launch {
            refreshHomeDashboard(source, false, false, true,
                { HomeDashboardDataLoader.State.empty() }, { published++ })
        }
        try {
            withTimeout(5000) { entered.await() }
            job.cancel()
            release.countDown()
            job.join()
            assertEquals(1, settingsReads.get())
            assertEquals(0, published)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }
}
