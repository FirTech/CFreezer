package nep.timeline.cfreezer.ui.page

import android.os.Process
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.shared.util.DozeWhitelistRestorePolicy
import nep.timeline.cfreezer.shared.util.AlarmAppProtection
import nep.timeline.cfreezer.ui.custom.CustomButton
import nep.timeline.cfreezer.ui.custom.CustomInputField
import nep.timeline.cfreezer.utils.PackageUtils
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
internal fun DozeWhitelistPanel(reading: DozeWhitelistParser.Reading?, onRefresh: () -> Unit) {
    CardSectionTitle(stringResource(R.string.dashboard_doze_whitelist))
    if (reading?.available != true) {
        CardEmptyHint(stringResource(R.string.dashboard_doze_unreadable))
        return
    }

    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val networkKeys = GlobalVars.applicationSettings?.netReceiveApps?.toList()
    val networkPackages = remember(networkKeys) { DozeWhitelistRestorePolicy.packagesFromKeys(networkKeys) }
    val removable = if (networkKeys == null) emptyList() else reading.bulkRemovalTargets(networkKeys)
    val retainedClocks = reading.packages.filter(AlarmAppProtection::isProtected)
    val retainedNetwork = reading.packages.filter { it in networkPackages && it !in retainedClocks }
    val managed = (removable + retainedNetwork + retainedClocks).toSet()
    val retainedSystem = reading.packages.filterNot { it in managed }
    val retainedCount = retainedNetwork.size + retainedSystem.size + retainedClocks.size

    var expanded by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var filterFocused by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var inputFocused by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun remove(targets: List<String>) {
        if (busy || targets.isEmpty()) return
        busy = true
        scope.launch {
            try {
                val removed = withContext(Dispatchers.IO) {
                    // A second read protects entries that became system or network-owned while the
                    // confirmation was on screen. Only the displayed targets can be removed.
                    val keys = GlobalVars.applicationSettings?.netReceiveApps?.toList()
                        ?: return@withContext 0
                    val allowed = loadDozeWhitelist().bulkRemovalTargets(keys).toSet()
                    targets.count { it in allowed && setDozeWhitelisted(it, false) }
                }
                message = if (removed == targets.size) {
                    resources.getString(R.string.dashboard_doze_removed, removed)
                } else {
                    resources.getString(R.string.dashboard_doze_change_failed)
                }
                onRefresh()
            } finally {
                busy = false
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.dashboard_doze_remove_counts, removable.size, retainedCount),
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        DozeRemoveAction(
            text = stringResource(R.string.dashboard_doze_remove_all),
            enabled = !busy && removable.isNotEmpty(),
            onClick = { confirm = true },
        )
    }

    if (confirm) {
        OverlayDialog(
            title = stringResource(R.string.dashboard_doze_remove_all),
            summary = stringResource(R.string.dashboard_doze_confirm_remove, removable.size, retainedCount),
            show = true,
            onDismissRequest = { confirm = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = stringResource(android.R.string.cancel), modifier = Modifier.weight(1f),
                    onClick = { confirm = false })
                TextButton(text = stringResource(R.string.dashboard_doze_remove), modifier = Modifier.weight(1f),
                    onClick = {
                        confirm = false
                        remove(removable)
                    })
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().clickable(enabled = reading.packages.isNotEmpty()) {
            expanded = !expanded
            filter = ""
            filterFocused = false
        }.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.dashboard_doze_whitelist_details), fontSize = 14.sp)
        if (reading.packages.isNotEmpty()) {
            Text(stringResource(if (expanded) R.string.dashboard_doze_collapse else R.string.dashboard_doze_expand),
                color = colorScheme.primary, fontSize = 12.sp)
        }
    }
    if (expanded && reading.packages.isNotEmpty()) {
        val userId = remember { PackageUtils.getUserId(Process.myUid()) }
        CustomInputField(
            query = filter, onQueryChange = { filter = it }, onSearch = {},
            expanded = filterFocused, onExpandedChange = { filterFocused = it },
            label = stringResource(R.string.dashboard_doze_filter_package),
            modifier = Modifier.fillMaxWidth(),
            minimumHeight = 34.dp,
            textStyle = TextStyle(fontSize = 13.sp),
        )
        val query = filter.trim()
        if (reading.packages.none { it.contains(query, ignoreCase = true) }) {
            CardEmptyHint(stringResource(R.string.dashboard_no_match))
        }
        DozeWhitelistGroup(stringResource(R.string.dashboard_doze_removable, removable.size),
            removable, query, userId, canRemove = !busy, onRemove = { remove(listOf(it)) })
        DozeWhitelistGroup(stringResource(R.string.dashboard_doze_network_retained, retainedNetwork.size),
            retainedNetwork, query, userId)
        DozeWhitelistGroup(stringResource(R.string.dashboard_doze_clock_retained, retainedClocks.size),
            retainedClocks, query, userId)
        DozeWhitelistGroup(stringResource(R.string.dashboard_doze_system_retained, retainedSystem.size),
            retainedSystem, query, userId)
    }
    val addControlHeight = maxOf(34.dp, with(LocalDensity.current) { 20.sp.toDp() } + 6.dp)
    val canAdd = !busy && input.isNotBlank()
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CustomInputField(
            query = input, onQueryChange = { input = it }, onSearch = {},
            expanded = inputFocused, onExpandedChange = { inputFocused = it },
            label = stringResource(R.string.dashboard_doze_add_hint),
            modifier = Modifier.weight(1f),
            minimumHeight = addControlHeight,
            textStyle = TextStyle(fontSize = 14.sp),
        )
        CustomButton(
            modifier = Modifier.height(addControlHeight),
            enabled = canAdd,
            minHeight = addControlHeight,
            insideMargin = PaddingValues(horizontal = 16.dp),
            colors = if (canAdd) colorScheme.secondaryVariant else colorScheme.disabledSecondaryVariant,
            onClick = {
                val candidate = input.trim()
                if (!DozeWhitelistParser.isValidPackageName(candidate)) {
                    message = resources.getString(R.string.dashboard_doze_invalid_package)
                } else {
                    busy = true
                    scope.launch {
                        try {
                            val added = withContext(Dispatchers.IO) { setDozeWhitelisted(candidate, true) }
                            if (added) {
                                input = ""
                                message = null
                                onRefresh()
                            } else {
                                message = resources.getString(R.string.dashboard_doze_change_failed)
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        ) {
            Text(
                stringResource(R.string.dashboard_doze_add),
                fontSize = 16.sp,
                color = if (canAdd) colorScheme.onSecondaryVariant else colorScheme.disabledOnSecondaryVariant,
            )
        }
    }
    message?.let { CardEmptyHint(it) }
}

@Composable
private fun DozeWhitelistGroup(
    title: String,
    packages: List<String>,
    query: String,
    userId: Int,
    canRemove: Boolean = false,
    onRemove: ((String) -> Unit)? = null,
) {
    val filtered = packages.filter { it.contains(query, ignoreCase = true) }
    if (filtered.isEmpty()) return
    Text(title, fontSize = 13.sp, color = colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(top = 8.dp, bottom = 3.dp))
    filtered.forEach { packageName ->
        key(packageName, userId) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppIdentityRow(
                    packageKey = "$packageName#$userId",
                    value = null,
                    modifier = Modifier.weight(1f),
                )
                if (onRemove != null) {
                    DozeRemoveAction(
                        text = stringResource(R.string.dashboard_doze_remove),
                        enabled = canRemove,
                        onClick = { onRemove(packageName) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DozeRemoveAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = if (enabled) colorScheme.primary else colorScheme.disabledOnSecondaryVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}
