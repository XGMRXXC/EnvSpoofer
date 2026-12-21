package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.BuildConfig
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4ArrowPreference
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.BufferedReader
import java.io.InputStreamReader

@Composable
fun SettingsScreen(
    extraBottomPadding: Dp,
    onOpenSpoofModulesSettings: () -> Unit,
    onOpenAntiDetectSettings: () -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenZygiskSettings: () -> Unit,
    onOpenSdkSettings: () -> Unit,
    onOpenRealSportSettings: () -> Unit,
    onOpenSelectiveTransfer: (SelectiveTransferMode) -> Unit,
    onOpenAbout: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val uiStyleName by ConfigRepository.uiStyle.collectAsState()
    val themeModeName by ConfigRepository.themeMode.collectAsState()
    val blurEnabled by ConfigRepository.blurEnabled.collectAsState()
    val cardHighlight by ConfigRepository.cardHighlightEnabled.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val appLanguage by ConfigRepository.appLanguage.collectAsState()
    val simplified = LocalSimplifiedUi.current
    fun l(zh: String, en: String): String = AppLanguage.choose(appLanguage, zh, en)

    var showMockLocationWarning by remember { mutableStateOf(false) }
    var mockCountdown by remember { mutableIntStateOf(5) }
    var transferDialogMode by remember { mutableStateOf<SelectiveTransferMode?>(null) }

    LaunchedEffect(showMockLocationWarning) {
        if (showMockLocationWarning) {
            mockCountdown = 5
            while (mockCountdown > 0) {
                delay(1000L)
                mockCountdown--
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val json = ConfigRepository.exportJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                AppToast.makeText(
                    context,
                    if (ok) "配置已导出" else "导出失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                } ?: return@runCatching false
                ConfigRepository.importJson(text)
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                AppToast.makeText(
                    context,
                    if (ok) "配置已合并导入" else "导入失败：文件格式无效",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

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
    val uiStyleLabel = if (uiStyleName == "GLASMIO") "Glasmio" else "Miuix"
    val themeSummary = if (AppLanguage.isEnglish(appLanguage)) {
        "$uiStyleLabel · ${themeLabels[selectedThemeIdx]} · ${if (blurEnabled) "Blur on" else "Gradient"} · ${if (cardHighlight) "Highlight on" else "Highlight off"}"
    } else {
        "$uiStyleLabel · ${themeLabels[selectedThemeIdx]} · ${if (blurEnabled) "模糊开" else "颜色渐变"} · ${if (cardHighlight) "高光开" else "高光关"}"
    }

    val zygiskActive = remember { com.envspoofer.app.xposed.ModuleStatus.isModuleActive() }
    val zygiskBackend = remember { com.envspoofer.app.xposed.ModuleStatus.activeBackendName() }
    val zygiskSummary = if (zygiskActive || zygiskBackend.contains("Zygisk", ignoreCase = true)) {
        l("Zygisk Next + LSPlant 已激活 · 系统框架模式", "Zygisk Next + LSPlant active · System Framework")
    } else {
        l("未激活 · 请在 KernelSU 刷入 Zygisk 模块", "Inactive · flash Zygisk module in KernelSU")
    }

    val sdkSummary = buildString {
        val parts = mutableListOf<String>()
        if (amapKey.isNotBlank()) parts += l("高德已配置", "AMap configured")
        if (baiduKey.isNotBlank()) parts += l("百度已配置", "Baidu configured")
        if (googleKey.isNotBlank()) parts += l("Google 已配置", "Google configured")
        append(
            if (parts.isEmpty()) {
                l("未配置地图 Key/AK · 点击填写", "No map API key · tap to configure")
            } else {
                parts.joinToString(" · ")
            },
        )
    }

    val spoofModulesSummary = buildList {
        if (config.globalSpoofLocation) add("位置")
        if (config.globalSpoofWifi) add("Wi-Fi")
        if (config.globalSpoofBluetooth) add("蓝牙")
        if (config.globalSpoofCell) add("基站")
    }.let { enabled ->
        if (enabled.isEmpty()) "全部模块已关闭" else "已开启：${enabled.joinToString(" · ")}"
    }

    val antiDetectSummary = buildList {
        if (config.isHumanizeEnabled) add("拟人化")
        if (config.strongGpsSignalEnabled) add("强 GPS 信号")
        if (config.trajectoryQualityOptEnabled) add("质量优化")
        if (config.outdoorSyntheticWifiEnabled) add("室外虚拟 Wi-Fi")
        if (config.fuckMiEnabled) add("FuckMI")
        if (config.strictIsolationEnabled) add("严格隔离")
        if (config.isStealthEnabled) add("增强隐蔽")
        if (config.isStealthEnabled && config.isHideSelfFromAppsEnabled) add("隐藏自身")
        if (config.isHideSuspiciousActive()) add("隐藏可疑应用")
    }.let { enabled ->
        if (enabled.isEmpty()) "全部未开启" else "已开启：${enabled.joinToString(" · ")}"
    }

    Os4PageScaffold(
        title = l("设置与 Root 工具", "Settings & Root Tools"),
        extraBottomPadding = extraBottomPadding,
        dialogs = {
            Os4Dialog(
                show = showMockLocationWarning,
                title = "高风险警告：系统级模拟位置",
                summary = "开启后将通过 Root 授予模拟位置权限并向系统注入 TestProvider。\n\n该方式极易被常规风控检测到以下特征：\n• Location.isMock() / isFromMockProvider() 直接返回 true\n• 系统 AppOps 留下 MOCK_LOCATION 授权记录\n• 真实硬件 Provider 属性被测试 Provider 覆盖\n• 对整机所有应用全局生效，建议系统框架模式下保持关闭。",
                onDismissRequest = { showMockLocationWarning = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = {
                            dismiss?.invoke() ?: run { showMockLocationWarning = false }
                        },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = if (mockCountdown > 0) "确定继续 (${mockCountdown}s)" else "确定继续",
                        role = Os4DialogButtonRole.Destructive,
                        enabled = mockCountdown == 0,
                        onClick = {
                            ConfigRepository.setSystemMockLocationEnabled(true)
                            dismiss?.invoke() ?: run { showMockLocationWarning = false }
                        },
                    )
                }
            }

            val transferMode = transferDialogMode
            Os4Dialog(
                show = transferMode != null,
                title = if (transferMode == SelectiveTransferMode.EXPORT) "导出方式" else "导入方式",
                summary = if (transferMode == SelectiveTransferMode.EXPORT) {
                    "全部导出会备份当前所有环境快照、动态录制环境和路径预设；单独选择可以只导出勾选的内容。"
                } else {
                    "全部导入会合并备份中的所有环境与路径预设；单独选择可以先打开选择页，再勾选要导入的内容。"
                },
                onDismissRequest = { transferDialogMode = null },
            ) {
                if (transferMode != null) {
                    val dismiss = LocalDismissState.current
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.fillMaxWidth(),
                            text = if (transferMode == SelectiveTransferMode.EXPORT) "全部导出" else "全部导入",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                dismiss?.invoke()
                                transferDialogMode = null
                                if (transferMode == SelectiveTransferMode.EXPORT) {
                                    exportLauncher.launch("env_spoofer_backup.json")
                                } else {
                                    importLauncher.launch("application/json")
                                }
                            },
                        )
                        Os4DialogButton(
                            modifier = Modifier.fillMaxWidth(),
                            text = "单独选择",
                            onClick = {
                                dismiss?.invoke()
                                transferDialogMode = null
                                onOpenSelectiveTransfer(transferMode)
                            },
                        )
                        Os4DialogButton(
                            modifier = Modifier.fillMaxWidth(),
                            text = "取消",
                            onClick = {
                                dismiss?.invoke()
                                transferDialogMode = null
                            },
                        )
                    }
                }
            }
        },
    ) {
        item(key = "global_modules_title") {
            Os4SmallTitle(text = l("默认伪装模块", "Spoof Modules"))
        }

        item(key = "global_modules_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = l("伪装模块开关", "Spoof Module Switches"),
                        summary = if (simplified) null else spoofModulesSummary,
                        onClick = onOpenSpoofModulesSettings,
                    )
                }
            }
        }

        item(key = "anti_detect_title") {
            Os4SmallTitle(text = l("反检测", "Anti-Detection"))
        }

        item(key = "anti_detect_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = l("反检测设置", "Anti-Detection Settings"),
                        summary = if (simplified) null else antiDetectSummary,
                        onClick = onOpenAntiDetectSettings,
                    )
                    Os4ArrowPreference(
                        title = l("真实运动设置", "Real Sport Settings"),
                        summary = if (simplified) null else {
                            "已选 ${config.selectedRealSportPresetIds.size} 种跑步节奏预设 · 点击勾选"
                        },
                        onClick = onOpenRealSportSettings,
                    )
                }
            }
        }

        item(key = "framework_sdk_title") {
            Os4SmallTitle(text = l("模块与接口", "Modules & APIs"))
        }

        item(key = "framework_sdk_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = l("Zygisk 模块", "Zygisk Module"),
                        summary = if (simplified) null else zygiskSummary,
                        onClick = onOpenZygiskSettings,
                    )
                    Os4ArrowPreference(
                        title = l("SDK 调用", "SDK Integration"),
                        summary = if (simplified) null else sdkSummary,
                        onClick = onOpenSdkSettings,
                    )
                }
            }
        }

        item(key = "root_tools_title") {
            Os4SmallTitle(text = l("Root 与系统级联动", "Root & System Integration"))
        }

        item(key = "root_tools_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4SwitchPreference(
                        title = l(
                            "系统级模拟位置 (Root Mock Provider)",
                            "System Mock Location (Root Mock Provider)",
                        ),
                        summary = if (simplified) {
                            null
                        } else {
                            l(
                                "默认关闭（极易被检测到，系统框架模式下不建议开启）",
                                "Off by default (easily detected; not recommended in system framework mode)",
                            )
                        },
                        checked = config.systemMockLocationEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                showMockLocationWarning = true
                            } else {
                                ConfigRepository.setSystemMockLocationEnabled(false)
                            }
                        },
                    )
                }
            }
        }

        item(key = "appearance_title") {
            Os4SmallTitle(text = l("外观与备份", "Appearance & Backup"))
        }

        item(key = "appearance_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = l("主题和语言", "Theme & Language"),
                        summary = if (simplified) null else themeSummary,
                        onClick = onOpenThemeSettings,
                    )
                    Os4ArrowPreference(
                        title = l("导出环境配置 (JSON)", "Export Environment Config (JSON)"),
                        summary = if (simplified) {
                            null
                        } else {
                            l(
                                "备份环境快照、动态录制环境与路径预设及应用规则",
                                "Back up environment snapshots, dynamic recordings, location presets, and app rules",
                            )
                        },
                        onClick = { transferDialogMode = SelectiveTransferMode.EXPORT },
                    )
                    Os4ArrowPreference(
                        title = l("导入环境配置 (JSON)", "Import Environment Config (JSON)"),
                        summary = if (simplified) {
                            null
                        } else {
                            l(
                                "从备份恢复环境快照、动态录制环境与路径预设及应用规则",
                                "Restore environment snapshots, dynamic recordings, location presets, and app rules from backup",
                            )
                        },
                        onClick = { transferDialogMode = SelectiveTransferMode.IMPORT },
                    )
                }
            }
        }

        if (!simplified) {
            item(key = "guide_card") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "使用说明",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "1. 在「LSP 设置」选择工作模式：默认关闭单应用模式时，LSPosed 仅需勾选系统框架等系统进程；开启单应用模式后可勾选目标应用或自动同步作用域。\n" +
                                "2. 在「环境快照」页录制当前位置、Wi-Fi、蓝牙和基站并一键应用。\n" +
                                "3. 如需查看位置对应的真实中文地址与地图预览，可在「SDK 调用」中填写高德或百度 API Key。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }

        item(key = "about_title") {
            Os4SmallTitle(text = l("关于", "About"))
        }

        item(key = "about_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = l("关于 EnvSpoofer", "About EnvSpoofer"),
                        summary = l(
                            "版本 ${BuildConfig.VERSION_NAME} · 更新记录与版本信息",
                            "Version ${BuildConfig.VERSION_NAME} · release notes and build info",
                        ),
                        onClick = onOpenAbout,
                    )
                }
            }
        }
    }
}
