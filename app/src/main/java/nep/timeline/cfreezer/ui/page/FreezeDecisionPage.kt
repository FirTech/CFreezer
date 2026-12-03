package nep.timeline.cfreezer.ui.page

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.shared.provide.ApplicationBinder
import nep.timeline.cfreezer.shared.util.DashboardSnapshot
import nep.timeline.cfreezer.shared.util.DecisionReasonLabels
import nep.timeline.cfreezer.shared.util.DecisionTimeline
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.custom.BackNavigationIcon
import nep.timeline.cfreezer.ui.custom.CustomInputField
import nep.timeline.cfreezer.ui.navigation3.Route
import nep.timeline.cfreezer.ui.page.HomeDashboardProjection.AppRow
import nep.timeline.cfreezer.ui.page.HomeDashboardProjection.EventFilter
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

private enum class DecisionTab {
    Overview,
    Apps,
    Timeline,
}

private fun DecisionTimeline.Row.appKey() = "$packageName#$userId"

@Composable
internal fun FreezeDecisionPage(padding: PaddingValues, initialAppKey: String?) {
    val cached = remember { cachedHomeDashboard().dashboard }
    val snapshot by produceState(cached) {
        value = withContext(Dispatchers.IO) {
            runCatching { DashboardSnapshot.decode(ApplicationBinder.getInstance()?.dashboardSnapshot) }
                .getOrNull() ?: cached
        }
    }
    FreezeDecisionContent(snapshot, padding, initialAppKey)
}

