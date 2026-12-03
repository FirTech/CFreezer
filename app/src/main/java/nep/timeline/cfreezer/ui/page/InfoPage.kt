@file:OptIn(ExperimentalScrollBarApi::class)
package nep.timeline.cfreezer.ui.page

import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.local.CoreActivation
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clipToBounds
import nep.timeline.cfreezer.shared.provide.DataBinder
import nep.timeline.cfreezer.BuildConfig
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.MainActivity.AppListViewModelSingleton.appListViewModel
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalMainBackdrop
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.navigation3.Route
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.BlurredBar
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashSet

fun getImg(id: Int): Drawable? {
    return AppCompatResources.getDrawable(AppContext.context, id)
}

var clickNum = 0
var lastClickTime = 0L
val fool = SimpleDateFormat("MMdd").format(Date()).equals("0401")

@Composable
fun InfoPage(
    callback: (Int) -> Unit,
    padding: PaddingValues,
    scrollEndHaptic: Boolean,
    isPageSettled: Boolean = false,
    isMainRoute: Boolean = false,
    overlayVisible: Boolean = false,
) {
    val isWideScreen = LocalIsWideScreen.current
    val backdrop = LocalMainBackdrop.current
    val blurActive = backdrop != null
    val barColor = colorScheme.surface
    val topAppBarScrollBehavior = MiuixScrollBehavior()
    // Long-press a card to enter edit mode; the Done action in the top bar leaves it. Explicit
    // exit rather than a timeout, so an interrupted drag cannot leave the user stuck in edit mode.
    var editMode by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive, topAppBarScrollBehavior) {
                AdaptiveTopAppBar(
                    title = if (editMode) stringResource(R.string.home_card_edit) else stringResource(R.string.app_name),
                    isWideScreen = isWideScreen,
                    scrollBehavior = topAppBarScrollBehavior,
                    color = barColor,
                    actions = {
                        if (editMode) {
                            Text(
                                text = stringResource(R.string.home_card_edit_done),
                                color = colorScheme.primary,
                                modifier = Modifier
                                    .padding(end = 12.dp)
                                    .clickable(
                                        indication = null,
                                        interactionSource = remember { MutableInteractionSource() },
                                    ) { editMode = false },
                            )
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        InfoContent(
            padding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            topAppBarScrollBehavior = topAppBarScrollBehavior,
            scrollEndHaptic = scrollEndHaptic,
            callback = callback,
            editMode = editMode,
            onEnterEditMode = { editMode = true },
            isPageSettled = isPageSettled,
            isMainRoute = isMainRoute,
            overlayVisible = overlayVisible,
        )
    }
}

@Composable
private fun InfoContent(
    padding: PaddingValues,
    topAppBarScrollBehavior: ScrollBehavior,
    scrollEndHaptic: Boolean,
    callback: (Int) -> Unit,
    editMode: Boolean,
    onEnterEditMode: () -> Unit,
    isPageSettled: Boolean,
    isMainRoute: Boolean,
    overlayVisible: Boolean,
) {
    val isWideScreen = LocalIsWideScreen.current
    val navigator = LocalNavigator.current
    val haptic = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    val contentPadding = pageContentPadding(
        padding, padding, isWideScreen, extraStart = 12.dp, extraEnd = 12.dp,
    )

    var storedLayout by remember { mutableStateOf(GlobalVars.globalSettings?.homeCardOrder) }
    var layout by remember {
        mutableStateOf(HomeCardLayout.normalize(storedLayout, HomeCards.catalogue))
    }
    // Cards the user removed. Remembered explicitly, because "absent from the layout" also describes
    // a card that did not exist yet, and the append rule would otherwise resurrect it on relaunch.
    var hidden by remember {
        mutableStateOf(HomeCardLayout.hiddenIds(storedLayout, HomeCards.catalogue))
    }

    fun persist(next: List<HomeCardLayout.Placement>, nextHidden: Set<String>) {
        layout = next
        hidden = nextHidden
        val encoded = HomeCardLayout.encode(next, nextHidden)
        storedLayout = encoded
        GlobalVars.globalSettings?.homeCardOrder = encoded
        ConfigManager.saveConfigAsync()
    }

    val gridReorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        // Resolve by key rather than by subtracting a header count: the grid's indices shift with
        // the edit hint, the warning blocks and the add-card footer, and an off-by-one there is
        // what made a drag land on the wrong card.
        val fromIndex = layout.indexOfFirst { it.id == from.key }
        val toIndex = layout.indexOfFirst { it.id == to.key }
        if (fromIndex < 0 || toIndex < 0) {
            return@rememberReorderableLazyGridState
        }
        val moved = HomeCardLayout.move(layout, fromIndex, toIndex)
        if (moved != layout) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            persist(moved, hidden)
        }
    }

    val dataBinder = DataBinder.getInstance()
    val coreActive = rememberDashboardCoreActive(isMainRoute)
    val dashboard = rememberHomeDashboard(
        enabledCardIds = layout.map { it.id }.toSet(),
        homeSettled = isPageSettled,
        mainRoute = isMainRoute,
        overlayVisible = overlayVisible,
    )
    val homeVisible = isPageSettled && isMainRoute && !overlayVisible
    val diagnostics = rememberHomeDiagnostics(homeVisible, dataBinder)

    Box {
        // A fixed grid, not a staggered one. A staggered grid re-lanes items whenever a card's
        // height changes, which during a drag makes every other card jump between the two columns
        // and makes a drop target unpredictable. A fixed grid lays cards out deterministically and
        // stretches each row to its tallest member, so rows can never overlap.
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier.pageScrollModifiers(
                scrollEndHaptic,
                true,
                topAppBarScrollBehavior,
            ),
            // The gap between two dashboard cards matches the gap between the status card's own
            // boxes (the 工作中 / 白名单 / 黑名单 trio), which is 12dp: each card contributes 6dp of
            // vertical padding, and the horizontal margin stays 12dp to match the settings page.
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (editMode) {
                item(key = "editHint", span = { GridItemSpan(maxLineSpan) }) {
                    EditModeHint()
                }
            }
            if (coreActive == false) {
                item(key = "notActive", span = { GridItemSpan(maxLineSpan) }) {
                    HomeWarningCard(stringResource(R.string.not_active))
                }
            }
            // The "internal error" banner is deliberately gone: a single historical error line kept
            // it on screen for the whole boot while the freezer itself was healthy, which read as a
            // standing fault. Errors stay in the journal, and the diagnostics card still counts them.

            items(
                count = layout.size,
                key = { index -> layout[index].id },
                span = { index ->
                    if (layout[index].span == HomeCardLayout.SPAN_FULL) {
                        GridItemSpan(maxLineSpan)
                    } else {
                        GridItemSpan(1)
                    }
                },
            ) { index ->
                val placement = layout[index]
                val spec = HomeCards.specOf(placement.id) ?: return@items
                val usesSavedHeight = placement.id == HomeCardLayout.ID_CORE ||
                    placement.id == HomeDashboardDataLoader.ID_DOZE
                val cardTicks = if (editMode || usesSavedHeight) placement.ticks
                    else HomeCardLayout.rowTicks(layout, index)
                ReorderableItem(gridReorderState, key = placement.id) { _ ->
                    Column(
                        // Measured on the device: two neighbours each contributed 6dp, and with the
                        // grid's own spacing the gap read 16dp (48px at 480dpi). The user asked for
                        // 6dp between cards, so each card contributes half of it.
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        if (editMode) {
                            HomeCardEditBar(
                                spec = spec,
                                placement = placement,
                                onRemove = { id ->
                                    if (HomeCardLayout.isRemovable(id)) {
                                        val nextHidden = LinkedHashSet(hidden).apply { add(id) }
                                        persist(HomeCardLayout.remove(layout, id), nextHidden)
                                    }
                                },
                                onToggleSpan = { _ ->
                                    persist(
                                        HomeCardLayout.update(
                                            layout,
                                            placement.withSpan(HomeCardLayout.toggleSpan(placement.span)),
                                        ),
                                        hidden,
                                    )
                                },
                                dragHandle = { ReorderHandle() },
                                modifier = Modifier.longPressDraggableHandle(
                                    onDragStarted = {
                                        haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                    },
                                    onDragStopped = {
                                        haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                    },
                                ),
                            )
                        }
                        // The card is exactly as tall as what it draws in both modes, so no leftover
                        // height can be rendered as a blank band under the last row. Edit mode shows
                        // the same box, because the grip is a real child of the card rather than
                        // something anchored to the bottom of an oversized container -- that
                        // anchoring was what left a gap under the grip while editing.
                        Box(modifier = Modifier.fillMaxWidth()) {
                            HomeCardContent(
                                cardId = placement.id,
                                spec = spec,
                                placement = placement,
                                cardTicks = cardTicks,
                                dataBinder = dataBinder,
                                coreActive = coreActive,
                                dashboard = dashboard,
                                diagnostics = diagnostics,
                                homeVisible = homeVisible,
                                navigator = navigator,
                                callback = callback,
                                editMode = editMode,
                                onEnterEditMode = onEnterEditMode,
                                resizeHandle = if (editMode) {
                                    {
                                        CardResizeHandle(
                                            ticks = cardTicks,
                                            onTicksChanged = { ticks ->
                                                val currentIndex = layout.indexOfFirst { it.id == placement.id }
                                                // Snap to whole rows: the card renders exactly as many
                                                // rows as the grip asks for, so its height always follows
                                                // the data and never leaves a block of empty space.
                                                val rows = HomeCardLayout.previewRowsFor(ticks, true)
                                                persist(
                                                    HomeCardLayout.resizeCard(
                                                        layout, currentIndex, HomeCardLayout.ticksForRows(rows)
                                                    ),
                                                    hidden,
                                                )
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }

            if (editMode) {
                item(key = "addCard", span = { GridItemSpan(maxLineSpan) }) {
                    Column(modifier = Modifier.padding(top = 4.dp)) {
                        AddCardCard(
                            visibleIds = layout.map { it.id }.toSet(),
                            onAdd = { id ->
                                val nextHidden = LinkedHashSet(hidden).apply { remove(id) }
                                persist(HomeCardLayout.add(layout, id, HomeCards.catalogue), nextHidden)
                            },
                        )
                    }
                }
            }

            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        // The bundled scroll bar has a LazyGridState overload, so the dashboard uses the same
        // indicator as the application list instead of a second, bespoke one.
        VerticalScrollBar(
            adapter = rememberScrollBarAdapter(gridState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            trackPadding = contentPadding,
        )
    }
}

@Composable
private fun EditModeHint() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        Text(
            text = stringResource(R.string.home_card_edit_hint),
            fontSize = 13.sp,
            color = colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(14.dp),
        )
    }
}

/** The edit bar is the sorting target; the resize band has its own independent gesture. */
@Composable
private fun ReorderHandle() {
    ReorderHandleIcon()
}

/**
 * Renders one card's body. The height budget decides how many preview rows are drawn, which is what
 * makes a resized card show more data rather than more empty space.
 */
@Composable
private fun HomeCardContent(
    cardId: String,
    spec: HomeCardSpec,
    placement: HomeCardLayout.Placement,
    cardTicks: Int,
    dataBinder: nep.timeline.cfreezer.shared.binders.DataInterface?,
    coreActive: Boolean?,
    dashboard: HomeDashboardDataLoader.State,
    diagnostics: HomeDiagnostics,
    homeVisible: Boolean,
    navigator: nep.timeline.cfreezer.ui.navigation3.Navigator,
    callback: (Int) -> Unit,
    editMode: Boolean,
    onEnterEditMode: () -> Unit,
    resizeHandle: (@Composable () -> Unit)? = null,
) {
    val rows = HomeCardLayout.previewRowsFor(cardTicks, editMode)
    val openDetail: () -> Unit = { if (!editMode) navigator.push(Route.HomeCardDetail(cardId)) }

    when (cardId) {
        HomeCardLayout.ID_STATUS -> StatusCardBody(
            coreActive = coreActive == true,
            callback = callback,
        )

        HomeCardLayout.ID_CORE,
        HomeDashboardDataLoader.ID_DOZE -> HomeCardShell(spec = spec, onClick = openDetail, onLongPress = onEnterEditMode, handle = resizeHandle) {
            // Existing core heights include a title row in their saved budget.
            val statRows = if (cardId == HomeCardLayout.ID_CORE) (rows - 1).coerceAtLeast(1) else rows
            Column(Modifier.fillMaxWidth().height(homeStatRowHeight() * statRows).clipToBounds()) {
                val doze = if (cardId == HomeDashboardDataLoader.ID_DOZE) rememberDozeStats(homeVisible) else null
                DashboardOverview(cardId, dashboard, diagnostics, statRows,
                    dozeOverride = doze, coreActive = coreActive)
            }
        }

        HomeDashboardDataLoader.ID_MEMORY -> HomeCardShell(spec = spec, onClick = openDetail, onLongPress = onEnterEditMode, handle = resizeHandle) {
            DashboardOverview(cardId, dashboard, diagnostics, rows)
        }

        HomeCardLayout.ID_DECISIONS -> HomeCardShell(spec = spec, onClick = openDetail, onLongPress = onEnterEditMode, handle = resizeHandle) {
            DashboardDecisions(dashboard, rows, onOpenApp = if (editMode) null else { appKey ->
                navigator.push(Route.HomeCardDetail(cardId, appKey))
            })
        }

        HomeCardLayout.ID_LOG -> HomeCardShell(
            spec = spec,
            onClick = { if (!editMode) navigator.push(Route.Log()) },
            onLongPress = onEnterEditMode,
            handle = resizeHandle,
        ) {
            // Log lines are half the height of an application row, so the card is budgeted in its
            // own unit: a taller card shows more lines rather than more blank space.
            DashboardLogPreview(HomeCardLayout.logPreviewRowsFor(cardTicks, editMode), homeVisible)
        }

        HomeCardLayout.ID_ABOUT -> Card(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(),
            colors = CardDefaults.defaultColors(),
        ) {
            CenteredHomeCardContent(handle = resizeHandle) {
                Box(modifier = Modifier.enterEditModeOnLongPress(enabled = !editMode, onLongPress = onEnterEditMode)) {
                    ArrowPreference(
                        title = stringResource(R.string.home_about_freezer),
                        summary = BuildConfig.VERSION_NAME,
                        onClick = { if (!editMode) navigator.push(Route.About) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusCardBody(
    coreActive: Boolean,
    callback: (Int) -> Unit,
) {
    StatusSummaryCard(
        active = coreActive,
        working = coreActive,
        statusLabel = stringResource(if (coreActive) R.string.working else R.string.not_active),
        onClickWhitelist = {
            appListViewModel.updateByQuery(type = 0)
            callback(1)
        },
        onClickBlacklist = {
            appListViewModel.updateByQuery(type = 1)
            callback(1)
        }
    )
}


@Composable
internal fun rememberDashboardCoreActive(visible: Boolean): Boolean? {
    val appContext = LocalContext.current.applicationContext
    var active by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(appContext, visible) {
        if (!visible) return@LaunchedEffect
        while (isActive) {
            active = withContext(Dispatchers.IO) { CoreActivation.isActive(appContext) }
            delay(5_000L)
        }
    }
    return active
}
