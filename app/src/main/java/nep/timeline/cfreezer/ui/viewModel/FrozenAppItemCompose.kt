package nep.timeline.cfreezer.ui.viewModel

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import com.kongzue.dialogx.DialogX
import com.kongzue.dialogx.dialogs.PopTip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.ui.custom.CustomBasicComponent
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.utils.PackageUtils
import nep.timeline.cfreezer.shared.util.MonitorFrozenTag
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
internal fun FrozenAppItemCompose(
    app: AppItem,
    metricsStore: MonitorAppMetricsStore,
    onOpenDetail: (AppItem) -> Unit,
    onOpenSettings: (AppItem) -> Unit,
) {
    val systemFrozenMessage = stringResource(R.string.system_not_flagged_but_frozen)
    val metrics by metricsStore.metricsFor(app.packageName, app.userId).collectAsState()
    val icon = produceState<Any?>(
        initialValue = PackageUtils.peekCachedAppIconBitmap(app.packageName, app.userId)
            ?: PackageUtils.peekCachedAppIcon(app.packageName, app.userId),
        app.packageName,
        app.userId,
        // Re-read the icon after an install/update: the package keys do not change then, and the
        // cached entry may still describe the previous APK (generic icon).
        PackageUtils.catalogGeneration(),
    ) {
        value = withContext(Dispatchers.IO) {
            PackageUtils.loadCachedAppIconBitmap(AppContext.context, app.packageInfo, app.userId)
                ?: PackageUtils.loadCachedAppIcon(AppContext.context, app.packageInfo, app.userId)
        }
    }
    CustomBasicComponent(
        title = app.appName,
        subtitle = buildString {
            append(metrics.processCount.toString() + " " + stringResource(R.string.process))
            if (metrics.frozenProcessCount > 0) append(" " + metrics.frozenProcessCount.toString() + " " + stringResource(R.string.is_frozen))
        },
        subtitleFontWeight = FontWeight.Normal,
        leftAction = {
            AppIcon(icon.value, app.appName)
        },
        rightActions = {
            Column(horizontalAlignment = Alignment.End) {
                when {
                    app.frozenType != null -> StatusTag(
                        label = if (app.frozenType == MonitorFrozenTag.KERNEL) stringResource(R.string.frozen_type_kernel) else MonitorFrozenTag.label(
                            app.frozenType,
                            stringResource(R.string.freezing),
                            stringResource(R.string.frozen_type_mixed),
                            stringResource(R.string.frozen_type_partial),
                        ),
                        backgroundColor = colorResource(FrozenTagStyle.backgroundColorRes(app.frozenType)),
                        contentColor = Color.White,
                    )
                    app.white -> StatusTag(stringResource(R.string.white_app), if (isSystemInDarkTheme()) Color.White else Color.Black, if (isSystemInDarkTheme()) Color.Black else Color.White)
                    app.notFrozenReason != null -> {
                        val reason = FreezeTagLabels.monitorReasonLabelRes(app.notFrozenReason)
                        val statusColor = when (reason) {
                            R.string.monitor_reason_running -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                            else -> Color(60, 179, 113)
                        }
                        StatusTag(stringResource(reason), Color.White, statusColor, statusColor)
                    }
                }
                Text(MonitorAppMetrics.memoryLabel(metrics.rssKb), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 4.dp))
            }
        },
        modifier = Modifier.combinedClickable(
            onLongClick = { onOpenSettings(app) },
            onClick = {
                if (app.frozenType == "SYSTEM_NOT_FLAGGED_BUT_FROZEN") {
                    PopTip.build().setTheme(DialogX.THEME.AUTO).setMessage(systemFrozenMessage).show()
                } else {
                    onOpenDetail(app)
                }
            },
        ),
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    )
}
