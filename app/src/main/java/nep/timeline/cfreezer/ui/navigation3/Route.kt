package nep.timeline.cfreezer.ui.navigation3

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Type-safe navigation keys for Navigation3.
 * Each destination is a NavKey (data object/data class) and can be saved/restored in the back stack.
 */
sealed interface Route : NavKey {
    @Serializable
    data object Main : Route

    @Serializable
    data object About : Route

    @Serializable
    data class Log(val packageName: String? = null, val appName: String? = null) : Route

    /**
     * Full-page view of one home card. Carries the card id so a single destination serves every
     * card instead of one route per card, which keeps the back stack serialisable and the detail
     * page free of per-card navigation code.
     */
    @Serializable
    data class HomeCardDetail(val cardId: String, val expandedApp: String? = null) : Route

    @Serializable
    data class AppDetail(val packageName: String, val userId: Int, val appName: String) : Route
}
