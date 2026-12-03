@file:OptIn(ExperimentalScrollBarApi::class)
package nep.timeline.cfreezer.ui.page

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import nep.timeline.cfreezer.MainActivity.AppListViewModelSingleton.appListViewModel
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalMainRouteActive
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.navigation3.Route
import nep.timeline.cfreezer.ui.app.LocalMainBackdrop
import nep.timeline.cfreezer.ui.app.LocalProcessDetailController
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.BlurredBar
import nep.timeline.cfreezer.ui.utils.MonitorRefreshPolicy
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import nep.timeline.cfreezer.ui.viewModel.AppItemCompose
import nep.timeline.cfreezer.ui.viewModel.AppListViewModel
import nep.timeline.cfreezer.ui.viewModel.FrozenAppItemCompose
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Search
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.shapes.SmoothUnevenRoundedCornerShape
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay

private val AppListTopShape = SmoothUnevenRoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
private val AppListBottomShape = SmoothUnevenRoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
private const val ListItemMotionMillis = 300
private const val MonitorPollIntervalMillis = 1_200L
private const val MonitorScrollSettleMillis = 450L

@Composable
fun AppListModeTitle(viewModel: AppListViewModel) {
    val type = viewModel.type.collectAsState()
    val showPopup = remember { mutableStateOf(false) }
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val items = stringArrayResource(R.array.dropdownOptions)
    // Order of the dropdown; the label for each mode is the array item at that index.
    val modes = listOf(2, 3, 0, 1)
    val currentTitle = items.getOrElse(type.value) { items.last() }
    val popupOffsetY = with(density) { 32.dp.roundToPx() }

    Box(
        modifier = Modifier
            .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Row(
            modifier = Modifier.clickable(
                interactionSource = null,
                indication = null,
            ) {
                showPopup.value = true
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = currentTitle,
                style = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colorScheme.primary,
            )
        }

        if (showPopup.value) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, popupOffsetY),
                onDismissRequest = { showPopup.value = false },
                properties = PopupProperties(focusable = true)
            ) {
                Card(
                    modifier = Modifier.width(108.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                    ) {
                        modes.forEach { mode ->
                            val selected = type.value == mode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!selected) {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                            viewModel.updateByQuery(type = mode)
                                        }
                                        showPopup.value = false
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Start,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = items.getOrElse(mode) { items.last() },
                                    style = TextStyle(
                                        fontSize = 16.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (selected) colorScheme.primary else colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AppPage(
    viewModel: AppListViewModel,
    padding: PaddingValues,
    scrollEndHaptic: Boolean,
    isPageSettled: Boolean,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val isWideScreen = LocalIsWideScreen.current

    val appList = viewModel.cacheFilterApps.collectAsState()
    // `derivedStateOf { appList }` wrapped the State object itself and recomputed nothing.
    val filteredApps: State<List<AppItem>> = appList
    var expanded by rememberSaveable { mutableStateOf(false) }
    val processDetailController = LocalProcessDetailController.current
    val navigator = LocalNavigator.current
    val openAppSettings: (AppItem) -> Unit = remember(navigator) {
        { app -> navigator.push(Route.AppDetail(app.packageName, app.userId, app.appName)) }
    }
    val searchValue = viewModel.search.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val type = viewModel.type.collectAsState()
    val updatedApps = viewModel.updatedApps.collectAsState()
    val isLoading = viewModel.filterApps.collectAsState()
    val lazyListState = rememberLazyListState()
    val visibleApps: List<AppItem> = filteredApps.value

    val lifecycleOwner = LocalLifecycleOwner.current
    // Composition can begin after Activity.ON_START. Seed from the current lifecycle state so
    // the monitor receiver is active on the first visit instead of waiting for a re-entry.
    val isActive = remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        isActive.value = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START)
                isActive.value = true
            else if (event == Lifecycle.Event.ON_STOP)
                isActive.value = false
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAppPageActive = isActive.value && isPageSettled && LocalMainRouteActive.current
    val isProcessDetailVisible = processDetailController.app != null
    val isMonitorPageVisible = isAppPageActive
        && MonitorRefreshPolicy.isMonitorListType(type.value)
        && !isProcessDetailVisible

    fun requestMonitorRefresh() {
        if (!MonitorRefreshPolicy.shouldRefresh(
                isAppPageActive,
                type.value,
                isProcessDetailVisible,
                lazyListState.isScrollInProgress,
            )
        ) {
            return
        }
        viewModel.getFilterApps(type.value)
    }

    LaunchedEffect(isAppPageActive, type.value, isMonitorPageVisible) {
        if (isAppPageActive && (!MonitorRefreshPolicy.isMonitorListType(type.value) || isMonitorPageVisible))
            appListViewModel.getFilterApps()
    }

    LaunchedEffect(isMonitorPageVisible, lazyListState) {
        if (!isMonitorPageVisible) {
            viewModel.setMonitorRefreshPaused(true)
            return@LaunchedEffect
        }

        snapshotFlow { lazyListState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { isScrolling ->
                if (isScrolling) {
                    viewModel.setMonitorRefreshPaused(true)
                    return@collectLatest
                }

                // Do not start a root snapshot for a brief pause between consecutive gestures.
                // collectLatest cancels this delay immediately when the next drag starts.
                delay(MonitorScrollSettleMillis)
                viewModel.setMonitorRefreshPaused(false)
                requestMonitorRefresh()
                while (true) {
                    delay(MonitorPollIntervalMillis)
                    if (!lazyListState.isScrollInProgress) {
                        requestMonitorRefresh()
                    }
                }
            }
    }

    val backdrop = LocalMainBackdrop.current
    val blurActive = backdrop != null
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface

    Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive, scrollBehavior) {
                AdaptiveTopAppBar(
                    title = stringResource(R.string.app_list),
                    isWideScreen = isWideScreen,
                    scrollBehavior = scrollBehavior,
                    color = barColor,
                    actions = {}
                )
            }
        },
        popupHost = {},
    ) { innerPadding ->
        Box {
            AnimatedVisibility(
                visible = isLoading.value.isNotEmpty() && updatedApps.value,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                    val contentPadding =
                    pageContentPadding(innerPadding, padding, isWideScreen, extraTop = 12.dp)
                Box {
                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier.pageScrollModifiers(
                            scrollEndHaptic,
                            true,
                            scrollBehavior,
                        ),
                        contentPadding = contentPadding,
                    ) {
                        item(key = "appSearch") {
                            SearchBar(
                                modifier = Modifier
                                    .padding(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = 12.dp,
                                        bottom = 6.dp
                                    ),
                                inputField = {
                                        InputField(
                                            query = searchValue.value,
                                            onQueryChange = {
                                                viewModel.updateByQuery(it, type.value)
                                            },
                                            onSearch = {
                                                keyboardController?.hide()
                                            },
                                            expanded = expanded,
                                            onExpandedChange = { expanded = it },
                                            label = stringResource(R.string.search),
                                            leadingIcon = {
                                                Icon(
                                                    modifier = Modifier
                                                        .padding(start = 12.dp, end = 8.dp)
                                                        .size(20.dp)
                                                        .alpha(0.4f),
                                                    imageVector = MiuixIcons.Basic.Search,
                                                    tint = colorScheme.onSurfaceContainer,
                                                    contentDescription = "Search"
                                                )
                                            }
                                        )
                                },
                                outsideEndAction = {
                                    Text(
                                        modifier = Modifier
                                            .padding(end = 12.dp)
                                            .clickable(
                                                interactionSource = null,
                                                indication = null,
                                            ) {
                                                expanded = false
                                                viewModel.updateByQuery("", type.value)
                                            },
                                        text = stringResource(R.string.cancel),
                                        style = TextStyle(
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = colorScheme.primary,
                                    )
                                },
                                expanded = expanded,
                                onExpandedChange = { expanded = it }
                            ) {
                            }

                            AppListModeTitle(viewModel)
                        }

                            val apps = visibleApps
                            val appCount = apps.size
                            // Read once per list pass: reading these inside the item lambda makes
                            // every row subscribe, so a mode switch invalidates each visible row
                            // individually instead of just re-running the list body.
                            val appType = type.value
                            val isMonitorMode = MonitorRefreshPolicy.isMonitorListType(appType)
                            val monitorDataReady = updatedApps.value
                            itemsIndexed(
                                items = apps,
                                key = { _, app -> "app_${app.packageName}_${app.userId}" },
                                contentType = { _, app -> if (app.isFrozenData) "monitor" else "application" }
                            ) { i, app ->
                                val listItemModifier = if (isMonitorMode) {
                                    Modifier.animateItem(
                                        placementSpec = tween(durationMillis = ListItemMotionMillis)
                                    )
                                } else Modifier
                                if (appCount == 1) {
                                    Card(
                                        modifier = listItemModifier
                                            .padding(horizontal = 12.dp)
                                    ) {
                                        if (isMonitorMode && monitorDataReady)
                                            FrozenAppItemCompose(app, viewModel.monitorMetrics, processDetailController::show, openAppSettings)
                                        else
                                            AppItemCompose(app, appType, openAppSettings)
                                    }
                                } else {
                                    val isFirst = i == 0
                                    val isLast = i == appCount - 1
                                    val shape = when {
                                        isFirst -> AppListTopShape
                                        isLast -> AppListBottomShape
                                        else -> RectangleShape
                                    }
                                    Box(
                                        modifier = listItemModifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp)
                                            .clip(shape)
                                        .background(colorScheme.surfaceContainer),
                                    ) {
                                        if (isMonitorMode && monitorDataReady)
                                            FrozenAppItemCompose(app, viewModel.monitorMetrics, processDetailController::show, openAppSettings)
                                        else
                                            AppItemCompose(app, appType, openAppSettings)
                                    }
                                }
                            }

                            item { Spacer(modifier = Modifier.height(12.dp)) }
                        }

                        VerticalScrollBar(
                            adapter = rememberScrollBarAdapter(lazyListState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            trackPadding = contentPadding,
                        )
                }
            }

            AnimatedVisibility(
                visible = isLoading.value.isEmpty() || !updatedApps.value,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .padding(padding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        InfiniteProgressIndicator(
                            modifier = Modifier
                                .align(alignment = Alignment.CenterVertically),
                        )
                    }
                }
            }
        }
    }
}
