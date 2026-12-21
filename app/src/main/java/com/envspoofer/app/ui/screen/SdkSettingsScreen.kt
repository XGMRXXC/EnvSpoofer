package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.map.MapApiClient
import com.envspoofer.app.map.ResolvedLocationInfo
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4ArrowPreference
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4DropdownPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4TextField
import kotlinx.coroutines.launch
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

private enum class MapKeyEditTarget {
    AMAP,
    BAIDU,
    GOOGLE,
}

@Composable
fun SdkSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val mapProvider by ConfigRepository.mapSdkProvider.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val appLanguage by ConfigRepository.appLanguage.collectAsState()
    val simplified = LocalSimplifiedUi.current
    fun l(zh: String, en: String): String = AppLanguage.choose(appLanguage, zh, en)

    var editingTarget by remember { mutableStateOf<MapKeyEditTarget?>(null) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var editingInput by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ResolvedLocationInfo?>(null) }

    val providerValues = listOf("AUTO", "AMAP", "BAIDU", "GOOGLE")
    val providerLabels = listOf(
        l("自动选择（高德优先）", "Auto (AMap first)"),
        l("高德地图 Web 服务", "AMap Web Service"),
        l("百度地图 Web 服务", "Baidu Maps Web Service"),
        l("Google Maps Web 服务", "Google Maps Web Service"),
    )
    val selectedProviderIdx = providerValues.indexOf(mapProvider).takeIf { it >= 0 } ?: 0

    fun maskKey(k: String): String {
        val trimmed = k.trim()
        if (trimmed.isEmpty()) return l("未配置 · 点击填写", "Not configured · tap to edit")
        return if (trimmed.length <= 8) {
            l("已配置 (${trimmed.take(2)}****)", "Configured (${trimmed.take(2)}****)")
        } else {
            l(
                "已配置 (${trimmed.take(4)}****${trimmed.takeLast(4)})",
                "Configured (${trimmed.take(4)}****${trimmed.takeLast(4)})",
            )
        }
    }

    val sampleProfile = config.activeProfile() ?: config.profiles.firstOrNull()
    val sampleLat = sampleProfile?.location?.latitude ?: 39.9042
    val sampleLng = sampleProfile?.location?.longitude ?: 116.4074
    val sampleLabel = sampleProfile?.name ?: l("默认坐标 (北京)", "Default location (Beijing)")

    Os4PageScaffold(
        title = l("SDK 调用", "SDK Integration"),
        onBack = onBack,
        dialogs = {
            val activeTarget = editingTarget
            val title = when (activeTarget) {
                MapKeyEditTarget.BAIDU -> l("配置百度地图 AK", "Configure Baidu Maps AK")
                MapKeyEditTarget.GOOGLE -> l("配置 Google Maps API Key", "Configure Google Maps API Key")
                else -> l("配置高德地图 Key", "Configure AMap Key")
            }
            val summary = if (simplified) {
                null
            } else when (activeTarget) {
                MapKeyEditTarget.BAIDU -> l(
                    "请填写在百度地图开放平台申请的「服务端」AK（用于逆地理编码与静态图预览）",
                    "Enter the Baidu Maps server-side AK for reverse geocoding and static image preview.",
                )
                MapKeyEditTarget.GOOGLE -> l(
                    "请填写 Google Cloud 中启用的 Maps API Key（Geocoding、Static Maps、Places API）",
                    "Enter a Google Cloud API key with Geocoding, Static Maps, and Places APIs enabled.",
                )
                else -> l(
                    "请填写在高德开放平台申请的「Web 服务」类型 Key（用于逆地理编码与静态地图预览）",
                    "Enter an AMap Web Service key for reverse geocoding and static image preview.",
                )
            }
            Os4Dialog(
                show = showKeyDialog && activeTarget != null,
                title = title,
                summary = summary,
                onDismissRequest = { showKeyDialog = false },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Os4TextField(
                        value = editingInput,
                        onValueChange = { editingInput = it },
                        label = when (activeTarget) {
                            MapKeyEditTarget.BAIDU -> l("百度服务端 AK", "Baidu server AK")
                            MapKeyEditTarget.GOOGLE -> l("Google Maps API Key", "Google Maps API Key")
                            else -> l("高德 Web 服务 Key", "AMap Web Service Key")
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = l("取消", "Cancel"),
                            onClick = { showKeyDialog = false },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = l("保存", "Save"),
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                when (activeTarget) {
                                    MapKeyEditTarget.AMAP -> ConfigRepository.setAmapApiKey(editingInput)
                                    MapKeyEditTarget.BAIDU -> ConfigRepository.setBaiduApiKey(editingInput)
                                    MapKeyEditTarget.GOOGLE -> ConfigRepository.setGoogleMapsApiKey(editingInput)
                                    null -> Unit
                                }
                                MapApiClient.clearCache()
                                showKeyDialog = false
                                AppToast.makeText(
                                    context,
                                    l("API Key 已保存", "API key saved"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )
                    }
                }
            }
        },
    ) {
        item(key = "sdk_config_title") {
            Os4SmallTitle(text = l("地图服务配置", "Map Services"))
        }

        item(key = "sdk_config_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4DropdownPreference(
                        title = l("优先地图接口", "Preferred Map Provider"),
                        items = providerLabels,
                        selectedIndex = selectedProviderIdx,
                        onSelectedIndexChange = { idx ->
                            ConfigRepository.setMapSdkProvider(providerValues[idx])
                        },
                    )
                    Os4ArrowPreference(
                        title = l("高德地图 Web 服务 Key", "AMap Web Service Key"),
                        summary = if (simplified) null else maskKey(amapKey),
                        onClick = {
                            editingInput = amapKey
                            editingTarget = MapKeyEditTarget.AMAP
                            showKeyDialog = true
                        },
                    )
                    Os4ArrowPreference(
                        title = l("百度地图 Web 服务 AK", "Baidu Maps Web Service AK"),
                        summary = if (simplified) null else maskKey(baiduKey),
                        onClick = {
                            editingInput = baiduKey
                            editingTarget = MapKeyEditTarget.BAIDU
                            showKeyDialog = true
                        },
                    )
                    Os4ArrowPreference(
                        title = l("Google Maps Web 服务 API Key", "Google Maps Web Service API Key"),
                        summary = if (simplified) null else maskKey(googleKey),
                        onClick = {
                            editingInput = googleKey
                            editingTarget = MapKeyEditTarget.GOOGLE
                            showKeyDialog = true
                        },
                    )
                }
            }
        }

        item(key = "sdk_preview_title") {
            Os4SmallTitle(text = l("目标位置解析与地图预览", "Location Lookup & Map Preview"))
        }

        item(key = "sdk_preview_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = if (testing) {
                            l("正在调用地图接口...", "Calling map service...")
                        } else {
                            l("测试调用并预览目标位置", "Test & Previews Target Location")
                        },
                        summary = if (simplified) {
                            null
                        } else {
                            l(
                                "目标：$sampleLabel (${String.format(Locale.US, "%.5f, %.5f", sampleLat, sampleLng)})",
                                "Target: $sampleLabel (${String.format(Locale.US, "%.5f, %.5f", sampleLat, sampleLng)})",
                            )
                        },
                        onClick = {
                            if (testing) return@Os4ArrowPreference
                            if (amapKey.isBlank() && baiduKey.isBlank() && googleKey.isBlank()) {
                                AppToast.makeText(
                                    context,
                                    l("请先填写高德 Key、百度 AK 或 Google API Key", "Enter an AMap key, Baidu AK, or Google API key first"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                return@Os4ArrowPreference
                            }
                            testing = true
                            scope.launch {
                                testResult = MapApiClient.resolveLocation(
                                    lat = sampleLat,
                                    lng = sampleLng,
                                    providerPref = mapProvider,
                                    amapKey = amapKey,
                                    baiduKey = baiduKey,
                                    fetchMapImage = true,
                                    forceRefresh = true,
                                    googleKey = googleKey,
                                )
                                testing = false
                            }
                        },
                    )
                    testResult?.let { info ->
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (!info.address.isNullOrBlank()) {
                                Text(
                                    text = l(
                                        "解析结果（${info.providerLabel}）：${info.address}",
                                        "Result (${info.providerLabel}): ${info.address}",
                                    ),
                                    fontSize = 13.sp,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            } else if (!info.error.isNullOrBlank()) {
                                Text(
                                    text = l(
                                        "调用失败（${info.providerLabel}）：${info.error}",
                                        "Request failed (${info.providerLabel}): ${info.error}",
                                    ),
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.error,
                                )
                            }
                            info.mapBitmap?.let { bmp ->
                                Spacer(modifier = Modifier.height(10.dp))
                                Image(
                                    bitmap = bmp,
                                    contentDescription = l("地图位置预览", "Map location preview"),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!simplified) {
            item(key = "sdk_guide_card") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = l("API 申请与展示说明", "API Setup & Preview Notes"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (AppLanguage.isEnglish(appLanguage)) {
                                "1. AMap: create an app at lbs.amap.com and add a Web Service key (WGS-84 is converted to GCJ-02 automatically).\n" +
                                    "2. Baidu Maps: create an app at lbsyun.baidu.com and apply for a server-side AK (leave the IP whitelist empty or 0.0.0.0/0).\n" +
                                    "3. Google Maps: enable Geocoding, Static Maps, and Places APIs in Google Cloud, then paste an API key.\n" +
                                    "4. After configuring a key, every location snapshot can resolve an address and load a static map preview."
                            } else {
                                "1. 高德地图：在 lbs.amap.com 创建应用并添加「Web 服务」Key（内置 WGS-84 自动转 GCJ-02）。\n" +
                                    "2. 百度地图：在 lbsyun.baidu.com 创建应用并申请「服务端」AK（IP 白名单留空或设为 0.0.0.0/0）。\n" +
                                    "3. Google Maps：在 Google Cloud 启用 Geocoding、Static Maps 和 Places API，然后填写 API Key。\n" +
                                    "4. 填写任意一个 Key/AK 后，「环境快照」页面中每条位置记录都会自动解析出地址并加载静态地图。"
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
