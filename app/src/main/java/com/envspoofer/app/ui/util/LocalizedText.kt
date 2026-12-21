package com.envspoofer.app.ui.util

import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.IosTypography
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Drop-in replacement for Miuix Text that translates hard-coded Chinese UI strings through
 * AppLanguage.translate(). Existing screens can switch imports without changing every label.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle? = null,
) {
    val language = LocalAppLanguage.current
    val translated = AppLanguage.translate(text, language)
    if (isGlasmioUi()) {
        MaterialText(
            text = translated,
            modifier = modifier,
            color = if (color == Color.Unspecified) GlasmioTheme.colors.content else color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            style = style ?: IosTypography.body,
        )
    } else {
        top.yukonga.miuix.kmp.basic.Text(
            text = translated,
            modifier = modifier,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            style = style ?: MiuixTheme.textStyles.body1,
        )
    }
}
