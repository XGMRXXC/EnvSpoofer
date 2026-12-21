package com.envspoofer.app.ui.util

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.IosTypography
import io.github.neoruaa.glasmio.glass.GlassEmphasis
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.preference.GlasmioListPreference
import io.github.neoruaa.glasmio.preference.GlasmioPreferenceEntry
import io.github.neoruaa.glasmio.ui.GlasmioAlertButton
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonRole
import io.github.neoruaa.glasmio.ui.GlasmioAlertDialog
import io.github.neoruaa.glasmio.ui.GlasmioBottomSheet
import io.github.neoruaa.glasmio.ui.GlasmioButton
import io.github.neoruaa.glasmio.ui.GlasmioButtonSize
import io.github.neoruaa.glasmio.ui.GlasmioEditableText
import io.github.neoruaa.glasmio.ui.GlasmioGroupedList
import io.github.neoruaa.glasmio.ui.GlasmioListRow
import io.github.neoruaa.glasmio.ui.GlasmioSectionTitle
import io.github.neoruaa.glasmio.ui.GlasmioSheetToolbarButton
import io.github.neoruaa.glasmio.ui.GlasmioSheetTopToolbar
import io.github.neoruaa.glasmio.ui.GlasmioSheetValue
import io.github.neoruaa.glasmio.ui.GlasmioSlider
import io.github.neoruaa.glasmio.ui.GlasmioSwitch
import io.github.neoruaa.glasmio.ui.GlasmioTextField
import io.github.neoruaa.glasmio.ui.LocalGlasmioSheetContentPadding
import io.github.neoruaa.glasmio.ui.rememberGlasmioSheetState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RangeSlider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDialogDefaults
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun Os4Card(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = CardDefaults.CornerRadius,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    colors: CardColors = CardDefaults.defaultColors(),
    activeAccent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (isGlasmioUi()) {
        val highlight = LocalCardHighlight.current
        val glassShape = remember { ContinuousRoundedRectangle(26.dp) }
        val strokeColor = if (activeAccent) {
            GlasmioTheme.colors.accent.copy(alpha = 0.72f)
        } else {
            GlasmioTheme.colors.subtleStroke
        }
        val tintMod = if (activeAccent) {
            Modifier.background(GlasmioTheme.colors.accent.copy(alpha = 0.08f), glassShape)
        } else {
            Modifier
        }
        GlasmioGroupedList(
            modifier = modifier
                .then(tintMod)
                .then(
                    if (highlight || activeAccent) {
                        Modifier.border(if (activeAccent) 1.25.dp else 0.75.dp, strokeColor, glassShape)
                    } else {
                        Modifier
                    },
                ),
            content = content,
        )
        return
    }

    if (!LocalOs4Ui.current || !LocalCardHighlight.current) {
        Card(
            modifier = modifier,
            cornerRadius = cornerRadius,
            insideMargin = insideMargin,
            colors = colors,
            content = content,
        )
        return
    }

    val shape = remember(cornerRadius) { GlassShape(cornerRadius) }
    val isDark = isInDarkTheme()
    val fallbackShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    Box(
        modifier = modifier.glassPanel(
            backdrop = null,
            shape = shape,
            style = GlassDefaults.style(isDark),
            stroke = GlassEdgeStrokes.forTheme(isDark),
            shadow = GlassShadows.Regular,
            fallback = Modifier.background(colors.color, fallbackShape),
        ),
    ) {
        Card(
            cornerRadius = cornerRadius,
            insideMargin = insideMargin,
            colors = colors.copy(color = Color.Transparent),
            content = content,
        )
    }
}

enum class Os4DialogButtonRole { Normal, Primary, Destructive }

