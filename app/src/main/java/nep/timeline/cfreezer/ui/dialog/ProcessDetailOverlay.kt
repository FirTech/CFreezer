package nep.timeline.cfreezer.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import nep.timeline.cfreezer.shared.local.ProcessDiagnosticText
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nep.timeline.cfreezer.shared.local.ProcessDetailReader
import nep.timeline.cfreezer.shared.util.MonitorFrozenTag
import nep.timeline.cfreezer.ui.viewModel.FrozenTagStyle
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.ui.app.LocalAppState
import nep.timeline.cfreezer.ui.app.LocalFloatingNavigationBackdrop
import nep.timeline.cfreezer.ui.app.LocalMainBackdrop
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.textureBlur
import nep.timeline.cfreezer.ui.viewModel.StatusTag
import nep.timeline.cfreezer.utils.PackageUtils
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.shape.RoundedCornerShape

private fun dominantIconColor(drawable: Drawable): Color? {
    return runCatching {
        val size = 48
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val previousBounds = drawable.bounds
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        drawable.bounds = previousBounds

        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val hsv = FloatArray(3)
        var bestColor = 0
        var bestScore = 0f
        for (index in pixels.indices step 3) {
            val color = pixels[index]
            if (AndroidColor.alpha(color) < 192)
                continue
            AndroidColor.colorToHSV(color, hsv)
            val saturation = hsv[1]
            val value = hsv[2]
            if (saturation < 0.20f || value < 0.18f)
                continue
            val score = saturation * (0.5f + value * 0.5f)
            if (score > bestScore) {
                bestScore = score
                bestColor = color
            }
        }
        if (bestScore > 0f) Color(bestColor) else null
    }.getOrNull()
}

private suspend fun readProcessDetails(app: AppItem): ProcessDetailReader.Snapshot? =
    withTimeoutOrNull(5_000L) {
        runInterruptible(Dispatchers.IO) {
            ProcessDetailReader.load(AppContext.context, app.packageInfo)
        }
    }

