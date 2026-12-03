package nep.timeline.cfreezer.ui.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.util.DecisionReasonLabels
import nep.timeline.cfreezer.shared.util.DecisionTimeline
import nep.timeline.cfreezer.shared.util.FreezeAppStats
import nep.timeline.cfreezer.shared.util.FreezeDurationStats
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.ui.utils.AppContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * Shared type scale for the statistics cards.
 *
 * <p>Every card is a half of the same grid, so a card whose rows were one point larger than its
 * neighbour's read as a different component rather than a different card. Card titles, row labels
 * and row values therefore each have exactly one size, used by every card.
 */
private val CARD_TITLE_SIZE = 15.sp
private val ROW_LABEL_SIZE = 14.sp
private val ROW_VALUE_SIZE = 14.sp
private val ROW_EMPHASIS_SIZE = 15.sp
private val ROW_HINT_SIZE = 11.sp
private val APP_ICON_SIZE = 26.dp
private val ROW_VERTICAL_PADDING = 2.dp

/** Two-column key/value line used by every statistics card. */
@Composable
fun StatLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasise: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = ROW_VERTICAL_PADDING),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = ROW_LABEL_SIZE,
            color = colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            fontSize = if (emphasise) ROW_EMPHASIS_SIZE else ROW_VALUE_SIZE,
            fontWeight = if (emphasise) FontWeight.SemiBold else FontWeight.Normal,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

/** Section title inside a card body. */
@Composable
fun CardSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        fontSize = CARD_TITLE_SIZE,
        fontWeight = FontWeight.Medium,
        color = colorScheme.onSurface,
        modifier = modifier,
    )
}

/** Placeholder shown when a card has nothing to report yet. */
@Composable
fun CardEmptyHint(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text = text,
        fontSize = ROW_LABEL_SIZE,
        color = colorScheme.onSurfaceVariantSummary,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(vertical = ROW_VERTICAL_PADDING),
    )
}

/**
 * A row that identifies an application: icon, then name, then whatever the caller puts on the
 * right. Package names are not human-readable, so every card that names an application uses this
 * instead of a bare label.
 */