@Composable
fun Os4Dialog(
    show: Boolean,
    title: String? = null,
    summary: String? = null,
    modifier: Modifier = Modifier,
    onDismissRequest: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val language = LocalAppLanguage.current
    val locTitle = title?.let { AppLanguage.translate(it, language) }
    val locSummary = summary?.let { AppLanguage.translate(it, language) }
    if (isGlasmioUi()) {
        CompositionLocalProvider(LocalDismissState provides (onDismissRequest ?: {})) {
            GlasmioAlertDialog(
                visible = show,
                onDismissRequest = { onDismissRequest?.invoke() },
                title = locTitle.orEmpty(),
                message = locSummary,
                modifier = modifier,
            ) {
                content()
            }
        }
        return
    }

    if (LocalOs4Ui.current) {
        val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
        val backdrop = if (LocalBlurEnabled.current) LocalPageBackdrop.current else null
        GlassDialog(
            onDismissRequest = { onDismissRequest?.invoke() },
            show = show,
            backdrop = backdrop,
            modifier = modifier,
            title = locTitle,
            summary = locSummary,
            material = GlassDialogDefaults.material(),
            stroke = GlassEdgeStrokes.forTheme(
                isDark = isDark,
                light = GlassEdgeStrokes.MiddleLight,
                dark = GlassEdgeStrokes.MiddleDark,
            ),
            content = content,
        )
    } else {
        WindowDialog(
            show = show,
            modifier = modifier,
            title = locTitle,
            summary = locSummary,
            onDismissRequest = onDismissRequest,
            content = content,
        )
    }
}

@Composable
fun Os4BottomSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    onDismissFinished: (() -> Unit)? = null,
    scrollOffset: () -> Float = { 0f },
    endAction: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val localTitle = AppLanguage.translate(title, LocalAppLanguage.current)
    if (isGlasmioUi()) {
        val sheetState = rememberGlasmioSheetState(skipPartiallyExpanded = true)
        val currentShow by rememberUpdatedState(show)
        val currentOnDismissFinished by rememberUpdatedState(onDismissFinished)
        var hadShown by remember { mutableStateOf(false) }

        LaunchedEffect(show) {
            if (show) {
                hadShown = true
            } else if (hadShown) {
                snapshotFlow {
                    !currentShow &&
                        !sheetState.isAnimationRunning &&
                        sheetState.currentValue == GlasmioSheetValue.Hidden
                }.first { it }
                hadShown = false
                currentOnDismissFinished?.invoke()
            }
        }

        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        val topBlur = (scrollOffset() / 48f).coerceIn(0f, 1f)

        GlasmioBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            visible = show,
            fitContent = true,
            title = localTitle,
            topBarBlurProgress = topBlur,
            topBar = {
                GlasmioSheetTopToolbar(
                    title = localTitle,
                    navigation = {
                        GlasmioSheetToolbarButton(onClick = onDismissRequest) {
                            SfIcon(
                                symbol = SfSymbol.Close,
                                contentDescription = "关闭",
                                size = 18.dp,
                                tint = GlasmioTheme.colors.content,
                            )
                        }
                    },
                    actions = { endAction?.invoke() },
                )
            },
        ) {
            val rawPadding = LocalGlasmioSheetContentPadding.current
            val safePadding = PaddingValues(
                start = 0.dp,
                top = maxOf(rawPadding.calculateTopPadding(), 76.dp),
                end = 0.dp,
                bottom = maxOf(rawPadding.calculateBottomPadding(), navBottom, imeBottom) + 12.dp,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                content(safePadding)
            }
        }
        return
    }

    if (LocalOs4Ui.current) {
        val blurEnabled = LocalBlurEnabled.current
        val backdrop = if (blurEnabled) LocalPageBackdrop.current else null
        val closeIcon = remember { MiuixIcons.Symbol.Close1.toImageVector() }
        val layoutDirection = LocalLayoutDirection.current
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()

        GlassBottomSheet(
            onDismissRequest = onDismissRequest,
            show = show,
            backdrop = backdrop,
            renderInRootScaffold = true,
            progressiveBlur = blurEnabled,
            title = localTitle,
            startAction = {
                val dismiss = LocalDismissState.current
                GlassIconButton(onClick = { dismiss?.invoke() ?: onDismissRequest() }) {
                    Icon(
                        imageVector = closeIcon,
                        contentDescription = "关闭",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            },
            endAction = endAction,
            material = GlassBottomSheetDefaults.material(),
            stroke = GlassBottomSheetDefaults.stroke(),
            onDismissFinished = onDismissFinished,
            scrollOffset = scrollOffset,
        ) { rawPadding ->
            val safePadding = PaddingValues(
                start = rawPadding.calculateStartPadding(layoutDirection),
                top = maxOf(rawPadding.calculateTopPadding(), 84.dp),
                end = rawPadding.calculateEndPadding(layoutDirection),
                bottom = maxOf(rawPadding.calculateBottomPadding(), navBottom, imeBottom) + 12.dp,
            )
            content(safePadding)
        }
    } else {
        WindowDialog(
            show = show,
            title = localTitle,
            onDismissRequest = onDismissRequest,
        ) {
            content(PaddingValues(vertical = 8.dp))
        }
    }
}

@Composable
fun Os4DialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Os4DialogButtonRole = Os4DialogButtonRole.Normal,
) {
    val localText = AppLanguage.translate(text, LocalAppLanguage.current)
    if (isGlasmioUi()) {
        GlasmioAlertButton(
            text = localText,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            role = when (role) {
                Os4DialogButtonRole.Normal -> GlasmioAlertButtonRole.Cancel
                Os4DialogButtonRole.Primary -> GlasmioAlertButtonRole.Default
                Os4DialogButtonRole.Destructive -> GlasmioAlertButtonRole.Destructive
            },
        )
        return
    }

    if (LocalOs4Ui.current) {
        GlassDialogButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            role = when (role) {
                Os4DialogButtonRole.Normal -> GlassDialogButtonRole.Normal
                Os4DialogButtonRole.Primary -> GlassDialogButtonRole.Primary
                Os4DialogButtonRole.Destructive -> GlassDialogButtonRole.Destructive
            },
        ) {
            Text(
                text = localText,
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        TextButton(
            modifier = modifier,
            text = localText,
            onClick = onClick,
            enabled = enabled,
            colors = when (role) {
                Os4DialogButtonRole.Normal -> ButtonDefaults.textButtonColors()
                Os4DialogButtonRole.Primary -> ButtonDefaults.textButtonColorsPrimary()
                Os4DialogButtonRole.Destructive ->
                    ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error)
            },
        )
    }
}

