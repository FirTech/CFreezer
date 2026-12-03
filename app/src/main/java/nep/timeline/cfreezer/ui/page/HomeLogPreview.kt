package nep.timeline.cfreezer.ui.page

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.local.LsposedLogReader
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.ui.app.LocalLogPreviewTextMeasurer
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

private class PreviewRow(line: String) {
    val entry: ModuleLogEntry = ModuleLogEntry.parse(line)
    val text = listOf(entry.title, entry.summary)
        .filter { it.isNotEmpty() }.joinToString(ModuleLogEntry.SEPARATOR)
}

// Navigation and lazy-grid eviction can dispose the card before it is visible again.
private var previewCursor: LsposedLogReader.PreviewCursor? = null
private var previewRows by mutableStateOf<List<PreviewRow>?>(null)

@Composable
private fun rememberRecentLogRows(maxLines: Int, active: Boolean): List<PreviewRow>? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val previous = previewCursor
                val next = withContext(Dispatchers.IO) {
                    LsposedLogReader.readPreviewAfter(previous, HomeCardLayout.MAX_LOG_PREVIEW_ROWS)
                        ?.let { batch -> batch to batch.lines.map(::PreviewRow) }
                }
                if (next != null && previous === previewCursor) {
                    val (batch, added) = next
                    previewCursor = batch.cursor
                    if (batch.reset) {
                        previewRows = added
                    } else if (added.isNotEmpty()) {
                        previewRows = (previewRows.orEmpty() + added)
                            .takeLast(HomeCardLayout.MAX_LOG_PREVIEW_ROWS)
                    }
                }
                delay(HOME_LOG_REFRESH_MS)
            }
        }
    }
    val cached = previewRows
    return remember(cached, maxLines) { cached?.takeLast(maxLines) }
}

/** One line per event, with a shared horizontal scroll across the preview. */
@Composable
internal fun DashboardLogPreview(rows: Int, active: Boolean) {
    val events = rememberRecentLogRows(rows, active)
    if (events.isNullOrEmpty()) {
        val message = if (events == null) R.string.dashboard_logs_loading else R.string.dashboard_logs_empty
        CardEmptyHint(stringResource(message))
        return
    }
    val scroll = rememberScrollState()
    val textMeasurer = LocalLogPreviewTextMeasurer.current ?: rememberTextMeasurer()
    val textStyle = MiuixTheme.textStyles.main.copy(fontSize = 11.sp, lineHeight = 14.sp)
    val timestampWidth = with(LocalDensity.current) { 11.sp.toDp() } * 4.5f
    Column(
        Modifier.fillMaxWidth()
            .nestedScroll(previewScrollBoundary)
            .horizontalScroll(scroll),
    ) {
        for (row in events) {
            key(row) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewLogText(
                        row.entry.time, textMeasurer, textStyle, colorScheme.onSurfaceVariantSummary,
                        Modifier.width(timestampWidth),
                    )
                    LogAppIcon(row.entry, 13.dp)
                    PreviewLogText(row.text, textMeasurer, textStyle, colorScheme.onSurface)
                }
            }
        }
    }
}

// A horizontal swipe that reaches a preview edge should not switch the home pager's tab.
private val previewScrollBoundary = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        return Offset(available.x, 0f)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        return Velocity(available.x, 0f)
    }
}

@Composable
private fun PreviewLogText(
    value: String,
    measurer: TextMeasurer,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val accessibleText = remember(value) { AnnotatedString(value) }
    var measured by remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout(
        content = {},
        modifier = modifier
            .semantics {
                text = accessibleText
                getTextLayoutResult { results -> measured?.let { results.add(it) } ?: false }
            }
            .drawBehind { measured?.let { drawText(it, color = color) } },
    ) { _, constraints ->
        val result = measurer.measure(
            text = value, style = style, maxLines = 1, softWrap = false, constraints = constraints,
        )
        measured = result
        layout(result.size.width, result.size.height) {}
    }
}

private const val HOME_LOG_REFRESH_MS = 2_000L
