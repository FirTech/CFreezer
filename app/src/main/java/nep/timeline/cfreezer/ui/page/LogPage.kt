@file:OptIn(ExperimentalScrollBarApi::class)

package nep.timeline.cfreezer.ui.page

import android.os.Process
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.shared.local.LsposedLogReader
import nep.timeline.cfreezer.shared.util.DecisionReasonLabels
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.app.isInDarkTheme
import nep.timeline.cfreezer.ui.custom.BackNavigationIcon
import nep.timeline.cfreezer.ui.custom.CustomInputField
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.BackupUtils
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import nep.timeline.cfreezer.utils.PackageUtils
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

private const val MAX_LOG_LINES = LsposedLogReader.MAX_JOURNAL_LINES
private const val LOG_REFRESH_INTERVAL_MS = 1_000L
private const val LOG_TAIL_BLANK_ROWS = 4
private val LogBadgeShape = RoundedCornerShape(12.dp)
private val SummaryLogIconSize = 17.dp
private val SummaryLogLineHeight = 16.sp
private val SummaryLogRowPadding = 3.dp
private val SummaryLogDividerHeight = 0.5.dp
private val RawLogLineHeight = 13.sp
private val RawLogRowPadding = 1.dp

private enum class LogBadgeTone(val light: Long, val dark: Long, val lightFill: Long, val darkFill: Long) {
    Freeze(0xFF1853A6, 0xFFA8CAFF, 0xFFE4EFFF, 0xFF223859),
    Refreeze(0xFF6941AF, 0xFFD9BCFF, 0xFFF0E8FB, 0xFF3C2A57),
    Recover(0xFF21684A, 0xFF91E0B5, 0xFFE2F4EB, 0xFF1D4032),
    Intercept(0xFF855106, 0xFFFFD184, 0xFFFFF0D3, 0xFF473516),
    Failure(0xFFA1262E, 0xFFFFB4BA, 0xFFFCE8EA, 0xFF502B30),
    Neutral(0xFF475467, 0xFFCBD5E1, 0xFFECF0F4, 0xFF333D4A),
}

private fun ModuleLogEntry.badgeTone(): LogBadgeTone = when {
    badge == "失败" || decision == DecisionReasonLabels.ACTION_ROLLBACK -> LogBadgeTone.Failure
    badge == ModuleLogEntry.INTERCEPT_BADGE -> LogBadgeTone.Intercept
    badge == ModuleLogEntry.REFREEZE_BADGE || decision == DecisionReasonLabels.ACTION_REFREEZE -> LogBadgeTone.Refreeze
    decision == DecisionReasonLabels.ACTION_FREEZE -> LogBadgeTone.Freeze
    decision == DecisionReasonLabels.ACTION_THAW || decision == DecisionReasonLabels.ACTION_RECOVER -> LogBadgeTone.Recover
    else -> LogBadgeTone.Neutral
}

private class LogSummary(val entry: ModuleLogEntry, val label: AnnotatedString)

private class LogLines(
    val rawMode: Boolean,
    val raw: List<String> = emptyList(),
    val entries: List<LogSummary> = emptyList(),
) {
    val longest = raw.maxOfOrNull { it.length } ?: 0
}

