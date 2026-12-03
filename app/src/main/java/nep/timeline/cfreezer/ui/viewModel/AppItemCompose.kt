package nep.timeline.cfreezer.ui.viewModel

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.ui.custom.CustomBasicComponent
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.utils.PackageUtils
import top.yukonga.miuix.kmp.basic.Text

@Composable
fun AppItemCompose(
    app: AppItem,
    type: Int,
    onOpenSettings: (AppItem) -> Unit,
) {
    // Start from the cached icon when there is one. Beginning at null meant every composition --
    // including each entry into this tab -- drew an empty 58 dp box first and then popped the icon
    // in, which is the flicker the list showed.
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
    val customLabels = app.customSettingLabels
    val subtitle = customLabels.firstOrNull()?.let {
        val label = stringResource(it)
        if (customLabels.size == 1) label
        else stringResource(R.string.custom_app_settings_more, label, customLabels.size - 1)
    }
    val dark = isSystemInDarkTheme()
    val subtitleColor = if (customLabels.firstOrNull() == R.string.other_config) {
        if (dark) Color(0xFF7DD9A5) else Color(0xFF267A56)
    } else {
        if (dark) Color(0xFFFFB86C) else Color(0xFF9B5400)
    }

    CustomBasicComponent(
        title = app.appName,
        subtitle = subtitle,
        subtitleColor = subtitleColor,
        summary = app.packageName + if (app.userId != 0) "#" + app.userId else "",
        leftAction = {
            AppIcon(icon.value, app.appName)
        },
        rightActions = {
            if ((app.white && type == 0) || (app.black && type == 1) || app.category != AppItem.Category.Undefined) {
                /*Badge(
                    containerColor = if (app.white && type == 0) (if (isSystemInDarkTheme()) Color.White else Color.Black) else if (app.black && type == 1) Color.Red else Color(60, 179, 113)
                ) {
                    Text(
                        text = if (app.white && type == 0) stringResource(R.string.white_app) else if (app.black && type == 1) stringResource(R.string.black_app) else (if (app.category == AppItem.Category.Game) stringResource(R.string.game) else (if (app.category == AppItem.Category.Music) stringResource(R.string.music) else (if (app.category == AppItem.Category.Map) stringResource(R.string.map) else (if (app.category == AppItem.Category.Accessibility) stringResource(R.string.accessibility) else stringResource(R.string.other))))),
                        style = MiuixTheme.textStyles.footnote2,
                        color = if (app.white && isSystemInDarkTheme()) Color.Black else Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }*/
                StatusTag(
                    label = if (app.white && type == 0) stringResource(R.string.white_app) else if (app.black && type == 1) stringResource(R.string.black_app) else (if (app.category == AppItem.Category.Game) stringResource(R.string.game) else (if (app.category == AppItem.Category.Music) stringResource(R.string.music) else (if (app.category == AppItem.Category.Map) stringResource(R.string.map) else (if (app.category == AppItem.Category.Accessibility) stringResource(R.string.accessibility) else stringResource(R.string.other))))),
                    backgroundColor = if (app.white && type == 0) (if (isSystemInDarkTheme()) Color.White else Color.Black) else if (app.black && type == 1) Color.Red else Color(60, 179, 113),
                    contentColor = if (app.white && isSystemInDarkTheme()) Color.Black else Color.White
                )
            }
        },
        onClick = {
            onOpenSettings(app)
        },
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
    )
}

@Composable
fun AppIcon(icon: Any?, appName: String) {
    val modifier = Modifier.size(58.dp).padding(end = 16.dp)
    when (icon) {
        is android.graphics.Bitmap -> Image(
            bitmap = icon.asImageBitmap(),
            contentDescription = appName,
            modifier = modifier
        )
        is android.graphics.drawable.Drawable -> Image(
            painter = rememberDrawablePainter(drawable = icon),
            contentDescription = appName,
            modifier = modifier
        )
        else -> Box(modifier)
    }
}

@Composable
fun StatusTag(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    borderColor: Color? = null
) {
    // A pill, not a rounded rectangle: 50% corners give the label semicircular ends. Text and padding
    // are 5% larger than the original 9 sp / 4×2 dp.
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .background(
                color = backgroundColor,
                shape = shape
            )
            .then(
                if (borderColor != null) {
                    Modifier.border(BorderStroke(1.05.dp, borderColor), shape)
                } else {
                    Modifier
                }
            )
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 4.2.dp, vertical = 2.1.dp),
            text = label,
            color = contentColor,
            fontSize = 9.45.sp,
            fontWeight = FontWeight(750),
            maxLines = 1,
            softWrap = false
        )
    }
}
