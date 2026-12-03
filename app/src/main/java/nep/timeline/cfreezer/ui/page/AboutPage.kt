@file:OptIn(ExperimentalScrollBarApi::class)
package nep.timeline.cfreezer.ui.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import nep.timeline.cfreezer.BuildConfig
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.ui.app.LocalAppState
import nep.timeline.cfreezer.ui.app.LocalIsWideScreen
import nep.timeline.cfreezer.ui.app.LocalNavigator
import nep.timeline.cfreezer.ui.app.isInDarkTheme
import nep.timeline.cfreezer.ui.custom.BackNavigationIcon
import nep.timeline.cfreezer.ui.custom.blend.ColorBlendToken
import nep.timeline.cfreezer.ui.custom.blur.BgEffectBackground
import nep.timeline.cfreezer.ui.utils.pageContentPadding
import nep.timeline.cfreezer.ui.utils.pageScrollModifiers
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.isRenderEffectSupported
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.shapes.SmoothRoundedCornerShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode

@Composable
fun AboutPage(
    padding: PaddingValues,
) {
    val topAppBarScrollBehavior = MiuixScrollBehavior()
    val navigator = LocalNavigator.current
    val lazyListState = rememberLazyListState()
    var headerHeightPx by remember { mutableIntStateOf(0) }

    val scrollProgress by remember {
        derivedStateOf {
            if (headerHeightPx <= 0) {
                0f
            } else {
                val index = lazyListState.firstVisibleItemIndex
                val offset = lazyListState.firstVisibleItemScrollOffset
                if (index > 0) 1f else (offset.toFloat() / headerHeightPx).coerceIn(0f, 1f)
            }
        }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.about),
                scrollBehavior = topAppBarScrollBehavior,
                color = colorScheme.surface.copy(alpha = if (scrollProgress == 1f) 1f else 0f),
                titleColor = colorScheme.onSurface.copy(alpha = scrollProgress),
                defaultWindowInsetsPadding = false,
                navigationIcon = {
                    BackNavigationIcon(
                        onClick = { navigator.pop() },
                    )
                },
            )
        },
    ) { innerPadding ->
        AboutContent(
            padding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            topAppBarScrollBehavior = topAppBarScrollBehavior,
            lazyListState = lazyListState,
            scrollProgress = { scrollProgress },
            onHeaderHeightChanged = { headerHeightPx = it },
        )
    }
}