@Composable
fun Os4DropdownPreference(
    items: List<String>,
    selectedIndex: Int,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    showValue: Boolean = true,
    insideMargin: PaddingValues = BasicComponentDefaults.InsideMargin,
    onSelectedIndexChange: ((Int) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val localItems = items.map { AppLanguage.translate(it, language) }
    val localTitle = AppLanguage.translate(title, language)
    val localSummary = summary?.let { AppLanguage.translate(it, language) }
    if (isGlasmioUi()) {
        GlasmioListPreference(
            modifier = modifier,
            title = {
                MaterialText(
                    text = localTitle,
                    color = GlasmioTheme.colors.content,
                )
            },
            description = localSummary ?: if (showValue) localItems.getOrNull(selectedIndex) else null,
            selectedValue = selectedIndex.coerceIn(0, (localItems.size - 1).coerceAtLeast(0)),
            values = localItems.indices.toList(),
            valueText = { idx -> localItems.getOrElse(idx) { "" } },
            onValueSelected = { idx -> onSelectedIndexChange?.invoke(idx) },
            isEnabled = enabled,
        )
        return
    }

    if (LocalOs4Ui.current) {
        val backdrop = if (LocalBlurEnabled.current) LocalPageBackdrop.current else null
        GlassDropdownPreference(
            onSelectedIndexChange = { onSelectedIndexChange?.invoke(it) },
            items = localItems,
            selectedIndex = selectedIndex,
            title = localTitle,
            backdrop = backdrop,
            modifier = modifier,
            enabled = enabled,
            showValue = showValue,
            summary = localSummary,
            insideMargin = insideMargin,
        )
    } else {
        WindowDropdownPreference(
            items = localItems,
            selectedIndex = selectedIndex,
            title = localTitle,
            modifier = modifier,
            summary = localSummary,
            enabled = enabled,
            showValue = showValue,
            insideMargin = insideMargin,
            onSelectedIndexChange = onSelectedIndexChange,
        )
    }
}

@Composable
fun Os4SmallTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    val localText = AppLanguage.translate(text, LocalAppLanguage.current)
    if (isGlasmioUi()) {
        GlasmioSectionTitle(title = localText, modifier = modifier)
    } else {
        SmallTitle(text = localText, modifier = modifier)
    }
}

