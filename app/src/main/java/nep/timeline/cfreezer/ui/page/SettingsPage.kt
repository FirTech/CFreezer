@file:OptIn(ExperimentalScrollBarApi::class)
package nep.timeline.cfreezer.ui.page

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController
import nep.timeline.cfreezer.shared.local.AdvancedRuntimePolicy
import nep.timeline.cfreezer.shared.local.CFreezerModeProbe
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.configs.checkers.NetworkSpeedThreshold
import nep.timeline.cfreezer.hook.backend.FreezeBackendType
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot
import nep.timeline.cfreezer.shared.util.MemoryCompactionPolicy
import nep.timeline.cfreezer.shared.util.MemoryMaintenanceSnapshot
import nep.timeline.cfreezer.ui.app.AppState
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalMainBackdrop
import nep.timeline.cfreezer.ui.app.LocalAppState
import nep.timeline.cfreezer.ui.app.LocalUpdateAppState
import nep.timeline.cfreezer.ui.app.ThemeModePolicy
import nep.timeline.cfreezer.ui.backgroundOomAdjForIndex
import nep.timeline.cfreezer.ui.backgroundOomAdjLabels
import nep.timeline.cfreezer.ui.backgroundOomAdjSelectedIndex
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.BackupUtils
import nep.timeline.cfreezer.ui.utils.BlurredBar
import nep.timeline.cfreezer.ui.utils.WindowUtils
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRenderEffectSupported
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.min

private const val RuntimeModeNormal = 0

@Composable
private fun rememberEventBackendSnapshot(enabled: Boolean): String? {
    val resolver = AppContext.context.contentResolver
    val key = EventBackendSnapshot.SETTINGS_KEY
    var snapshot by remember { mutableStateOf(Settings.Global.getString(resolver, key)) }
    DisposableEffect(resolver, enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                snapshot = Settings.Global.getString(resolver, key)
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        snapshot = Settings.Global.getString(resolver, key)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return snapshot
}

private const val RuntimeModeLite = 1
private const val RuntimeModePro = 2
private const val RuntimeModeAutomatic = 3

private fun currentRuntimeMode(
    fullyAutomatic: Boolean,
    liteMode: Boolean,
    proMode: Boolean
): Int = when {
    fullyAutomatic -> RuntimeModeAutomatic
    proMode && !liteMode -> RuntimeModePro
    liteMode -> RuntimeModeLite
    else -> RuntimeModeNormal
}

@Composable
private fun eventBackendLabel(backend: FreezeBackendType): String = when (backend) {
    FreezeBackendType.REKERNEL_KERNEL -> stringResource(R.string.event_backend_rekernel)
    FreezeBackendType.REKERNEL_EBPF -> stringResource(R.string.event_backend_ebpf)
    FreezeBackendType.MILLET -> stringResource(R.string.event_backend_millet)
    FreezeBackendType.HANS -> stringResource(R.string.event_backend_hans)
    FreezeBackendType.VIVO -> stringResource(R.string.event_backend_vivo)
    FreezeBackendType.NKBINDER -> stringResource(R.string.event_backend_nkbinder)
    else -> stringResource(R.string.event_backend_disabled)
}

@Composable
fun SettingsPage(
    active: Boolean,
    padding: PaddingValues,
    scrollEndHaptic: Boolean
) {
    val isWideScreen = LocalIsWideScreen.current
    val backdrop = LocalMainBackdrop.current
    val blurActive = backdrop != null
    val barColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surface
    val topAppBarScrollBehavior = MiuixScrollBehavior()

    Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive, topAppBarScrollBehavior) {
                AdaptiveTopAppBar(
                    title = stringResource(R.string.settings),
                    isWideScreen = isWideScreen,
                    scrollBehavior = topAppBarScrollBehavior,
                    color = barColor
                )
            }
        },
    ) { innerPadding ->
        SettingsContent(
            active = active,
            padding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            topAppBarScrollBehavior = topAppBarScrollBehavior,
            backdrop = backdrop,
            scrollEndHaptic = scrollEndHaptic
        )
    }
}

