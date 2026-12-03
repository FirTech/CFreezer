package nep.timeline.cfreezer.ui.page

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import nep.timeline.cfreezer.shared.util.*
import nep.timeline.cfreezer.BuildConfig
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import java.util.Locale
import java.util.TimeZone

internal fun dashboardTime(ms: Long): String = if (ms <= 0) nep.timeline.cfreezer.ui.utils.AppContext.context.getString(R.string.unknown)
else HomeDashboardProjection.time(ms, Locale.getDefault(), TimeZone.getDefault())
internal fun memoryBytes(value: Long): String = if (value < 0) "—" else String.format(Locale.getDefault(), "%.2f GiB", value / 1073741824.0)

@Composable
internal fun DashboardMemory(
    state: HomeDashboardDataLoader.State,
    detail: Boolean = false,
    limit: Int = Int.MAX_VALUE,
    zram: HomeDashboardDataLoader.ZramDetails? = null,
) {
    val m = state.memory
    if (detail || limit >= 2) MemoryBar(stringResource(R.string.dashboard_physical), m.physicalAvailable, m.usedBytes, m.totalBytes)
    if (detail || limit >= 3) {
        if (m.swapAvailable && m.swapTotalBytes == 0L) {
            CardEmptyHint(stringResource(R.string.dashboard_no_zram), maxLines = 1)
        } else {
            MemoryBar(stringResource(R.string.dashboard_zram_swap_used), m.swapAvailable, m.swapUsedBytes, m.swapTotalBytes)
            if (detail) {
                StatLine(
                    stringResource(R.string.dashboard_zram_actual),
                    zram?.takeIf { it.available }?.let { memoryBytes(it.memoryUsedBytes) }
                        ?: stringResource(R.string.dashboard_unavailable),
                )
            }
        }
    }
    // The "ZRAM stores compressed data in physical memory..." explainer used to close this block.
    // It sat directly under the last bar and read as part of the data; the relation it explains is
    // already visible from the two bars, so the note is gone.
}

@Composable
private fun MemoryBar(label: String, available: Boolean, used: Long, total: Long) {
    StatLine(label, if (available) "${memoryBytes(used)} / ${memoryBytes(total)}" else stringResource(R.string.dashboard_unavailable))
    val background = colorScheme.onSurfaceVariantSummary.copy(alpha = .15f)
    val foreground = colorScheme.primary
    // Drawn as two capsules instead of two rectangles. The track is rounded at both ends and the
    // fill is rounded at its own leading edge, so a partially filled bar reads as a pill rather than
    // a clipped rectangle; the fill's trailing edge stays square because it ends inside the track.
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        // Track first: a capsule spanning the full width. It must be drawn underneath the fill, or
        // the unfilled remainder of the bar has no background at all.
        drawRoundRect(
            color = background,
            cornerRadius = CornerRadius(size.height / 2f),
        )
        if (available && total > 0) {
            val fraction = (used.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
            val fillWidth = size.width * fraction
            if (fillWidth > 0f) {
                // A full bar uses the track's own rounding; a partial one is rounded only as far as
                // its own width allows, so a nearly empty bar is a short capsule rather than a
                // lopsided blob, and the trailing edge ends square inside the track.
                val full = fraction >= 1f
                val fillRadius = if (full) {
                    CornerRadius(size.height / 2f)
                } else {
                    CornerRadius(minOf(fillWidth, size.height) / 2f)
                }
                drawRoundRect(
                    color = foreground,
                    size = Size(fillWidth, size.height),
                    cornerRadius = fillRadius,
                )
            }
        }
    }
}

@Composable
internal fun DashboardDecisions(
    state: HomeDashboardDataLoader.State,
    limit: Int,
    onOpenApp: ((String) -> Unit)? = null,
) {
    if (limit <= 1) return
    if (state.dashboard == null) {
        CardEmptyHint(stringResource(R.string.dashboard_upgrade))
        return
    }
    val rows = state.decisionRows
    if (rows.isEmpty()) {
        CardEmptyHint(stringResource(R.string.dashboard_empty))
        return
    }
    rows.take(limit - 1).forEach { row ->
        androidx.compose.runtime.key(row.key) {
            AppIdentityRow(
                packageKey = row.key,
                modifier = if (onOpenApp != null) Modifier.clickable { onOpenApp(row.key) } else Modifier,
                value = stringResource(R.string.dashboard_freeze_thaw_pair, row.freezes, row.thaws),
                subtitle = decisionSubtitle(row),
            )
        }
    }
}

/**
 * What the card says under the counts: when the newest event happened, and whether this
 * application has a failed freeze worth looking at.
 */
