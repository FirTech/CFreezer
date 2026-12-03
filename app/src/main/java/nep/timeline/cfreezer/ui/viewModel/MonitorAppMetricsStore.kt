package nep.timeline.cfreezer.ui.viewModel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap

/** Holds volatile monitor values separately from the application's structural list entry. */
internal class MonitorAppMetricsStore {
    private val metricsByApp = ConcurrentHashMap<String, MutableStateFlow<MonitorAppMetrics>>()

    fun metricsFor(packageName: String, userId: Int): StateFlow<MonitorAppMetrics> =
        metricsByApp.getOrPut(key(packageName, userId)) {
            MutableStateFlow(MonitorAppMetrics.Empty)
        }.asStateFlow()

    fun update(packageName: String, userId: Int, next: MonitorAppMetrics) {
        val flow = metricsByApp.getOrPut(key(packageName, userId)) {
            MutableStateFlow(next)
        }
        if (!flow.value.hasSameDisplayedValue(next)) {
            flow.value = next
        }
    }

    private fun key(packageName: String, userId: Int): String = "$userId:$packageName"
}

internal data class MonitorAppMetrics(
    val rssKb: Long,
    val processCount: Int,
    val frozenProcessCount: Int,
) {
    fun hasSameDisplayedValue(other: MonitorAppMetrics): Boolean =
        processCount == other.processCount &&
            frozenProcessCount == other.frozenProcessCount &&
            memoryLabel(rssKb) == memoryLabel(other.rssKb)

    companion object {
        val Empty = MonitorAppMetrics(rssKb = 0L, processCount = 0, frozenProcessCount = 0)

        fun memoryLabel(rssKb: Long): String {
            if (rssKb < 1_000L) return "${rssKb}KB"
            if (rssKb < 1_024_000L) {
                return BigDecimal.valueOf(rssKb)
                    .divide(BigDecimal.valueOf(1_024L), 0, RoundingMode.HALF_UP)
                    .toPlainString() + "MB"
            }
            return BigDecimal.valueOf(rssKb)
                .divide(BigDecimal.valueOf(1_048_576L), 2, RoundingMode.HALF_UP)
                .toPlainString() + "GB"
        }
    }
}
