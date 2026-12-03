package nep.timeline.cfreezer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs
import nep.timeline.cfreezer.R

internal val backgroundOomAdjPresets = intArrayOf(0, 100, 200, 500, 800, 900, 999)

internal fun backgroundOomAdjPresetValues(): IntArray = backgroundOomAdjPresets.copyOf()

@Composable
internal fun backgroundOomAdjLabels(): List<String> = listOf(
    stringResource(R.string.oom_adj_default),
    stringResource(R.string.oom_adj_keep_alive),
    stringResource(R.string.oom_adj_visible),
    stringResource(R.string.oom_adj_perceptible),
    stringResource(R.string.oom_adj_service),
    stringResource(R.string.oom_adj_service_b),
    stringResource(R.string.oom_adj_cached),
    stringResource(R.string.oom_adj_low)
)

internal fun backgroundOomAdjSelectedIndex(adj: Int): Int {
    if (adj == AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT) {
        return 0
    }
    val presetIndex = backgroundOomAdjPresets.indexOf(adj)
    return if (presetIndex >= 0) presetIndex + 1 else 0
}

internal fun backgroundOomAdjForIndex(index: Int): Int? {
    return when (index) {
        0 -> AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT
        in 1..backgroundOomAdjPresets.size -> backgroundOomAdjPresets[index - 1]
        else -> null
    }
}
