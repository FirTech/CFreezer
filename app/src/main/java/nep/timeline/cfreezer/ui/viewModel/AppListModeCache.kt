package nep.timeline.cfreezer.ui.viewModel

/** Keeps independently loaded list snapshots so mode changes do not tear down the visible list. */
internal class AppListModeCache<T> {
    private val snapshots = mutableMapOf<Int, List<T>>()

    @Synchronized
    fun get(mode: Int): List<T> = snapshots[mode].orEmpty()

    @Synchronized
    fun replace(mode: Int, items: List<T>) {
        snapshots[mode] = items
    }

    @Synchronized
    fun clear(mode: Int) {
        snapshots.remove(mode)
    }

    companion object {
        const val NORMAL_MODE = 0
        const val MONITOR_MODE = 2
    }
}
