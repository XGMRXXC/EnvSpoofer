package com.envspoofer.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.envspoofer.app.ui.util.LocalBlurEnabled
import com.envspoofer.app.ui.util.LocalCardHighlight
import com.envspoofer.app.ui.util.LocalOs4Ui
import com.envspoofer.app.ui.util.LocalPageBackdrop
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.LocalUiStyle
import com.envspoofer.app.ui.util.UiStyle
import com.envspoofer.app.ui.util.isInDarkTheme
import com.envspoofer.app.ui.util.rememberSurfaceBackdrop
import io.github.neoruaa.glasmio.core.GlassAppearance
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.core.glasmioColorScheme
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberCanvasBackdrop
import io.github.neoruaa.glasmio.icons.GlasmioIconResolver
import io.github.neoruaa.glasmio.icons.LocalGlasmioIconResolver
import io.github.neoruaa.glasmio.icons.MaterialGlasmioIconResolver
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@Composable
private fun rememberGlasmioIconResolver(): GlasmioIconResolver {
    val home = remember { MiuixIcons.Symbol.HomeScreen.toImageVector() }
    val location = remember { MiuixIcons.Symbol.Location.toImageVector() }
    val compass = remember { MiuixIcons.Symbol.Compass.toImageVector() }
    val grid = remember { MiuixIcons.Symbol.GridView.toImageVector() }
    val settings = remember { MiuixIcons.Symbol.Settings.toImageVector() }
    val chevronBack = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val chevronForward = remember { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val close = remember { MiuixIcons.Symbol.Close1.toImageVector() }
    val more = remember { MiuixIcons.Symbol.More.toImageVector() }
    val search = remember { MiuixIcons.Symbol.Search.toImageVector() }

    return remember(home, location, compass, grid, settings, chevronBack, chevronForward, close, more, search) {
        GlasmioIconResolver { systemName ->
            when {
                systemName.startsWith("house") -> home
                systemName == "square.3.layers.3d" -> location
                systemName.startsWith("safari") -> compass
                systemName.startsWith("square.stack") -> grid
                systemName.startsWith("gear") -> settings
                systemName.startsWith("chevron.left") || systemName.startsWith("chevron.backward") -> chevronBack
                systemName.startsWith("chevron.forward") || systemName.startsWith("chevron.right") -> chevronForward
                systemName == "xmark" || systemName.startsWith("xmark.") -> close
                systemName.startsWith("ellipsis") -> more
                systemName.startsWith("magnifyingglass") -> search
                else -> MaterialGlasmioIconResolver.resolve(systemName)
            }
        }
    }
}

@Composable
fun EnvSpooferTheme(
    uiStyleName: String = "MIUIX",
    themeModeName: String,
    blurEnabled: Boolean,
    cardHighlightEnabled: Boolean,
    simplifiedUiEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val uiStyle = remember(uiStyleName) {
        if (uiStyleName == "GLASMIO") UiStyle.GLASMIO else UiStyle.MIUIX
    }
    val mode = remember(themeModeName) {
        runCatching { ColorSchemeMode.valueOf(themeModeName) }.getOrDefault(ColorSchemeMode.System)
    }
    val controller = remember(mode) { ThemeController(mode) }
    val os4Supported = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRuntimeShaderSupported()
    }

    MiuixTheme(controller = controller) {
        val isDark = isInDarkTheme()
        val view = LocalView.current
        if (!view.isInEditMode) {
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !isDark
                insetsController.isAppearanceLightNavigationBars = !isDark
            }
        }
        CompositionLocalProvider(
            LocalUiStyle provides uiStyle,
            LocalOs4Ui provides os4Supported,
            LocalBlurEnabled provides blurEnabled,
            LocalCardHighlight provides cardHighlightEnabled,
            LocalSimplifiedUi provides simplifiedUiEnabled,
        ) {
            if (uiStyle == UiStyle.GLASMIO) {
                val isMonet = mode.name.startsWith("Monet")
                val accent = if (isMonet) {
                    MiuixTheme.colorScheme.primary
                } else if (isDark) {
                    Color(0xFF0091FF)
                } else {
                    Color(0xFF0088FF)
                }
                val glassColors = defaultGlassColors(isDark, accent)
                val glassAppearance = GlassAppearance(
                    liquidGlassEnabled = blurEnabled,
                    reduceTransparency = !blurEnabled,
                )
                val fallbackBackdrop = rememberCanvasBackdrop(glassColors.groupedBackground)
                val glasmioIconResolver = rememberGlasmioIconResolver()
                GlasmioTheme(
                    isDark = isDark,
                    colorScheme = glasmioColorScheme(isDark, accent),
                    colors = glassColors,
                    appearance = glassAppearance,
                ) {
                    CompositionLocalProvider(
                        LocalGlassBackdrop provides fallbackBackdrop,
                        LocalBlurBackdrop provides fallbackBackdrop,
                        LocalGlasmioIconResolver provides glasmioIconResolver,
                    ) {
                        content()
                    }
                }
            } else if (os4Supported) {
                val rootFallback = rememberSurfaceBackdrop()
                CompositionLocalProvider(LocalPageBackdrop provides rootFallback) {
                    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0)) {
                        content()
                    }
                }
            } else {
                content()
            }
        }
    }
}
