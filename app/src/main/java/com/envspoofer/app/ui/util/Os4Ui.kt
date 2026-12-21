package com.envspoofer.app.ui.util

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

enum class UiStyle { MIUIX, GLASMIO }

val LocalUiStyle = staticCompositionLocalOf { UiStyle.MIUIX }

@Composable
@ReadOnlyComposable
fun isGlasmioUi(): Boolean = LocalUiStyle.current == UiStyle.GLASMIO

val LocalOs4Ui = staticCompositionLocalOf { false }

val LocalBlurEnabled = staticCompositionLocalOf { true }

val LocalCardHighlight = staticCompositionLocalOf { true }

val LocalSimplifiedUi = staticCompositionLocalOf { false }

val LocalPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
@ReadOnlyComposable
fun isInDarkTheme(): Boolean {
    val surface = MiuixTheme.colorScheme.surface
    val luminance = 0.2126f * surface.red + 0.7152f * surface.green + 0.0722f * surface.blue
    return luminance < 0.5f
}

private class SurfaceBackdrop(private val color: Color) : Backdrop {
    override val isCoordinatesDependent: Boolean = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        drawRect(color)
    }
}

@Composable
fun rememberSurfaceBackdrop(): Backdrop {
    val surface = MiuixTheme.colorScheme.surface
    return remember(surface) { SurfaceBackdrop(surface) }
}

@Composable
fun rememberBlurBackdrop(): LayerBackdrop? {
    if (!LocalBlurEnabled.current || !isRuntimeShaderSupported() || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return null
    }
    val surfaceColor = MiuixTheme.colorScheme.surface
    return rememberLayerBackdrop(backgroundColor = surfaceColor)
}

@Composable
fun Modifier.pageScrollModifiers(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return this
        .scrollEndHaptic()
        .overScrollVertical(onOffsetChanged = onOffsetChanged)
        .nestedScroll(scrollBehavior.nestedScrollConnection)
}

@Composable
fun pageContentWindowInsets(): WindowInsets =
    WindowInsets.systemBars
        .add(WindowInsets.displayCutout)
        .add(WindowInsets.captionBar)
        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
