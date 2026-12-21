package com.envspoofer.app.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.BuildConfig
import com.envspoofer.app.R
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.ui.component.effect.BgEffectBackground
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.AppToast
import com.envspoofer.app.ui.util.AppUpdateLog
import com.envspoofer.app.ui.util.LocalBlurEnabled
import com.envspoofer.app.ui.util.LocalOs4Ui
import com.envspoofer.app.ui.util.LocalPageBackdrop
import com.envspoofer.app.ui.util.Os4ArrowPreference
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Text
import com.envspoofer.app.ui.util.isGlasmioUi
import com.envspoofer.app.ui.util.isInDarkTheme
import com.envspoofer.app.ui.util.pageContentWindowInsets
import com.envspoofer.app.ui.util.pageScrollModifiers
import com.envspoofer.app.ui.util.rememberBlurBackdrop
import com.envspoofer.app.ui.util.rememberCombinedBackdrop
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.scaffold.GlasmioOverscrollHost
import io.github.neoruaa.glasmio.scaffold.GlasmioScaffold
import io.github.neoruaa.glasmio.ui.GlasmioIconButton
import io.github.neoruaa.glasmio.ui.GlasmioTopBar
import io.github.neoruaa.glasmio.ui.GlasmioTopBarStyle
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

@OptIn(ExperimentalScrollBarApi::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    extraBottomPadding: Dp = 0.dp,
) {
    val context = LocalContext.current
    val appLanguage by ConfigRepository.appLanguage.collectAsState()
    val config by ConfigRepository.state.collectAsState()
    val english = AppLanguage.isEnglish(appLanguage)
    fun l(zh: String, en: String): String = AppLanguage.choose(appLanguage, zh, en)

    val glasmio = isGlasmioUi()
    val os4 = LocalOs4Ui.current
    val blurEnabled = LocalBlurEnabled.current
    val shaderSupported = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRuntimeShaderSupported()
    }

    val lazyListState = rememberLazyListState()
    val topAppBarScrollBehavior = MiuixScrollBehavior()
    val scrollProgress by remember {
        derivedStateOf {
            when {
                lazyListState.firstVisibleItemIndex > 0 -> 1f
                else -> {
                    val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "logoSpacer" }
                    if (spacer != null && spacer.size > 0) {
                        (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }
    val collapsed by remember { derivedStateOf { scrollProgress >= 0.99f } }
    val showTitle by remember { derivedStateOf { scrollProgress >= 0.45f } }
    val titleAlpha by animateFloatAsState(
        targetValue = if (showTitle) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "aboutTitleAlpha",
    )

    val isOs3Effect = true
    val dynamicBackground = shaderSupported
    val isFullScreenBackground = true

    val updates = remember(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME) {
        AppUpdateLog.recent(limit = 5)
    }
    val hookModeText = l("Zygisk Next + LSPlant", "Zygisk Next + LSPlant")
    val themeName = if (glasmio) "Glasmio" else if (os4) "Miuix OS4" else "Miuix"
    val primaryAbi = remember { Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a" }
    val androidLabel = remember { "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" }
    val appTitle = if (english) "EnvSpoofer" else stringResource(R.string.app_name)
    val versionLine = if (english) {
        String.format(Locale.US, "v%s (%d)", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    } else {
        String.format(Locale.US, "v%s (%d)", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }

    val specItems = remember(versionLine, hookModeText, androidLabel, primaryAbi, themeName, appLanguage) {
        listOf(
            l("版本", "Version") to versionLine,
            l("运行模式", "Hook Mode") to hookModeText,
            l("系统版本", "Android") to androidLabel,
            l("指令集", "ABI") to primaryAbi,
            l("界面主题", "UI Theme") to themeName,
            l("应用包名", "Package") to BuildConfig.APPLICATION_ID,
        )
    }

    fun copyDiagnostics() {
        val summary = buildString {
            appendLine("EnvSpoofer $versionLine")
            appendLine("Package: ${BuildConfig.APPLICATION_ID}")
            appendLine("Mode: $hookModeText")
            appendLine("Android: $androidLabel")
            appendLine("ABI: $primaryAbi")
            appendLine("Theme: $themeName")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        }.trim()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("EnvSpoofer Diagnostics", summary))
        AppToast.makeText(context, l("已复制环境信息", "Diagnostics copied"), Toast.LENGTH_SHORT).show()
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    if (glasmio) {
        GlasmioScaffold(
            edgeBlur = blurEnabled,
            containerColor = GlasmioTheme.colors.groupedBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Box(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
                    GlasmioTopBar(
                        title = l("关于", "About"),
                        style = GlasmioTopBarStyle.Default,
                        collapseProgressProvider = { titleAlpha },
                        navigation = {
                            GlasmioIconButton(onClick = onBack) {
                                SfIcon(
                                    symbol = SfSymbol.ChevronBack,
                                    contentDescription = l("返回", "Back"),
                                    size = 19.dp,
                                    tint = GlasmioTheme.colors.content,
                                )
                            }
                        },
                    )
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                AboutHeroLayout(
                    glasmio = true,
                    appTitle = appTitle,
                    versionLine = versionLine,
                    subtitle = l("LSPosed 环境伪装模块", "LSPosed environment spoofing module"),
                    dynamicBackground = dynamicBackground,
                    isOs3Effect = isOs3Effect,
                    isFullScreenBackground = isFullScreenBackground,
                    scrollProgressProvider = { scrollProgress },
                    lazyListState = lazyListState,
                    topAppBarScrollBehavior = topAppBarScrollBehavior,
                    contentPadding = PaddingValues(
                        top = innerPadding.calculateTopPadding(),
                        bottom = maxOf(innerPadding.calculateBottomPadding(), extraBottomPadding, navBottom) + 20.dp,
                    ),
                    logoTopPadding = innerPadding.calculateTopPadding() + 56.dp,
                    bgBackdrop = null,
                    showScrollBar = false,
                    specItems = specItems,
                    onCopyDiagnostics = ::copyDiagnostics,
                    updates = updates,
                    english = english,
                    l = ::l,
                )
            }
        }
        return
    }

    val contentBackdrop = rememberBlurBackdrop()
    val barBackdrop = if (contentBackdrop != null) rememberLayerBackdrop() else null
    val overlayBackdrop = if (contentBackdrop != null && barBackdrop != null) {
        rememberCombinedBackdrop(contentBackdrop, barBackdrop)
    } else {
        null
    }
    val heroBgBackdrop = rememberBlurBackdrop()
    val backIcon = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val blurActive = contentBackdrop != null && collapsed

    CompositionLocalProvider(LocalPageBackdrop provides (overlayBackdrop ?: contentBackdrop)) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
                    Box(modifier = if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier) {
                        if (os4) {
                            GlassTopAppBar(
                                title = l("关于", "About"),
                                isContentScrolled = collapsed,
                                expandable = false,
                                scrollBehavior = topAppBarScrollBehavior,
                                backdrop = if (blurActive) contentBackdrop else null,
                                progressiveBlur = blurActive,
                                bandBrush = GlassTopAppBarDefaults.bandBrush(MiuixTheme.colorScheme.surface),
                                style = GlassDefaults.style(isInDarkTheme()),
                                stroke = GlassEdgeStrokes.forTheme(
                                    isDark = isDark,
                                    light = GlassEdgeStrokes.MiddleLight,
                                    dark = GlassEdgeStrokes.MiddleDark,
                                ),
                                titleAlpha = { titleAlpha },
                                backgroundAlpha = { scrollProgress },
                                navigationIcon = {
                                    GlassIconButton(onClick = onBack) {
                                        Icon(
                                            imageVector = backIcon,
                                            contentDescription = l("返回", "Back"),
                                            tint = MiuixTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                },
                            )
                        } else {
                            SmallTopAppBar(
                                title = l("关于", "About"),
                                color = if (collapsed) MiuixTheme.colorScheme.surface else Color.Transparent,
                                titleColor = MiuixTheme.colorScheme.onSurface.copy(alpha = titleAlpha),
                                scrollBehavior = topAppBarScrollBehavior,
                                navigationIcon = {
                                    GlassIconButton(onClick = onBack) {
                                        Icon(
                                            imageVector = backIcon,
                                            contentDescription = l("返回", "Back"),
                                            tint = MiuixTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                },
                contentWindowInsets = pageContentWindowInsets(),
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (contentBackdrop != null) Modifier.layerBackdrop(contentBackdrop) else Modifier),
                ) {
                    AboutHeroLayout(
                        glasmio = false,
                        appTitle = appTitle,
                        versionLine = versionLine,
                        subtitle = l("LSPosed 环境伪装模块", "LSPosed environment spoofing module"),
                        dynamicBackground = dynamicBackground,
                        isOs3Effect = isOs3Effect,
                        isFullScreenBackground = isFullScreenBackground,
                        scrollProgressProvider = { scrollProgress },
                        lazyListState = lazyListState,
                        topAppBarScrollBehavior = topAppBarScrollBehavior,
                        contentPadding = PaddingValues(
                            top = innerPadding.calculateTopPadding(),
                            bottom = maxOf(innerPadding.calculateBottomPadding(), extraBottomPadding, navBottom) + 20.dp,
                        ),
                        logoTopPadding = innerPadding.calculateTopPadding() + 56.dp,
                        bgBackdrop = heroBgBackdrop,
                        showScrollBar = true,
                        specItems = specItems,
                        onCopyDiagnostics = ::copyDiagnostics,
                        updates = updates,
                        english = english,
                        l = ::l,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalScrollBarApi::class)
@Composable
private fun AboutHeroLayout(
    glasmio: Boolean,
    appTitle: String,
    versionLine: String,
    subtitle: String,
    dynamicBackground: Boolean,
    isOs3Effect: Boolean,
    isFullScreenBackground: Boolean,
    scrollProgressProvider: () -> Float,
    lazyListState: LazyListState,
    topAppBarScrollBehavior: ScrollBehavior,
    contentPadding: PaddingValues,
    logoTopPadding: Dp,
    bgBackdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop?,
    showScrollBar: Boolean,
    specItems: List<Pair<String, String>>,
    onCopyDiagnostics: () -> Unit,
    updates: List<com.envspoofer.app.ui.util.AppUpdateEntry>,
    english: Boolean,
    l: (String, String) -> String,
) {
    val isInDark = isInDarkTheme()
    val logoBlend = remember(isInDark) {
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
    val logoHeightPx = remember { mutableIntStateOf(0) }
    val scrollListPadding = remember(contentPadding) {
        PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = contentPadding.calculateTopPadding(),
            bottom = 0.dp,
        )
    }

    BgEffectBackground(
        dynamicBackground = dynamicBackground,
        isOs3Effect = isOs3Effect,
        isFullSize = isFullScreenBackground,
        modifier = Modifier.fillMaxSize(),
        bgModifier = if (bgBackdrop != null) Modifier.layerBackdrop(bgBackdrop) else Modifier,
        alpha = { 1f - scrollProgressProvider() },
    ) {
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                // Hero header (measured first so logoSpacer matches its height in one pass)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = logoTopPadding, start = 24.dp, end = 24.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(88.dp)
                            .graphicsLayer {
                                val iconProgress = ((scrollProgressProvider() - 0.35f) / 0.15f).coerceIn(0f, 1f)
                                alpha = 1f - iconProgress
                                scaleX = 1f - (iconProgress * 0.05f)
                                scaleY = 1f - (iconProgress * 0.05f)
                            }
                            .then(
                                if (glasmio) {
                                    Modifier
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(Color(0xFF1A6BFF))
                                } else {
                                    Modifier.squircleSurface(Color(0xFF1A6BFF), cornerRadius = 24.dp)
                                },
                            ),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = appTitle,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Text(
                        modifier = Modifier
                            .padding(top = 14.dp, bottom = 4.dp)
                            .graphicsLayer {
                                val titleProgress = ((scrollProgressProvider() - 0.20f) / 0.15f).coerceIn(0f, 1f)
                                alpha = 1f - titleProgress
                                scaleX = 1f - (titleProgress * 0.05f)
                                scaleY = 1f - (titleProgress * 0.05f)
                            }
                            .then(
                                if (!glasmio && bgBackdrop != null) {
                                    Modifier.textureBlur(
                                        backdrop = bgBackdrop,
                                        shape = RoundedCornerShape(16.dp),
                                        blurRadius = 100f,
                                        noiseCoefficient = BlurDefaults.NoiseCoefficient,
                                        colors = BlurDefaults.blurColors(blendColors = logoBlend),
                                        contentBlendMode = ComposeBlendMode.DstIn,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        text = appTitle,
                        color = if (glasmio) GlasmioTheme.colors.content else MiuixTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 32.sp,
                    )
                    Text(
                        modifier = Modifier
                            .graphicsLayer {
                                val versionProgress = ((scrollProgressProvider() - 0.05f) / 0.15f).coerceIn(0f, 1f)
                                alpha = 1f - versionProgress
                                scaleX = 1f - (versionProgress * 0.05f)
                                scaleY = 1f - (versionProgress * 0.05f)
                            },
                        color = if (glasmio) {
                            GlasmioTheme.colors.secondaryContent
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        text = versionLine,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .graphicsLayer {
                                val subProgress = ((scrollProgressProvider() - 0.02f) / 0.15f).coerceIn(0f, 1f)
                                alpha = 1f - subProgress
                                scaleX = 1f - (subProgress * 0.05f)
                                scaleY = 1f - (subProgress * 0.05f)
                            },
                        color = if (glasmio) {
                            GlasmioTheme.colors.secondaryContent
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        text = subtitle,
                        fontSize = 12.sp,
                    )
                }

                // Scrollable content area
                Box(modifier = Modifier.fillMaxSize()) {
                    val listBody: @Composable () -> Unit = {
                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (!glasmio) Modifier.pageScrollModifiers(topAppBarScrollBehavior) else Modifier),
                            overscrollEffect = null,
                            contentPadding = scrollListPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item(key = "logoSpacer") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .layout { measurable, constraints ->
                                            val totalHeight = (
                                                logoHeightPx.intValue -
                                                    contentPadding.calculateTopPadding().roundToPx() +
                                                    56.dp.roundToPx()
                                                ).coerceAtLeast(0)
                                            val placeable = measurable.measure(
                                                constraints.copy(minHeight = totalHeight, maxHeight = totalHeight),
                                            )
                                            layout(placeable.width, placeable.height) {
                                                placeable.place(0, 0)
                                            }
                                        },
                                )
                            }

                            // HyperOS "My Device" 2-column spec grid
                            item(key = "spec_grid") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    specItems.chunked(2).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            pair.forEach { (label, value) ->
                                                AboutSpecTile(
                                                    glasmio = glasmio,
                                                    label = label,
                                                    value = value,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (pair.size == 1) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }

                            // Actions card
                            item(key = "about_actions") {
                                AboutSurfaceCard(glasmio = glasmio, modifier = Modifier.fillMaxWidth()) {
                                    Os4ArrowPreference(
                                        title = l("复制环境信息", "Copy Diagnostics"),
                                        summary = l("复制版本、模式与设备参数", "Copy version, mode, and device info"),
                                        onClick = onCopyDiagnostics,
                                    )
                                }
                            }

                            item(key = "about_updates_title") {
                                Os4SmallTitle(text = l("最近 5 个版本", "Recent 5 Versions"))
                            }

                            items(updates, key = { "update_${it.versionCode}" }) { entry ->
                                AboutSurfaceCard(glasmio = glasmio, modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    text = entry.versionName,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (glasmio) GlasmioTheme.colors.content else MiuixTheme.colorScheme.onSurface,
                                                )
                                                if (entry.versionCode == BuildConfig.VERSION_CODE) {
                                                    Text(
                                                        text = l("当前版本", "Current"),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (glasmio) GlasmioTheme.colors.accent else MiuixTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "Build ${entry.versionCode}",
                                                fontSize = 11.sp,
                                                color = if (glasmio) {
                                                    GlasmioTheme.colors.secondaryContent
                                                } else {
                                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                },
                                            )
                                        }
                                        val notes = if (english && entry.notesEn.isNotEmpty()) entry.notesEn else entry.notes
                                        notes.forEach { note ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = "•",
                                                    fontSize = 13.sp,
                                                    color = if (glasmio) GlasmioTheme.colors.accent else MiuixTheme.colorScheme.primary,
                                                )
                                                Text(
                                                    text = note,
                                                    fontSize = 13.sp,
                                                    color = if (glasmio) {
                                                        GlasmioTheme.colors.secondaryContent
                                                    } else {
                                                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    },
                                                    lineHeight = 19.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "about_footer") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = contentPadding.calculateBottomPadding()),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "EnvSpoofer · ${BuildConfig.APPLICATION_ID}",
                                        fontSize = 11.sp,
                                        color = if (glasmio) {
                                            GlasmioTheme.colors.secondaryContent
                                        } else {
                                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (glasmio) {
                        GlasmioOverscrollHost { listBody() }
                    } else {
                        listBody()
                    }

                    if (showScrollBar && !glasmio) {
                        VerticalScrollBar(
                            adapter = rememberScrollBarAdapter(lazyListState),
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight(),
                            trackPadding = contentPadding,
                            topAppBarScrollBehavior = topAppBarScrollBehavior,
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val relaxed = constraints.copy(minWidth = 0, minHeight = 0)
            val logoPlaceable = measurables[0].measure(relaxed)
            if (logoHeightPx.intValue != logoPlaceable.height) {
                logoHeightPx.intValue = logoPlaceable.height
            }
            val listPlaceable = measurables[1].measure(relaxed)
            val width = constraints.constrainWidth(maxOf(logoPlaceable.width, listPlaceable.width))
            val height = constraints.constrainHeight(maxOf(logoPlaceable.height, listPlaceable.height))
            layout(width, height) {
                logoPlaceable.placeRelative(0, 0)
                listPlaceable.placeRelative(0, 0)
            }
        }
    }
}

@Composable
private fun AboutSurfaceCard(
    glasmio: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (glasmio) {
        Os4Card(modifier = modifier, content = content)
    } else {
        GlassCard(modifier = modifier, content = content)
    }
}

@Composable
private fun AboutSpecTile(
    glasmio: Boolean,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    AboutSurfaceCard(glasmio = glasmio, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                color = if (glasmio) {
                    GlasmioTheme.colors.secondaryContent
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (glasmio) GlasmioTheme.colors.content else MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