@Composable
private fun decisionSubtitle(row: HomeDashboardProjection.AppRow): String? {
    val time = if (row.hasEvent()) elapsedLabel(row.lastWallTimeMs) else null
    val failure = if (row.hasFailure()) {
        stringResource(R.string.dashboard_failure_short, row.failures)
    } else {
        null
    }
    val recentReason = if (row.lastAction == DecisionReasonLabels.ACTION_DEFER
        || row.lastAction == DecisionReasonLabels.ACTION_EXEMPT) {
        DecisionReasonLabels.reasonLabel(row.lastReason).takeIf { it.isNotEmpty() }
    } else null
    return when {
        failure != null && time != null -> stringResource(R.string.dashboard_subtitle_pair, failure, time)
        failure != null -> failure
        recentReason != null && time != null -> "$recentReason · $time"
        else -> time
    }
}

/** Compact relative time for a wall clock: 刚刚 / N 分钟前 / HH:mm. */
@Composable
private fun elapsedLabel(wallTimeMs: Long): String {
    val ageMs = (System.currentTimeMillis() - wallTimeMs).coerceAtLeast(0L)
    return when {
        ageMs < 60_000L -> stringResource(R.string.dashboard_just_now)
        ageMs < 60L * 60_000L -> stringResource(R.string.dashboard_minutes_ago, (ageMs / 60_000L).toInt())
        else -> HomeDashboardProjection.clock(wallTimeMs, Locale.getDefault(), TimeZone.getDefault())
    }
}

@Composable
internal fun DashboardOverview(
    cardId: String,
    state: HomeDashboardDataLoader.State,
    diagnostics: HomeDiagnostics,
    limit: Int,
    detail: Boolean = false,
    dozeOverride: DozeStatsSnapshot? = null,
    coreActive: Boolean? = null,
) {
    if (cardId == HomeDashboardDataLoader.ID_MEMORY) { DashboardMemory(state, detail, limit); return }
    if (cardId == HomeDashboardDataLoader.ID_HEALTH || cardId == HomeCardLayout.ID_CORE) {
        if (cardId == HomeCardLayout.ID_CORE && !detail) DiagnosticLines(diagnostics, limit, detail = false)
        else HealthContent(state, diagnostics, limit, detail)
        return
    }
    if (cardId == HomeDashboardDataLoader.ID_DOZE) {
        // The numbers come from the core's snapshot, not from a sampler in this process: the manager
        // is stopped when the screen goes off, which is exactly when the device really dozes.
        // The caller can hand in a snapshot it already polls, so a page that shows the Doze card and
        // its detail items does not open three independent polling loops.
        val doze = dozeOverride
        if (doze == null) {
            CardEmptyHint(stringResource(R.string.dashboard_doze_unavailable), maxLines = Int.MAX_VALUE)
            return
        }
        // The row budget is what the grip sets, so the card renders exactly that many lines instead
        // of a fixed list. A taller card then shows more statistics, not empty space.
        val stats = ArrayList<Pair<String, String>>(6)
        stats.add(
            stringResource(R.string.dashboard_doze_state) to stringResource(
                when (doze.state) {
                    1 -> R.string.dashboard_doze_active
                    2 -> R.string.dashboard_doze_forced_state
                    3 -> R.string.dashboard_doze_light_state
                    else -> R.string.dashboard_doze_inactive
                }
            )
        )
        stats.add(
            stringResource(R.string.dashboard_doze_owner) to stringResource(
                if (GlobalVars.globalSettings?.useDoze == true) R.string.dashboard_doze_owner_on
                else R.string.dashboard_doze_owner_off
            )
        )
        if (!detail && doze.lastEvent.isNotBlank()) {
            stats.add(stringResource(R.string.dashboard_doze_last_event) to doze.lastEvent)
        }
        // Natural doze and the module's forced idle are separate rows on purpose. They are different
        // events -- one happens with the screen off, the other happens while the phone is in your
        // hand -- and adding them together is what produced a "打盹" figure that grew during use.
        stats.add(
            stringResource(R.string.dashboard_doze_natural_total) to
                DozeStatsSnapshot.formatDuration(doze.naturalDeepMs)
        )
        stats.add(
            stringResource(R.string.dashboard_doze_forced_total) to
                DozeStatsSnapshot.formatDuration(doze.forcedDeepMs)
        )
        if (doze.lightMs > 0L) {
            stats.add(
                stringResource(R.string.dashboard_doze_light_total) to
                    DozeStatsSnapshot.formatDuration(doze.lightMs)
            )
        }
        // Both buckets count as an entry: showing only the natural one reported "0 entries"
        // while the forced bucket had been holding the device for half an hour.
        stats.add(
            stringResource(R.string.dashboard_doze_entries) to
                (doze.naturalEntries + doze.forcedEntries).toString()
        )
        val coreStopped = coreActive == false
        val rows = if (detail || !coreStopped) limit else (limit - 1).coerceAtLeast(0)
        val rowModifier = if (detail) Modifier else Modifier.height(homeStatRowHeight())
        stats.take(rows).forEach { (label, value) -> StatLine(label, value, rowModifier) }
        if (coreStopped) {
            // The snapshot is written by the core. With the hook inactive these numbers are the last
            // session's, and showing them unqualified is what made a dead core look like it was
            // still dozing.
            CardEmptyHint(stringResource(R.string.dashboard_core_stopped),
                maxLines = if (detail) Int.MAX_VALUE else 1)
        }
        return
    }
    if (!detail && limit <= 1) return
    val snapshot = state.dashboard
    // No card id reaches this point any more: the freeze overview and the boot-stats card were both
    // removed from the catalogue, and the counters they showed now live in the tombstone-core card.
    // The guard stays so a stale layout that still names one of those ids renders the upgrade hint
    // instead of a blank card.
    if (snapshot == null || snapshot.runtime == null) {
        CardEmptyHint(stringResource(R.string.dashboard_upgrade))
    }
}

