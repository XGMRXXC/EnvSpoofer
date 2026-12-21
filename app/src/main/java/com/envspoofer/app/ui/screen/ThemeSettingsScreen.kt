package com.envspoofer.app.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4DropdownPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ThemeSettingsScreen(
    onBack: () -> Unit,
) {
    val uiStyleName by ConfigRepository.uiStyle.collectAsState()
    val themeModeName by ConfigRepository.themeMode.collectAsState()
    val blurEnabled by ConfigRepository.blurEnabled.collectAsState()
    val cardHighlight by ConfigRepository.cardHighlightEnabled.collectAsState()
    val simplifiedUi by ConfigRepository.simplifiedUiEnabled.collectAsState()
    val paceDisplayEnabled by ConfigRepository.paceDisplayEnabled.collectAsState()
    val dynamicRecordDebugEnabled by ConfigRepository.dynamicRecordDebugEnabled.collectAsState()
    val appLanguage by ConfigRepository.appLanguage.collectAsState()
    fun l(zh: String, en: String): String = AppLanguage.choose(appLanguage, zh, en)
    val english = AppLanguage.isEnglish(appLanguage)

    val uiStyleValues = listOf("MIUIX", "GLASMIO")
    val uiStyleLabels = listOf(
        "Miuix (OS4)",
        l("Glasmio (液态玻璃)", "Glasmio (Liquid Glass)"),
    )
    val selectedUiStyleIdx = uiStyleValues.indexOf(uiStyleName).takeIf { it >= 0 } ?: 0

    val themeValues = listOf("System", "Light", "Dark", "MonetSystem", "MonetLight", "MonetDark")
    val themeLabels = listOf(
        l("跟随系统", "Follow System"),
        l("浅色", "Light"),
        l("深色", "Dark"),
        l("Monet 跟随系统", "Monet Follow System"),
        l("Monet 浅色", "Monet Light"),
        l("Monet 深色", "Monet Dark"),
    )
    val selectedThemeIdx = themeValues.indexOf(themeModeName).takeIf { it >= 0 } ?: 0

    val languageValues = listOf(AppLanguage.ZH, AppLanguage.EN)
    val languageLabels = listOf("简体中文", "English")
    val selectedLanguageIdx = languageValues.indexOf(appLanguage).takeIf { it >= 0 } ?: 0

    Os4PageScaffold(
        title = l("主题和语言", "Theme & Language"),
        onBack = onBack,
    ) {
        item(key = "theme_header") {
            Os4SmallTitle(text = l("配色与材质", "Colors & Materials"))
        }

        item(key = "theme_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4DropdownPreference(
                        title = l("主题切换", "UI Style"),
                        summary = if (simplifiedUi) {
                            null
                        } else {
                            l(
                                "切换全局组件与液态玻璃材质风格",
                                "Switch global components and liquid-glass material style",
                            )
                        },
                        items = uiStyleLabels,
                        selectedIndex = selectedUiStyleIdx,
                        onSelectedIndexChange = { idx ->
                            ConfigRepository.setUiStyle(uiStyleValues[idx])
                        },
                    )
                    Os4DropdownPreference(
                        title = l("主题模式", "Theme Mode"),
                        items = themeLabels,
                        selectedIndex = selectedThemeIdx,
                        onSelectedIndexChange = { idx ->
                            ConfigRepository.setThemeMode(themeValues[idx])
                        },
                    )
                    Os4DropdownPreference(
                        title = l("界面语言", "App Language"),
                        summary = if (simplifiedUi) {
                            null
                        } else {
                            l("切换应用界面显示语言", "Switch the app UI language")
                        },
                        items = languageLabels,
                        selectedIndex = selectedLanguageIdx,
                        onSelectedIndexChange = { idx ->
                            ConfigRepository.setAppLanguage(languageValues[idx])
                        },
                    )
                    Os4SwitchPreference(
                        title = l("实时模糊效果", "Real-time Blur"),
                        summary = if (simplifiedUi) {
                            null
                        } else if (blurEnabled) {
                            l(
                                "已开启：顶栏渐进模糊、底栏与搜索栏实时采样背景",
                                "On: progressive top bar blur and live background sampling for bottom/search bars",
                            )
                        } else {
                            l(
                                "已关闭：顶栏使用颜色渐变过渡，降低 GPU 渲染开销",
                                "Off: color-gradient top bar with lower GPU usage",
                            )
                        },
                        checked = blurEnabled,
                        onCheckedChange = { ConfigRepository.setBlurEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = l("卡片绘制高光", "Card Highlight"),
                        summary = if (simplifiedUi) {
                            null
                        } else if (cardHighlight) {
                            l(
                                "已开启：为卡片绘制玻璃边缘高光描边与投影",
                                "On: glass-style edge highlights and shadows on cards",
                            )
                        } else {
                            l(
                                "已关闭：使用扁平纯色圆角卡片",
                                "Off: flat solid-color rounded cards",
                            )
                        },
                        checked = cardHighlight,
                        onCheckedChange = { ConfigRepository.setCardHighlightEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = l("简化 UI", "Simplified UI"),
                        summary = if (simplifiedUi) {
                            null
                        } else {
                            l(
                                "取消小字解释说明，并将主页拆分为「记录」与「环境」两页",
                                "Hide explanatory subtext and split the home page into Record and Environments",
                            )
                        },
                        checked = simplifiedUi,
                        onCheckedChange = { ConfigRepository.setSimplifiedUiEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = l("配速显示", "Show Pace"),
                        summary = if (simplifiedUi) {
                            null
                        } else {
                            l(
                                "开启后所有速度和速度滑块改用配速（min/km）显示与操作，底层仍以 m/s 保存",
                                "Show speed fields and sliders as pace (min/km); values remain stored in m/s",
                            )
                        },
                        checked = paceDisplayEnabled,
                        onCheckedChange = { ConfigRepository.setPaceDisplayEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = l("动态录制 Debug 模式", "Dynamic Recording Debug"),
                        summary = if (simplifiedUi) {
                            null
                        } else {
                            l(
                                "开启后在动态录制页面实时显示每次采样生成的环境 JSON 和路径 JSON",
                                "Show per-sample environment JSON and route JSON while recording",
                            )
                        },
                        checked = dynamicRecordDebugEnabled,
                        onCheckedChange = { ConfigRepository.setDynamicRecordDebugEnabled(it) },
                    )
                }
            }
        }

        item(key = "preview_header") {
            Os4SmallTitle(text = l("效果预览", "Preview"))
        }

        item(key = "preview_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (uiStyleName == "GLASMIO") {
                            l("Glasmio 液态玻璃预览卡片", "Glasmio liquid-glass preview card")
                        } else {
                            l("OS4 材质预览卡片", "OS4 material preview card")
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!simplifiedUi) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (english) {
                                "Style: ${uiStyleLabels[selectedUiStyleIdx]} · Theme: ${themeLabels[selectedThemeIdx]} · Blur: ${if (blurEnabled) "On" else "Off"} · Highlight: ${if (cardHighlight) "On" else "Off"}"
                            } else {
                                "界面主题：${uiStyleLabels[selectedUiStyleIdx]} · 色彩：${themeLabels[selectedThemeIdx]} · 实时模糊：${if (blurEnabled) "开启" else "关闭"} · 卡片高光：${if (cardHighlight) "开启" else "关闭"}"
                            },
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}
