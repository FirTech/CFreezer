package nep.timeline.cfreezer.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LifecycleResumeEffect

/** The main tab layout lives for the activity. Its navigation entry supplies the animated position. */
@Stable
internal class RetainedMainPane {
    private var present by mutableStateOf(false)
    private var resumed by mutableStateOf(false)
    private var anchorOrigin by mutableStateOf(Offset.Zero)
    private var hostOrigin by mutableStateOf(Offset.Zero)

    @Composable
    fun SceneAnchor() {
        DisposableEffect(Unit) {
            present = true
            onDispose { present = false }
        }
        LifecycleResumeEffect(Unit) {
            resumed = true
            onPauseOrDispose { resumed = false }
        }
        Spacer(Modifier.fillMaxSize().onGloballyPositioned { anchorOrigin = it.positionInRoot() })
    }

    @Composable
    fun Content(onMainRoute: Boolean, retainDashboard: Boolean, content: @Composable () -> Unit) {
        val interactive = onMainRoute && resumed
        val tabState = rememberSaveableStateHolder()
        // Only the dashboard has an expensive grid to retain. Other tabs keep their saved state.
        if (!present && !onMainRoute && !retainDashboard) return
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { hostOrigin = it.positionInRoot() }
                .graphicsLayer {
                    // Keeping this layer placed preserves the grid's layout and display list.
                    alpha = if (present) 1f else 0f
                    translationX = anchorOrigin.x - hostOrigin.x
                    translationY = anchorOrigin.y - hostOrigin.y
                }
        ) {
            CompositionLocalProvider(LocalMainRouteActive provides interactive) {
                Box(if (interactive) Modifier else Modifier.clearAndSetSemantics {}) {
                    tabState.SaveableStateProvider("main", content)
                }
            }
            if (!interactive) {
                // Cover just the retained pane. Gestures and controls on the detail above still work.
                Spacer(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                })
            }
        }
    }
}