@Composable
fun ProcessDetailOverlay(app: AppItem, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val appIcon = produceState(initialValue = app.appIcon, app.packageName, app.userId) {
        value = withContext(Dispatchers.IO) {
            PackageUtils.loadCachedAppIcon(AppContext.context, app.packageInfo, app.userId) ?: app.appIcon
        }
    }
    val accentColor = produceState<Color?>(initialValue = null, app.packageName, app.userId, appIcon.value) {
        value = withContext(Dispatchers.Default) { appIcon.value?.let(::dominantIconColor) }
    }
    var snapshot by remember(app.packageName, app.userId) { mutableStateOf<ProcessDetailReader.Snapshot?>(null) }
    var detailReadTimedOut by remember(app.packageName, app.userId) { mutableStateOf(false) }
    var killedPids by remember(app.packageName, app.userId) { mutableStateOf(emptySet<Int>()) }
    var killingPid by remember { mutableStateOf<Int?>(null) }
    // The kill button asks first, then re-reads the process table: a push app is usually restarted
    // by the system within a second, and a row that simply disappears convinced users it worked.
    var pendingKill by remember { mutableStateOf<Int?>(null) }
    var browserPath by remember { mutableStateOf<String?>(null) }
    val processListState = rememberLazyListState()
    val appState = LocalAppState.current
    val appUid = app.packageInfo.applicationInfo?.uid ?: 0
    val useBlur = appState.navigationStyle == 2 && appState.blur
    val backdrop = LocalMainBackdrop.current
    val floatingBackdrop = LocalFloatingNavigationBackdrop.current

    LaunchedEffect(app.packageName, app.userId) {
        snapshot = null
        detailReadTimedOut = false
        val details = readProcessDetails(app)
        snapshot = details
        detailReadTimedOut = details == null
        if (details?.mainProcess != null)
            processListState.scrollToItem(0)
    }
    BackHandler(enabled = browserPath == null, onBack = onDismiss)

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.20f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        DetailCard(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 520.dp)
                .clickable(onClick = {}),
            useBlur = useBlur,
            blurIntensity = appState.blurIntensity,
            accentColor = accentColor.value,
            backdrop = backdrop,
            floatingBackdrop = floatingBackdrop,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = rememberDrawablePainter(drawable = appIcon.value),
                        contentDescription = app.appName,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                            .clickable {
                                scope.launch(Dispatchers.IO) { AppContext.thawAndLaunch(app) }
                            },
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(app.appName, style = MiuixTheme.textStyles.title3)
                        CopyableText(app.packageName, MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    if (app.frozenType != null) {
                        // Same rule as the application list: an unknown method still means frozen,
                        // and it must not be rendered as "FROZEN冻结".
                        val freezeLabel = if (app.frozenType == MonitorFrozenTag.KERNEL)
                            androidx.compose.ui.res.stringResource(nep.timeline.cfreezer.R.string.frozen_type_kernel)
                        else MonitorFrozenTag.label(
                            app.frozenType,
                            "\u51bb\u7ed3",
                            "\u6df7\u5408",
                            "\u90e8\u5206\u51bb\u7ed3",
                        )
                        StatusTag(
                            freezeLabel,
                            colorResource(FrozenTagStyle.backgroundColorRes(app.frozenType)),
                            Color.White,
                        )
                    }
                    Text(
                        text = "复制诊断",
                        color = MiuixTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val captured = snapshot
                                val text = ProcessDiagnosticText.build(
                                    app.appName,
                                    app.packageName,
                                    app.userId,
                                    app.frozenType,
                                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
                                        .format(java.util.Date()),
                                    captured?.mainProcess?.pid ?: 0,
                                    captured?.processes ?: emptyList(),
                                )
                                val clipboard = AppContext.context
                                    .getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CFreezer 诊断", text))
                                AppContext.showToast("诊断已复制")
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        modifier = Modifier.padding(start = 8.dp).size(24.dp).clickable(onClick = onDismiss),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (snapshot == null) {
                    if (detailReadTimedOut) {
                        Text(
                            "进程详情读取超时",
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                    } else {
                        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            InfiniteProgressIndicator()
                        }
                    }
                } else if (snapshot!!.mainProcess == null) {
                    Text("进程已退出或不可读取", color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(vertical = 20.dp))
                } else {
                    val displayedProcesses = snapshot!!.processes.filterNot { it.pid in killedPids }
                    if (displayedProcesses.isEmpty()) {
                        Text("进程已结束", color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(vertical = 20.dp))
                    } else {
                    LazyColumn(
                        state = processListState,
                        modifier = Modifier.heightIn(max = 320.dp),
                    ) {
                        items(displayedProcesses, key = { it.pid }) { process ->
                            val isMain = process.pid == snapshot!!.mainProcess!!.pid
                            ProcessSection(
                                process = process,
                                title = if (isMain) "主进程" else "子进程",
                                compact = !isMain,
                                onOpenPath = { browserPath = it },
                                killEnabled = appUid >= android.os.Process.FIRST_APPLICATION_UID,
                                onKill = { if (pendingKill == null) pendingKill = process.pid },
                            )
                        }
                    }
                    }
                }
            }
        }
    }
    browserPath?.let { path ->
        RootPathBrowser(path, onDismiss = { browserPath = null })
    }
    pendingKill?.let { target ->
        OverlayDialog(
            title = "结束进程",
            summary = "PID $target 结束后可能被系统立即重新拉起。若只是不想让它常驻，建议用冻结。",
            show = true,
            onDismissRequest = { pendingKill = null },
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = "取消",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = { pendingKill = null },
                )
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = "结束",
                    onClick = {
                        pendingKill = null
                        if (killingPid != null) return@TextButton
                        killingPid = target
                        scope.launch {
                            val success = withContext(Dispatchers.IO) {
                                ProcessDetailReader.killProcess(target, appUid)
                            }
                            // Re-read instead of trusting the exit code: the interesting answer is
                            // whether the process is gone or has already been replaced.
                            delay(300L)
                            val refreshed = readProcessDetails(app)
                            killingPid = null
                            if (refreshed == null || !refreshed.isRootAvailable) {
                                AppContext.showToast("暂时无法确认进程状态")
                                return@launch
                            }
                            snapshot = refreshed
                            killedPids = killedPids + target
                            val sameAlive = refreshed.processes.any { it.pid == target }
                            val replacement = refreshed.processes.firstOrNull { it.pid != target }
                            when {
                                sameAlive -> AppContext.showToast("结束失败：进程仍在")
                                replacement != null -> AppContext.showToast("已被系统重新拉起（新 PID ${replacement.pid}）")
                                success -> AppContext.showToast("进程已结束")
                                else -> AppContext.showToast("结束失败")
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailCard(
    modifier: Modifier,
    useBlur: Boolean,
    blurIntensity: Int,
    accentColor: Color?,
    backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop?,
    floatingBackdrop: com.kyant.backdrop.backdrops.LayerBackdrop?,
    content: @Composable () -> Unit,
) {
    val shape: Shape = RoundedCornerShape(18.dp)
    val blurFraction = blurIntensity.coerceIn(0, 100) / 100f
    val intensitySquared = blurFraction * blurFraction
    // 0% is clear glass: the backdrop stays sharp and highly transparent. 100%
    // uses a visibly larger blur radius and an even, themed frost layer. Refraction
    // is avoided because it creates asymmetric transparent edges on tall cards.
    val blurRadius = (48f * blurFraction).dp
    val highlightAlpha = 0.05f + 0.18f * blurFraction
    val surfaceAlpha = 0.14f + 0.62f * blurFraction
    val brightness = -0.01f * intensitySquared
    val contrast = 1f + 0.06f * intensitySquared
    val saturation = 1f + 0.30f * intensitySquared
    // Match the floating navigation surface in both colour schemes. The alpha is
    // intentionally higher than the compact navigation bar because this card
    // contains dense, selectable diagnostic text.
    val frostedSurface = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = surfaceAlpha)
    val surfaceModifier = modifier.clip(shape).then(
        if (useBlur && floatingBackdrop != null) {
            Modifier.drawBackdrop(
                backdrop = floatingBackdrop,
                shape = { shape },
                effects = {
                    colorControls(brightness = brightness, contrast = contrast, saturation = saturation)
                    blur(blurRadius.toPx())
                },
                highlight = { Highlight.Default.copy(alpha = highlightAlpha) },
                shadow = { Shadow.Default.copy(color = Color.Black.copy(alpha = 0.16f)) },
                onDrawSurface = { drawRect(frostedSurface) },
            )
        } else if (useBlur && backdrop != null) {
            Modifier.textureBlur(
                backdrop = backdrop,
                shape = shape,
                blurRadius = BlurDefaults.BlurRadius * (3f * blurFraction),
            ).background(frostedSurface, shape)
        } else {
            Modifier.background(MiuixTheme.colorScheme.surfaceContainer, shape)
        }
    )
    val glowModifier = if (useBlur && accentColor != null && intensitySquared > 0f) {
        Modifier.drawWithCache {
            val glowAlpha = 0.18f * blurFraction
            val radius = size.maxDimension * (0.14f + 0.10f * blurFraction)
            val halo = accentColor.copy(alpha = glowAlpha)
            onDrawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to halo,
                        0.40f to halo.copy(alpha = glowAlpha * 0.42f),
                        1f to Color.Transparent,
                        center = androidx.compose.ui.geometry.Offset(size.width * 0.18f, size.height * 0.22f),
                        radius = radius,
                    ),
                    radius = radius,
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.18f, size.height * 0.22f),
                )
            }
        }
    } else {
        Modifier
    }
    Box(surfaceModifier.then(glowModifier), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun ProcessSection(
    process: ProcessDetailReader.Detail,
    title: String,
    /** A child process only needs the identity and cost fields; the rest is main-process detail. */
    compact: Boolean = false,
    onOpenPath: (String) -> Unit,
    killEnabled: Boolean,
    onKill: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(30.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    // A system / shared uid has no safe "kill": it can take framework services with
                    // it, so the action is not offered at all instead of failing silently.
                    .background(if (killEnabled) Color(0xffffe7e5) else Color(0x14808080))
                    .clickable(enabled = killEnabled, onClick = onKill)
                    .semantics { contentDescription = if (killEnabled) "结束进程 ${process.pid}" else "系统 UID 不允许结束" },
                contentAlignment = Alignment.Center,
            ) {
                Spacer(
                    modifier = Modifier
                        .width(12.dp)
                        .height(1.5f.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color(0xffd92d20)),
                )
            }
        }
        Column {
            DetailRow("PID / PPID", "${process.pid} / ${process.ppid}")
            DetailRow("运行状态", if (process.isFrozen) "冻结 (${process.state})" else process.state)
            if (!compact)
                DetailRow("线程 / 运行", "${process.threads} / ${process.runtime}")
            DetailRow("内存", "RSS ${memoryText(process.rssKb)} · Swap ${memoryText(process.swapKb)}")
            DetailRow("OOM", process.oomAdj)
            if (!compact) {
                // Only a frozen process has a meaningful path; otherwise the snapshot reports the
                // first readable candidate, whose value is 0 — showing it next to "冻结 (S)" looked
                // contradictory.
                DetailRow(
                    "冻结路径",
                    if (process.isFrozen) process.freezePath else "未冻结",
                    onClick = if (process.isFrozen && ProcessDetailReader.isBrowsablePath(process.freezePath)) {
                        ({ onOpenPath(process.freezePath) })
                    } else null,
                )
                DetailRow("cgroup / cpuset", process.cgroup)
            }
            DetailRow("进程", processDisplayName(process.commandLine), last = true, maxLines = 1)
        }
    }
}

