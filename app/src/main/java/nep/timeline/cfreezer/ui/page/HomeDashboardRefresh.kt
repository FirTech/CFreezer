package nep.timeline.cfreezer.ui.page

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.util.DozeStatsSnapshot
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.HomeRefreshPolicy

@Composable
fun rememberHomeDashboard(
    enabledCardIds: Set<String>,
    homeSettled: Boolean,
    mainRoute: Boolean,
    overlayVisible: Boolean,
): HomeDashboardDataLoader.State {
    val context = AppContext.context
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var interactive by remember(context) { mutableStateOf(false) }
    var screenRevision by remember { mutableStateOf(0) }
    DisposableEffect(owner, context, mainRoute) {
        if (!mainRoute) return@DisposableEffect onDispose {}
        resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                screenRevision++
                interactive = intent?.action == Intent.ACTION_SCREEN_ON
            }
        }
        context.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }

    LaunchedEffect(context, mainRoute, resumed) {
        if (!mainRoute || !resumed) {
            interactive = false
            return@LaunchedEffect
        }
        val revision = screenRevision
        val screenOn = withContext(Dispatchers.IO) {
            context.getSystemService(PowerManager::class.java)?.isInteractive == true
        }
        if (revision == screenRevision)
            interactive = screenOn
    }

    val selection = HomeDashboardDataLoader.selection(enabledCardIds)
    val memoryEnabled = selection.memoryEnabled
    val legacyEnabled = selection.legacyStatsEnabled
    val dashboardEnabled = selection.dashboardEnabled
    val allowed = HomeRefreshPolicy.shouldRefresh(
        resumed, homeSettled, interactive, overlayVisible || !mainRoute,
        dashboardEnabled || memoryEnabled || legacyEnabled,
    )
    val sources = remember(context) { HomeDashboardDataLoader.sources(context.contentResolver) }
    var state by remember { mutableStateOf(HomeDashboardCache.state.paused()) }
    LaunchedEffect(allowed, dashboardEnabled, memoryEnabled, legacyEnabled, sources) {
        if (!allowed) {
            state = state.paused()
            return@LaunchedEffect
        }
        refreshHomeDashboard(sources, dashboardEnabled, memoryEnabled, legacyEnabled,
            previous = { state },
            publish = { next ->
                state = next
                HomeDashboardCache.state = next.paused()
            },
        )
    }
    return if (allowed) state else state.paused()
}

internal fun cachedHomeDashboard(): HomeDashboardDataLoader.State = HomeDashboardCache.state.paused()

private var cachedDozeStats by mutableStateOf<DozeStatsSnapshot?>(null)

/**
 * The Doze snapshot published by the core, refreshed while the card is on screen.
 *
 * <p>The manager no longer measures Doze itself. It cannot: it is stopped when the screen goes off,
 * which is exactly when the device dozes, so its own sampler only ever saw the minutes the card was
 * visible. The core measures in system_server and writes a snapshot; this reads it.
 *
 * <p>Polling stops when the composable leaves composition, so an off-screen card costs nothing.
 */
@Composable
internal fun rememberDozeStats(active: Boolean = true): DozeStatsSnapshot? {
    val context = AppContext.context
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(context, active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                cachedDozeStats = withContext(Dispatchers.IO) { readDozeStats(context) }
                delay(HomeRefreshPolicy.INTERVAL_MS)
            }
        }
    }
    return cachedDozeStats
}

private fun readDozeStats(context: Context): DozeStatsSnapshot? {
    return try {
        DozeStatsSnapshot.decode(
            Settings.Global.getString(context.contentResolver, DozeStatsSnapshot.SETTINGS_KEY)
        )
    } catch (ignored: Throwable) {
        null
    }
}

private object HomeDashboardCache {
    var state = HomeDashboardDataLoader.State.empty()
}

private val homeDashboardSamplingGate = Mutex()

internal suspend fun refreshHomeDashboard(
    sources: HomeDashboardDataLoader.Sources,
    dashboardEnabled: Boolean,
    memoryEnabled: Boolean,
    legacyEnabled: Boolean,
    previous: () -> HomeDashboardDataLoader.State,
    publish: (HomeDashboardDataLoader.State) -> Unit,
    pause: suspend (Long) -> Unit = { delay(it) },
) {
    while (true) {
        homeDashboardSamplingGate.withLock {
            currentCoroutineContext().ensureActive()
            val old = previous()
            val next = withContext(Dispatchers.IO) {
                val generation = currentCoroutineContext()
                generation.ensureActive()
                val loaded = HomeDashboardDataLoader.load(old, sources, dashboardEnabled, memoryEnabled, legacyEnabled) {
                    generation.ensureActive()
                }
                warmDecisionIdentities(loaded.decisionRows)
                loaded
            }
            currentCoroutineContext().ensureActive()
            publish(next)
        }
        pause(HomeRefreshPolicy.INTERVAL_MS)
    }
}

/**
 * Resolves the identities the decision card will draw before it draws them.
 *
 * <p>Rows can only paint a cached icon on their first frame; warming here (already on an IO thread,
 * before the state is published) means the card never shows the empty-box-then-icon sequence that
 * read as flicker. Memoised, so later ticks are map lookups.
 */
private fun warmDecisionIdentities(rows: List<HomeDashboardProjection.AppRow>) {
    try {
        rows.take(DECISION_IDENTITY_WARM_COUNT).forEach { row ->
            HomeAppIdentityResolver.resolve(AppContext.context, row.key)
        }
    } catch (_: Throwable) {
    }
}

private const val DECISION_IDENTITY_WARM_COUNT = 20
