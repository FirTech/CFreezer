package nep.timeline.cfreezer.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.MonitorRefreshPolicy
import nep.timeline.cfreezer.utils.PackageUtils
import nep.timeline.cfreezer.ui.utils.WindowUtils

class AppListViewModel : ViewModel() {
    private val _filterApps = MutableStateFlow<List<AppItem>>(emptyList())
    private val _cacheFilterApps = MutableStateFlow<List<AppItem>>(emptyList())
    private val _search = MutableStateFlow("")
    private val _type = MutableStateFlow(GlobalVars.globalSettings.mainType)
    private val _updatedApps = MutableStateFlow(true)
    private val modeCache = AppListModeCache<AppItem>()
    internal val monitorMetrics = MonitorAppMetricsStore()
    val search: StateFlow<String> = _search
    var cacheFilterApps: StateFlow<List<AppItem>> = _cacheFilterApps
    val type: StateFlow<Int> = _type
    var filterApps: StateFlow<List<AppItem>> = _filterApps
    val updatedApps: StateFlow<Boolean> = _updatedApps
    private val loadLock = Any()
    private var loadingApps = false
    private var pendingRefresh = false
    private val monitorRefreshPaused = AtomicBoolean(true)
    private val monitorRefreshGeneration = AtomicLong(0L)
    private val normalCatalogInvalidated = AtomicBoolean(false)
    /** Last config revision this list was built from; a mismatch forces a rebuild on re-entry. */
    private val seenConfigRevision = AtomicLong(ConfigManager.revision())
    /** Consecutive empty monitor loads; drives the automatic retry instead of a stuck spinner. */
    private val emptyLoads = AtomicLong(0L)