private fun processDisplayName(commandLine: String): String {
    val trimmed = commandLine.trim()
    return trimmed.substringBefore(' ').ifEmpty { commandLine }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    last: Boolean = false,
    onClick: (() -> Unit)? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    val context = AppContext.context
    Row(
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(
                onClick = { onClick?.invoke() },
                onLongClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
                    AppContext.showToast("已复制")
                },
            )
            .padding(horizontal = 12.dp, vertical = 7.2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 12.sp, modifier = Modifier.widthIn(min = 92.dp, max = 92.dp))
        Text(
            value,
            color = if (onClick != null) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            maxLines = maxLines,
            overflow = if (maxLines == 1) TextOverflow.Ellipsis else TextOverflow.Clip,
            modifier = Modifier.weight(1f),
        )
    }
    if (!last) Spacer(Modifier.fillMaxWidth().height(1.dp).background(MiuixTheme.colorScheme.outline.copy(alpha = 0.12f)))
}

@Composable
private fun CopyableText(value: String, color: Color) {
    val context = AppContext.context
    Text(
        value,
        color = color,
        fontSize = 12.sp,
        modifier = Modifier.combinedClickable(
            onClick = {},
            onLongClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("包名", value))
                AppContext.showToast("已复制")
            },
        ),
    )
}

