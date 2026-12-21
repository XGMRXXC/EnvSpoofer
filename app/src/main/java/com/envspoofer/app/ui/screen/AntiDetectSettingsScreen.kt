package com.envspoofer.app.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AntiDetectSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val simplified = LocalSimplifiedUi.current

    var showSuspiciousHideWarning by remember { mutableStateOf(false) }
    var pendingSuspiciousApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    Os4PageScaffold(
        title = "反检测设置",
        onBack = onBack,
        dialogs = {
            Os4Dialog(
                show = showSuspiciousHideWarning,
                title = "风险提示：隐藏所有可疑应用",
                summary = "开启后将向已勾选开启的应用隐藏所有申请了模拟位置权限 (ACCESS_MOCK_LOCATION) 的应用。\n\n可能遇到的问题：\n• 部分地图、开发者或测试/自检工具也声明了该权限，隐藏后目标应用将无法读取或拉起它们\n• 以下应用（除自身及系统核心组件外）将被一并隐藏（共 ${pendingSuspiciousApps.size} 个）：",
                onDismissRequest = { showSuspiciousHideWarning = false },
            ) {
                val dismiss = LocalDismissState.current
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (pendingSuspiciousApps.isEmpty()) {
                            Text(
                                text = "当前设备上未检测到其他申请了模拟位置权限的应用（仍将持续隐藏本应用自身）。",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        } else {
                            pendingSuspiciousApps.forEach { (pkg, label) ->
                                Text(
                                    text = "• $label ($pkg)",
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "取消",
                            onClick = {
                                dismiss?.invoke() ?: run { showSuspiciousHideWarning = false }
                            },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "确定开启",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                ConfigRepository.setHideSuspiciousAppsEnabled(
                                    enabled = true,
                                    suspiciousPackages = pendingSuspiciousApps.map { it.first },
                                )
                                dismiss?.invoke() ?: run { showSuspiciousHideWarning = false }
                            },
                        )
                    }
                }
            }
        },
    ) {
        item(key = "anti_detect_signal_title") {
            Os4SmallTitle(text = "行为与信号防检测")
        }

        item(key = "anti_detect_signal_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4SwitchPreference(
                        title = "拟人化运动（朝向/步频/速度/路线）",
                        summary = if (simplified) null else "默认开启：在模拟手持朝向浮动的基础上，为步频加入逐级噪声、为速度加入平滑随机波动、为路线加入约 ±1m 的横向偏移，使模拟跑步更接近真人",
                        checked = config.isHumanizeEnabled,
                        onCheckedChange = { ConfigRepository.setHumanizeEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = "模拟 GPS 信号优良",
                        summary = if (simplified) null else "强制输出高精度 (2~4m)、18+ 颗高信噪比卫星与优质 GNSS/NMEA 状态，避免室内 GPS 信号弱导致应用限制使用",
                        checked = config.strongGpsSignalEnabled,
                        onCheckedChange = { ConfigRepository.setStrongGpsSignalEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = "质量优化",
                        summary = if (simplified) null else "针对轨迹点位质量打分与 SDK 启发式校验专门优化：确保连续点位不重复、精度 <10m、卫星数 ≥15 且必带 extras、速度/海拔/航向非零并保持 GPS 优质状态",
                        checked = config.trajectoryQualityOptEnabled,
                        onCheckedChange = { ConfigRepository.setTrajectoryQualityOptEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = "室外虚拟 Wi-Fi 扫描",
                        summary = if (simplified) null else "位置被覆盖且未保留原 Wi-Fi 时，不再将扫描列表置空，而是合成 3~6 个室外弱信号 (-78~-92 dBm)、随机无库 MAC (LAA) 的动态虚拟 AP，避免暴露置空且不会触发定位拉回",
                        checked = config.outdoorSyntheticWifiEnabled,
                        onCheckedChange = { ConfigRepository.setOutdoorSyntheticWifiEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = "FuckMI",
                        summary = if (simplified) null else "默认关闭：针对小米 HyperOS (=MI GLP= / metoknlp) 底层定位泄露，阻断系统向 GNSS HAL 注入真实网络定位，并在 LocationListenerTransport / ILocationListener 最终出口强制按 PID 拦截改写与 NMEA 启动门控",
                        checked = config.fuckMiEnabled,
                        onCheckedChange = { ConfigRepository.setFuckMiEnabled(it) },
                    )
                    Os4SwitchPreference(
                        title = "严格隔离",
                        summary = if (simplified) null else "防泄露兜底：若模拟配置缺失或底层伪造失效，强制拦截并置空位置、Wi-Fi、基站、蓝牙、GNSS/NMEA 与传感器，禁止回落获取真实设备数据",
                        checked = config.strictIsolationEnabled,
                        onCheckedChange = { ConfigRepository.setStrictIsolationEnabled(it) },
                    )
                }
            }
        }

        item(key = "anti_detect_hide_title") {
            Os4SmallTitle(text = "隐藏与模块隐蔽")
        }

        item(key = "anti_detect_hide_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4SwitchPreference(
                        title = "增强隐蔽模式",
                        summary = if (simplified) null else "隐藏模拟标记与本应用包名，同步伪造 GNSS 卫星/NMEA 报文并加入自然信号抖动",
                        checked = config.isStealthEnabled,
                        onCheckedChange = { ConfigRepository.setStealthEnabled(it) },
                    )

                    AnimatedVisibility(visible = config.isStealthEnabled) {
                        Column {
                            Os4SwitchPreference(
                                title = "向已勾选应用隐藏自身",
                                summary = if (simplified) null else "参考 HMA-OSS 在系统 PackageManager / AppsFilter 层向已启用规则的应用隐藏本应用包名、组件与 UID（可对抗 QUERY_ALL_PACKAGES 与 UID 反查）",
                                checked = config.isHideSelfFromAppsEnabled,
                                onCheckedChange = { ConfigRepository.setHideSelfFromAppsEnabled(it) },
                            )
                            AnimatedVisibility(visible = config.isHideSelfFromAppsEnabled) {
                                Os4SwitchPreference(
                                    title = "隐藏所有可疑应用",
                                    summary = if (simplified) {
                                        null
                                    } else if (config.hideSuspiciousAppsEnabled) {
                                        "已开启 · 已隐藏 ${config.suspiciousHidePackages.size} 个申请了模拟位置权限的应用"
                                    } else {
                                        "默认关闭：向已勾选应用隐藏所有申请了模拟位置权限的应用"
                                    },
                                    checked = config.hideSuspiciousAppsEnabled,
                                    onCheckedChange = { checked ->
                                        if (!checked) {
                                            ConfigRepository.setHideSuspiciousAppsEnabled(false)
                                        } else {
                                            scope.launch {
                                                val found = withContext(Dispatchers.IO) {
                                                    ConfigRepository.scanMockLocationApps(context)
                                                }
                                                pendingSuspiciousApps = found
                                                showSuspiciousHideWarning = true
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