    init {
        // Warm the package catalog while the user is still on the dashboard: the first visit to the
        // application list used to run this whole scan in front of the spinner.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { PackageUtils.filter(3) }
        }
    }

    private fun autoUpdateCacheFilterApps() {
        viewModelScope.launch {
            combine(_filterApps, _search, _type) { apps, search, type ->
                apps.asSequence()
                    .filter {
                        when (type) {
                            0 -> !PackageUtils.isSystemUIChecker(AppContext.context, it.packageInfo)
                            1 -> PackageUtils.isSystemUIChecker(AppContext.context, it.packageInfo)
                            else -> true
                        }
                    }
                    .filter {
                        if (search.isNotEmpty())
                            it.appName.contains(search, ignoreCase = true) || it.packageName.contains(search, ignoreCase = true)
                        else true
                    }.toList()
            }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { filteredApps ->
                // Warm before publishing: a row can only draw a cached icon on its first frame,
                // so publishing first would guarantee one placeholder frame on every entry.
                withContext(Dispatchers.IO) { warmVisibleIcons(filteredApps) }
                _cacheFilterApps.value = filteredApps
            }
        }
    }

    /**
     * Pre-renders the icons the first screen needs, off the main thread.
     *
     * <p>Rows can only draw a cached icon on their first frame; without this the first screenful of
     * every cold start went through "empty box -> icon", which read as flicker. Only a screenful is
     * warmed — the rest are loaded lazily as they scroll in.
     */
    private fun warmVisibleIcons(apps: List<AppItem>) {
        apps.take(VISIBLE_ICON_WARM_COUNT).forEach { app ->
            try {
                PackageUtils.loadCachedAppIconBitmap(AppContext.context, app.packageInfo, app.userId)
            } catch (_: Throwable) {
            }
        }
    }

    private companion object {
        /** Roughly one screen of list rows. */
        const val VISIBLE_ICON_WARM_COUNT = 14
        /** Bounded automatic retries when a monitor scan comes back empty. */
        const val EMPTY_LOAD_RETRIES = 5L
        const val EMPTY_LOAD_RETRY_MS = 1_200L
    }

    private fun publishApps(type: Int, incoming: List<AppItem>) {
        if (!MonitorRefreshPolicy.isMonitorListType(type)) {
            modeCache.replace(AppListModeCache.NORMAL_MODE, incoming)
            _filterApps.value = incoming
            return
        }

        incoming.forEach { app ->
            monitorMetrics.update(
                packageName = app.packageName,
                userId = app.userId,
                next = MonitorAppMetrics(
                    rssKb = app.rss,
                    processCount = app.applicationProcessCount,
                    frozenProcessCount = app.frozenProcessCount,
                ),
            )
        }
        val current = _filterApps.value
        val currentByKey = current.associateBy { it.packageName to it.userId }
        val merged = incoming.map { next ->
            val previous = currentByKey[next.packageName to next.userId]
            if (previous != null && sameMonitorStructure(previous, next)) previous else next
        }

        if (current.size == merged.size && current.indices.all { current[it] === merged[it] }) {
            modeCache.replace(type, merged)
            return
        }
        modeCache.replace(type, merged)
        _filterApps.value = merged
    }

    private fun sameMonitorStructure(current: AppItem, next: AppItem): Boolean {
        return current.appName == next.appName &&
            current.isFrozen == next.isFrozen &&
            current.frozenType == next.frozenType &&
            current.notFrozenReason == next.notFrozenReason &&
            current.white == next.white &&
            current.black == next.black
    }

    fun updateByQuery(appName: String = _search.value, type: Int) {
        _search.value = appName
        if (_type.value != type) {
            _type.value = type
            val mode = if (MonitorRefreshPolicy.isMonitorListType(type)) type else AppListModeCache.NORMAL_MODE
            _filterApps.value = modeCache.get(mode)
            _updatedApps.value = _filterApps.value.isNotEmpty()
            GlobalVars.globalSettings.mainType = type
            // Persist selection away from the Compose event path so mode switching starts immediately.
            ConfigManager.savePresentationConfigAsync()
        }
    }

    /**
     * Package broadcasts only invalidate static metadata. The existing background queue owns
     * the subsequent PackageManager query, so broadcasts never perform binder work themselves.
     */
    fun onApplicationCatalogInvalidated() {
        PackageUtils.invalidateApplicationCatalog()
        modeCache.clear(AppListModeCache.NORMAL_MODE)
        if (!MonitorRefreshPolicy.isMonitorListType(_type.value)) {
            _filterApps.value = emptyList()
            _updatedApps.value = false
        }
        normalCatalogInvalidated.set(true)
        getFilterApps()
    }

    /** Blocks monitor scans and discards an already queued monitor result while motion is active. */
    fun setMonitorRefreshPaused(paused: Boolean) {
        val changed = monitorRefreshPaused.getAndSet(paused) != paused
        if (paused && changed) {
            monitorRefreshGeneration.incrementAndGet()
        }
    }

    private fun isMonitorRefreshBlocked(type: Int, generation: Long): Boolean {
        return MonitorRefreshPolicy.isMonitorListType(type)
                && (monitorRefreshPaused.get() || generation != monitorRefreshGeneration.get())
    }

    fun getFilterApps(type: Int = _type.value) {
        // Returning from an application's settings page lands here. The list caches the resolved
        // labels/flags, so a save has to invalidate it or the row keeps the previous switches.
        val revision = ConfigManager.revision()
        if (revision > seenConfigRevision.getAndAccumulate(revision, Math::max)) {
            modeCache.clear(AppListModeCache.NORMAL_MODE)
            normalCatalogInvalidated.set(true)
        }
        val monitorType = MonitorRefreshPolicy.isMonitorListType(type)
        val reloadNormalCatalog = !monitorType && normalCatalogInvalidated.get()
        if (!monitorType
            && _filterApps.value.isNotEmpty()
            && _filterApps.value.all { !it.isFrozenData }
            && !reloadNormalCatalog) {
            _updatedApps.value = true
            return
        }
        if (!tryStartLoad()) return
        val monitorGeneration = monitorRefreshGeneration.get()
        // WindowUtils.handler.removeCallbacksAndMessages(null)
        viewModelScope.launch {
            WindowUtils.monitorRefreshHandler.post {
                try {
                    if (isMonitorRefreshBlocked(type, monitorGeneration)) {
                        return@post
                    }
                    if (!monitorType)
                        normalCatalogInvalidated.getAndSet(false)
                    val incoming = when (type) {
                        0 -> PackageUtils.filter(3)
                        1 -> PackageUtils.filter(3)
                        MonitorRefreshPolicy.ALL_MONITOR_LIST_TYPE ->
                            PackageUtils.getFrozenApplication(AppContext.context, false)
                        // "Third-party monitor" always hides system/built-in apps now that the
                        // filter is not a setting any more; "all running" is the other mode.
                        else -> PackageUtils.getFrozenApplication(AppContext.context, true)
                    }
                    if (isMonitorRefreshBlocked(type, monitorGeneration) ||
                        (_type.value != type && MonitorRefreshPolicy.isMonitorListType(_type.value) != monitorType)) {
                        return@post
                    }
                    publishApps(type, incoming)
                    _updatedApps.value = true

                    // An empty monitor scan usually means the core snapshot was not written yet.
                    // Retrying here turns "switch pages and come back" into "wait a moment".
                    if (monitorType && incoming.isEmpty() && emptyLoads.incrementAndGet() <= EMPTY_LOAD_RETRIES) {
                        WindowUtils.monitorRefreshHandler.postDelayed({
                            getFilterApps(_type.value)
                        }, EMPTY_LOAD_RETRY_MS)
                    } else if (incoming.isNotEmpty()) {
                        emptyLoads.set(0L)
                    }
                } finally {
                    if (finishLoad()) getFilterApps()
                }
            }
        }
    }

    private fun tryStartLoad(): Boolean = synchronized(loadLock) {
        if (loadingApps) {
            pendingRefresh = true
            false
        } else {
            loadingApps = true
            true
        }
    }

    private fun finishLoad(): Boolean = synchronized(loadLock) {
        loadingApps = false
        val refreshAgain = pendingRefresh
        pendingRefresh = false
        refreshAgain
    }

    fun update() {
        if (!tryStartLoad()) return
        val monitorGeneration = monitorRefreshGeneration.get()
        viewModelScope.launch {
            if (_filterApps.value.isEmpty())
                _updatedApps.value = false
            WindowUtils.monitorRefreshHandler.post {
                try {
                    val currentType = _type.value
                    if (isMonitorRefreshBlocked(currentType, monitorGeneration)) {
                        return@post
                    }
                    if (!MonitorRefreshPolicy.isMonitorListType(currentType))
                        normalCatalogInvalidated.getAndSet(false)
                    val incoming = when (currentType) {
                        0 -> PackageUtils.filter(3)
                        1 -> PackageUtils.filter(3)
                        MonitorRefreshPolicy.ALL_MONITOR_LIST_TYPE ->
                            PackageUtils.getFrozenApplication(AppContext.context, false)
                        // "Third-party monitor" always hides system/built-in apps now that the
                        // filter is not a setting any more; "all running" is the other mode.
                        else -> PackageUtils.getFrozenApplication(AppContext.context, true)
                    }
                    if (isMonitorRefreshBlocked(currentType, monitorGeneration)) {
                        return@post
                    }
                    publishApps(currentType, incoming)
                    _updatedApps.value = true
                } finally {
                    if (finishLoad()) update()
                }
            }
        }
    }

    init {
        autoUpdateCacheFilterApps()
    }
}
