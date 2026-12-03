package nep.timeline.cfreezer.ui.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import nep.timeline.cfreezer.GlobalVars

@Composable
fun App(
    active: Boolean,
    padding: PaddingValues = PaddingValues(0.dp)
) {
    var appState by if (GlobalVars.globalSettings != null) remember {
        mutableStateOf(
            AppState(
                // The theme selector is gone: the application always follows the system setting.
                themeMode = ThemeModePolicy.SYSTEM,
                enablePredictiveBack = GlobalVars.globalSettings.enablePredictiveBack,
                navigationStyle = GlobalVars.globalSettings.navigationStyle,
                blur = GlobalVars.globalSettings.blurUI && GlobalVars.globalSettings.navigationStyle == 2,
                blurIntensity = GlobalVars.globalSettings.blurIntensity.coerceIn(0, 100),
            )
        )
    } else remember { mutableStateOf(AppState()) }
    val updateAppState: ((AppState) -> AppState) -> Unit = remember {
        { transform -> appState = transform(appState) }
    }

    AppTheme(
        colorMode = appState.themeMode,
        smoothRounding = false,
    ) {
        CompositionLocalProvider(
            LocalAppState provides appState,
            LocalUpdateAppState provides updateAppState,
        ) {
            AppContent(active, padding)
        }
    }
}
