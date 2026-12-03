package nep.timeline.cfreezer.ui.viewModel

import nep.timeline.cfreezer.R
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * §12 B2：冻结豁免原因码 → 字符串资源的唯一映射。
 */
class FreezeTagLabelsTest {

    private val knownReasons = listOf(
        "INPUT", "VPN", "ACCESSIBILITY", "AUDIO", "LOCATION", "RECORDING",
        "CAMERA", "VISIBLE", "WINDOW", "FORE_GROUND", "BROADCASTING",
    )

    @Test
    fun everyKnownReasonMapsToItsOwnResource() {
        val expected = mapOf(
            "INPUT" to R.string.monitor_reason_input,
            "VPN" to R.string.monitor_reason_vpn,
            "ACCESSIBILITY" to R.string.monitor_reason_accessibility,
            "AUDIO" to R.string.monitor_reason_audio,
            "LOCATION" to R.string.monitor_reason_location,
            "RECORDING" to R.string.monitor_reason_recording,
            "CAMERA" to R.string.monitor_reason_camera,
            "VISIBLE" to R.string.monitor_reason_visible,
            "WINDOW" to R.string.monitor_reason_window,
            "FORE_GROUND" to R.string.monitor_reason_foreground_service,
            "BROADCASTING" to R.string.monitor_reason_broadcasting,
        )
        assertEquals(knownReasons.toSet(), expected.keys.toSet())
        for ((reason, res) in expected) {
            assertEquals(reason, res, FreezeTagLabels.monitorReasonLabelRes(reason))
        }
    }

    @Test
    fun resourceIdsArePairwiseDistinct() {
        // 若单测环境下 R 被打桩成全 0，这条会立刻揭穿，而不是让上一条断言假绿。
        val ids = knownReasons.map { FreezeTagLabels.monitorReasonLabelRes(it) }
        assertEquals(knownReasons.size, ids.size)
        assertEquals(knownReasons.size, ids.toSet().size)
    }

    @Test
    fun runningAppsAndUnknownReasonsUseTheRunningLabel() {
        for (reason in listOf(null, "", "RUNNING", "UNKNOWN", "SYSTEM_PROTECTED", "FREEZE_VERIFY_FAILED")) {
            assertEquals(R.string.monitor_reason_running, FreezeTagLabels.monitorReasonLabelRes(reason))
        }
        assertEquals(R.string.monitor_reason_waiting_frozen, FreezeTagLabels.monitorReasonLabelRes("WAITING_FROZEN"))
    }
}