@Composable
private fun RootPathBrowser(initialPath: String, onDismiss: () -> Unit) {
    var path by remember(initialPath) { mutableStateOf(initialPath) }
    var directory by remember(initialPath) { mutableStateOf<ProcessDetailReader.Directory?>(null) }
    LaunchedEffect(path) { directory = withContext(Dispatchers.IO) { ProcessDetailReader.readDirectory(path) } }
    BackHandler(onBack = {
        val parent = ProcessDetailReader.parentPath(directory?.path ?: path)
        if (parent == directory?.path || !ProcessDetailReader.isBrowsablePath(parent)) onDismiss() else path = parent
    })
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
        Box(Modifier.padding(20.dp).widthIn(max = 520.dp).clip(RoundedCornerShape(18.dp)).background(MiuixTheme.colorScheme.surfaceContainer).clickable(onClick = {})) {
            Column(Modifier.padding(16.dp)) {
                Text(directory?.path ?: path, style = MiuixTheme.textStyles.title4)
                Spacer(Modifier.height(8.dp))
                if (directory == null) InfiniteProgressIndicator() else LazyColumn(modifier = Modifier.heightIn(max = 460.dp)) {
                    items(directory!!.entries, key = { it.path }) { entry ->
                        Row(Modifier.fillMaxWidth().clickable { if (entry.isDirectory) path = entry.path }.padding(vertical = 10.dp)) {
                            Text(if (entry.isDirectory) "文件夹" else "文件", color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 12.sp, modifier = Modifier.widthIn(min = 54.dp))
                            CopyableText(entry.name, MiuixTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

private fun memoryText(kb: String): String {
    val value = kb.toLongOrNull() ?: return kb
    return when {
        value < 1024L -> "$value KB"
        value < 1024L * 1024L -> "${(value + 512L) / 1024L} MB"
        else -> "%.2f GB".format(value / 1024.0 / 1024.0)
    }
}
