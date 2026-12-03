package nep.timeline.cfreezer.ui.viewModel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Test

class MonitorAppMetricsStoreTest {
    @Test
    fun doesNotPublishWhenOnlyRawRssChangesInsideTheSameDisplayBucket() {
        val store = MonitorAppMetricsStore()
        store.update("com.example.app", 10, MonitorAppMetrics(1_536L, 2, 1))
        val state = store.metricsFor("com.example.app", 10)
        val previous = state.value

        store.update("com.example.app", 10, MonitorAppMetrics(1_540L, 2, 1))

        assertSame(previous, state.value)
    }

    @Test
    fun publishesWhenDisplayedMetricsChange() {
        val store = MonitorAppMetricsStore()
        store.update("com.example.app", 10, MonitorAppMetrics(1_536L, 2, 1))
        val state = store.metricsFor("com.example.app", 10)

        store.update("com.example.app", 10, MonitorAppMetrics(2_560L, 2, 1))

        assertFalse(state.value.hasSameDisplayedValue(MonitorAppMetrics(1_536L, 2, 1)))
        assertEquals("3MB", MonitorAppMetrics.memoryLabel(state.value.rssKb))
    }
}