@Composable
private fun FreezeDecisionContent(
    snapshot: DashboardSnapshot.Snapshot?,
    padding: PaddingValues,
    initialAppKey: String?,
) {
    val navigator = LocalNavigator.current
    val wide = LocalIsWideScreen.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var tab by rememberSaveable {
        mutableStateOf(if (initialAppKey == null) DecisionTab.Overview else DecisionTab.Apps)
    }
    var focusedApp by rememberSaveable { mutableStateOf(initialAppKey) }
    var expandedApp by rememberSaveable { mutableStateOf(initialAppKey) }
    var appQuery by rememberSaveable { mutableStateOf("") }
    var timelineQuery by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(EventFilter.ALL) }
    var searchExpanded by remember { mutableStateOf(false) }
    val overviewList = rememberLazyListState()
    val appList = rememberLazyListState()
    val timelineList = rememberLazyListState()
    val openApp: (String) -> Unit = {
        searchExpanded = false
        focus.clearFocus()
        focusedApp = it
        expandedApp = it
        appQuery = ""
        tab = DecisionTab.Apps
        appList.requestScrollToItem(0)
    }
    val query = when (tab) {
        DecisionTab.Overview -> ""
        DecisionTab.Apps -> appQuery.trim()
        DecisionTab.Timeline -> timelineQuery.trim()
    }
    val searching = query.isNotEmpty()
    val apps = remember(snapshot) {
        val counted = HomeDashboardProjection.appRows(snapshot)
        val countedKeys = counted.mapTo(HashSet()) { it.key }
        val timelineOnly = HomeDashboardProjection.timelineRows(snapshot, EventFilter.ALL, "", null)
            .filterNot { it.appKey() in countedKeys }
            .distinctBy { it.appKey() }
            .map { AppRow(it.appKey(), it.packageName, it.userId, 0, 0, 0, 0,
                it.wallTimeMs, it.costMs, it.action, it.reason) }
        counted + timelineOnly
    }
    val names by produceState(emptyMap<String, String>(), snapshot, searching) {
        value = if (searching) withContext(Dispatchers.IO) {
            apps.associate { it.key to HomeAppIdentityResolver.resolve(context, it.key).label }
        } else emptyMap()
    }
    val matches: (String, String) -> Boolean = { packageName, key ->
        !searching || packageName.contains(query, ignoreCase = true) ||
            names[key]?.contains(query, ignoreCase = true) == true
    }

    Scaffold(
        topBar = {
            AdaptiveTopAppBar(
                title = HomeCards.titleOf(HomeCardLayout.ID_DECISIONS),
                isWideScreen = wide,
                scrollBehavior = MiuixScrollBehavior(),
                navigationIcon = { BackNavigationIcon(onClick = { navigator.pop() }) },
            )
        },
    ) { inner ->
        val insets = pageContentPadding(inner, padding, wide)
        val listState = when (tab) {
            DecisionTab.Overview -> overviewList
            DecisionTab.Apps -> appList
            DecisionTab.Timeline -> timelineList
        }
        LaunchedEffect(timelineQuery, filter) { timelineList.requestScrollToItem(0) }
        Box(
            modifier = Modifier.fillMaxSize().padding(
                top = insets.calculateTopPadding(),
                bottom = insets.calculateBottomPadding(),
            ),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 12.dp).selectableGroup(),
                ) {
                    DecisionTab.entries.forEach { entry ->
                        val title = when (entry) {
                            DecisionTab.Overview -> R.string.dashboard_view_overview
                            DecisionTab.Apps -> R.string.dashboard_view_by_app
                            DecisionTab.Timeline -> R.string.dashboard_view_timeline
                        }
                        DecisionTabButton(stringResource(title), tab == entry, Modifier.weight(1f)) {
                            searchExpanded = false
                            focus.clearFocus()
                            tab = entry
                        }
                    }
                }
                if (tab != DecisionTab.Overview && snapshot != null) {
                    val byApp = tab == DecisionTab.Apps
                    CustomInputField(
                        query = if (byApp) appQuery else timelineQuery,
                        onQueryChange = {
                            if (byApp) {
                                appQuery = it
                                appList.requestScrollToItem(0)
                            } else {
                                timelineQuery = it
                            }
                        },
                        onSearch = {
                            searchExpanded = false
                            focus.clearFocus()
                        },
                        expanded = searchExpanded,
                        onExpandedChange = { searchExpanded = it },
                        label = stringResource(R.string.dashboard_search_hint),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                    if (!byApp) DecisionEventFilters(filter) { filter = it }
                }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (snapshot == null) {
                        item { DecisionEmpty(R.string.dashboard_upgrade) }
                        return@LazyColumn
                    }
                    when (tab) {
                        DecisionTab.Overview -> {
                            item { DecisionTotals(snapshot) }
                            if (snapshot.timeline.any(EventFilter.THAW::matches)) {
                                item { DecisionWakeReasons(snapshot.timeline) }
                            }
                            val ranking = apps.filter { it.thaws > 0 }
                                .sortedByDescending { it.thaws }.take(5)
                            if (ranking.isNotEmpty()) item { DecisionThawRanking(ranking, openApp) }
                            if (apps.isEmpty()) item { DecisionEmpty(R.string.dashboard_empty) }
                        }
                        DecisionTab.Apps -> {
                            val rows = apps.filter { matches(it.packageName, it.key) }
                                .sortedByDescending { it.key == focusedApp }
                            if (rows.isEmpty()) {
                                item { DecisionEmpty(if (searching) R.string.dashboard_no_match else R.string.dashboard_empty) }
                            }
                            items(rows, key = { it.key }) { row ->
                                DecisionAppCard(row, snapshot, row.key == expandedApp) {
                                    expandedApp = if (expandedApp == row.key) null else row.key
                                }
                            }
                        }
                        DecisionTab.Timeline -> {
                            val events = HomeDashboardProjection.timelineRows(snapshot, filter, "", null)
                                .filter { matches(it.packageName, it.appKey()) }
                            if (events.isEmpty()) {
                                item {
                                    DecisionEmpty(
                                        if (searching || filter != EventFilter.ALL) R.string.dashboard_no_match
                                        else R.string.dashboard_empty,
                                    )
                                }
                            }
                            val dayFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
                            events.groupBy { dayFormat.format(Date(it.wallTimeMs)) }.forEach { (day, rows) ->
                                item(key = day) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        DecisionSectionTitle(day)
                                        Card(Modifier.fillMaxWidth()) {
                                            Column {
                                                rows.forEachIndexed { index, event ->
                                                    if (index > 0) DecisionRule(start = 48.dp)
                                                    DecisionEvent(event, showApp = true) { openApp(event.appKey()) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DecisionTabButton(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 48.dp),
    ) {
        Text(
            label, fontSize = 15.sp,
            color = if (selected) colorScheme.onSurface else colorScheme.onSurfaceVariantSummary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 5.dp, vertical = 12.dp),
        )
        if (selected) {
            Box(Modifier.align(Alignment.BottomCenter).width(28.dp).height(3.dp)
                .clip(RoundedCornerShape(2.dp)).background(colorScheme.primary))
        }
    }
}

@Composable
private fun DecisionEventFilters(filter: EventFilter, select: (EventFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EventFilter.entries.forEach { entry ->
            val label = when (entry) {
                EventFilter.ALL -> R.string.dashboard_filter_all
                EventFilter.FREEZE -> R.string.dashboard_filter_freeze
                EventFilter.THAW -> R.string.dashboard_filter_thaw
                EventFilter.FAILURE -> R.string.dashboard_filter_failure
                EventFilter.EXEMPT -> R.string.dashboard_filter_exempt
            }
            val selected = filter == entry
            Box(
                Modifier.clip(RoundedCornerShape(14.dp)).background(
                    if (selected) colorScheme.primary.copy(alpha = 0.12f) else colorScheme.surfaceContainerHigh,
                ).selectable(selected, role = Role.RadioButton) { select(entry) }
                    .heightIn(min = 44.dp).padding(horizontal = 13.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label), fontSize = 13.sp,
                    color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun DecisionEmpty(message: Int) {
    Card(Modifier.fillMaxWidth()) {
        CardEmptyHint(stringResource(message), Modifier.padding(16.dp))
    }
}

@Composable
private fun DecisionTotals(snapshot: DashboardSnapshot.Snapshot) {
    val started = remember(snapshot.startedAtWallMs) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(snapshot.startedAtWallMs))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.dashboard_scope_counts), Modifier.weight(1f),
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colorScheme.onSurface,
                )
                Text(
                    started, Modifier.weight(1f), textAlign = TextAlign.End,
                    fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary,
                )
            }
            DecisionRule()
            DecisionMetricPair(
                R.string.dashboard_count_freezes, snapshot.freezes,
                R.string.dashboard_count_thaws, snapshot.totalThaws, 32.sp,
            )
            DecisionRule()
            DecisionMetricPair(
                R.string.dashboard_screen_off_wakes, snapshot.screenOffWakes,
                R.string.dashboard_quick_wakes, snapshot.quickWakes, 24.sp,
            )
            if (snapshot.failures > 0 || snapshot.recoveries > 0) {
                DecisionRule()
                StatLine(
                    stringResource(R.string.dashboard_failures), "${snapshot.failures} / ${snapshot.recoveries}",
                    modifier = Modifier.padding(vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun DecisionMetricPair(
    leftLabel: Int,
    leftValue: Long,
    rightLabel: Int,
    rightValue: Long,
    numberSize: TextUnit,
) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        DecisionMetric(leftLabel, leftValue, numberSize, Modifier.weight(1f).fillMaxHeight())
        Box(Modifier.width(1.dp).fillMaxHeight().background(colorScheme.onSurface.copy(alpha = 0.08f)))
        DecisionMetric(rightLabel, rightValue, numberSize, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun DecisionMetric(label: Int, value: Long, numberSize: TextUnit, modifier: Modifier) {
    val number = remember(value) { NumberFormat.getIntegerInstance().format(value) }
    Column(
        modifier.padding(horizontal = 8.dp, vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(label), Modifier.weight(1f),
            fontSize = 13.sp, color = colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center,
        )
        Text(
            number, fontSize = numberSize, fontWeight = FontWeight.SemiBold,
            color = colorScheme.onSurface, textAlign = TextAlign.Center,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun DecisionSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title, modifier.padding(horizontal = 4.dp), fontSize = 14.sp,
        color = colorScheme.onSurfaceVariantSummary, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun DecisionRule(start: Dp = 0.dp) {
    Box(Modifier.fillMaxWidth().padding(start = start)
        .height(1.dp).background(colorScheme.onSurface.copy(alpha = 0.08f)))
}

@Composable
private fun DecisionWakeReasons(events: List<DecisionTimeline.Row>) {
    val reasons = remember(events) {
        events.filter(EventFilter.THAW::matches)
            .groupingBy { DecisionReasonLabels.reasonLabel(it.reason).ifBlank { it.reason } }
            .eachCount().entries.sortedByDescending { it.value }
    }
    val total = reasons.sumOf { it.value }
    val visible = if (reasons.size > 4) reasons.take(3) else reasons
    val other = total - visible.sumOf { it.value }
    val entries = visible.map { it.key to it.value } +
        if (other > 0) listOf(stringResource(R.string.dashboard_wake_reason_other) to other) else emptyList()
    val colors = listOf(colorScheme.primary, Color(0xFF4C9788), Color(0xFF957CC5), Color(0xFFAD824F))
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DecisionSectionTitle(stringResource(R.string.dashboard_recent_thaw_reasons), Modifier.weight(1f))
            Text(stringResource(R.string.dashboard_recent_event_count, total),
                Modifier.padding(end = 4.dp), fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    entries.forEachIndexed { index, (_, count) ->
                        Box(Modifier.weight(count.toFloat()).height(7.dp).background(colors[index]))
                    }
                }
                entries.forEachIndexed { index, (label, count) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(colors[index]))
                        Text(label, Modifier.weight(1f), fontSize = 13.sp, color = colorScheme.onSurface)
                        Text(count.toString(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DecisionThawRanking(rows: List<AppRow>, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        DecisionSectionTitle(stringResource(R.string.dashboard_thaw_rank))
        Card(Modifier.fillMaxWidth()) {
            Column {
                rows.forEachIndexed { index, row ->
                    if (index > 0) DecisionRule(start = 48.dp)
                    val identity = rememberIdentity(row.key)
                    val value = remember(row.thaws) { NumberFormat.getIntegerInstance().format(row.thaws) }
                    val label = if (row.userId == 0) identity.label else stringResource(
                        R.string.dashboard_subtitle_pair, identity.label, stringResource(R.string.dashboard_user, row.userId),
                    )
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onSelect(row.key) }
                            .heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        AppIconOrPlaceholder(identity)
                        Text(label, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"))
                        Text("›", fontSize = 18.sp, color = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.clearAndSetSemantics {})
                    }
                }
            }
        }
    }
}

@Composable
private fun DecisionAppCard(row: AppRow, snapshot: DashboardSnapshot.Snapshot, expanded: Boolean, toggle: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = toggle)
                .heightIn(min = 56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val profile = row.userId.takeIf { it != 0 }?.let { stringResource(R.string.dashboard_user, it) }
            val failure = row.failures.takeIf { it > 0 }?.let { stringResource(R.string.dashboard_failure_short, it) }
            AppIdentityRow(
                row.key,
                stringResource(R.string.dashboard_freeze_thaw_pair, row.freezes, row.thaws),
                modifier = Modifier.weight(1f),
                subtitle = listOfNotNull(profile, failure).joinToString(" · ").ifEmpty { null },
            )
            Text(if (expanded) "⌃" else "⌄", fontSize = 16.sp, color = colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.clearAndSetSemantics {})
        }
        if (expanded) {
            DecisionAppDetails(row, snapshot)
        }
    }
}

@Composable
private fun DecisionAppDetails(row: AppRow, snapshot: DashboardSnapshot.Snapshot) {
    val navigator = LocalNavigator.current
    val name = rememberIdentity(row.key).label
    val counters = snapshot.applications[row.key]
    val running by produceState<List<String>?>(null, row.key) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ApplicationBinder.getInstance()?.runningApplicationState?.let { rows ->
                    rows.firstOrNull { raw ->
                        val parts = raw.split(':', limit = 3)
                        parts.size == 3 && "${parts[0]}#${parts[1]}" == row.key
                    }?.split(':') ?: listOf("", "", "", "0", "0")
                }
            }.getOrNull()
        }
    }
    val events = remember(snapshot, row.key) { HomeDashboardProjection.rowsForApp(snapshot, row.key, 5) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val total = running?.getOrNull(3)?.toIntOrNull()
        val frozen = running?.getOrNull(4)?.toIntOrNull()
        val status = when {
            total == null || frozen == null -> stringResource(R.string.dashboard_unavailable)
            total == 0 -> stringResource(R.string.dashboard_state_inactive_app)
            frozen == 0 -> stringResource(R.string.dashboard_state_unfrozen_app)
            frozen < total -> stringResource(R.string.dashboard_state_partial_app, frozen, total)
            else -> stringResource(R.string.dashboard_state_frozen_app, frozen)
        }
        StatLine(stringResource(R.string.dashboard_current_status), status)
        running?.getOrNull(6)?.takeIf { it.isNotBlank() && frozen != null && frozen > 0 }?.let {
            StatLine(stringResource(R.string.dashboard_actual_method), it)
        }
        if (counters != null) {
            StatLine(stringResource(R.string.dashboard_screen_off_wakes), counters.screenOffWakes.toString())
            StatLine(stringResource(R.string.dashboard_quick_wakes), counters.quickWakes.toString())
        }
        if (events.isEmpty()) {
            CardEmptyHint(stringResource(R.string.dashboard_app_no_events))
        } else {
            CardSectionTitle(stringResource(R.string.dashboard_recent_decisions))
            events.forEach { event -> DecisionEvent(event, showApp = false) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                text = stringResource(R.string.dashboard_open_app_settings),
                onClick = { navigator.push(Route.AppDetail(row.packageName, row.userId, name)) },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = stringResource(R.string.dashboard_open_app_log),
                onClick = { navigator.push(Route.Log(row.packageName, name)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DecisionEvent(event: DecisionTimeline.Row, showApp: Boolean, openApp: (() -> Unit)? = null) {
    val context = LocalContext.current
    val copyLabel = stringResource(R.string.dashboard_copy_decision)
    val time = remember(event.wallTimeMs) {
        HomeDashboardProjection.clock(event.wallTimeMs, Locale.getDefault(), TimeZone.getDefault())
    }
    val reason = DecisionReasonLabels.reasonLabel(event.reason)
    val action = DecisionReasonLabels.actionLabel(event.action)
    val accent = when (event.action) {
        DecisionReasonLabels.ACTION_ROLLBACK -> colorScheme.error
        DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.ACTION_REFREEZE -> colorScheme.primary
        else -> colorScheme.onSurface
    }
    Row(
        Modifier.fillMaxWidth().combinedClickable(
            onClick = { openApp?.invoke() },
            onLongClickLabel = copyLabel,
            onLongClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText(
                        copyLabel,
                        "$time ${event.appKey()} $action ${event.costMs}ms reason=${event.reason}",
                    ),
                )
            },
        ).padding(horizontal = if (showApp) 14.dp else 0.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val identity = if (showApp) rememberIdentity(event.appKey()) else null
        if (identity != null) AppIconOrPlaceholder(identity)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (identity != null) {
                val label = if (event.userId == 0) identity.label else stringResource(
                    R.string.dashboard_subtitle_pair, identity.label,
                    stringResource(R.string.dashboard_user, event.userId),
                )
                Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(reason.ifBlank { action }, fontSize = 13.sp, color = colorScheme.onSurfaceVariantSummary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(action, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = accent)
            Text(if (event.costMs > 0) "$time · ${event.costMs} ms" else time,
                fontSize = 11.sp, color = colorScheme.onSurfaceVariantSummary)
        }
    }
}
