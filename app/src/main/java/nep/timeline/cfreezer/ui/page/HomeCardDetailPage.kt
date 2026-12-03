package nep.timeline.cfreezer.ui.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import nep.timeline.cfreezer.shared.provide.ApplicationBinder
import top.yukonga.miuix.kmp.basic.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController
import nep.timeline.cfreezer.shared.local.CoreFreezeCommand
import androidx.compose.ui.unit.sp
import android.widget.Toast
import top.yukonga.miuix.kmp.basic.Switch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.util.DozeStatsSnapshot
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.custom.BackNavigationIcon
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import java.util.Locale

/** Gap between two neighbouring detail cards, matching the dashboard's own card spacing. */
private val DETAIL_ITEM_GAP = 12.dp

/** Gap above the first card, so the list does not butt against the app bar. */
private val DETAIL_ITEM_TOP = 8.dp

@Composable
fun HomeCardDetailPage(cardId: String, padding: PaddingValues, initialAppKey: String? = null) {
    if (cardId == HomeCardLayout.ID_DECISIONS) {
        FreezeDecisionPage(padding, initialAppKey)
        return
    }

    val navigator = LocalNavigator.current
    val wide = LocalIsWideScreen.current
    val contentPadding = pageContentPadding(padding, padding, wide)
    val state = remember { cachedHomeDashboard() }
    // The already-loaded diagnostics, not a fresh read. Passing true here re-ran the root-backed
    // diagnostic load on every detail entry, which is what made opening the log and freeze cards
    // stutter: a root round trip was starting while the page was still composing.
    val diagnostics = cachedHomeDiagnostics()
    // One polling loop for the Doze card, shared by its overview and its detail items.
    val doze = if (cardId == HomeDashboardDataLoader.ID_DOZE) rememberDozeStats() else null
    val coreActive = rememberDashboardCoreActive(cardId == HomeDashboardDataLoader.ID_DOZE)
    var memoryRefresh by remember { mutableIntStateOf(0) }
    val frozenRssKb by produceState<Long?>(null, cardId, memoryRefresh) {
        if (cardId == HomeDashboardDataLoader.ID_MEMORY) {
            value = withContext(Dispatchers.IO) { runCatching { loadFrozenRssKb() }.getOrNull() }
        }
    }
    val zram by produceState<HomeDashboardDataLoader.ZramDetails?>(null, cardId, memoryRefresh) {
        // Only the memory card needs ZRAM, and only when opened; other cards skip the root read.
        if (cardId == HomeDashboardDataLoader.ID_MEMORY) value = withContext(Dispatchers.IO) { HomeDashboardDataLoader.loadZramDetails() }
    }
    // Incrementing this re-runs the read below, which is how an edit refreshes the list. A counter
    // is used instead of duplicating the read at each call site.
    val dozeWhitelistRefresh = remember { mutableIntStateOf(0) }
    val dozeWhitelist by produceState<DozeWhitelistParser.Reading?>(null, cardId, dozeWhitelistRefresh.intValue) {
        // On demand only: "cmd deviceidle whitelist" is a root round trip, so it must never sit in
        // the 2s sampling loop. Read when the detail opens and again after each edit.
        if (cardId == HomeDashboardDataLoader.ID_DOZE) value = withContext(Dispatchers.IO) { loadDozeWhitelist() }
    }
    Scaffold(topBar = {
        AdaptiveTopAppBar(title = HomeCards.titleOf(cardId), isWideScreen = wide,
            scrollBehavior = MiuixScrollBehavior(), navigationIcon = { BackNavigationIcon(onClick = { navigator.pop() }) })
    }) { inner ->
        // Vertical gaps belong to each item, not to a LazyColumn arrangement: a grouped section
        // (the freeze overview lists every live application) must have its header, rows and closing
        // edge sit flush inside one card, and an arrangement gap between lazy items would split it.
        LazyColumn(contentPadding = PaddingValues(top = inner.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding())) {
            detailItem { DetailPanel {
                if (cardId == HomeDashboardDataLoader.ID_MEMORY) {
                    DashboardMemory(state, detail = true, zram = zram)
                    StatLine(
                        stringResource(R.string.dashboard_memory_rss),
                        frozenRssKb?.let { memoryBytes(it * 1024L) }
                            ?: stringResource(R.string.dashboard_unavailable),
                    )
                    if (GlobalVars.globalSettings.showSettingHints) {
                        CardEmptyHint(stringResource(R.string.dashboard_memory_rss_note))
                    }
                } else {
                    DashboardOverview(
                        cardId, state, diagnostics, Int.MAX_VALUE,
                        detail = true, dozeOverride = doze, coreActive = coreActive,
                    )
                }
            } }
            if (cardId == HomeDashboardDataLoader.ID_DOZE) {
                detailItem(key = "doze:whitelist") {
                    DetailPanel {
                        DozeWhitelistPanel(dozeWhitelist) { dozeWhitelistRefresh.value++ }
                    }
                }
                detailItem(key = "doze:perapp") { DetailPanel {
                    CardSectionTitle(stringResource(R.string.dashboard_doze_per_app))
                    val ranked = doze?.rankedApps() ?: emptyList()
                    if (doze == null) {
                        CardEmptyHint(stringResource(R.string.dashboard_doze_unavailable), maxLines = Int.MAX_VALUE)
                    } else if (ranked.isEmpty()) {
                        CardEmptyHint(stringResource(R.string.dashboard_doze_no_apps))
                    } else {
                        val scope = rememberCoroutineScope()
                        val context = LocalContext.current
                        ranked.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIdentityRow(
                                    row.key,
                                    DozeStatsSnapshot.formatDuration(row.value),
                                    Modifier.weight(1f),
                                )
                                // Add straight from the ranked list: the applications that
                                // spend the most time dozing are exactly the ones a user
                                // wants to exempt.
                                Text(
                                    text = "+",
                                    fontSize = 16.sp,
                                    color = colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            val packageName = row.key.substringBefore('#')
                                            scope.launch {
                                                val ok = withContext(Dispatchers.IO) {
                                                    setDozeWhitelisted(packageName, true)
                                                }
                                                Toast.makeText(
                                                    context,
                                                    if (ok) "已加入打盹白名单" else "加入失败",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                                if (ok) dozeWhitelistRefresh.value++
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    // Two facts a reader needs to interpret the rows: the period they cover,
                    // and why the rows can add up to more than the device total.
                    CardEmptyHint(stringResource(R.string.dashboard_doze_period))
                    if (ranked.isNotEmpty()) {
                        CardEmptyHint(stringResource(R.string.dashboard_doze_attribution_note), maxLines = Int.MAX_VALUE)
                    }
                } }
            }
            if (cardId == HomeDashboardDataLoader.ID_MEMORY) {
                detailItem(key = "memory:reclaim") {
                    DetailPanel { ReclaimMemoryPanel(onResult = { memoryRefresh++ }) }
                }
                detailItem(key = "memory:zram") {
                    DetailPanel { ZramDetailPanel(zram) }
                }
            }
        }
    }
}

/**
 * One detail card, with the gap that separates it from the card above it.
 *
 * <p>The gap lives here rather than in a [LazyColumn] `verticalArrangement` because a grouped
 * section draws one card across several lazy items; an arrangement gap would insert page background
 * between its header and its rows.
 */
@Composable
private fun DetailItem(
    topGap: Dp = DETAIL_ITEM_GAP,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = topGap), content = content)
}

private fun LazyListScope.detailItem(
    key: Any? = null,
    topGap: Dp = DETAIL_ITEM_GAP,
    content: @Composable ColumnScope.() -> Unit,
) {
    item(key = key) { DetailItem(topGap = topGap) { content() } }
}

@Composable
private fun DetailPanel(
    padding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
        Column(Modifier.fillMaxWidth().padding(padding), content = content)
    }
}

/**
 * Total RSS of the processes the core has verified as frozen, read from the published snapshot.
 * The value is what the freeze is holding down; it over-counts because RSS shares pages between
 * processes, which the card notes next to it.
 */
private fun readMonitorRows(): List<String>? {
    return runCatching { ApplicationBinder.getInstance()?.runningApplicationState }.getOrNull()
}

internal fun loadFrozenRssKb(): Long? {
    val rows = readMonitorRows() ?: return null
    return rows.sumOf { row ->
        val parts = row.split(':')
        val total = parts.getOrNull(3)?.toIntOrNull() ?: 0
        val frozen = parts.getOrNull(4)?.toIntOrNull() ?: 0
        if (total > 0 && frozen == total) parts.getOrNull(5)?.toLongOrNull() ?: 0L else 0L
    }
}

private const val RECLAIM_NO_RESULT = -2

@Composable
private fun ReclaimMemoryPanel(onResult: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Int?>(null) }
    val enabled = GlobalVars.globalSettings?.memoryCompact == true
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        CardSectionTitle(stringResource(R.string.dashboard_reclaim_panel))
        TextButton(
            text = stringResource(R.string.dashboard_reclaim),
            enabled = !pending && enabled,
            onClick = {
                pending = true
                result = null
                scope.launch {
                    val completion = CompletableDeferred<Int>()
                    val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                        override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                            completion.complete(resultCode)
                        }
                    }
                    try {
                        val sent = runCatching { CoreFreezeCommand.requestMemoryReclaim(context, receiver) }
                            .getOrDefault(false)
                        val outcome = if (sent) withTimeoutOrNull(8_000L) { completion.await() }
                            ?: RECLAIM_NO_RESULT
                        else CoreFreezeCommand.RECLAIM_FAILED
                        result = outcome
                        if (outcome >= 0) onResult()
                    } finally {
                        pending = false
                    }
                }
            },
        )
    }
    val count = result
    when {
        pending -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_wait))
        !enabled -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_unavailable))
        count == null -> Unit
        count > 0 -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_done, count))
        count == 0 -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_empty))
        count == RECLAIM_NO_RESULT -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_timeout))
        else -> CardEmptyHint(stringResource(R.string.dashboard_reclaim_failed))
    }
}

