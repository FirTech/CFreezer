package nep.timeline.cfreezer.ui.viewModel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppListModeCacheTest {
    @Test
    fun keepsNormalAndMonitorListsIndependent() {
        val cache = AppListModeCache<String>()

        cache.replace(AppListModeCache.NORMAL_MODE, listOf("user", "system"))
        cache.replace(AppListModeCache.MONITOR_MODE, listOf("running"))

        assertEquals(listOf("user", "system"), cache.get(AppListModeCache.NORMAL_MODE))
        assertEquals(listOf("running"), cache.get(AppListModeCache.MONITOR_MODE))
    }

    @Test
    fun clearingNormalListDoesNotClearMonitorList() {
        val cache = AppListModeCache<String>()
        cache.replace(AppListModeCache.NORMAL_MODE, listOf("catalog"))
        cache.replace(AppListModeCache.MONITOR_MODE, listOf("running"))

        cache.clear(AppListModeCache.NORMAL_MODE)

        assertTrue(cache.get(AppListModeCache.NORMAL_MODE).isEmpty())
        assertEquals(listOf("running"), cache.get(AppListModeCache.MONITOR_MODE))
    }
}
