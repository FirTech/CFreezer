package nep.timeline.cfreezer.ui.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported

@Stable
data class AppState(
    // UI
    val themeMode: Int = ThemeModePolicy.SYSTEM,
    val navigationStyle: Int = 0,
    val blur: Boolean = isRuntimeShaderSupported(),
    val blurIntensity: Int = 50,
    val enablePredictiveBack: Boolean = true,
    val enablePageUserScroll: Boolean = true,
    val enableScrollEndHaptic: Boolean = true,
    val enableCornerClip: Boolean = true,
    val enableDim: Boolean = true,
    val blockInputDuringTransition: Boolean = true,
    val popDirectionFollowsSwipeEdge: Boolean = false,
)

val LocalAppState = compositionLocalOf<AppState> {
    error("No AppState provided!")
}

val LocalUpdateAppState = staticCompositionLocalOf<((AppState) -> AppState) -> Unit> {
    error("No AppState updater provided!")
}