@Composable
private fun AboutContent(
    padding: PaddingValues,
    topAppBarScrollBehavior: ScrollBehavior,
    lazyListState: LazyListState,
    scrollProgress: () -> Float,
    onHeaderHeightChanged: (Int) -> Unit,
) {
    val appState = LocalAppState.current
    val isWideScreen = LocalIsWideScreen.current
    val uriHandler = LocalUriHandler.current
    var showSupportThanks by rememberSaveable { mutableStateOf(false) }
    var showOfficialAccount by rememberSaveable { mutableStateOf(false) }

    val backdrop = rememberLayerBackdrop()
    var isOs3Effect by remember { mutableStateOf(true) }
    var showTextureSet by remember { mutableStateOf(false) }
    var blurRadius by remember { mutableFloatStateOf(60f) }
    var noiseCoefficient by remember { mutableFloatStateOf(BlurDefaults.NoiseCoefficient) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    val scrollPadding = pageContentPadding(
        padding,
        padding,
        isWideScreen,
        extraStart = WindowInsets.displayCutout.asPaddingValues().calculateLeftPadding(LayoutDirection.Ltr),
        extraEnd = WindowInsets.displayCutout.asPaddingValues().calculateRightPadding(LayoutDirection.Ltr),
    )
    val density = LocalDensity.current
    val formerIconSize = 200.dp
    val titleTopPadding = scrollPadding.calculateTopPadding() + 40.dp + 52.dp
    var titleBlockHeight by remember { mutableStateOf(64.dp) }
    // Preserve the original icon slot, label spacing and gap above the cards.
    val cardSpacerHeight = formerIconSize + titleBlockHeight + 12.dp + 40.dp + 52.dp + 126.dp
    val titleBlockTop = with(density) {
        (titleTopPadding + (formerIconSize - titleBlockHeight) / 2).roundToPx()
    }
    val cardsTop by remember(lazyListState) {
        derivedStateOf {
            val layout = lazyListState.layoutInfo
            val spacer = layout.visibleItemsInfo.firstOrNull { it.index == 0 }
            spacer?.let { it.offset + it.size + layout.beforeContentPadding } ?: 0
        }
    }
    val isInDark = isInDarkTheme()
    var blurEnable by remember { mutableStateOf(isRenderEffectSupported()) }
    val dynamicBackground = remember { mutableStateOf(isRuntimeShaderSupported()) }
    val effectBackground = remember { mutableStateOf(isRuntimeShaderSupported()) }

    val surface = colorScheme.surface.copy(alpha = 0.6f)
    val blendConfigs = remember(isInDark) {
        mapOf(
            // No blend
            "Default" to if (isInDark) ColorBlendToken.Overlay_Thin_Light else ColorBlendToken.Pured_Regular_Light,
            "None" to emptyList(),
            // Standard SkBlendMode (GPU hardware)
            "SrcOver" to listOf(BlendColorEntry(surface, BlurBlendMode.SrcOver)),
            "Screen" to listOf(BlendColorEntry(surface, BlurBlendMode.Screen)),
            "Multiply" to listOf(BlendColorEntry(surface, BlurBlendMode.Multiply)),
            "Overlay" to listOf(BlendColorEntry(surface, BlurBlendMode.Overlay)),
            "Soft Light" to listOf(BlendColorEntry(surface, BlurBlendMode.SoftLight)),
            // Xiaomi custom modes (runtime shader)
            "Linear Light" to listOf(BlendColorEntry(surface, BlurBlendMode.LinearLight)),
            "Linear Light Grey" to listOf(BlendColorEntry(surface, BlurBlendMode.LinearLightWithGreyscale)),
            "Linear Light Lab" to listOf(BlendColorEntry(surface, BlurBlendMode.LinearLightLab)),
            "Lab Lighten" to listOf(BlendColorEntry(surface, BlurBlendMode.LabLightenWithGreyscale)),
            "Lab Darken" to listOf(BlendColorEntry(surface, BlurBlendMode.LabDarkenWithGreyscale)),
            "MI Difference" to listOf(BlendColorEntry(surface, BlurBlendMode.MiDifference)),
            "MI Color Dodge" to listOf(BlendColorEntry(surface, BlurBlendMode.MiColorDodge)),
            "MI Color Burn" to listOf(BlendColorEntry(surface, BlurBlendMode.MiColorBurn)),
            "Plus Lighter" to listOf(BlendColorEntry(surface, BlurBlendMode.PlusLighter)),
            "Plus Darker" to listOf(BlendColorEntry(surface, BlurBlendMode.PlusDarker)),
        )
    }
    val configEntries = blendConfigs.entries.toList()
    var blendModeIndex by remember { mutableIntStateOf(0) }
    val currentConfigValue = configEntries.getOrNull(blendModeIndex)?.value ?: emptyList()
    val titleBlend = remember(isInDark) {
        if (isInDark) {
            listOf(
                BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
            )
        }
    }

    BgEffectBackground(
        dynamicBackground = dynamicBackground.value,
        isOs3Effect = isOs3Effect,
        modifier = Modifier.fillMaxSize(),
        bgModifier = Modifier.layerBackdrop(backdrop),
        effectBackground = effectBackground.value,
        alpha = { 1f - scrollProgress() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .zIndex(1f)
                .drawWithContent {
                    val visibleBottom = cardsTop.toFloat().coerceIn(0f, size.height)
                    if (visibleBottom > 0f) {
                        // Reveal the title only above the leading edge of the cards.
                        clipRect(bottom = visibleBottom) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
                .padding(
                    top = titleTopPadding,
                    start = scrollPadding.calculateLeftPadding(LayoutDirection.Ltr) + 12.dp,
                    end = scrollPadding.calculateRightPadding(LayoutDirection.Ltr) + 12.dp,
                )
                .height(formerIconSize),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .onSizeChanged { titleBlockHeight = with(density) { it.height.toDp() } }
                    .semantics { if (cardsTop <= titleBlockTop) hideFromAccessibility() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.app_name) + if (BuildConfig.FREEZER_TYPE == "CI") " - CI" else "",
                    modifier = Modifier.padding(bottom = 5.dp).textureBlur(
                        backdrop = backdrop,
                        shape = SmoothRoundedCornerShape(16.dp),
                        blurRadius = 150f,
                        noiseCoefficient = noiseCoefficient,
                        colors = BlurColors(blendColors = titleBlend),
                        contentBlendMode = ComposeBlendMode.DstIn,
                        enabled = blurEnable,
                    ),
                    color = colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 35.sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = BuildConfig.VERSION_NAME,
                    color = colorScheme.onSurfaceVariantSummary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        LazyColumn(
            state = lazyListState,
            modifier = Modifier.fillMaxSize().pageScrollModifiers(
                appState.enableScrollEndHaptic,
                true,
                topAppBarScrollBehavior,
            ),
            contentPadding = PaddingValues(
                top = scrollPadding.calculateTopPadding(),
                start = scrollPadding.calculateLeftPadding(LayoutDirection.Ltr),
                end = scrollPadding.calculateRightPadding(LayoutDirection.Ltr),
            ),
        ) {
            item(key = "titleSpacer") {
                Spacer(
                    modifier = Modifier
                        .height(cardSpacerHeight)
                        .onSizeChanged { onHeaderHeightChanged(it.height) },
                )
            }

            item(key = "about") {
                Column(
                    modifier = Modifier
                        .fillParentMaxHeight()
                        .padding(bottom = scrollPadding.calculateBottomPadding()),
                ) {
                    Card(
                        modifier = Modifier.padding(horizontal = 12.dp)
                            .textureBlur(
                                backdrop = backdrop,
                                shape = SmoothRoundedCornerShape(16.dp),
                                blurRadius = blurRadius,
                                noiseCoefficient = noiseCoefficient,
                                colors = BlurColors(
                                    blendColors = currentConfigValue,
                                    brightness = brightness,
                                    contrast = contrast,
                                    saturation = saturation,
                                ),
                                enabled = blurEnable && isInDark,
                            ),
                        colors = CardDefaults.defaultColors(
                            if (blurEnable && isInDark) Color.Transparent else colorScheme.surfaceContainer,
                            Color.Transparent,
                        ),
                    ) {
                        BasicComponent(
                            title = "网盘下载",
                            summary = if (GlobalVars.globalSettings.showSettingHints) "点击跳转浏览器，下载最新版本" else null,
                            endActions = {
                                Icon(
                                    imageVector = MiuixIcons.Link,
                                    tint = colorScheme.onSurface,
                                    contentDescription = null
                                )
                            },
                            onClick = { uriHandler.openUri("https://pan.quark.cn/s/0e674481a3f1") },
                        )
                        BasicComponent(
                            title = stringResource(R.string.about_reference_project),
                            summary = if (GlobalVars.globalSettings.showSettingHints) stringResource(R.string.about_reference_project_summary) else null,
                            endActions = {
                                Icon(
                                    imageVector = MiuixIcons.Link,
                                    tint = colorScheme.onSurface,
                                    contentDescription = null
                                )
                            },
                            onClick = { uriHandler.openUri("https://github.com/Freezer-Team/Cirno") },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.about_follow_author_coolapk),
                            onClick = { uriHandler.openUri("https://www.coolapk.com/u/1721862?from=qr") },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.about_wechat_official_account),
                            onClick = { showOfficialAccount = true },
                        )
                    }
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(top = 12.dp)
                            .textureBlur(
                                backdrop = backdrop,
                                shape = SmoothRoundedCornerShape(16.dp),
                                blurRadius = blurRadius,
                                noiseCoefficient = noiseCoefficient,
                                colors = BlurColors(
                                    blendColors = currentConfigValue,
                                    brightness = brightness,
                                    contrast = contrast,
                                    saturation = saturation,
                                ),
                                enabled = blurEnable && isInDark,
                            ),
                        colors = CardDefaults.defaultColors(
                            if (blurEnable && isInDark) Color.Transparent else colorScheme.surfaceContainer,
                            Color.Transparent,
                        ),
                    ) {
                        ArrowPreference(
                            title = stringResource(R.string.about_sponsor_support),
                            onClick = { showSupportThanks = true },
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
        VerticalScrollBar(
            adapter = rememberScrollBarAdapter(lazyListState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            trackPadding = scrollPadding,
        )
    }

    OverlayDialog(
        show = showOfficialAccount,
        title = stringResource(R.string.about_wechat_official_account),
        onDismissRequest = { showOfficialAccount = false },
    ) {
        val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(R.drawable.about_wechat_official_account_qr),
                contentDescription = stringResource(R.string.about_wechat_official_account_qr_description),
                modifier = Modifier.heightIn(max = minOf(windowHeight * 0.55f, 420.dp))
                    .aspectRatio(1129f / 1505f),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.ok),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = { showOfficialAccount = false },
        )
    }

    OverlayDialog(
        show = showSupportThanks,
        title = stringResource(R.string.about_support_thanks),
        onDismissRequest = { showSupportThanks = false },
    ) {
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.ok),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = { showSupportThanks = false },
        )
    }

    OverlayBottomSheet(
        show = showTextureSet,
        title = "Texture Set",
        onDismissRequest = {
            showTextureSet = false
        },
        insideMargin = DpSize(0.dp, 0.dp),
    ) {
        LazyColumn {
            item {
                Card {
                    BasicComponent(
                        title = "Effect Background Enabled",
                        endActions = {
                            Switch(
                                effectBackground.value,
                                {
                                    effectBackground.value = it
                                },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )
                    BasicComponent(
                        title = "Dynamic Background Enabled",
                        endActions = {
                            Switch(
                                dynamicBackground.value,
                                {
                                    dynamicBackground.value = it
                                },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )
                    BasicComponent(
                        title = "Blur Enable",
                        endActions = {
                            Switch(
                                blurEnable,
                                {
                                    blurEnable = it
                                },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )
                    // Blur radius
                    BasicComponent(
                        title = "Blur Radius",
                        endActions = { ValueText("${blurRadius.toInt()}") },
                        bottomAction = {
                            Slider(
                                value = blurRadius / 200f,
                                onValueChange = { blurRadius = it * 200f },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )

                    // Noise
                    BasicComponent(
                        title = "Noise",
                        endActions = { ValueText("${(noiseCoefficient * 10000).toInt() / 10000f}") },
                        bottomAction = {
                            Slider(
                                value = noiseCoefficient / 0.1f,
                                onValueChange = { noiseCoefficient = it * 0.1f },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )

                    // Brightness
                    BasicComponent(
                        title = "Brightness",
                        endActions = { ValueText("${(brightness * 100).toInt() / 100f}") },
                        bottomAction = {
                            Slider(
                                value = (brightness + 1f) / 2f,
                                onValueChange = { brightness = it * 2f - 1f },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )

                    // Contrast
                    BasicComponent(
                        title = "Contrast",
                        endActions = { ValueText("${(contrast * 100).toInt() / 100f}") },
                        bottomAction = {
                            Slider(
                                value = contrast / 3f,
                                onValueChange = { contrast = it * 3f },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )

                    // Saturation
                    BasicComponent(
                        title = "Saturation",
                        endActions = { ValueText("${(saturation * 100).toInt() / 100f}") },
                        bottomAction = {
                            Slider(
                                value = saturation / 3f,
                                onValueChange = { saturation = it * 3f },
                            )
                        },
                        insideMargin = PaddingValues(16.dp, 16.dp, 16.dp, 0.dp),
                    )

                    // Blend mode
                    val currentConfigName = configEntries.getOrNull(blendModeIndex)?.key ?: "Default"
                    val modeId = blendConfigs[currentConfigName]
                    BasicComponent(
                        title = "Blend Mode",
                        endActions = {
                            ValueText(currentConfigName + if (modeId != null) " ($modeId)" else "")
                        },
                        bottomAction = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                TextButton(
                                    text = "Prev",
                                    onClick = {
                                        blendModeIndex = (blendModeIndex - 1 + blendConfigs.size) % blendConfigs.size
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "Next",
                                    onClick = {
                                        blendModeIndex = (blendModeIndex + 1) % blendConfigs.size
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()))
                }
            }
        }
    }
}

@Suppress("FunctionName")
@Composable
private fun ValueText(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.body2.fontSize,
        color = colorScheme.onSurfaceVariantActions,
    )
}
