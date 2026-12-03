package nep.timeline.cfreezer.ui.page

import android.os.Build
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.BuildConfig
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.MainActivity.AppListViewModelSingleton.appListViewModel
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.configs.checkers.BinderModeChecker
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.WindowUtils
import nep.timeline.cfreezer.utils.VersionUtils
import nep.timeline.cfreezer.shared.provide.DataBinder
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** The pre-card home page's body composables, kept for the cards that reuse them verbatim. */

@Composable
fun StatusSummaryCard(
    modifier: Modifier = Modifier,
    active: Boolean,
    working: Boolean,
    statusLabel: String,
    onClickStatus: () -> Unit = {},
    onClickWhitelist: () -> Unit = {},
    onClickBlacklist: () -> Unit = {},
    alpha: Boolean = false,
    colors: CardColors = CardDefaults.defaultColors()
) {
    val isSystemInDarkTheme = isSystemInDarkTheme()
    Row(
        // IntrinsicSize.Min so the row is exactly as tall as its taller column: the left status card
        // and the right pair of count cards share a height, and the card no longer depends on the
        // grid assigning it a fixed one.
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            colors = CardDefaults.defaultColors(
                color = when {
                    isDynamicColor -> if (alpha) colorScheme.secondaryContainer.copy(0.35f) else colorScheme.secondaryContainer
                    isSystemInDarkTheme -> if (working) (if (alpha) Color(0xFF1A3825).copy(0.35f) else Color(0xFF1A3825)) else (if (alpha) Color(0xFF381A1A).copy(0.35f) else Color(0xFF381A1A))
                    else -> if (working) (if (alpha) Color(0xFFDFFAE4).copy(0.35f) else Color(0xFFDFFAE4)) else (if (alpha) Color(0xFFFADFDF).copy(0.35f) else Color(0xFFFADFDF))
                }
            ),
            onClick = { onClickStatus() },
            showIndication = true,
            pressFeedbackType = if (alpha) PressFeedbackType.None else PressFeedbackType.Tilt
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(38.dp, 45.dp),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    Icon(
                        modifier = Modifier.size(170.dp),
                        imageVector = if (working) Icons.Rounded.CheckCircleOutline else Icons.Rounded.ErrorOutline,
                        tint = if (isDynamicColor) {
                            colorScheme.primary.copy(0.8f)
                        } else {
                            if (working) Color(0xFF36D167) else Color(0xFFD13636)
                        },
                        contentDescription = null
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(all = 16.dp)
                ) {
                    Text(
                        modifier = Modifier.fillMaxWidth(),
                        text = statusLabel,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        modifier = Modifier.fillMaxWidth(),
                        text = BuildConfig.VERSION_NAME,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            CountCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                title = stringResource(R.string.white_app),
                value = if (!active || GlobalVars.applicationSettings == null) "N/A" else GlobalVars.applicationSettings.whiteApps.size.toString(),
                onClick = onClickWhitelist,
                alpha = alpha,
                colors = colors,
            )
            Spacer(Modifier.height(12.dp))
            CountCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                title = stringResource(R.string.black_app),
                value = if (!active || GlobalVars.applicationSettings == null) "N/A" else GlobalVars.applicationSettings.blackSystemApps.size.toString(),
                onClick = onClickBlacklist,
                alpha = alpha,
                colors = colors,
            )
        }
    }
}

@Composable
private fun CountCard(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    alpha: Boolean = false,
    colors: CardColors = CardDefaults.defaultColors(),
) {
    Card(
        modifier = modifier,
        insideMargin = PaddingValues(16.dp),
        onClick = onClick,
        showIndication = true,
        pressFeedbackType = if (alpha) PressFeedbackType.None else PressFeedbackType.Tilt,
        colors = colors
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                modifier = Modifier.fillMaxWidth(),
                text = title,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
            Text(
                modifier = Modifier.fillMaxWidth(),
                text = value,
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
            )
        }
    }
}

