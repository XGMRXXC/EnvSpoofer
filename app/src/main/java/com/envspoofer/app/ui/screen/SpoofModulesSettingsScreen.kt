package com.envspoofer.app.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference

@Composable
fun SpoofModulesSettingsScreen(
    onBack: () -> Unit,
) {
    val config by ConfigRepository.state.collectAsState()
    val simplified = LocalSimplifiedUi.current

    Os4PageScaffold(
        title = "伪装模块开关",
        onBack = onBack,
    ) {
        item(key = "spoof_modules_header") {
            Os4SmallTitle(text = "默认伪装模块（全局模式）")
        }

        item(key = "spoof_modules_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4SwitchPreference(
                        title = "伪装位置信息 (GPS / Network / GMS)",
                        summary = if (simplified) null else "覆盖系统定位、GNSS 与常见地图 SDK 获取到的坐标",
                        checked = config.globalSpoofLocation,
                        onCheckedChange = { ConfigRepository.updateGlobalToggles(location = it) },
                    )
                    Os4SwitchPreference(
                        title = "伪装 Wi-Fi 状态与扫描结果",
                        summary = if (simplified) null else "覆盖已连接 Wi-Fi 的 SSID / BSSID 及周边 AP 扫描列表",
                        checked = config.globalSpoofWifi,
                        onCheckedChange = { ConfigRepository.updateGlobalToggles(wifi = it) },
                    )
                    Os4SwitchPreference(
                        title = "伪装蓝牙适配器、已配对与 BLE 扫描",
                        summary = if (simplified) null else "覆盖蓝牙适配器信息、已配对设备与周边 BLE 广播",
                        checked = config.globalSpoofBluetooth,
                        onCheckedChange = { ConfigRepository.updateGlobalToggles(bluetooth = it) },
                    )
                    Os4SwitchPreference(
                        title = "伪装基站信息与运营商",
                        summary = if (simplified) null else "覆盖蜂窝网络运营商、TAC/LAC 与 CID/NCI 等基站信息",
                        checked = config.globalSpoofCell,
                        onCheckedChange = { ConfigRepository.updateGlobalToggles(cell = it) },
                    )
                }
            }
        }
    }
}