@Composable
fun Os4SwitchPreference(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
) {
    val language = LocalAppLanguage.current
    val localTitle = AppLanguage.translate(title, language)
    val localSummary = summary?.let { AppLanguage.translate(it, language) }
    if (isGlasmioUi()) {
        GlasmioPreferenceEntry(
            modifier = modifier,
            title = {
                MaterialText(
                    text = localTitle,
                    color = GlasmioTheme.colors.content,
                )
            },
            description = localSummary,
            trailingContent = {
                Os4Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled,
                )
            },
            onClick = { onCheckedChange(!checked) },
            isEnabled = enabled,
        )
    } else {
        SwitchPreference(
            title = localTitle,
            summary = localSummary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun Os4CheckboxPreference(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
) {
    val language = LocalAppLanguage.current
    val localTitle = AppLanguage.translate(title, language)
    val localSummary = summary?.let { AppLanguage.translate(it, language) }
    if (isGlasmioUi()) {
        GlasmioPreferenceEntry(
            modifier = modifier,
            title = {
                MaterialText(
                    text = localTitle,
                    color = GlasmioTheme.colors.content,
                )
            },
            description = localSummary,
            trailingContent = {
                val accent = GlasmioTheme.colors.accent
                val border = GlasmioTheme.colors.separator
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(
                            color = if (checked) accent else Color.Transparent,
                            shape = CircleShape,
                        )
                        .then(
                            if (!checked) Modifier.border(1.5.dp, border, CircleShape) else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        Canvas(modifier = Modifier.size(12.dp)) {
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.12f, size.height * 0.54f),
                                end = Offset(size.width * 0.40f, size.height * 0.82f),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.40f, size.height * 0.82f),
                                end = Offset(size.width * 0.88f, size.height * 0.22f),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            },
            onClick = { onCheckedChange(!checked) },
            isEnabled = enabled,
        )
    } else {
        CheckboxPreference(
            title = localTitle,
            summary = localSummary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun Os4ArrowPreference(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    endActionsText: String? = null,
    enabled: Boolean = true,
) {
    val language = LocalAppLanguage.current
    val localTitle = AppLanguage.translate(title, language)
    val localSummary = summary?.let { AppLanguage.translate(it, language) }
    val localEndAction = endActionsText?.let { AppLanguage.translate(it, language) }
    if (isGlasmioUi()) {
        GlasmioListRow(
            title = localTitle,
            modifier = modifier,
            subtitle = localSummary,
            detail = localEndAction,
            onClick = onClick,
            enabled = enabled,
            showDisclosure = true,
        )
    } else {
        ArrowPreference(
            title = localTitle,
            summary = localSummary,
            endActions = {
                if (!localEndAction.isNullOrBlank()) {
                    Text(
                        text = localEndAction,
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            },
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun Os4Switch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (isGlasmioUi()) {
        var resetNonce by remember { mutableIntStateOf(0) }
        var pendingExpected by remember { mutableStateOf<Boolean?>(null) }

        LaunchedEffect(pendingExpected, checked) {
            val expected = pendingExpected ?: return@LaunchedEffect
            if (checked == expected) {
                pendingExpected = null
            } else {
                delay(60L)
                if (checked != expected) {
                    pendingExpected = null
                    resetNonce++
                }
            }
        }

        key(resetNonce) {
            GlasmioSwitch(
                checked = checked,
                onCheckedChange = { next ->
                    pendingExpected = next
                    onCheckedChange(next)
                },
                modifier = modifier,
                enabled = enabled,
            )
        }
    } else {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun Os4Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (isGlasmioUi()) {
        GlasmioSlider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = modifier,
            enabled = enabled,
        )
    } else {
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun Os4RangeSlider(
    minValue: Float,
    maxValue: Float,
    onMinChange: (Float) -> Unit,
    onMaxChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minLabel: String = "下限",
    maxLabel: String = "上限",
    valueFormatter: (Float) -> String = { String.format("%.1f", it) },
) {
    val lo = minOf(minValue, maxValue).coerceIn(valueRange.start, valueRange.endInclusive)
    val hi = maxOf(minValue, maxValue).coerceIn(valueRange.start, valueRange.endInclusive)
    if (isGlasmioUi()) {
        Column(modifier = modifier) {
            MaterialText(
                text = "$minLabel ${valueFormatter(lo)}",
                style = IosTypography.footnote,
                color = GlasmioTheme.colors.secondaryContent,
            )
            GlasmioSlider(
                value = lo,
                onValueChange = { next ->
                    val clamped = next.coerceIn(valueRange.start, valueRange.endInclusive)
                    onMinChange(minOf(clamped, hi))
                },
                valueRange = valueRange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
            )
            Spacer(modifier = Modifier.height(6.dp))
            MaterialText(
                text = "$maxLabel ${valueFormatter(hi)}",
                style = IosTypography.footnote,
                color = GlasmioTheme.colors.secondaryContent,
            )
            GlasmioSlider(
                value = hi,
                onValueChange = { next ->
                    val clamped = next.coerceIn(valueRange.start, valueRange.endInclusive)
                    onMaxChange(maxOf(clamped, lo))
                },
                valueRange = valueRange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
            )
        }
        return
    }
    Column(modifier = modifier) {
        Text(
            text = "$minLabel ${valueFormatter(lo)}",
            fontSize = 12.sp,
        )
        RangeSlider(
            value = lo..hi,
            onValueChange = { range ->
                val nextLo = minOf(range.start, range.endInclusive)
                    .coerceIn(valueRange.start, valueRange.endInclusive)
                val nextHi = maxOf(range.start, range.endInclusive)
                    .coerceIn(valueRange.start, valueRange.endInclusive)
                if (nextLo != lo) onMinChange(nextLo)
                if (nextHi != hi) onMaxChange(nextHi)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            valueRange = valueRange,
        )
        Text(
            text = "$maxLabel ${valueFormatter(hi)}",
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
fun Os4Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    compact: Boolean = false,
) {
    val localText = AppLanguage.translate(text, LocalAppLanguage.current)
    if (isGlasmioUi()) {
        GlasmioButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            emphasis = if (primary) GlassEmphasis.Prominent else GlassEmphasis.Regular,
            size = if (compact) GlasmioButtonSize.Medium else GlasmioButtonSize.Large,
            destructive = destructive,
        ) {
            MaterialText(
                text = localText,
                fontSize = if (compact) 12.sp else 16.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            insideMargin = if (compact) PaddingValues(horizontal = 4.dp, vertical = 8.dp) else ButtonDefaults.InsideMargin,
            colors = when {
                primary -> ButtonDefaults.buttonColorsPrimary()
                else -> ButtonDefaults.buttonColors()
            },
        ) {
            Text(
                text = localText,
                fontSize = if (compact) 12.sp else 16.sp,
                color = if (primary) {
                    MiuixTheme.colorScheme.onPrimary
                } else if (destructive) {
                    MiuixTheme.colorScheme.error
                } else {
                    MiuixTheme.colorScheme.onSecondaryVariant
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun Os4TextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val localLabel = AppLanguage.translate(label, LocalAppLanguage.current)
    if (isGlasmioUi()) {
        val colors = GlasmioTheme.colors
        val fieldShape = remember { ContinuousRoundedRectangle(26.dp) }
        Column(modifier = modifier.fillMaxWidth()) {
            if (localLabel.isNotBlank()) {
                MaterialText(
                    text = localLabel,
                    style = IosTypography.footnote,
                    color = colors.secondaryContent,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                )
            }
            GlasmioGroupedList(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.75.dp, colors.separator, fieldShape),
            ) {
                if (singleLine) {
                    GlasmioTextField(
                        value = value,
                        onValueChange = onValueChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = localLabel,
                        keyboardOptions = keyboardOptions,
                        keyboardActions = keyboardActions,
                        trailing = trailingIcon,
                    )
                } else {
                    var owned by remember { mutableStateOf(TextFieldValue(value)) }
                    var lastText by remember(value) { mutableStateOf(value) }
                    val current = owned.copy(text = value)
                    SideEffect {
                        if (owned.selection != current.selection || owned.composition != current.composition) {
                            owned = current
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlasmioEditableText(
                            value = current,
                            onValueChange = { next ->
                                owned = next
                                if (next.text != lastText) {
                                    lastText = next.text
                                    onValueChange(next.text)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            singleLine = false,
                            textStyle = IosTypography.body.copy(color = colors.content),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = keyboardOptions,
                            keyboardActions = keyboardActions,
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.TopStart) {
                                    if (current.text.isEmpty() && localLabel.isNotBlank()) {
                                        MaterialText(
                                            text = localLabel,
                                            style = IosTypography.body,
                                            color = colors.tertiaryContent,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        trailingIcon?.invoke()
                    }
                }
            }
        }
    } else {
        TextField(
            value = value,
            onValueChange = onValueChange,
            label = localLabel,
            useLabelAsPlaceholder = false,
            singleLine = singleLine,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            trailingIcon = trailingIcon,
            modifier = modifier.fillMaxWidth(),
        )
    }
}