/** The "tombstone core" card body, unchanged from the pre-card home page. */
@Composable
fun TombstoneStatusBody(
    status: InfoPageDataLoader.TombstoneStatus,
    modifier: Modifier = Modifier,
) {
    val rekernelStatus = status.rekernelStatus
    val lastError = status.lastError

    fun statusText(content: String): String {
        return when {
            content == "Active" -> "已激活"
            content == "Available" -> "已激活"
            content == "None" -> "无"
            content == "IDLE" -> "未连接"
            content.startsWith("IDLE") -> content.replace("IDLE", "未连接")
            content == "Unavailable" -> "不可用"
            content.startsWith("Unavailable") -> content.replace("Unavailable", "不可用")
            content.startsWith("Ready") -> content.replace("Ready", "就绪")
            else -> content
        }
    }

    @Composable
    fun StatusLine(title: String, content: String, positive: Boolean? = null) {
        val statusColor = when (positive) {
            true -> if (isDynamicColor) colorScheme.primary else Color(0xFF2E7D32)
            false -> if (isDynamicColor) colorScheme.error else Color(0xFFC62828)
            null -> colorScheme.onSurfaceVariantSummary
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = colorScheme.onSurface,
                modifier = Modifier.weight(0.42f)
            )
            Text(
                text = statusText(content),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = statusColor,
                modifier = Modifier.weight(0.58f)
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        StatusLine("Xposed 模块", status.xposedStatus, status.xposedStatus == "Active")
        StatusLine("ROOT 授权", status.rootStatus, status.rootStatus == "Available")
        StatusLine("cgroup.freeze", status.cgroupStatus, status.cgroupStatus == "Available")
        StatusLine("ReKernel", if (rekernelStatus == "Available") rekernelStatus else "None", true)
        StatusLine("最近核心错误", lastError, if (lastError == "None") true else null)
        StatusLine("配置目录", status.configStatus, status.configStatus.startsWith("Ready"))
    }
}

/** Version / hook type / Android version / Xposed version / fingerprint. */
@Composable
fun InfoBody(working: Boolean, modifier: Modifier = Modifier) {
    var clickNum by remember { mutableStateOf(0) }
    var lastClickTime by remember { mutableStateOf(0L) }

    @Composable
    fun InfoText(
        title: String,
        content: String,
        bottomPadding: androidx.compose.ui.unit.Dp = 24.dp,
        modifier: Modifier = Modifier
    ) {
        Text(
            text = title,
            fontSize = MiuixTheme.textStyles.headline1.fontSize,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
            modifier = modifier
        )
        Text(
            text = content,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            color = colorScheme.onSurfaceVariantSummary,
            modifier = modifier.padding(top = 2.dp, bottom = bottomPadding)
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        InfoText(
            title = stringResource(R.string.manager_version),
            content = BuildConfig.VERSION_NAME,
            modifier = Modifier.pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (!GlobalVars.globalSettings.proMode && !GlobalVars.globalSettings.liteMode) {
                            val curTime = System.currentTimeMillis()
                            if (((curTime - lastClickTime) / 1000) > 2)
                                clickNum = 0
                            clickNum++
                            lastClickTime = curTime
                            if (clickNum > 5) {
                                clickNum = 0
                                AppContext.playCry()
                                WindowUtils.showToast("专业模式已开启")
                                GlobalVars.globalSettings.proMode = true
                                ConfigManager.saveConfigAsync()
                            }
                        }
                    }
                )
            }
        )
        InfoText(
            title = stringResource(R.string.hook_type),
            content = if (working) DataBinder.getInstance().get("Hook_Type") else stringResource(R.string.unknown)
        )
        InfoText(
            title = stringResource(R.string.android_version),
            content = if (Build.VERSION.PREVIEW_SDK_INT != 0) (Build.VERSION.CODENAME + " Preview (API " + Build.VERSION.PREVIEW_SDK_INT + "/" + Build.VERSION.SDK_INT + ")") else (VersionUtils.getAndroidVersion() + " (API " + Build.VERSION.SDK_INT + ")")
        )
        InfoText(
            title = stringResource(R.string.xposed_version),
            content = if (working) DataBinder.getInstance().get("Xposed_API_Version_Code") else stringResource(R.string.unknown)
        )
        InfoText(
            title = stringResource(R.string.system_fingerprint),
            content = Build.FINGERPRINT,
            bottomPadding = 0.dp
        )
    }
}

/** Centered idle-scroll indicator shared by the card list. */
@Composable
fun HomeWarningCard(message: String, modifier: Modifier = Modifier, alpha: Boolean = false) {
    Card(
        colors = CardDefaults.defaultColors(
            color = when {
                isDynamicColor -> if (alpha) colorScheme.errorContainer.copy(0.35f) else colorScheme.errorContainer
                isSystemInDarkTheme() -> if (alpha) Color(0XFF310808).copy(0.35f) else Color(0XFF310808)
                else -> if (alpha) Color(0XFF310808).copy(0.35f) else Color(0xFFF8E2E2)
            }
        ),
        modifier = modifier.fillMaxWidth(),
        showIndication = false,
        pressFeedbackType = PressFeedbackType.None
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = message,
                color = if (isDynamicColor) colorScheme.onErrorContainer else Color(0xFFF72727),
                fontSize = 14.sp
            )
        }
    }
}