/** Height of one home statistic at the active text scale, including the row's padding. */
@Composable
internal fun homeStatRowHeight(): Dp = with(LocalDensity.current) { 19.sp.toDp() } + 4.dp

@Composable
private fun DiagnosticLines(diagnostics: HomeDiagnostics, limit: Int, detail: Boolean) {
    val snapshot = diagnostics.snapshot
    val tombstone = snapshot?.tombstone
    val lines = listOf(
        Triple(R.string.dashboard_xposed, "Tombstone_Xposed_Status", tombstone?.xposedStatus),
        Triple(R.string.dashboard_root, "Tombstone_Root_Status", tombstone?.rootStatus),
        Triple(R.string.dashboard_config, "Tombstone_Config_Status", tombstone?.configStatus),
        Triple(R.string.dashboard_rekernel, "Tombstone_ReKernel_Status", tombstone?.rekernelStatus),
        Triple(R.string.dashboard_cgroup_freeze, "Tombstone_Cgroup_Freeze_Status", tombstone?.cgroupStatus),
        Triple(R.string.dashboard_last_error, "Tombstone_Last_Error", tombstone?.lastError),
    )
    // The ReKernel row asks "can the event backend be used?", and only the core's boot probe can
    // answer that for ReKernel-X: it registers a generic-netlink family instead of the legacy
    // /proc/rekernel node, so a filesystem check reported 不可用 on a device where every event
    // works. Preferring the probe also keeps this row consistent with 缓存可用性 right below it.
    val availability = EventBackendSnapshot.decode(
        diagnostics.capabilities[EventBackendSnapshot.SETTINGS_KEY]
    )
    val rekernelCapability = availability[
        nep.timeline.cfreezer.hook.backend.FreezeBackendType.REKERNEL_KERNEL.persistedValue()
    ]
    lines.take(limit).forEach { (title, key, value) ->
        val resolved = if (key == "Tombstone_ReKernel_Status") {
            when (rekernelCapability) {
                true -> "Available"
                false -> "Unavailable"
                null -> if (snapshot?.hasKey(key) == true) value else null
            }
        } else {
            if (snapshot?.hasKey(key) == true) value else null
        }
        StatLine(
            stringResource(title),
            coreStatusText(resolved, detail),
            if (detail) Modifier else Modifier.height(homeStatRowHeight())
        )
    }
}

/**
 * Renders a core status token in the user's language. The token itself stays English on the wire;
 * only its presentation here is translated.
 *
 * <p>The configuration directory only shows its path in the full page. The card is half the screen
 * wide, and a path cut down to "…/d…" says less than the state alone.
 */
