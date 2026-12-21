package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.ui.util.Os4Button
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4CheckboxPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.LocalAppLanguage
import com.envspoofer.app.ui.util.Text
import com.envspoofer.app.ui.util.isGlasmioUi
import io.github.neoruaa.glasmio.ui.GlasmioSegmentedControl
import top.yukonga.miuix.kmp.glass.GlassTabRow
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class SelectiveTransferMode {
    EXPORT,
    IMPORT,
}

@Composable
fun SelectiveTransferScreen(
    mode: SelectiveTransferMode,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val isExport = mode == SelectiveTransferMode.EXPORT

    var selectedProfileIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedPresetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importedState by remember { mutableStateOf<SpoofConfigState?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingExportProfileIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingExportPresetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val activeState = if (isExport) config else importedState

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val profileIds = pendingExportProfileIds
        val presetIds = pendingExportPresetIds
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val json = ConfigRepository.exportSelectedJson(profileIds, presetIds)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                AppToast.makeText(
                    context,
                    if (ok) "所选内容已导出" else "导出失败",
                    Toast.LENGTH_SHORT,
                ).show()
                if (ok) onBack()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val parsed = runCatching {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()
                if (text.isBlank()) null else ConfigRepository.parseImportedStateJson(text)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (parsed == null) {
                    importError = "备份文件无效，无法解析环境或路径预设"
                    AppToast.makeText(context, importError ?: "", Toast.LENGTH_SHORT).show()
                } else {
                    importedState = parsed
                    selectedProfileIds = emptySet()
                    selectedPresetIds = emptySet()
                    importError = null
                }
            }
        }
    }

    val allProfileIds = activeState?.profiles?.map { it.id }?.toSet() ?: emptySet()
    val allPresetIds = activeState?.locationPresets?.map { it.id }?.toSet() ?: emptySet()
    val selectedCount = selectedProfileIds.size + selectedPresetIds.size

    Os4PageScaffold(
        title = if (isExport) "选择导出内容" else "选择导入内容",
        onBack = onBack,
        topBarBottomContent = { backdrop, _, _ ->
            if (isGlasmioUi()) {
                val lang = LocalAppLanguage.current
                GlasmioSegmentedControl(
                    items = listOf(
                        0 to AppLanguage.translate("环境", lang),
                        1 to AppLanguage.translate("路径", lang),
                    ),
                    selected = selectedTab,
                    onSelected = { selectedTab = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else {
                GlassTabRow(
                    tabs = listOf("环境", "路径"),
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    backdrop = backdrop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        },
    ) {
        item(key = "selective_header") {
            Text(
                text = if (isExport) {
                    "选择要导出的环境快照和路径预设；未勾选的内容不会写入文件。"
                } else {
                    "先选择备份 JSON，再勾选要合并导入的环境快照和路径预设。"
                },
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }

        if (!isExport) {
            item(key = "selective_import_file") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (importedState == null) "尚未选择备份文件" else "备份文件已载入",
                            fontSize = 14.sp,
                        )
                        Os4Button(
                            text = if (importedState == null) "选择备份 JSON" else "重新选择备份 JSON",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { importLauncher.launch("application/json") },
                        )
                        importError?.let { error ->
                            Text(
                                text = error,
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }

        val source = activeState
        if (source != null) {
            if (selectedTab == 0) {
                item(key = "selective_profiles_header") {
                    Os4SmallTitle(text = "环境快照 (${source.profiles.size})")
                }
                item(key = "selective_profiles_card") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        if (source.profiles.isEmpty()) {
                            Text(
                                text = "没有可用的环境快照",
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                                source.profiles.forEach { profile ->
                                    Os4CheckboxPreference(
                                        title = profile.name.ifBlank { "未命名环境" },
                                        summary = profileSelectionSummary(profile),
                                        checked = profile.id in selectedProfileIds,
                                        onCheckedChange = { checked ->
                                            selectedProfileIds = if (checked) {
                                                selectedProfileIds + profile.id
                                            } else {
                                                selectedProfileIds - profile.id
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "selective_presets_header") {
                    Os4SmallTitle(text = "位置与路径预设 (${source.locationPresets.size})")
                }
                item(key = "selective_presets_card") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        if (source.locationPresets.isEmpty()) {
                            Text(
                                text = "没有可用的路径预设",
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                                source.locationPresets.forEach { preset ->
                                    Os4CheckboxPreference(
                                        title = preset.name.ifBlank { "未命名预设" },
                                        summary = presetSelectionSummary(preset),
                                        checked = preset.id in selectedPresetIds,
                                        onCheckedChange = { checked ->
                                            selectedPresetIds = if (checked) {
                                                selectedPresetIds + preset.id
                                            } else {
                                                selectedPresetIds - preset.id
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "selective_actions") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Os4Button(
                                text = "全选",
                                modifier = Modifier.weight(1f),
                                compact = true,
                                onClick = {
                                    if (selectedTab == 0) {
                                        selectedProfileIds = allProfileIds
                                    } else {
                                        selectedPresetIds = allPresetIds
                                    }
                                },
                            )
                            Os4Button(
                                text = "清空",
                                modifier = Modifier.weight(1f),
                                compact = true,
                                onClick = {
                                    if (selectedTab == 0) {
                                        selectedProfileIds = emptySet()
                                    } else {
                                        selectedPresetIds = emptySet()
                                    }
                                },
                            )
                        }
                        Os4Button(
                            text = if (isExport) "导出所选 ($selectedCount)" else "导入所选 ($selectedCount)",
                            modifier = Modifier.fillMaxWidth(),
                            primary = true,
                            enabled = selectedCount > 0 && (isExport || importedState != null),
                            onClick = {
                                if (isExport) {
                                    pendingExportProfileIds = selectedProfileIds
                                    pendingExportPresetIds = selectedPresetIds
                                    exportLauncher.launch("env_spoofer_selected.json")
                                } else {
                                    val parsed = importedState ?: return@Os4Button
                                    val ok = ConfigRepository.importSelectedState(
                                        parsed,
                                        selectedProfileIds,
                                        selectedPresetIds,
                                    )
                                    AppToast.makeText(
                                        context,
                                        if (ok) "所选内容已合并导入" else "导入失败：没有选中内容",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    if (ok) onBack()
                                }
                            },
                        )
                    }
                }
            }
        } else if (!isExport) {
            item(key = "selective_import_wait") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "请选择备份 JSON 文件后再选择要导入的内容。",
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

private fun profileSelectionSummary(profile: EnvProfile): String {
    val kind = if (profile.isDynamic) "动态录制环境" else "环境快照"
    val route = if (profile.location.isRoute) {
        "${profile.location.routePoints.size} 个路径点"
    } else {
        "单点位置"
    }
    return "$kind · $route"
}

private fun presetSelectionSummary(preset: LocationPreset): String {
    return if (preset.type == LocationPresetType.ROUTE) {
        buildString {
            append("路径预设")
            if (preset.isDynamic) append(" · 动态录制")
            append(" · ${preset.points.size} 个路径点")
            if (preset.loopRoute) append(" · 循环")
        }
    } else {
        buildString {
            append("单点预设")
            if (preset.isDynamic) append(" · 动态录制")
        }
    }
}
