package nep.timeline.cfreezer.ui.page

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.binders.DataInterface
import nep.timeline.cfreezer.ui.utils.AppContext

internal data class HomeDiagnostics(
    val snapshot: InfoPageDataLoader.Snapshot? = InfoPageDataLoader.cached(),
    val capabilities: Map<String, String> = emptyMap(),
    val completed: Boolean = false,
    val capabilitiesUpdatedAt: Long = -1,
)

private var diagnosticsCache by mutableStateOf(HomeDiagnostics())
private val diagnosticsGate = Mutex()

@Composable
internal fun rememberHomeDiagnostics(visible: Boolean, binder: DataInterface?): HomeDiagnostics {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var state by remember { mutableStateOf(diagnosticsCache.copy(completed = false)) }
    val resolver = AppContext.context.contentResolver
    LaunchedEffect(visible && resumed, binder) {
        if (!visible || !resumed) return@LaunchedEffect
        diagnosticsGate.withLock {
            val next = withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val sample = InfoPageDataLoader.load(binder)
                currentCoroutineContext().ensureActive()
                val capabilities = HomeDashboardDataLoader.loadCachedCapabilities(resolver)
                HomeDiagnostics(
                    snapshot = if (sample.updatedAtWallMs > 0) sample else state.snapshot,
                    capabilities = capabilities.ifEmpty { state.capabilities },
                    completed = sample.isComplete,
                    capabilitiesUpdatedAt = if (capabilities.isNotEmpty()) System.currentTimeMillis() else state.capabilitiesUpdatedAt,
                )
            }
            currentCoroutineContext().ensureActive()
            state = next
            diagnosticsCache = next
        }
    }
    return state
}

internal fun cachedHomeDiagnostics() = diagnosticsCache.copy(completed = false)