@Composable
fun LogPage(
    padding: PaddingValues,
    scrollEndHaptic: Boolean,
    packageName: String? = null,
    appName: String? = null,
) {
    val navigator = LocalNavigator.current
    val wide = LocalIsWideScreen.current
    val scrollBehavior = MiuixScrollBehavior()
    var raw by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val frameworkOutput = GlobalVars.globalSettings?.logPrintMode == 0
    var journal by remember { mutableStateOf(emptyList<String>(), referentialEqualityPolicy()) }
    var framework by remember { mutableStateOf(emptyList<String>(), referentialEqualityPolicy()) }
    var ready by remember { mutableStateOf(false) }
    val usingFramework = frameworkOutput || (raw && ready && journal.isEmpty())

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(usingFramework, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (usingFramework) {
                val detail = withContext(Dispatchers.IO) {
                    LsposedLogReader.readDetailLog().lineSequence().filter { it.isNotEmpty() }.toList()
                }
                framework = detail
                ready = true
                return@repeatOnLifecycle
            }
            val initial = withContext(Dispatchers.IO) { LsposedLogReader.readModuleLogSnapshot() }
            var knownSize = initial.size
            var lines = initial.lines.takeLast(MAX_LOG_LINES)
            journal = lines
            ready = true

            while (isActive) {
                delay(LOG_REFRESH_INTERVAL_MS)
                val incremental = withContext(Dispatchers.IO) { LsposedLogReader.readModuleLogAfter(knownSize) }
                knownSize = incremental.size
                if (incremental.lines.isEmpty() && !incremental.isReset()) continue
                lines = if (incremental.isReset()) incremental.lines.takeLast(MAX_LOG_LINES)
                else (lines + incremental.lines).takeLast(MAX_LOG_LINES)
                journal = lines
            }
        }
    }

    val sourceLines = if (usingFramework) framework else journal
    val titleColor = colorScheme.onSurface
    val viewport by produceState(
        null as LogLines?, sourceLines, raw, query, packageName, appName, ready, titleColor,
    ) {
        if (!ready) return@produceState
        val next = withContext(Dispatchers.Default) {
            val needle = query.trim()
            val scoped = sourceLines.filter { line ->
                packageName == null || line.contains(packageName, ignoreCase = true) ||
                    (!raw && !appName.isNullOrBlank() && line.contains(appName, ignoreCase = true))
            }
            if (raw) {
                LogLines(rawMode = true, raw = scoped.filter { it.contains(needle, ignoreCase = true) })
            } else {
                val entries = LsposedLogReader.formatModuleLineList(scoped, true).mapNotNull { line ->
                    val entry = ModuleLogEntry.parse(line)
                    if (!line.contains(needle, ignoreCase = true) &&
                        !entry.title.contains(needle, ignoreCase = true) &&
                        !entry.badge.contains(needle, ignoreCase = true) &&
                        !entry.summary.contains(needle, ignoreCase = true)
                    ) return@mapNotNull null
                    LogSummary(entry, buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = titleColor)) {
                            append(entry.title)
                        }
                        if (entry.summary.isNotEmpty()) {
                            append(ModuleLogEntry.SEPARATOR)
                            append(entry.summary)
                        }
                    })
                }
                LogLines(rawMode = false, entries = entries)
            }
        }
        value = next
    }

    Scaffold(topBar = {
        AdaptiveTopAppBar(
            title = stringResource(R.string.home_view_log),
            isWideScreen = wide,
            scrollBehavior = scrollBehavior,
            color = colorScheme.surface,
            navigationIcon = { BackNavigationIcon(onClick = { navigator.pop() }) },
            actions = {
                Text(
                    stringResource(R.string.dashboard_logs_export),
                    color = colorScheme.primary,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { BackupUtils.exportLog(BackupUtils.activity) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            },
        )
    }) { inner ->
        val contentPadding = pageContentPadding(
            PaddingValues(top = inner.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            padding,
            wide,
        )
        val logStates = rememberSaveableStateHolder()
        val rawLabel = stringResource(R.string.dashboard_logs_raw)
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CustomInputField(
                        query = query, onQueryChange = { query = it }, onSearch = {},
                        expanded = false, onExpandedChange = {},
                        label = stringResource(R.string.dashboard_logs_search),
                        modifier = Modifier.weight(1f),
                    )
                    Text(rawLabel, fontSize = 12.sp, color = colorScheme.onSurface)
                    Switch(
                        checked = raw,
                        onCheckedChange = { raw = it },
                        modifier = Modifier.semantics { contentDescription = rawLabel },
                    )
                }
                if (packageName != null) {
                    Text(
                        stringResource(R.string.dashboard_logs_scope, packageName),
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
                val display = viewport?.takeIf { it.rawMode == raw }
                val rowCount = display?.let { if (raw) it.raw.size else it.entries.size } ?: 0
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    logStates.SaveableStateProvider(raw) {
                        if (display != null && rowCount > 0) {
                            LogRows(display, rowCount, contentPadding, scrollBehavior, scrollEndHaptic)
                        } else {
                            val message = when {
                                display == null -> R.string.dashboard_logs_loading
                                query.isNotBlank() || packageName != null -> R.string.dashboard_logs_no_matches
                                else -> R.string.dashboard_logs_empty
                            }
                            Text(
                                stringResource(message),
                                color = colorScheme.onSurfaceVariantSummary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 4.dp).padding(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRows(
    log: LogLines,
    rowCount: Int,
    padding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    scrollEndHaptic: Boolean,
) {
    // The first measure starts at the newest line without composing the head and scrolling again.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = rowCount - 1)
    val density = LocalDensity.current
    val lineHeight = with(density) {
        if (log.rawMode) RawLogLineHeight.toDp() + RawLogRowPadding * 2
        else maxOf(SummaryLogIconSize, SummaryLogLineHeight.toDp()) +
            SummaryLogRowPadding * 2 + SummaryLogDividerHeight
    }
    val horizontal = if (log.rawMode) {
        val charWidth = with(density) { 10.sp.toPx() }
        Modifier.horizontalScroll(rememberScrollState()).layout { measurable, constraints ->
            val width = LogViewportPolicy.contentWidthPx(constraints.minWidth, log.longest, charWidth)
            val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(width, child.height) { child.placeRelative(0, 0) }
        }
    } else Modifier
    val listPadding = PaddingValues(
        top = 4.dp,
        bottom = padding.calculateBottomPadding() + lineHeight * LOG_TAIL_BLANK_ROWS,
    )
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .then(horizontal)
                .pageScrollModifiers(scrollEndHaptic, true, scrollBehavior),
            contentPadding = listPadding,
        ) {
            items(rowCount) { index ->
                if (log.rawMode) {
                    Text(
                        text = log.raw[index],
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = RawLogRowPadding),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = RawLogLineHeight,
                        softWrap = false,
                        color = colorScheme.onSurface,
                    )
                } else {
                    ModuleEventRow(log.entries[index])
                }
            }
        }
        VerticalScrollBar(
            adapter = rememberScrollBarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            trackPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
        )
    }
}

@Composable
private fun ModuleEventRow(row: LogSummary) {
    val entry = row.entry
    val colors = colorScheme
    val dividerColor = colors.onSurfaceVariantSummary.copy(alpha = 0.12f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .drawBehind {
                val thickness = SummaryLogDividerHeight.toPx()
                val y = size.height - thickness / 2f
                drawLine(dividerColor, Offset(0f, y), Offset(size.width, y), thickness)
            }
            .padding(top = SummaryLogRowPadding, bottom = SummaryLogRowPadding + SummaryLogDividerHeight),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogTimestamp(entry.time)
        LogAppIcon(entry, SummaryLogIconSize)
        // Only overflowing messages need a scroll container and its gesture/semantics nodes.
        var scrollable by remember(row.label) { mutableStateOf(false) }
        Text(
            text = row.label,
            modifier = Modifier.weight(1f).then(
                if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
            ),
            color = colors.onSurfaceVariantSummary,
            fontSize = 12.sp,
            lineHeight = SummaryLogLineHeight,
            maxLines = 1,
            softWrap = false,
            onTextLayout = { if (it.didOverflowWidth) scrollable = true },
        )
        if (entry.badge.isNotEmpty()) {
            val tone = entry.badgeTone()
            val dark = isInDarkTheme()
            Text(
                entry.badge,
                fontSize = 11.sp,
                color = Color(if (dark) tone.dark else tone.light),
                modifier = Modifier.background(Color(if (dark) tone.darkFill else tone.lightFill), LogBadgeShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                maxLines = 1,
            )
        }
    }

}

@Composable
internal fun LogTimestamp(time: String) {
    val width = with(LocalDensity.current) { 11.sp.toDp() } * 4.5f
    Text(
        text = time,
        color = colorScheme.onSurfaceVariantSummary,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.width(width),
    )
}

@Composable
internal fun LogAppIcon(entry: ModuleLogEntry, size: Dp) {
    if (entry.packageName.isEmpty()) return

    val userId = PackageUtils.getUserId(if (entry.uid >= 0) entry.uid else Process.myUid())
    val packageKey = "${entry.packageName}#$userId"
    key(packageKey) {
        val icon = rememberIdentity(packageKey).icon
        if (icon != null) {
            Image(
                painter = rememberDrawablePainter(drawable = icon),
                contentDescription = null,
                modifier = Modifier.size(size),
            )
        } else {
            Spacer(Modifier.size(size))
        }
    }
}