@Composable
private fun coreStatusText(value: String?, detail: Boolean): String {
    if (value == null || value.isEmpty()) {
        return stringResource(R.string.dashboard_unavailable)
    }
    return when (CoreStatusLabels.classify(value)) {
        CoreStatusLabels.Kind.ACTIVE -> stringResource(R.string.dashboard_status_active)
        CoreStatusLabels.Kind.INACTIVE -> stringResource(R.string.dashboard_status_inactive)
        CoreStatusLabels.Kind.AVAILABLE -> stringResource(R.string.dashboard_status_available)
        CoreStatusLabels.Kind.UNAVAILABLE -> stringResource(R.string.dashboard_status_unavailable)
        CoreStatusLabels.Kind.AUTHORIZED -> stringResource(R.string.dashboard_status_authorized)
        CoreStatusLabels.Kind.UNAUTHORIZED -> stringResource(R.string.dashboard_status_unauthorized)
        CoreStatusLabels.Kind.CONFIG_READY -> if (detail) {
            stringResource(R.string.dashboard_status_config_ready, CoreStatusLabels.path(value))
        } else {
            stringResource(R.string.dashboard_status_config_ready_short)
        }
        CoreStatusLabels.Kind.CONFIG_MISSING -> if (detail) {
            stringResource(R.string.dashboard_status_config_missing, CoreStatusLabels.path(value))
        } else {
            stringResource(R.string.dashboard_status_config_missing_short)
        }
        CoreStatusLabels.Kind.NONE -> stringResource(R.string.dashboard_status_none)
        else -> value
    }
}

/**
 * Renders a capability flag. The snapshot stores {@code true}/{@code 1}/{@code 0}/{@code false};
 * the page says 可用 / 不可用 rather than repeating the raw flag.
 */
@Composable
private fun capabilityText(value: String?): String = when (value) {
    "true", "1" -> stringResource(R.string.dashboard_status_available)
    "false", "0" -> stringResource(R.string.dashboard_status_unavailable)
    else -> stringResource(R.string.dashboard_unavailable)
}

/** User-facing names for the persisted event backends; the enum name is an API token, not a label. */
private fun backendLabelRes(type: nep.timeline.cfreezer.hook.backend.FreezeBackendType): Int = when (type) {
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.REKERNEL_KERNEL -> R.string.dashboard_backend_rekernel
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.REKERNEL_EBPF -> R.string.dashboard_backend_rekernel_ebpf
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.MILLET -> R.string.dashboard_backend_millet
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.HANS -> R.string.dashboard_backend_hans
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.VIVO -> R.string.dashboard_backend_vivo
    nep.timeline.cfreezer.hook.backend.FreezeBackendType.NKBINDER -> R.string.dashboard_backend_nkbinder
    else -> R.string.dashboard_backend_auto
}

@Composable
private fun HealthContent(state: HomeDashboardDataLoader.State, diagnostics: HomeDiagnostics, limit: Int, detail: Boolean) {
    val snapshot = diagnostics.snapshot
    val unknown = stringResource(R.string.dashboard_unavailable)
    if (detail) {
        StatLine(stringResource(R.string.version), BuildConfig.VERSION_NAME)
        DiagnosticLines(diagnostics, Int.MAX_VALUE, detail = true)
        StatLine(stringResource(R.string.dashboard_warnings), "${if (snapshot?.hasKey("WARNING_COUNT") == true) snapshot.warningCount else "—"} / ${if (snapshot?.hasKey("ERROR_COUNT") == true) snapshot.errorCount else "—"}")
    }
    val configured = GlobalVars.globalSettings?.advancedFreezeBackend ?: 0
    val availability = EventBackendSnapshot.decode(diagnostics.capabilities[EventBackendSnapshot.SETTINGS_KEY])
    if (detail || limit >= 2) StatLine(
        stringResource(R.string.dashboard_selected_backend),
        stringResource(backendLabelRes(nep.timeline.cfreezer.hook.backend.FreezeBackendType.fromAdvancedPersisted(configured))),
    )
    if (detail || limit >= 3) {
        if (configured == 0) CardEmptyHint(stringResource(R.string.dashboard_optional), maxLines = if (detail) Int.MAX_VALUE else 1)
        else StatLine(
            stringResource(R.string.dashboard_capability),
            capabilityText(availability[configured]?.toString())
        )
    }
    if (detail) {
        StatLine(
            stringResource(R.string.dashboard_pid_reclaim),
            capabilityText(diagnostics.capabilities[MemoryMaintenanceSnapshot.PID_RECLAIM_AVAILABLE_KEY])
        )
        StatLine(stringResource(R.string.dashboard_compaction), diagnostics.capabilities[MemoryMaintenanceSnapshot.COMPACTION_BACKEND_KEY] ?: unknown)
        CardEmptyHint(stringResource(R.string.dashboard_static_cache))
    }
    val current = state.dashboard
    if (detail || limit >= 4) {
        if (current != null) StatLine(stringResource(R.string.dashboard_failures), "${current.failures} / ${current.recoveries}")
        else CardEmptyHint(stringResource(R.string.dashboard_upgrade), maxLines = if (detail) Int.MAX_VALUE else 1)
    }
}
