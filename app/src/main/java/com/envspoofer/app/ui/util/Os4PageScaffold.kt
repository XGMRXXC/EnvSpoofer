package com.envspoofer.app.ui.util

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.IosTypography
import kotlin.math.roundToInt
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
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Os4PageScaffold(
    title: String,
    extraBottomPadding: Dp = 0.dp,
    onBack: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    topBarBottomContent: (@Composable (backdrop: LayerBackdrop?, listState: LazyListState, scrollBehavior: ScrollBehavior) -> Unit)? = null,
    floatingActionButton: @Composable () -> Unit = {},
    dialogs: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val localTitle = AppLanguage.translate(title, LocalAppLanguage.current)
    val glasmio = isGlasmioUi()
    val os4 = LocalOs4Ui.current
    val blurEnabled = LocalBlurEnabled.current
    val scrollBehavior = MiuixScrollBehavior()
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    if (glasmio) {
        val density = LocalDensity.current
        val hasPinnedBottomContent = topBarBottomContent != null
        val largeTitleHeightPx = remember(density) { with(density) { 46.dp.toPx() } }
        var pinnedCollapseOffsetPx by remember { mutableFloatStateOf(0f) }

        val listCollapseProgress by remember(listState, largeTitleHeightPx) {
            derivedStateOf {
                when {
                    listState.firstVisibleItemIndex > 0 -> 1f
                    else -> (listState.firstVisibleItemScrollOffset / largeTitleHeightPx).coerceIn(0f, 1f)
                }
            }
        }
        val collapseProgressProvider: () -> Float = if (hasPinnedBottomContent) {
            { (pinnedCollapseOffsetPx / largeTitleHeightPx).coerceIn(0f, 1f) }
        } else {
            { listCollapseProgress }
        }
        val pinnedNestedScroll = remember(hasPinnedBottomContent, largeTitleHeightPx) {
            if (!hasPinnedBottomContent) {
                null
            } else {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (available.y < 0f && pinnedCollapseOffsetPx < largeTitleHeightPx) {
                            val consumed = minOf(-available.y, largeTitleHeightPx - pinnedCollapseOffsetPx)
                            pinnedCollapseOffsetPx += consumed
                            return Offset(0f, -consumed)
                        }
                        return Offset.Zero
                    }

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource,
                    ): Offset {
                        if (available.y > 0f && pinnedCollapseOffsetPx > 0f) {
                            val used = minOf(available.y, pinnedCollapseOffsetPx)
                            pinnedCollapseOffsetPx -= used
                            return Offset(0f, used)
                        }
                        return Offset.Zero
                    }
                }
            }
        }

        GlasmioScaffold(
            edgeBlur = blurEnabled,
            containerColor = GlasmioTheme.colors.groupedBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
                    GlasmioTopBar(
                        title = localTitle,
                        style = GlasmioTopBarStyle.Default,
                        collapseProgressProvider = collapseProgressProvider,
                        navigation = if (onBack != null) {
                            {
                                GlasmioIconButton(onClick = onBack) {
                                    SfIcon(
                                        symbol = SfSymbol.ChevronBack,
                                        contentDescription = "返回",
                                        size = 19.dp,
                                        tint = GlasmioTheme.colors.content,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        actions = actions,
                    )
                    if (hasPinnedBottomContent) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clipToBounds()
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints)
                                    val targetHeight = (placeable.height - pinnedCollapseOffsetPx)
                                        .roundToInt()
                                        .coerceAtLeast(0)
                                    layout(placeable.width, targetHeight) {
                                        placeable.placeRelative(0, targetHeight - placeable.height)
                                    }
                                },
                        ) {
                            MaterialText(
                                text = localTitle,
                                style = IosTypography.largeTitle,
                                color = GlasmioTheme.colors.content,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp)
                                    .graphicsLayer {
                                        alpha = (1f - collapseProgressProvider() * 1.35f).coerceIn(0f, 1f)
                                    },
                            )
                        }
                    }
                    topBarBottomContent?.invoke(null, listState, scrollBehavior)
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                GlasmioOverscrollHost {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (pinnedNestedScroll != null) {
                                    Modifier.nestedScroll(pinnedNestedScroll)
                                } else {
                                    Modifier
                                },
                            ),
                        contentPadding = PaddingValues(
                            top = innerPadding.calculateTopPadding() + if (hasPinnedBottomContent) 8.dp else 2.dp,
                            bottom = maxOf(innerPadding.calculateBottomPadding(), extraBottomPadding, navBottom, imeBottom) + 16.dp,
                            start = 16.dp,
                            end = 16.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!hasPinnedBottomContent) {
                            item(key = "__glasmio_large_title__") {
                                MaterialText(
                                    text = localTitle,
                                    style = IosTypography.largeTitle,
                                    color = GlasmioTheme.colors.content,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp, bottom = 4.dp)
                                        .graphicsLayer {
                                            alpha = (1f - listCollapseProgress * 1.35f).coerceIn(0f, 1f)
                                        },
                                )
                            }
                        }
                        content()
                    }
                }
                dialogs()
            }
        }
        return
    }

    val backdrop = rememberBlurBackdrop()
    val effectiveBackdrop = if (blurEnabled) backdrop else null
    val backIcon = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }

    CompositionLocalProvider(LocalPageBackdrop provides effectiveBackdrop) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                floatingActionButton = floatingActionButton,
                topBar = {
                    if (os4) {
                        val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
                        GlassTopAppBar(
                            title = localTitle,
                            scrollBehavior = scrollBehavior,
                            backdrop = effectiveBackdrop,
                            progressiveBlur = blurEnabled,
                            bandBrush = GlassTopAppBarDefaults.bandBrush(MiuixTheme.colorScheme.surface),
                            style = GlassDefaults.style(isInDarkTheme()),
                            stroke = GlassEdgeStrokes.forTheme(
                                isDark = isDark,
                                light = GlassEdgeStrokes.MiddleLight,
                                dark = GlassEdgeStrokes.MiddleDark,
                            ),
                            expandable = true,
                            navigationIcon = {
                                if (onBack != null) {
                                    GlassIconButton(onClick = onBack) {
                                        Icon(
                                            imageVector = backIcon,
                                            contentDescription = "返回",
                                            tint = MiuixTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                            },
                            actions = actions,
                            bottomContent = {
                                topBarBottomContent?.invoke(effectiveBackdrop, listState, scrollBehavior)
                            },
                        )
                    } else {
                        TopAppBar(
                            title = localTitle,
                            scrollBehavior = scrollBehavior,
                            actions = actions,
                            bottomContent = {
                                topBarBottomContent?.invoke(null, listState, scrollBehavior)
                            },
                        )
                    }
                },
                contentWindowInsets = pageContentWindowInsets(),
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (effectiveBackdrop != null) Modifier.layerBackdrop(effectiveBackdrop) else Modifier),
                ) {
                    LazyColumn(
                        state = listState,
                        overscrollEffect = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .pageScrollModifiers(scrollBehavior),
                        contentPadding = PaddingValues(
                            top = innerPadding.calculateTopPadding() + 8.dp,
                            bottom = maxOf(innerPadding.calculateBottomPadding(), extraBottomPadding, imeBottom) + 16.dp,
                            start = 12.dp,
                            end = 12.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = content,
                    )
                }
            }
            dialogs()
        }
    }
}