@Composable
fun AppIdentityRow(
    packageKey: String,
    value: String?,
    modifier: Modifier = Modifier,
    valueEmphasis: Boolean = false,
    subtitle: String? = null,
) {
    val identity = rememberIdentity(packageKey)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = ROW_VERTICAL_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconOrPlaceholder(identity)
        Spacer(Modifier.width(8.dp))
        Text(
            text = identity.label.ifEmpty { HomeAppIdentityResolver.displayLabel(packageKey) },
            fontSize = ROW_LABEL_SIZE,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null || subtitle != null) {
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier.weight(0.9f),
                horizontalAlignment = Alignment.End,
            ) {
                if (value != null) {
                    Text(
                        text = value,
                        fontSize = if (valueEmphasis) ROW_EMPHASIS_SIZE else ROW_VALUE_SIZE,
                        fontWeight = if (valueEmphasis) FontWeight.SemiBold else FontWeight.Normal,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        fontSize = ROW_HINT_SIZE,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AppIconOrPlaceholder(identity: HomeAppIdentityResolver.Resolved) {
    val icon = identity.icon
    if (icon == null) {
        // Keep the text column aligned even when an icon could not be resolved.
        Spacer(Modifier.size(APP_ICON_SIZE))
        return
    }
    when (icon) {
        is android.graphics.Bitmap -> Image(
            bitmap = icon.asImageBitmap(),
            contentDescription = identity.label,
            modifier = Modifier.size(APP_ICON_SIZE),
        )

        is android.graphics.drawable.Drawable -> Image(
            painter = rememberDrawablePainter(drawable = icon),
            contentDescription = identity.label,
            modifier = Modifier.size(APP_ICON_SIZE),
        )

        else -> Spacer(Modifier.size(APP_ICON_SIZE))
    }
}

/**
 * Resolves an application's identity off the main thread. The resolver memoises, so a recomposition
 * reads the cache instead of issuing another package query.
 */
@Composable
internal fun rememberIdentity(packageKey: String): HomeAppIdentityResolver.Resolved {
    val context = AppContext.context
    // A cached identity is the initial value, so a revisited row draws its real name and icon on
    // the first frame instead of a package-name placeholder. Without this, every entry into the
    // freeze overview (which lists ~100 applications) started its visible rows from placeholders
    // and swapped them in asynchronously, which is part of what read as jitter.
    val state = produceState(
        initialValue = HomeAppIdentityResolver.peek(packageKey)
            ?: HomeAppIdentityResolver.Resolved(HomeAppIdentityResolver.displayLabel(packageKey), null),
        packageKey,
    ) {
        value = withContext(Dispatchers.IO) {
            HomeAppIdentityResolver.resolve(context, packageKey)
        }
    }
    return state.value
}

/**
 * The most recent decisions, newest first, capped by the card's height.
 *
 * The row text reuses the same label vocabulary the log line uses, so the card and the journal never
 * describe one decision two different ways.
 */
@Composable
fun DecisionsPreview(
    rows: List<DecisionTimeline.Row>,
    modifier: Modifier = Modifier,
    limit: Int = 3,
) {
    if (rows.isEmpty()) {
        CardEmptyHint(stringResource(R.string.home_card_decisions_empty), modifier)
        return
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
        for (row in rows.take(limit.coerceAtLeast(0))) {
            AppIdentityRow(
                packageKey = row.packageName + "#" + row.userId,
                value = DecisionReasonLabels.actionLabel(row.action) +
                        " · " + DecisionReasonLabels.reasonLabel(row.reason),
            )
        }
    }
}

/** Freeze and thaw latency, shown as the same percentile set the core computes. */
@Composable
fun DurationPreview(
    freeze: FreezeDurationStats.Summary,
    thaw: FreezeDurationStats.Summary,
    modifier: Modifier = Modifier,
) {
    if (freeze.count <= 0 && thaw.count <= 0) {
        CardEmptyHint(stringResource(R.string.home_card_duration_empty), modifier)
        return
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
        if (freeze.count > 0) {
            StatLine(
                label = stringResource(R.string.home_card_freeze_label),
                value = formatDurationSummary(freeze),
                emphasise = true,
            )
        }
        if (thaw.count > 0) {
            StatLine(
                label = stringResource(R.string.home_card_thaw_label),
                value = formatDurationSummary(thaw),
                emphasise = true,
            )
        }
    }
}

/** Highest-count applications, so the card answers "what is actually being frozen". */
@Composable
fun AppStatsPreview(
    stats: Map<String, FreezeAppStats.Counters>,
    modifier: Modifier = Modifier,
    limit: Int = 2,
) {
    if (stats.isEmpty()) {
        CardEmptyHint(stringResource(R.string.home_card_app_stats_empty), modifier)
        return
    }
    val ranked = stats.entries
        .sortedByDescending { it.value.freezes }
        .take(limit.coerceAtLeast(1))
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
        for (entry in ranked) {
            AppIdentityRow(
                packageKey = entry.key,
                value = entry.value.freezes.toString(),
            )
        }
    }
}

/**
 * Renders a duration summary as {@code avg / p95 / max ms}. Kept as a pure function so the rounding
 * and unit rules are testable without a Composition.
 */
fun formatDurationSummary(summary: FreezeDurationStats.Summary): String {
    if (summary == null || summary.count <= 0) {
        return "-"
    }
    return "${summary.averageMs} / ${summary.p95Ms} / ${summary.maxMs} ms"
}

/** Milliseconds since epoch rendered as a short local time; [DecisionTimeline.Row] stores seconds. */
fun formatDecisionTime(timeSeconds: Long): String {
    if (timeSeconds <= 0L) {
        return "--:--:--"
    }
    return java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        .format(java.util.Date(timeSeconds * 1000L))
}
