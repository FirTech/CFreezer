package nep.timeline.cfreezer.ui

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundOomAdjOptionsTest {
    @Test
    fun sharedPresetsExposeTheFixedOomLevels() {
        assertArrayEquals(
            intArrayOf(0, 100, 200, 500, 800, 900, 999),
            backgroundOomAdjPresetValues()
        )
        assertEquals(
            AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT,
            backgroundOomAdjForIndex(0)
        )
    }
}