@Composable
private fun ZramDetailPanel(sample: HomeDashboardDataLoader.ZramDetails?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardSectionTitle(stringResource(R.string.dashboard_zram_details))
        Text(stringResource(if (expanded) R.string.dashboard_doze_collapse else R.string.dashboard_doze_expand),
            color = colorScheme.primary, fontSize = 13.sp)
    }
    if (!expanded) return
    if (sample?.available != true) {
        CardEmptyHint(stringResource(R.string.dashboard_unavailable))
        return
    }
    StatLine(stringResource(R.string.dashboard_zram_original), memoryBytes(sample.originalBytes))
    StatLine(stringResource(R.string.dashboard_zram_compressed), memoryBytes(sample.compressedBytes))
    StatLine(stringResource(R.string.dashboard_zram_allocated), memoryBytes(sample.memoryUsedBytes))
    if (sample.originalBytes > 0 && sample.compressedBytes > 0) {
        StatLine(stringResource(R.string.dashboard_zram_ratio),
            String.format(Locale.getDefault(), "%.2f : 1", sample.originalBytes.toDouble() / sample.compressedBytes))
    }
}

/** Reads the platform's Doze whitelist and preserves which entries the shell can remove. */
internal fun loadDozeWhitelist(): DozeWhitelistParser.Reading {
    return try {
        val result = nep.timeline.cfreezer.shared.local.RootCommandExecutor.runQuiet("cmd deviceidle whitelist")
        DozeWhitelistParser.fromCommand(
            result != null && result.isSuccess(),
            result?.getOut() ?: emptyList(),
        )
    } catch (_: Throwable) {
        DozeWhitelistParser.fromCommand(false, emptyList())
    }
}

/**
 * Adds or removes one application from the platform's Doze whitelist.
 *
 * <p>Adding exempts the application from Doze; removing lets Doze suspend it again. The package name
 * is validated before it reaches the shell, because this string is passed to a root command.
 */
internal fun setDozeWhitelisted(packageName: String, exempt: Boolean): Boolean {
    if (!DozeWhitelistParser.isValidPackageName(packageName)) {
        return false
    }
    val name = packageName.trim()
    return try {
        val result = nep.timeline.cfreezer.shared.local.RootCommandExecutor.runQuiet(
            "cmd deviceidle whitelist " + (if (exempt) "+" else "-") + name
        )
        result != null && result.isSuccess()
    } catch (_: Throwable) {
        false
    }
}
