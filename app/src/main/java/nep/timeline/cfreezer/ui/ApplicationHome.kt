@file:OptIn(ExperimentalScrollBarApi::class)
package nep.timeline.cfreezer.ui

import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.constant.CommonConstants
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.configs.checkers.BatteryOptModeChecker
import nep.timeline.cfreezer.configs.checkers.SettingsConfigChecker
import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController
import nep.timeline.cfreezer.shared.local.AdvancedRuntimePolicy
import nep.timeline.cfreezer.hook.backend.FreezeBackendType
import nep.timeline.cfreezer.hook.backend.NetworkUnfreezeCapability
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot
import nep.timeline.cfreezer.shared.provide.FrozenBinder
import nep.timeline.cfreezer.ui.custom.BackNavigationIcon
import nep.timeline.cfreezer.ui.page.SettingsFeatureGate
import nep.timeline.cfreezer.ui.utils.AdaptiveTopAppBar
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.rememberBlurBackdrop
import nep.timeline.cfreezer.ui.utils.BlurredBar
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.utils.PackageUtils
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun ApplicationHome(appName: String, packageName: String, userId: Int, padding: PaddingValues) {
    val navigator = LocalNavigator.current
    val configUserId = userId.toString()
    val scrollBehavior = MiuixScrollBehavior()

    val isWideScreen = LocalIsWideScreen.current

    val backdrop = rememberBlurBackdrop()
    val blurActive = backdrop != null
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface

    // Same switch as the settings page: descriptions vanish together with the global hints.
    val hintsVisible = GlobalVars.globalSettings.showSettingHints

    Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive, scrollBehavior) {
                AdaptiveTopAppBar(
                    title = appName,
                    isWideScreen = isWideScreen,
                    scrollBehavior = scrollBehavior,
                    color = barColor,
                    navigationIcon = {
                        BackNavigationIcon(
                            onClick = { navigator.pop() }
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        val lazyListState = rememberLazyListState()
        val contentPadding = pageContentPadding(innerPadding, padding, isWideScreen)
        Box(
            modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier
        ) {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier.pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                ),
                contentPadding = contentPadding
            ) {
                item(key = "applicationUi") {
                    val appInfo =
                        remember(packageName, configUserId) { PackageUtils.getProcessSet(AppContext.context, packageName, configUserId) }
                            ?: return@item

                    val key = PackageUtils.toConfigKey(configUserId, packageName, true)
                    val uid = appInfo.packageInfo.applicationInfo!!.uid
                    val sharedKeys = remember(key, uid) {
                        PackageUtils.getPackagesForUidBinder(AppContext.context, uid).orEmpty()
                            .map { PackageUtils.toConfigKey(configUserId, it.substringBefore(':'), true) }
                            .toSet() + key
                    }
                    val linked = remember(key, uid) {
                        mutableStateOf(GlobalVars.applicationSettings.linkSharedUid[key]
                            ?: SettingsConfigChecker.isCompatibleMode())
                    }
                    val keys = if (linked.value) sharedKeys else setOf(key)
                    Card(
                        modifier = Modifier.padding(12.dp)
                    ) {
                        val isProMode = SettingsConfigChecker.isProMode()
                        val isFullyAutomaticMode = SettingsConfigChecker.isFullyAutomatic()
                        val isLiteMode = SettingsConfigChecker.isLiteMode()
                        val batteryOptMode = BatteryOptModeChecker.getBatteryOptMode()
                        val selectedEventBackend = AdvancedRuntimePolicy
                            .normalizeAdvancedFreezeBackend(GlobalVars.globalSettings.advancedFreezeBackend)
                        val eventBackendAvailability = remember {
                            EventBackendSnapshot.decode(
                                Settings.Global.getString(
                                    AppContext.context.contentResolver,
                                    EventBackendSnapshot.SETTINGS_KEY
                                )
                            )
                        }
                        val eventBackendEnabled = isProMode && selectedEventBackend != FreezeBackendType.AUTO
                        val cirnoWhiteOrBlackListEnabled = true
                        val cirnoOomControlEnabled = isProMode
                        val cirnoExplicitIntentUnfreezeControlEnabled =
                            SettingsFeatureGate.isExplicitIntentControlEnabled()
                        val cirnoNetworkReceiveControlEnabled = isProMode &&
                            NetworkUnfreezeCapability.isAvailable(
                                selectedEventBackend,
                                eventBackendAvailability
                            )
                        val networkReceiveSummary =
                            NetworkUnfreezeCapability.unavailableReason(
                                isProMode,
                                selectedEventBackend,
                                eventBackendAvailability
                            )
                        val batteryOptAppControlEnabled =
                            batteryOptMode == BatteryOptModeChecker.BatteryOptMode.FULL ||
                                batteryOptMode == BatteryOptModeChecker.BatteryOptMode.AUTO
                        val cirnoLocationControlEnabled = true
                        val cirnoRecordingControlEnabled = true
                        val cirnoBinderControlEnabled = eventBackendEnabled
                        val cirnoBackgroundLevelControlEnabled = true

                        val blackOrWhite =
                            remember { mutableStateOf(if (appInfo.system) appInfo.black else appInfo.white) }
                        val idle = remember(key) { mutableStateOf(appInfo.idle) }
                        val showHardProtectedDialog = remember { mutableStateOf(false) }
                        if (showHardProtectedDialog.value) {
                            OverlayDialog(
                                title = "提示",
                                summary = if (hintsVisible) "硬保护应用不支持黑名单" else null,
                                show = true,
                                onDismissRequest = { showHardProtectedDialog.value = false },
                            ) {
                                TextButton(
                                    text = stringResource(R.string.ok),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { showHardProtectedDialog.value = false },
                                )
                            }
                        }
                        if (sharedKeys.size > 1) {
                            SwitchPreference(
                                title = "同时应用到同 UID 的其他应用",
                                summary = if (hintsVisible) sharedKeys.filter { it != key }.joinToString { it.substringBefore('#') } else null,
                                checked = linked.value,
                                onCheckedChange = { enabled ->
                                    linked.value = enabled
                                    sharedKeys.forEach { GlobalVars.applicationSettings.linkSharedUid[it] = enabled }
                                    ConfigManager.saveApplicationConfigAsync()
                                }
                            )
                        }
                        SwitchPreference(
                            title = if (appInfo.system) stringResource(R.string.system_black) else stringResource(
                                R.string.user_white
                            ),
                            summary = if (hintsVisible) "白名单不冻结，黑名单强制冻结" else null,
                            checked = blackOrWhite.value,
                            enabled = cirnoWhiteOrBlackListEnabled,
                            onCheckedChange = {
                                if (it && appInfo.system && CommonConstants.isHardProtectedPackage(packageName)) {
                                    showHardProtectedDialog.value = true
                                    return@SwitchPreference
                                }
                                blackOrWhite.value = it
                                val settings = GlobalVars.applicationSettings
                                val list = if (appInfo.system) settings.blackSystemApps else settings.whiteApps
                                if (it) list.addAll(keys) else list.removeAll(keys)
                                if (it == appInfo.system) {
                                    settings.idleApps.removeAll(keys)
                                    idle.value = false
                                }
                                val freeze = it == appInfo.system
                                ConfigManager.saveApplicationConfigAsync("app-list:$uid") {
                                    AdvancedRuntimeController.onStandbyTargetsChanged()
                                    val binder = FrozenBinder.getInstance() ?: return@saveApplicationConfigAsync
                                    if (freeze) binder.freezer(packageName, userId) else binder.thaw(packageName, userId)
                                }
                            }
                        )

                        SwitchPreference(
                            title = stringResource(R.string.battery_opt),
                            summary = if (hintsVisible) "按总设置中的电池优化模式管理此应用" else null,
                            checked = idle.value,
                            enabled = batteryOptAppControlEnabled,
                            onCheckedChange = {
                                idle.value = it
                                if (it)
                                    GlobalVars.applicationSettings.idleApps.addAll(keys)
                                else
                                    GlobalVars.applicationSettings.idleApps.removeAll(keys)
                                ConfigManager.saveApplicationConfigAsync("standby-targets") {
                                    AdvancedRuntimeController.onStandbyTargetsChanged()
                                }
                            }
                        )

                        AnimatedVisibility(
                            label = "White",
                            visible = if (appInfo.system) blackOrWhite.value else !blackOrWhite.value,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column {
                                val limitFrozenWake = remember(packageName, userId) {
                                    mutableStateOf(keys.any { it in GlobalVars.applicationSettings.limitedFrozenWakeApps })
                                }
                                SwitchPreference(
                                    title = stringResource(R.string.limit_frozen_background_wakes),
                                    summary = if (hintsVisible) stringResource(R.string.limit_frozen_background_wakes_summary) else null,
                                    checked = limitFrozenWake.value,
                                    onCheckedChange = { enabled ->
                                        limitFrozenWake.value = enabled
                                        val selected = GlobalVars.applicationSettings.limitedFrozenWakeApps
                                        if (enabled) selected.addAll(keys) else selected.removeAll(keys)
                                        ConfigManager.saveApplicationConfigAsync()
                                    }
                                )
                                val pushBroadcastUnfreeze =
                                    remember { mutableStateOf(appInfo.networkSentinel) }
                                SwitchPreference(
                                    title = stringResource(R.string.network_sentinel),
                                    summary = if (hintsVisible) stringResource(R.string.network_sentinel_summary) else null,
                                    checked = pushBroadcastUnfreeze.value,
                                    onCheckedChange = {
                                        pushBroadcastUnfreeze.value = it
                                        val settings = GlobalVars.applicationSettings
                                        val defaultEnabled = GlobalVars.globalSettings.pushBroadcastUnfreeze
                                        for (appKey in keys) {
                                            nep.timeline.cfreezer.shared.util.PushBroadcastPreference.set(
                                                settings.pushBroadcastOverrides, settings.networkSentinelApps,
                                                appKey, defaultEnabled, it
                                            )
                                        }
                                        ConfigManager.saveApplicationConfigAsync()
                                    }
                                )

                                if (!isFullyAutomaticMode) {
                                    val networkProtection = remember {
                                        mutableStateOf(appInfo.socket || appInfo.networkCheck)
                                    }
                                    SwitchPreference(
                                        title = stringResource(R.string.app_background_network_protection),
                                        summary = if (hintsVisible) {
                                            stringResource(R.string.app_background_network_protection_summary)
                                        } else null,
                                        checked = networkProtection.value,
                                        onCheckedChange = { enabled ->
                                            networkProtection.value = enabled
                                            val settings = GlobalVars.applicationSettings
                                            // Both keys are accepted on read. New edits use the shared socket preference.
                                            settings.networkCheckApps.removeAll(keys)
                                            if (enabled) settings.socketApps.addAll(keys) else settings.socketApps.removeAll(keys)
                                            ConfigManager.saveApplicationConfigAsync()
                                        }
                                    )

                                    val netReceive =
                                        remember { mutableStateOf(appInfo.netReceive) }
                                    SwitchPreference(
                                        title = stringResource(R.string.netreceive_unfreeze),
                                        summary = if (hintsVisible) networkReceiveSummary.ifEmpty { "允许网络数据包唤醒后临时解冻" } else null,
                                        checked = netReceive.value,
                                        enabled = cirnoNetworkReceiveControlEnabled,
                                        onCheckedChange = {
                                            netReceive.value = it
                                            if (it)
                                                GlobalVars.applicationSettings.netReceiveApps.addAll(
                                                    keys
                                                )
                                            else
                                                GlobalVars.applicationSettings.netReceiveApps.removeAll(
                                                    keys
                                                )
                                            ConfigManager.saveApplicationConfigAsync("standby-targets") {
                                                AdvancedRuntimeController.onStandbyTargetsChanged()
                                            }
                                        }
                                    )

                                    val intervalUnfreeze = remember(key) { mutableStateOf(appInfo.intervalUnfreeze) }
                                    val intervalUnfreezeDelay = remember(key) {
                                        mutableIntStateOf(appInfo.intervalUnfreezeDelay.coerceIn(1, 60))
                                    }
                                    val intervalEditPending = remember(key) { mutableStateOf(false) }
                                    SwitchPreference(
                                        title = stringResource(R.string.interval_unfreeze),
                                        summary = if (hintsVisible) "每隔一段时间自动解冻一次，处理定时任务" else null,
                                        checked = intervalUnfreeze.value,
                                        onCheckedChange = { enabled ->
                                            intervalUnfreeze.value = enabled
                                            intervalEditPending.value = false
                                            val intervals = GlobalVars.applicationSettings.intervalUnfreezeApps
                                            if (enabled) {
                                                intervalUnfreezeDelay.intValue = 10
                                                keys.forEach { intervals[it] = 10 }
                                            } else {
                                                keys.forEach { intervals.remove(it) }
                                            }
                                            ConfigManager.saveApplicationConfigAsync()
                                        }
                                    )

                                    AnimatedVisibility(
                                        label = "Interval",
                                        visible = intervalUnfreeze.value,
                                        enter = fadeIn() + expandVertically(),
                                        exit = fadeOut() + shrinkVertically(),
                                    ) {
                                        Column {
                                            Text(
                                                text = stringResource(R.string.interval_unfreeze_delay) + " | " + intervalUnfreezeDelay.intValue + " Min",
                                                modifier = Modifier.padding(17.dp)
                                            )
                                            Slider(
                                                value = intervalUnfreezeDelay.intValue.toFloat(),
                                                onValueChange = { newProgress ->
                                                    if (intervalUnfreeze.value) {
                                                        intervalUnfreezeDelay.intValue = newProgress.toInt()
                                                        intervalEditPending.value = true
                                                    }
                                                },
                                                onValueChangeFinished = {
                                                    val intervals = GlobalVars.applicationSettings.intervalUnfreezeApps
                                                    if (intervalEditPending.value && intervalUnfreeze.value && key in intervals) {
                                                        val targets = if (linked.value) sharedKeys else setOf(key)
                                                        targets.forEach { intervals[it] = intervalUnfreezeDelay.intValue }
                                                        ConfigManager.saveApplicationConfigAsync()
                                                    }
                                                    intervalEditPending.value = false
                                                },
                                                valueRange = 1f..60f,
                                                steps = 0,
                                                enabled = intervalUnfreeze.value,
                                                modifier = Modifier
                                                    .padding(horizontal = 12.dp)
                                                    .padding(bottom = 12.dp)
                                            )
                                        }
                                    }

                                    val disabledBackgroundPlay =
                                        remember { mutableStateOf(appInfo.disabledBackgroundPlay) }
                                    SwitchPreference(
                                        title = stringResource(R.string.disable_background_play),
                                        summary = if (hintsVisible) "切到后台就停止播放，不因音频保持唤醒" else null,
                                        checked = disabledBackgroundPlay.value,
                                        enabled = true,
                                        onCheckedChange = {
                                            disabledBackgroundPlay.value = it
                                            if (it) {
                                                GlobalVars.applicationSettings.disabledBackgroundPlayApps.addAll(keys)
                                                GlobalVars.applicationSettings.backgroundPlayApps.removeAll(keys)
                                            } else {
                                                GlobalVars.applicationSettings.disabledBackgroundPlayApps.removeAll(keys)
                                            }
                                            ConfigManager.saveApplicationConfigAsync()
                                        }
                                    )

                                    val backgroundIntent =
                                        remember { mutableStateOf(appInfo.backgroundIntent) }
                                    val ignoreIntent = GlobalVars.globalSettings.backgroundIntent
                                    SwitchPreference(
                                        title = if (ignoreIntent) stringResource(
                                            R.string.background_intent_ignore_process
                                        ) else stringResource(R.string.background_intent_process),
                                        summary = if (hintsVisible) stringResource(
                                            if (ignoreIntent) R.string.background_intent_opt_out_summary
                                            else R.string.background_intent_opt_in_summary
                                        ) else null,
                                        checked = backgroundIntent.value,
                                        enabled = cirnoExplicitIntentUnfreezeControlEnabled,
                                        onCheckedChange = {
                                            backgroundIntent.value = it
                                            if (it)
                                                GlobalVars.applicationSettings.backgroundIntentApps.addAll(
                                                    keys
                                                )
                                            else
                                                GlobalVars.applicationSettings.backgroundIntentApps.removeAll(
                                                    keys
                                                )
                                            ConfigManager.saveApplicationConfigAsync()
                                        }
                                    )

                                    if (ApplicationDetailFeatureGate.showLocationAndRecording(isFullyAutomaticMode, isProMode)) {
                                        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                                            val locationCheck =
                                                remember { mutableIntStateOf(appInfo.locationCheck) }
                                            OverlayDropdownPreference(
                                                title = stringResource(R.string.location_check),
                                                summary = if (hintsVisible) "使用定位时保持解冻" else null,
                                                items = listOf(
                                                    stringResource(R.string.location_close),
                                                    stringResource(R.string.location_only_high_accuracy),
                                                    stringResource(R.string.location_only_lower_accuracy),
                                                    stringResource(R.string.location_all)
                                                ),
                                                selectedIndex = locationCheck.intValue,
                                                enabled = cirnoLocationControlEnabled,
                                                onSelectedIndexChange = {
                                                    locationCheck.intValue = it
                                                    when (it) {
                                                        0 -> for (curKey in keys) GlobalVars.applicationSettings.locationCheckApps.remove(
                                                            curKey
                                                        )

                                                        else -> for (curKey in keys) GlobalVars.applicationSettings.locationCheckApps[curKey] =
                                                            it
                                                    }
                                                    ConfigManager.saveApplicationConfigAsync()
                                                }
                                            )
                                        } else {
                                            val locationCheck =
                                                remember { mutableStateOf(appInfo.locationCheck == 1) }
                                                SwitchPreference(
                                                    title = stringResource(R.string.location_check),
                                                summary = if (hintsVisible) "使用定位时保持解冻" else null,
                                                    checked = locationCheck.value,
                                                    enabled = cirnoLocationControlEnabled,
                                                    onCheckedChange = {
                                                        locationCheck.value = it
                                                        if (it)
                                                        for (curKey in keys)
                                                            GlobalVars.applicationSettings.locationCheckApps[curKey] =
                                                                1
                                                    else for (curKey in keys)
                                                        GlobalVars.applicationSettings.locationCheckApps.remove(
                                                            curKey
                                                        )
                                                    ConfigManager.saveApplicationConfigAsync()
                                                }
                                            )
                                        }

                                        val ignoreRecording =
                                            remember { mutableStateOf(appInfo.ignoreRecording) }
                                        SwitchPreference(
                                            title = stringResource(R.string.ignore_recording),
                                            summary = if (hintsVisible) "录音中也照样冻结" else null,
                                            checked = ignoreRecording.value,
                                            enabled = cirnoRecordingControlEnabled,
                                            onCheckedChange = {
                                                ignoreRecording.value = it
                                                if (it)
                                                    GlobalVars.applicationSettings.ignoreRecordingApps.addAll(
                                                        keys
                                                    )
                                                else
                                                    GlobalVars.applicationSettings.ignoreRecordingApps.removeAll(
                                                        keys
                                                    )
                                                ConfigManager.saveApplicationConfigAsync()
                                            }
                                        )
                                    }
                                }
                                if (!isFullyAutomaticMode) {
                                    if (ApplicationDetailFeatureGate.showIgnoreBinder(
                                            isFullyAutomaticMode,
                                            !eventBackendEnabled
                                        )
                                    ) {
                                            val ignoreBinder =
                                                remember { mutableStateOf(appInfo.ignoreBinder) }
                                            SwitchPreference(
                                                title = stringResource(R.string.ignore_binder),
                                                summary = if (hintsVisible) "忽略其他应用通过 Binder 发起的解冻" else null,
                                                checked = ignoreBinder.value,
                                                enabled = cirnoBinderControlEnabled,
                                                onCheckedChange = {
                                                    ignoreBinder.value = it
                                                    if (it)
                                                        GlobalVars.applicationSettings.ignoreBinderApps.addAll(
                                                            keys
                                                        )
                                                    else
                                                        GlobalVars.applicationSettings.ignoreBinderApps.removeAll(
                                                            keys
                                                        )
                                                    ConfigManager.saveApplicationConfigAsync()
                                                }
                                            )
                                    }

                                        val oomAdj =
                                            remember { mutableIntStateOf(appInfo.oomLevel) }
                                        OverlayDropdownPreference(
                                            title = stringResource(R.string.background_oom_level),
                                            summary = if (hintsVisible) "应用回到后台时使用的 OOM 等级" else null,
                                            items = backgroundOomAdjLabels(),
                                            selectedIndex = backgroundOomAdjSelectedIndex(oomAdj.intValue),
                                            enabled = cirnoOomControlEnabled,
                                            onSelectedIndexChange = {
                                                val selectedAdj = backgroundOomAdjForIndex(it)
                                                if (selectedAdj != null) {
                                                    oomAdj.intValue = selectedAdj
                                                    if (selectedAdj == AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT) {
                                                        for (curKey in keys) {
                                                            GlobalVars.applicationSettings.oomPriorityApps.remove(curKey)
                                                        }
                                                    } else {
                                                        for (curKey in keys) {
                                                            GlobalVars.applicationSettings.oomPriorityApps[curKey] = selectedAdj
                                                        }
                                                    }
                                                    GlobalVars.applicationSettings.oomAdjSchemaVersion =
                                                        nep.timeline.cfreezer.configs.settings.ApplicationSettings.OOM_ADJ_SCHEMA_VERSION
                                                    ConfigManager.saveApplicationConfigAsync()
                                                }
                                            }
                                        )

                                    if (ApplicationDetailFeatureGate.showBackgroundLevel(isFullyAutomaticMode, isProMode)) {
                                        val backgroundLevel =
                                            remember { mutableIntStateOf(appInfo.backgroundLevel) }
                                        val levelCodes = listOf(0, 2, 1)
                                        val levelSummary = when (backgroundLevel.intValue) {
                                            0 -> "没有可见窗口时冻结，仍检查音频等豁免"
                                            1 -> "用户操作结束后冻结，忽略后台活动豁免"
                                            else -> "只在没有前台服务时冻结"
                                        }
                                        OverlayDropdownPreference(
                                            title = stringResource(R.string.background_level),
                                            summary = if (hintsVisible) levelSummary else null,
                                            items = listOf(
                                                stringResource(R.string.top_app),
                                                stringResource(R.string.foreground_service),
                                                stringResource(R.string.direct_app)
                                            ),
                                            selectedIndex = levelCodes.indexOf(backgroundLevel.intValue).coerceAtLeast(0),
                                            enabled = cirnoBackgroundLevelControlEnabled,
                                            onSelectedIndexChange = {
                                                val level = levelCodes[it]
                                                backgroundLevel.intValue = level
                                                when (level) {
                                                    0 -> for (curKey in keys) GlobalVars.applicationSettings.backgroundLevelApps.remove(
                                                        curKey
                                                    )

                                                    else -> for (curKey in keys) GlobalVars.applicationSettings.backgroundLevelApps[curKey] = level
                                                }
                                                ConfigManager.saveApplicationConfigAsync()
                                            }
                                        )
                                        if (hintsVisible) {
                                            // The three levels differ in what still blocks a freeze, which the
                                            // one-line summary cannot show. Spell out the scope of each.
                                            Text(
                                                text = "无可见窗口：看不见就冻结；有前台服务也冻，音频/定位/录音/网络等豁免仍生效\n" +
                                                        "无前台服务：只在没有前台服务时冻结\n" +
                                                        "禁止豁免：用户操作结束后冻结，忽略后台活动豁免",
                                                fontSize = 12.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                                modifier = Modifier.padding(horizontal = 17.dp, vertical = 6.dp),
                                            )
                                        }
                                    }

                                    if (ApplicationDetailFeatureGate.showProcessPolicy(isFullyAutomaticMode, isLiteMode)) {
                                        val processWhitelistSupported =
                                            ApplicationDetailFeatureGate.canUseProcessWhitelist(
                                                GlobalVars.globalSettings.freezeMethod,
                                                GlobalVars.globalSettings.preferV2Mode,
                                            )
                                        if (hintsVisible && !processWhitelistSupported) {
                                            Text(
                                                text = stringResource(R.string.process_whitelist_unsupported),
                                                fontSize = 12.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                                modifier = Modifier.padding(horizontal = 17.dp, vertical = 6.dp),
                                            )
                                        }
                                        for (process in appInfo.processSet) {
                                            val hasConfigKey = '#' in process
                                            val processKey = if (hasConfigKey) process
                                                else PackageUtils.toConfigKey(configUserId, process, true)
                                            val title = if (hasConfigKey) process
                                                else PackageUtils.toConfigKey(configUserId, process, false)
                                            composeKey(processKey) {
                                                val selected = remember {
                                                    mutableIntStateOf(when (processKey) {
                                                        in appInfo.killProcessSet -> 1
                                                        in appInfo.whiteProcessSet -> 2
                                                        else -> 0
                                                    })
                                                }
                                                val items = mutableListOf(
                                                    stringResource(R.string.freeze),
                                                    stringResource(R.string.kill),
                                                )
                                                if (processWhitelistSupported) {
                                                    items.add(stringResource(R.string.white_app))
                                                } else if (selected.intValue == 2) {
                                                    items.add(stringResource(R.string.process_whitelist_saved_unavailable))
                                                }
                                                OverlayDropdownPreference(
                                                    title = title,
                                                    items = items,
                                                    selectedIndex = selected.intValue,
                                                    onSelectedIndexChange = { next ->
                                                        if (next != selected.intValue &&
                                                            (next != 2 || processWhitelistSupported)
                                                        ) {
                                                            selected.intValue = next
                                                            val settings = GlobalVars.applicationSettings
                                                            if (next == 1) settings.killProcessList.add(processKey)
                                                            else settings.killProcessList.remove(processKey)
                                                            if (next == 2) settings.whiteProcessList.add(processKey)
                                                            else settings.whiteProcessList.remove(processKey)
                                                            val action: Runnable? = when (next) {
                                                                0 -> Runnable {
                                                                    FrozenBinder.getInstance()?.freezer(packageName, userId)
                                                                }
                                                                2 -> Runnable {
                                                                    FrozenBinder.getInstance()?.temporaryUnfreeze(
                                                                        packageName, userId, "配置更新",
                                                                    )
                                                                }
                                                                else -> null
                                                            }
                                                            ConfigManager.saveApplicationConfigAsync("process:$processKey", action)
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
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
}