@Composable
private fun SettingsContent(
    active: Boolean,
    padding: PaddingValues,
    topAppBarScrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
    scrollEndHaptic: Boolean
) {
    val isWideScreen = LocalIsWideScreen.current
    val updateAppState = LocalUpdateAppState.current
    val lazyListState = rememberLazyListState()
    // One switch drives every hint on this page: the per-item summaries below are all gated on it.
    var hintsVisible by remember { mutableStateOf(GlobalVars.globalSettings.showSettingHints) }
    //val imageUri = BackgroundManager.currentUri

    val contentPadding = pageContentPadding(padding, padding, isWideScreen)
    Box {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier.pageScrollModifiers(
                scrollEndHaptic,
                true,
                topAppBarScrollBehavior,
            ),
            contentPadding = contentPadding
        ) {
            if (active) {
                item(key = "settingsUi") {
                    SmallTitle(text = stringResource(R.string.settings))
                    Card(
                        modifier = Modifier.padding(12.dp)
                    ) {
                        val cirnoCoreControlsEnabled =
                            SettingsFeatureGate.areCirnoCoreControlsEnabled(active)
                        val cirnoConfirmedRuntimeControlsEnabled = cirnoCoreControlsEnabled
                        val freezerUiOnlyControlsEnabled = cirnoCoreControlsEnabled
                        val cirnoOomControlEnabled =
                            SettingsFeatureGate.isOomControlEnabled(active)
                        val cirnoExplicitIntentUnfreezeControlEnabled =
                            SettingsFeatureGate.isExplicitIntentControlEnabled()
                        val fullyAutomatic =
                            remember { mutableStateOf(GlobalVars.globalSettings.fullyAutomatic) }
                        val liteMode =
                            remember { mutableStateOf(GlobalVars.globalSettings.liteMode) }
                        val proMode =
                            remember { mutableStateOf(GlobalVars.globalSettings.proMode) }
                        val runtimeMode =
                            remember {
                                mutableIntStateOf(
                                    currentRuntimeMode(
                                        GlobalVars.globalSettings.fullyAutomatic,
                                        GlobalVars.globalSettings.liteMode,
                                        GlobalVars.globalSettings.proMode
                                    )
                                )
                            }
                        val isProMode = proMode.value && !liteMode.value && !fullyAutomatic.value

                        Column {
                            val v1Available = remember {
                                CFreezerModeProbe.isV1Available(android.os.Process.myUid())
                            }
                            val freezeMethod =
                                remember {
                                    mutableIntStateOf(
                                        AdvancedRuntimePolicy.migrateFreezeMethod(
                                            GlobalVars.globalSettings.freezeMethod,
                                            GlobalVars.globalSettings.freezeMethodSchemaVersion
                                        )
                                    )
                                }
                            // A V1 selection left over from a device that had the interface (or from a
                            // ROM update that removed it) freezes nothing here; coerce it once so the
                            // page never shows a mode that cannot work.
                            LaunchedEffect(v1Available) {
                                val migrated = AdvancedRuntimePolicy.migrateUnsupportedFreezeMethod(
                                    freezeMethod.intValue,
                                    v1Available
                                )
                                if (migrated != freezeMethod.intValue) {
                                    freezeMethod.intValue = migrated
                                    GlobalVars.globalSettings.freezeMethod = migrated
                                    GlobalVars.globalSettings.freezeMethodSchemaVersion =
                                        AdvancedRuntimePolicy.FREEZE_METHOD_SCHEMA_FREEZER_UI
                                    ConfigManager.saveConfigAsync("runtime-settings") {
                                        AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                    }
                                }
                            }
                            val selectFreezeMethod: (Int) -> Unit = { selection ->
                                if (selection == 2 && !v1Available) {
                                    AppContext.showToast(R.string.freeze_method_unavailable)
                                } else {
                                    freezeMethod.intValue = AdvancedRuntimePolicy.uiSelectionToFreezeMethod(selection)
                                    GlobalVars.globalSettings.freezeMethod = freezeMethod.intValue
                                    GlobalVars.globalSettings.freezeMethodSchemaVersion =
                                        AdvancedRuntimePolicy.FREEZE_METHOD_SCHEMA_FREEZER_UI
                                    ConfigManager.saveConfigAsync("runtime-settings") {
                                        AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                    }
                                }
                            }
                            val selection = AdvancedRuntimePolicy.freezeMethodToUiSelection(
                                freezeMethod.intValue
                            )
                            OverlayDropdownPreference(
                                title = stringResource(R.string.freeze_method),
                                items = listOf(
                                    stringResource(R.string.freeze_method_multi),
                                    stringResource(R.string.freeze_method_v2),
                                    // The library's dropdown takes plain strings, so an unavailable entry
                                    // cannot be greyed per item. It is marked in the label instead and
                                    // refuses selection; the row summary says why.
                                    if (v1Available) {
                                        stringResource(R.string.freeze_method_v1)
                                    } else {
                                        stringResource(R.string.freeze_method_v1_unavailable)
                                    },
                                    stringResource(R.string.freeze_method_sigstop)
                                ),
                                // The "unsupported" note describes the V1 entry, not the selected
                                // method: showing it whenever V1 was unavailable made a device that
                                // freezes fine with V2 report "本机不支持" on the whole row.
                                summary = if (hintsVisible) when {
                                    !v1Available
                                            && freezeMethod.intValue == AdvancedRuntimePolicy.FREEZE_METHOD_V1 ->
                                        stringResource(R.string.freeze_method_unavailable)
                                    else -> "选择核心实际使用的冻结方式"
                                } else null,
                                selectedIndex = selection,
                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                onSelectedIndexChange = { selectFreezeMethod(it) }
                            )

                            var blockBackgroundAutostart by
                                remember { mutableStateOf(GlobalVars.globalSettings.blockBackgroundAutostart) }
                            SwitchPreference(
                                title = stringResource(R.string.block_background_autostart),
                                summary = if (hintsVisible) stringResource(R.string.block_background_autostart_desc) else null,
                                checked = blockBackgroundAutostart,
                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                onCheckedChange = {
                                    blockBackgroundAutostart = it
                                    GlobalVars.globalSettings.blockBackgroundAutostart = it
                                    ConfigManager.saveConfigAsync()
                                }
                            )

                            var pushBroadcastUnfreeze by
                                remember { mutableStateOf(GlobalVars.globalSettings.pushBroadcastUnfreeze) }
                            SwitchPreference(
                                title = stringResource(R.string.global_push_broadcast_unfreeze),
                                summary = if (hintsVisible) stringResource(R.string.global_push_broadcast_unfreeze_summary) else null,
                                checked = pushBroadcastUnfreeze,
                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                onCheckedChange = {
                                    pushBroadcastUnfreeze = it
                                    GlobalVars.globalSettings.pushBroadcastUnfreeze = it
                                    ConfigManager.saveConfigAsync()
                                }
                            )

                            AnimatedVisibility(
                                label = "Prefer",
                                visible = AdvancedRuntimePolicy.isV2FreezeMethod(freezeMethod.intValue),
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                val preferV2Mode =
                                    remember {
                                        mutableIntStateOf(
                                            AdvancedRuntimePolicy.normalizePreferV2Mode(GlobalVars.globalSettings.preferV2Mode)
                                        )
                                    }
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.prefer_v2_mode),
                                    items = listOf(
                                        stringResource(R.string.prefer_v2_process),
                                        stringResource(R.string.prefer_v2_uid)
                                    ),
                                    summary = if (hintsVisible) stringResource(R.string.prefer_v2_mode_desc) else null,
                                    selectedIndex = preferV2Mode.intValue,
                                    enabled = cirnoConfirmedRuntimeControlsEnabled,
                                    onSelectedIndexChange = {
                                        val mode = AdvancedRuntimePolicy.normalizePreferV2Mode(it)
                                        preferV2Mode.intValue = mode
                                        GlobalVars.globalSettings.preferV2Mode = mode
                                        GlobalVars.globalSettings.freezeMethod =
                                            AdvancedRuntimePolicy.normalizeFreezeMethod(GlobalVars.globalSettings.freezeMethod)
                                        GlobalVars.globalSettings.freezeMethodSchemaVersion =
                                            AdvancedRuntimePolicy.FREEZE_METHOD_SCHEMA_FREEZER_UI
                                        ConfigManager.saveConfigAsync()
                                        WindowUtils.showToast(R.string.config_set_after_reboot)
                                    }
                                )
                            }
                        }

                        //val isDebugMode = SettingsConfigChecker.isDebugMode()

                        AnimatedVisibility(
                            visible = !fullyAutomatic.value,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                if (isProMode) {
                                    val bootFreeze =
                                        remember { mutableStateOf(GlobalVars.globalSettings.bootFreeze) }
                                    SwitchPreference(
                                        title = stringResource(R.string.boot_freeze),
                                        summary = if (hintsVisible) stringResource(R.string.boot_freeze_desc) else null,
                                        checked = bootFreeze.value,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onCheckedChange = {
                                            bootFreeze.value = it
                                            GlobalVars.globalSettings.bootFreeze = it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )

                                    // Global network detection. While off, the detector does no work;
                                    // the threshold row only appears once the switch is on, matching
                                    // how the other delayed controls reveal their detail.
                                    val networkSpeedCheck =
                                        remember { mutableStateOf(GlobalVars.globalSettings.networkSpeedCheck) }
                                    SwitchPreference(
                                        title = stringResource(R.string.network_speed_check),
                                        summary = if (hintsVisible) stringResource(R.string.network_speed_check_desc) else null,
                                        checked = networkSpeedCheck.value,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onCheckedChange = {
                                            networkSpeedCheck.value = it
                                            GlobalVars.globalSettings.networkSpeedCheck = it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )

                                    AnimatedVisibility(
                                        visible = networkSpeedCheck.value,
                                        enter = fadeIn() + expandVertically(),
                                        exit = fadeOut() + shrinkVertically()
                                    ) {
                                        val networkSpeedThreshold = remember {
                                            mutableIntStateOf(
                                                NetworkSpeedThreshold.normalize(
                                                    GlobalVars.globalSettings.networkSpeedThreshold
                                                )
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = stringResource(R.string.network_speed_threshold) + " | " +
                                                    NetworkSpeedThreshold.format(networkSpeedThreshold.intValue),
                                                modifier = Modifier.padding(17.dp)
                                            )
                                            Slider(
                                                value = networkSpeedThreshold.intValue.toFloat(),
                                                onValueChange = { newValue ->
                                                    networkSpeedThreshold.intValue = newValue.toInt()
                                                },
                                                onValueChangeFinished = {
                                                    GlobalVars.globalSettings.networkSpeedThreshold =
                                                        NetworkSpeedThreshold.normalize(
                                                            networkSpeedThreshold.intValue
                                                        )
                                                    ConfigManager.saveConfigAsync()
                                                },
                                                valueRange = NetworkSpeedThreshold.MIN.toFloat()..
                                                    NetworkSpeedThreshold.MAX.toFloat(),
                                                steps = 0,
                                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                                modifier = Modifier
                                                    .padding(horizontal = 12.dp)
                                                    .padding(bottom = 12.dp)
                                            )
                                        }
                                    }

                                }
                            }
                        }

                        val eventBackendOptions = listOf(
                            FreezeBackendType.AUTO,
                            FreezeBackendType.REKERNEL_KERNEL,
                            FreezeBackendType.REKERNEL_EBPF,
                            FreezeBackendType.MILLET,
                            FreezeBackendType.HANS,
                            FreezeBackendType.VIVO,
                            FreezeBackendType.NKBINDER
                        )
                        val eventBackendSnapshot = rememberEventBackendSnapshot(isProMode)
                        val eventBackendAvailability = remember(eventBackendSnapshot) {
                            EventBackendSnapshot.decode(eventBackendSnapshot)
                        }
                        val selectedEventBackend = remember {
                            mutableIntStateOf(
                                AdvancedRuntimePolicy.normalizeAdvancedFreezeBackend(
                                    GlobalVars.globalSettings.advancedFreezeBackend
                                ).persistedValue()
                            )
                        }
                        val selectedEventBackendIndex = eventBackendOptions.indexOfFirst {
                            it.persistedValue() == selectedEventBackend.intValue
                        }.coerceAtLeast(0)
                        AnimatedVisibility(
                            label = "EventBackend",
                            visible = isProMode,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            // AnimatedVisibility lays its content out as a single child: emitting two
                            // rows directly made them draw on top of each other (the netlink picker
                            // only became visible once ReKernel was finally detected).
                            Column {
                            OverlayDropdownPreference(
                                title = stringResource(R.string.event_backend),
                                summary = if (hintsVisible) stringResource(R.string.event_backend_desc) else null,
                                items = eventBackendOptions.map { backend ->
                                    eventBackendLabel(backend) + if (backend != FreezeBackendType.AUTO
                                        && eventBackendAvailability[backend.persistedValue()] != true) {
                                        stringResource(R.string.event_backend_unavailable_suffix)
                                    } else {
                                        ""
                                    }
                                },
                                selectedIndex = selectedEventBackendIndex,
                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                onSelectedIndexChange = { index ->
                                    val backend = eventBackendOptions[index]
                                    if (backend != FreezeBackendType.AUTO
                                        && eventBackendAvailability[backend.persistedValue()] != true) {
                                        WindowUtils.showToast(R.string.event_backend_unavailable)
                                        return@OverlayDropdownPreference
                                    }
                                    selectedEventBackend.intValue = backend.persistedValue()
                                    GlobalVars.globalSettings.advancedFreezeBackend = backend.persistedValue()
                                    ConfigManager.saveConfigAsync()
                                    WindowUtils.showToast(R.string.config_set_after_reboot)
                                }
                            )
                            // Unit numbers belong to the legacy transport only; ReKernel-X is reached
                            // through generic netlink and takes no unit, so the picker would be a
                            // setting that changes nothing.
                            if (selectedEventBackend.intValue == FreezeBackendType.REKERNEL_KERNEL.persistedValue()
                                && eventBackendAvailability[FreezeBackendType.REKERNEL_KERNEL.persistedValue()] == true
                                && java.io.File("/proc/rekernel").exists()
                            ) {
                                val netlinkUnit = remember {
                                    mutableIntStateOf(
                                        if (GlobalVars.globalSettings.netlinkUnit in 22..26)
                                            GlobalVars.globalSettings.netlinkUnit - 21
                                        else 0
                                    )
                                }
                                OverlayDropdownPreference(
                                    title = "ReKernel Netlink 单元",
                                    summary = if (hintsVisible) "选择 ReKernel 后端时使用；自动会探测可用单元。" else null,
                                    items = listOf("自动", "22", "23", "24", "25", "26"),
                                    selectedIndex = netlinkUnit.intValue,
                                    enabled = cirnoConfirmedRuntimeControlsEnabled,
                                    onSelectedIndexChange = {
                                        netlinkUnit.intValue = it
                                        GlobalVars.globalSettings.netlinkUnit = if (it == 0) 0 else it + 21
                                        ConfigManager.saveConfigAsync()
                                        WindowUtils.showToast(R.string.config_set_after_reboot)
                                    }
                                )
                            }
                            }
                        }

                        AnimatedVisibility(
                            visible = !fullyAutomatic.value,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                val binderFreeze =
                                    remember { mutableStateOf(GlobalVars.globalSettings.binderFreeze) }
                                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                                    AnimatedVisibility(
                                        label = "BinderFreeze",
                                        visible = !liteMode.value,
                                    ) {
                                        SwitchPreference(
                                            title = stringResource(R.string.binder_freeze),
                                            summary = if (hintsVisible) stringResource(R.string.feature_warning) else null,
                                            checked = binderFreeze.value,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            onCheckedChange = {
                                                binderFreeze.value = it
                                                GlobalVars.globalSettings.binderFreeze = it
                                                ConfigManager.saveConfigAsync()
                                                WindowUtils.showToast(R.string.config_set_after_reboot)
                                            }
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    label = "Lite",
                                    visible = !liteMode.value,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column {
                                        val ignoreXposedModule =
                                            remember { mutableStateOf(GlobalVars.globalSettings.ignoreXposedModule) }
                                        SwitchPreference(
                                            title = stringResource(R.string.ignore_xposed_module),
                                            summary = if (hintsVisible) stringResource(R.string.ignore_xposed_module_desc) else null,
                                            checked = ignoreXposedModule.value,
                                            enabled = freezerUiOnlyControlsEnabled,
                                            onCheckedChange = {
                                                ignoreXposedModule.value = it
                                                GlobalVars.globalSettings.ignoreXposedModule = it
                                                ConfigManager.saveConfigAsync()
                                            }
                                        )

                                    }
                                }

                                if (isProMode) {
                                    val foregroundLastAppWhenScreenOff =
                                        remember { mutableStateOf(GlobalVars.globalSettings.foregroundLastAppWhenScreenOff) }
                                        SwitchPreference(
                                            title = stringResource(R.string.foreground_last_app_when_screen_off),
                                            summary = if (hintsVisible) "关屏时把最后可见的应用当作前台，避免误冻" else null,
                                            checked = foregroundLastAppWhenScreenOff.value,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            onCheckedChange = {
                                                foregroundLastAppWhenScreenOff.value = it
                                                GlobalVars.globalSettings.foregroundLastAppWhenScreenOff =
                                                it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )

                                    val backgroundIntent =
                                        remember { mutableStateOf(GlobalVars.globalSettings.backgroundIntent) }
                                        SwitchPreference(
                                            title = stringResource(R.string.background_intent),
                                            summary = if (hintsVisible) "让后台 Intent 也触发一次临时解冻" else null,
                                            checked = backgroundIntent.value,
                                            enabled = cirnoExplicitIntentUnfreezeControlEnabled,
                                            onCheckedChange = {
                                                backgroundIntent.value = it
                                                GlobalVars.globalSettings.backgroundIntent = it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )
                                }

                                if (isProMode) {
                                    val getProviderProcessingMode =
                                        remember { mutableIntStateOf(GlobalVars.globalSettings.getProviderProcessingMode) }
                                    OverlayDropdownPreference(
                                        title = stringResource(R.string.get_provider_process_mode),
                                        summary = if (hintsVisible) "读取他人数据时解冻提供方进程的方式" else null,
                                        items = listOf(
                                            stringResource(R.string.get_provider_process_mode_ignore),
                                            stringResource(R.string.get_provider_process_mode_block),
                                            stringResource(R.string.get_provider_process_mode_unfreeze),
                                            stringResource(R.string.get_provider_process_mode_only_block_documents),
                                            stringResource(R.string.get_provider_process_mode_only_unfreeze_documents)
                                        ),
                                        selectedIndex = getProviderProcessingMode.intValue,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onSelectedIndexChange = {
                                            getProviderProcessingMode.intValue = it
                                            GlobalVars.globalSettings.getProviderProcessingMode = it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )
                                } else {
                                    val allowNonHighAccuracyLocation =
                                        remember { mutableStateOf(GlobalVars.globalSettings.allowNonHighAccuracyLocation) }
                                    SwitchPreference(
                                        title = stringResource(R.string.allow_non_high_accuracy_location),
                                        summary = if (hintsVisible) stringResource(R.string.allow_non_high_accuracy_location_desc) else null,
                                        checked = allowNonHighAccuracyLocation.value,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onCheckedChange = {
                                            allowNonHighAccuracyLocation.value = it
                                            GlobalVars.globalSettings.allowNonHighAccuracyLocation =
                                                it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )
                                }

                                if (isProMode || GlobalVars.globalSettings.batteryOptIgnoreProMode) {
                                    val batteryOptControlMode =
                                        remember { mutableIntStateOf(GlobalVars.globalSettings.batteryOptControlMode) }
                                    OverlayDropdownPreference(
                                        title = stringResource(R.string.battery_opt),
                                        summary = if (hintsVisible) when (batteryOptControlMode.intValue) {
                                            1 -> "管理所选应用的待机状态和电池白名单"
                                            2 -> "限制所选应用的待机分组与后台运行，跳过应用白名单和网络解冻名单"
                                            3 -> stringResource(R.string.battery_opt_all_whitelist_summary)
                                            else -> "由系统管理应用待机"
                                        } else null,
                                        items = listOf(
                                            stringResource(R.string.battery_opt_disable),
                                            stringResource(R.string.battery_opt_auto),
                                            stringResource(R.string.battery_opt_full),
                                            stringResource(R.string.battery_opt_all_whitelist)
                                        ),
                                        selectedIndex = batteryOptControlMode.intValue,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onSelectedIndexChange = {
                                            batteryOptControlMode.intValue = it
                                            GlobalVars.globalSettings.batteryOptControlMode = it
                                            ConfigManager.saveConfigAsync("runtime-settings") {
                                                AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                            }
                                            WindowUtils.showToast(R.string.config_set_after_reboot)
                                        }
                                    )
                                }

                                val memoryCompact =
                                    remember { mutableStateOf(GlobalVars.globalSettings.memoryCompact) }
                                val compactionBackend = remember {
                                    MemoryMaintenanceSnapshot.decodeCompactionBackend(
                                        Settings.Global.getString(
                                            AppContext.context.contentResolver,
                                            MemoryMaintenanceSnapshot.COMPACTION_BACKEND_KEY
                                        )
                                    )
                                }
                                val compactionAvailable =
                                    MemoryCompactionPolicy.isAvailable(compactionBackend)
                                val amsCompaction =
                                    compactionBackend == MemoryCompactionPolicy.BACKEND_AMS
                                SwitchPreference(
                                    title = stringResource(R.string.memory_compact),
                                    summary = if (!hintsVisible) null else when (compactionBackend) {
                                        MemoryCompactionPolicy.BACKEND_AMS ->
                                            stringResource(R.string.memory_compact_ams_summary)
                                        MemoryCompactionPolicy.BACKEND_PROC ->
                                            stringResource(R.string.memory_compact_proc_summary)
                                        else -> stringResource(R.string.memory_compact_unavailable_summary)
                                    },
                                    checked = memoryCompact.value && compactionAvailable,
                                    enabled = cirnoConfirmedRuntimeControlsEnabled && compactionAvailable,
                                    onCheckedChange = {
                                        memoryCompact.value = it
                                        GlobalVars.globalSettings.memoryCompact = it
                                        if (it && amsCompaction) {
                                            GlobalVars.globalSettings.compactMode =
                                                MemoryCompactionPolicy.MODE_FULL
                                        } else if (it && GlobalVars.globalSettings.compactMode == 0) {
                                            GlobalVars.globalSettings.compactMode =
                                                AdvancedRuntimePolicy.normalizeEnabledCompactMode(0)
                                        }
                                        ConfigManager.saveConfigAsync("runtime-settings") {
                                            AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                        }
                                    }
                                )

                                AnimatedVisibility(
                                    label = "CompactPolicy",
                                    visible = memoryCompact.value && compactionAvailable,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column {
                                        if (amsCompaction) {
                                            if (hintsVisible) {
                                                Text(
                                                    text = stringResource(R.string.compact_mode_ams_only),
                                                    modifier = Modifier.padding(17.dp)
                                                )
                                            }
                                        } else {
                                            val compactMode =
                                                remember { mutableIntStateOf(GlobalVars.globalSettings.compactMode) }
                                            OverlayDropdownPreference(
                                                title = stringResource(R.string.compact_mode),
                                                summary = if (hintsVisible) "内存压缩使用的后端或触发方式" else null,
                                                items = listOf(
                                                    stringResource(R.string.compact_disable),
                                                    stringResource(R.string.compact_anon),
                                                    stringResource(R.string.compact_file),
                                                    stringResource(R.string.compact_full)
                                                ),
                                                selectedIndex = compactMode.intValue.coerceIn(0, 3),
                                                enabled = cirnoConfirmedRuntimeControlsEnabled,
                                                onSelectedIndexChange = {
                                                    compactMode.intValue = it
                                                    GlobalVars.globalSettings.compactMode = it
                                                    ConfigManager.saveConfigAsync("runtime-settings") {
                                                        AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                                    }
                                                }
                                            )
                                        }

                                        val compactDelay =
                                            remember { mutableIntStateOf(GlobalVars.globalSettings.compactDelay) }

                                        Text(
                                            text = stringResource(R.string.compact_delay) + " | " + compactDelay.intValue + "s",
                                            modifier = Modifier.padding(17.dp)
                                        )

                                        Slider(
                                            value = compactDelay.intValue.toFloat(),
                                            onValueChange = { newProgress ->
                                                compactDelay.intValue = newProgress.toInt()
                                            },
                                            onValueChangeFinished = {
                                                GlobalVars.globalSettings.compactDelay = compactDelay.intValue
                                                ConfigManager.saveConfigAsync()
                                            },
                                            valueRange = 0f..30f,
                                            steps = 0,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            modifier = Modifier
                                                .padding(horizontal = 12.dp)
                                                .padding(bottom = 12.dp)
                                        )

                                        val compactThrottle =
                                            remember { mutableIntStateOf(GlobalVars.globalSettings.compactThrottle) }
                                        Text(
                                            text = stringResource(R.string.compact_throttle) + " | " +
                                                compactThrottle.intValue + "s",
                                            modifier = Modifier.padding(17.dp)
                                        )
                                        Slider(
                                            value = compactThrottle.intValue.coerceIn(10, 300).toFloat(),
                                            onValueChange = { newProgress ->
                                                compactThrottle.intValue = newProgress.toInt()
                                            },
                                            onValueChangeFinished = {
                                                GlobalVars.globalSettings.compactThrottle =
                                                    compactThrottle.intValue.coerceIn(10, 300)
                                                ConfigManager.saveConfigAsync()
                                            },
                                            valueRange = 10f..300f,
                                            steps = 28,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            modifier = Modifier
                                                .padding(horizontal = 12.dp)
                                                .padding(bottom = 12.dp)
                                        )
                                    }
                                }

                                if (isProMode) {
                                    val preFreezeMemoryTrim = remember {
                                        mutableStateOf(GlobalVars.globalSettings.preFreezeMemoryTrim)
                                    }
                                    SwitchPreference(
                                        title = stringResource(R.string.pre_freeze_memory_trim),
                                        summary = if (hintsVisible) stringResource(R.string.pre_freeze_memory_trim_desc) else null,
                                        checked = preFreezeMemoryTrim.value,
                                        enabled = cirnoConfirmedRuntimeControlsEnabled,
                                        onCheckedChange = {
                                            preFreezeMemoryTrim.value = it
                                            GlobalVars.globalSettings.preFreezeMemoryTrim = it
                                            ConfigManager.saveConfigAsync()
                                        }
                                    )
                                }

                                AnimatedVisibility(
                                    label = "Compatible",
                                    visible = !liteMode.value,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column {
                                        val useDoze =
                                            remember { mutableStateOf(GlobalVars.globalSettings.useDoze) }
                                        SwitchPreference(
                                            title = stringResource(R.string.use_doze),
                                            summary = if (hintsVisible) "由本模块接管系统 Doze，打盹更积极" else null,
                                            checked = useDoze.value,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            onCheckedChange = {
                                                useDoze.value = it
                                                GlobalVars.globalSettings.useDoze = it
                                                ConfigManager.saveConfigAsync("runtime-settings") {
                                                    AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                                }
                                            }
                                        )
                                    }
                                }

                                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                                    if (isProMode) {
                                        val globalOomAdj =
                                            remember { mutableIntStateOf(GlobalVars.globalSettings.globalBackgroundOomAdj) }
                                        OverlayDropdownPreference(
                                            title = stringResource(R.string.global_background_oom_level),
                                            summary = if (hintsVisible) "统一设置解冻后回到后台的 OOM 等级" else null,
                                            items = backgroundOomAdjLabels(),
                                            selectedIndex = backgroundOomAdjSelectedIndex(globalOomAdj.intValue),
                                            enabled = cirnoOomControlEnabled,
                                            onSelectedIndexChange = { index ->
                                                backgroundOomAdjForIndex(index)?.let { selectedAdj ->
                                                    globalOomAdj.intValue = selectedAdj
                                                    GlobalVars.globalSettings.globalBackgroundOomAdj = selectedAdj
                                                    ConfigManager.saveConfigAsync()
                                                }
                                            }
                                        )
                                    }
                                }

                                val memoryManagement =
                                    remember { mutableStateOf(GlobalVars.globalSettings.memoryManagement) }
                                SwitchPreference(
                                    title = stringResource(R.string.memory_management),
                                    summary = if (hintsVisible) "定期回收缓存并压缩内存，降低占用" else null,
                                    checked = memoryManagement.value,
                                    enabled = cirnoConfirmedRuntimeControlsEnabled,
                                    onCheckedChange = {
                                        memoryManagement.value = it
                                        GlobalVars.globalSettings.memoryManagement = it
                                        ConfigManager.saveConfigAsync("runtime-settings") {
                                            AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                        }
                                    }
                                )

                                AnimatedVisibility(
                                    label = "Threshold",
                                    visible = memoryManagement.value,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column {
                                        val memoryThreshold =
                                            remember { mutableIntStateOf(GlobalVars.globalSettings.memoryThreshold) }

                                        Text(
                                            text = stringResource(R.string.threshold) + " | " + memoryThreshold.intValue + "%",
                                            modifier = Modifier.padding(17.dp)
                                        )

                                        Slider(
                                            value = memoryThreshold.intValue.toFloat(),
                                            onValueChange = { newProgress ->
                                                memoryThreshold.intValue = newProgress.toInt()
                                            },
                                            onValueChangeFinished = {
                                                GlobalVars.globalSettings.memoryThreshold =
                                                    memoryThreshold.intValue
                                                ConfigManager.saveConfigAsync()
                                            },
                                            valueRange = 0f..100f,
                                            steps = 0,
                                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                                            modifier = Modifier
                                                .padding(horizontal = 12.dp)
                                                .padding(bottom = 12.dp)
                                        )
                                    }
                                }

                            }
                        }

                        OverlayDropdownPreference(
                            title = stringResource(R.string.runtime_mode),
                            summary = if (hintsVisible) "专业模式开放全部选项，简洁模式只留常用项" else null,
                            items = listOf(
                                stringResource(R.string.runtime_mode_normal),
                                stringResource(R.string.lite_mode),
                                stringResource(R.string.pro_mode),
                                stringResource(R.string.fully_automatic)
                            ),
                            selectedIndex = runtimeMode.intValue,
                            enabled = freezerUiOnlyControlsEnabled,
                            onSelectedIndexChange = {
                                val nextMode = it.coerceIn(RuntimeModeNormal, RuntimeModeAutomatic)
                                val nextFullyAutomatic = nextMode == RuntimeModeAutomatic
                                val nextLiteMode = nextMode == RuntimeModeLite
                                val nextProMode = nextMode == RuntimeModePro
                                val wasProMode = GlobalVars.globalSettings.proMode

                                runtimeMode.intValue = nextMode
                                fullyAutomatic.value = nextFullyAutomatic
                                liteMode.value = nextLiteMode
                                proMode.value = nextProMode

                                GlobalVars.globalSettings.fullyAutomatic = nextFullyAutomatic
                                GlobalVars.globalSettings.liteMode = nextLiteMode
                                GlobalVars.globalSettings.proMode = nextProMode
                                ConfigManager.saveConfigAsync("runtime-settings") {
                                    AdvancedRuntimeController.onSettingsChanged(AppContext.context)
                                }
                                if (wasProMode && !nextProMode)
                                    AppContext.playSmile()
                            }
                        )

                        val logPrintMode =
                            remember { mutableIntStateOf(GlobalVars.globalSettings.logPrintMode) }
                        OverlayDropdownPreference(
                            title = stringResource(R.string.log_print),
                            summary = if (hintsVisible) "日志写入文件、框架，或关闭" else null,
                            items = listOf(
                                stringResource(R.string.log_xposed),
                                stringResource(R.string.log_file),
                                stringResource(R.string.log_close)
                            ),
                            selectedIndex = logPrintMode.intValue,
                            enabled = cirnoConfirmedRuntimeControlsEnabled,
                            onSelectedIndexChange = {
                                logPrintMode.intValue = it
                                GlobalVars.globalSettings.logPrintMode = it
                                ConfigManager.saveConfigAsync()
                            }
                        )

                        AnimatedVisibility(
                            label = "LogPrint",
                            visible = logPrintMode.intValue != 2,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                val logLevelMode =
                                    remember { mutableIntStateOf(GlobalVars.globalSettings.logLevelMode) }
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.log_level),
                                    summary = if (hintsVisible) "记录的最低级别，调试会写入大量内容" else null,
                                    items = listOf(
                                        stringResource(R.string.log_info),
                                        stringResource(R.string.log_debug)
                                    ),
                                    selectedIndex = logLevelMode.intValue,
                                    enabled = cirnoConfirmedRuntimeControlsEnabled,
                                    onSelectedIndexChange = {
                                        logLevelMode.intValue = it
                                        GlobalVars.globalSettings.logLevelMode = it
                                        ConfigManager.saveConfigAsync()
                                    }
                                )

                                val logLanguageMode =
                                    remember { mutableIntStateOf(GlobalVars.globalSettings.logLanguageMode) }
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.log_language),
                                    summary = if (hintsVisible) "日志文字使用的语言" else null,
                                    items = listOf(
                                        stringResource(R.string.log_english),
                                        stringResource(R.string.log_simplified_chinese),
                                        stringResource(R.string.log_japanese)
                                    ),
                                    selectedIndex = logLanguageMode.intValue.coerceIn(0, 2),
                                    enabled = cirnoConfirmedRuntimeControlsEnabled,
                                    onSelectedIndexChange = {
                                        logLanguageMode.intValue = it
                                        GlobalVars.globalSettings.logLanguageMode = it
                                        ConfigManager.saveConfigAsync()
                                    }
                                )
                            }
                        }
                    }
                }
                item(key = "settingsConfig") {
                    SmallTitle(text = stringResource(R.string.config))
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        SwitchPreference(
                            title = "显示说明",
                            // Gated like every other hint: leaving this one visible looked like the
                            // switch had not taken effect.
                            summary = if (hintsVisible) "在每项设置下方显示一行作用说明" else null,
                            checked = hintsVisible,
                            onCheckedChange = {
                                hintsVisible = it
                                GlobalVars.globalSettings.showSettingHints = it
                                ConfigManager.savePresentationConfigAsync()
                            }
                        )

                        ArrowPreference(
                            title = stringResource(R.string.backup_config),
                            summary = if (hintsVisible) stringResource(R.string.backup_config_desc) else null,
                            onClick = { BackupUtils.backup(BackupUtils.activity) }
                        )

                        ArrowPreference(
                            title = stringResource(R.string.restore_config),
                            summary = if (hintsVisible) stringResource(R.string.restore_config_desc) else null,
                            onClick = { BackupUtils.restore(BackupUtils.activity) }
                        )

                        ArrowPreference(
                            title = stringResource(R.string.refresh_config),
                            summary = if (hintsVisible) stringResource(R.string.refresh_config_desc) else null,
                            onClick = {
                                if (ConfigManager.refreshConfigWithBinder()) {
                                    BackupUtils.activity.recreate()
                                } else {
                                    AppContext.showToast(R.string.read_config_failed)
                                }
                            }
                        )
                    }
                }
            }
            item(key = "settingsPersonalization") {
                /*val context = LocalContext.current
            val getContent = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent(),
                onResult = { uri: Uri? ->
                    if (uri != null) {
                        val savedUri = saveImageToAppDirectory(context, uri)
                        if (savedUri != null)
                            BackgroundManager.refresh(savedUri)
                    }
                }
            )*/
                SmallTitle(text = stringResource(R.string.personalization))
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    //ArrowPreference(
                    //    title = stringResource(R.string.custom_background),
                    //    summary = stringResource(R.string.custom_background_desc),
                    //    onClick = { getContent.launch("image/*") }
                    //)

                    /*AnimatedVisibility(visible = imageUri != null) {
                    ArrowPreference(
                        title = stringResource(R.string.remove_background),
                        summary = if (hintsVisible) stringResource(R.string.remove_background_desc) else null,
                        onClick = {
                            BackgroundManager.remove()
                        }
                    )
                }*/

                    SwitchPreference(
                        title = stringResource(R.string.predictive_back),
                        summary = if (hintsVisible) stringResource(R.string.predictive_back_hint) else null,
                        checked = LocalAppState.current.enablePredictiveBack,
                        onCheckedChange = { enabled ->
                            GlobalVars.globalSettings.enablePredictiveBack = enabled
                            updateAppState { it.copy(enablePredictiveBack = enabled) }
                            ConfigManager.saveConfigAsync()
                        }
                    )

                    val navigationStyle =
                        remember {
                            mutableIntStateOf(
                                if (isRenderEffectSupported()) GlobalVars.globalSettings.navigationStyle else min(
                                    GlobalVars.globalSettings.navigationStyle,
                                    1
                                )
                            )
                        }
                    val blurUi = remember { mutableStateOf(GlobalVars.globalSettings.blurUI) }
                    val blurIntensity = remember {
                        mutableIntStateOf(GlobalVars.globalSettings.blurIntensity.coerceIn(0, 100))
                    }
                    OverlayDropdownPreference(
                        title = stringResource(R.string.navigation_style),
                        summary = if (hintsVisible) "底部导航栏的样式" else null,
                        items = if (isRenderEffectSupported()) listOf(
                            stringResource(R.string.normal),
                            stringResource(R.string.floating),
                            stringResource(R.string.apple_floating)
                        ) else listOf(
                            stringResource(R.string.normal),
                            stringResource(R.string.floating)
                        ),
                        selectedIndex = navigationStyle.intValue,
                        onSelectedIndexChange = {
                            navigationStyle.intValue = it
                            GlobalVars.globalSettings.navigationStyle = it
                            if (it != 2) {
                                blurUi.value = false
                                GlobalVars.globalSettings.blurUI = false
                            }
                            updateAppState { state ->
                                state.copy(navigationStyle = it, blur = if (it == 2) state.blur else false)
                            }
                            ConfigManager.saveConfigAsync()
                        }
                    )

                    if (isRenderEffectSupported() && navigationStyle.intValue == 2) {
                        SwitchPreference(
                            title = stringResource(R.string.blur_ui),
                            summary = if (hintsVisible) stringResource(R.string.blur_ui_desc) else null,
                            checked = blurUi.value,
                            onCheckedChange = {
                                blurUi.value = it
                                GlobalVars.globalSettings.blurUI = it
                                ConfigManager.saveConfigAsync()
                                updateAppState { state -> state.copy(blur = it) }
                            }
                        )
                        AnimatedVisibility(visible = blurUi.value) {
                            Column {
                                Text(
                                    text = stringResource(R.string.blur_intensity) + " | " + blurIntensity.intValue + "%",
                                    modifier = Modifier.padding(17.dp)
                                )
                                Slider(
                                    value = blurIntensity.intValue.toFloat(),
                                    onValueChange = { value ->
                                        val intensity = value.toInt()
                                        blurIntensity.intValue = intensity
                                        updateAppState { state -> state.copy(blurIntensity = intensity) }
                                    },
                                    onValueChangeFinished = {
                                        GlobalVars.globalSettings.blurIntensity = blurIntensity.intValue
                                        ConfigManager.saveConfigAsync()
                                    },
                                    valueRange = 0f..100f,
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
        VerticalScrollBar(
            adapter = rememberScrollBarAdapter(lazyListState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            trackPadding = contentPadding,
        )
    }
}

/*fun saveImageToAppDirectory(context: Context, imageUri: Uri): Uri? {
    try {
        val contentResolver: ContentResolver = context.contentResolver
        val inputStream: InputStream = contentResolver.openInputStream(imageUri)!!

        val file = File(context.filesDir, "background.jpg")
        if (file.exists())
            file.delete()

        val outputStream = FileOutputStream(file)
        val buffer = ByteArray(1024)
        var length: Int
        while (inputStream.read(buffer).also { length = it } != -1) {
            outputStream.write(buffer, 0, length)
        }
        inputStream.close()
        outputStream.close()

        return Uri.fromFile(file)
    } catch (e: Exception) {
        e.printStackTrace()
        return null
    }
}*/
