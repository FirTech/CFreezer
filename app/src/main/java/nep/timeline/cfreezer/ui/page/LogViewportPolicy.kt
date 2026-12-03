package nep.timeline.cfreezer.ui.page

import kotlin.math.ceil

/** Calculates one shared horizontal viewport for every rendered log row. */
object LogViewportPolicy {
    @JvmStatic
    fun contentWidthPx(
        viewportWidthPx: Int,
        longestLineCharacters: Int,
        characterCellWidthPx: Float,
    ): Int {
        val lineWidthPx = ceil(
            longestLineCharacters.coerceAtLeast(0) * characterCellWidthPx.coerceAtLeast(0f)
        ).toInt()
        return maxOf(viewportWidthPx.coerceAtLeast(0), lineWidthPx)
    }
}
