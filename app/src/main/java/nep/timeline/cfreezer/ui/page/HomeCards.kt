package nep.timeline.cfreezer.ui.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import nep.timeline.cfreezer.R
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * Static description of one home card: its id, title, and how it behaves in edit mode.
 *
 * The catalogue is deliberately a value list rather than a registry keyed by the id string: the
 * layout code stores ids, and a typo in one place has to fail loudly in the layout tests instead of
 * silently producing a blank card.
 */
@Immutable
data class HomeCardSpec(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int,
    /** Cards the user can remove. Pinned cards are structural entry points. */
    val removable: Boolean,
)

/** The card catalogue. Order here is the default order (see {@link HomeCardLayout}). */
object HomeCards {
    val specs: List<HomeCardSpec> = listOf(
        HomeCardSpec(
            id = HomeCardLayout.ID_STATUS,
            titleRes = R.string.app_name,
            subtitleRes = R.string.working,
            removable = false,
        ),
        HomeCardSpec(
            id = HomeCardLayout.ID_DECISIONS,
            titleRes = R.string.home_card_decisions,
            subtitleRes = R.string.home_card_decisions_summary,
            removable = true,
        ),
        HomeCardSpec(HomeDashboardDataLoader.ID_MEMORY, R.string.dashboard_memory, R.string.dashboard_memory_summary, true),
        HomeCardSpec(HomeDashboardDataLoader.ID_DOZE, R.string.dashboard_doze, R.string.dashboard_doze_summary, true),
        HomeCardSpec(
            id = HomeCardLayout.ID_CORE,
            titleRes = R.string.home_card_core,
            subtitleRes = R.string.home_card_core_summary,
            removable = true,
        ),
        HomeCardSpec(
            id = HomeCardLayout.ID_LOG,
            titleRes = R.string.home_view_log,
            subtitleRes = R.string.home_view_log_summary,
            removable = false,
        ),
        HomeCardSpec(
            id = HomeCardLayout.ID_ABOUT,
            titleRes = R.string.home_about_freezer,
            subtitleRes = R.string.home_about_freezer_summary,
            removable = false,
        ),
    ).sortedBy { HomeCardLayout.catalogue().indexOf(it.id) }

    val catalogue: List<String> = specs.map { it.id }

    /** Cards the user may remove, for the layout encoder. */
    val removable: Set<String> = specs.filter { it.removable }.map { it.id }.toSet()

    fun specOf(id: String?): HomeCardSpec? = specs.firstOrNull { it.id == id }

    fun titleOf(id: String): String =
        specOf(id)?.let { stringOf(it.titleRes) } ?: id

    fun subtitleOf(id: String): String =
        specOf(id)?.let { stringOf(it.subtitleRes) } ?: ""

    /**
     * Resolves a string resource without a Composition. The catalogue is built once at class-init
     * and the app context is available by then (the settings page already reads resources this way),
     * so this keeps {@code HomeCards} usable from the pure layout helpers and their tests.
     */
    private fun stringOf(resId: Int): String = try {
        nep.timeline.cfreezer.ui.utils.AppContext.context.getString(resId)
    } catch (throwable: Throwable) {
        ""
    }
}

/** Accent used by a card header, matching the descriptive/statistical split the cards make. */
@Composable
fun homeCardAccent(id: String): Color = when (id) {
    HomeCardLayout.ID_DECISIONS -> colorScheme.primary
    else -> colorScheme.onSurfaceVariantSummary
}
