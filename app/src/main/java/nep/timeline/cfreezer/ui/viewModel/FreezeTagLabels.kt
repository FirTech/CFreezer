package nep.timeline.cfreezer.ui.viewModel

import androidx.annotation.StringRes
import nep.timeline.cfreezer.R

/**
 * §12 B2：冻结豁免原因码 → 字符串资源的唯一映射点。
 * 取代原先散落在 [FrozenAppItemCompose] 里的硬编码中文 `when`（非中文设备会看到中文标签）。
 * 映射监视列表决定显示的状态。
 */
internal object FreezeTagLabels {

    @StringRes
    fun monitorReasonLabelRes(reason: String?): Int = when (reason) {
        "INPUT" -> R.string.monitor_reason_input
        "VPN" -> R.string.monitor_reason_vpn
        "ACCESSIBILITY" -> R.string.monitor_reason_accessibility
        "AUDIO" -> R.string.monitor_reason_audio
        "LOCATION" -> R.string.monitor_reason_location
        "RECORDING" -> R.string.monitor_reason_recording
        "CAMERA" -> R.string.monitor_reason_camera
        "VISIBLE" -> R.string.monitor_reason_visible
        "WINDOW" -> R.string.monitor_reason_window
        "FORE_GROUND" -> R.string.monitor_reason_foreground_service
        "BROADCASTING" -> R.string.monitor_reason_broadcasting
        "NETWORK" -> R.string.monitor_reason_network
        "TASK" -> R.string.monitor_reason_task
        "WAITING_PUSH" -> R.string.monitor_reason_waiting_push
        "LAUNCH_GUARD" -> R.string.monitor_reason_launch_guard
        "WAITING_FROZEN" -> R.string.monitor_reason_waiting_frozen
        else -> R.string.monitor_reason_running
    }
}
