package com.envspoofer.app.ui.screen

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.CellRadioType
import com.envspoofer.app.model.CellTowerSnapshot
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.ui.component.InteractiveMapPicker
import com.envspoofer.app.ui.util.AppToast
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Button
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4DropdownPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import com.envspoofer.app.ui.util.Os4TextField
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.ui.util.SimulationProgress
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

@Composable
fun ProfileEditorScreen(
    initial: EnvProfile,
    isNewCapture: Boolean,
    onBack: () -> Unit,
    extraBottomPadding: Dp = 0.dp,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by ConfigRepository.state.collectAsState()
    val mapProvider by ConfigRepository.mapSdkProvider.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val paceDisplay by ConfigRepository.paceDisplayEnabled.collectAsState()
    val simplified = LocalSimplifiedUi.current

    val activeProfileIds = SimulationProgress.activeProfileIds(config)
    val canDelete = config.profiles.any { it.id == initial.id }
    val mapApiConfigured = amapKey.isNotBlank() || baiduKey.isNotBlank() || googleKey.isNotBlank()
    val locationPresets = config.locationPresets

    var name by remember(initial) { mutableStateOf(initial.name) }
    var note by remember(initial) { mutableStateOf(initial.note) }
    val originalLat = remember(initial) {
        initial.location.capturedLatitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.latitude else initial.location.latitude
    }
    val originalLng = remember(initial) {
        initial.location.capturedLongitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.longitude else initial.location.longitude
    }
    val originalAlt = remember(initial) {
        initial.location.capturedAltitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.altitude else initial.location.altitude
    }
    var latText by remember(initial) { mutableStateOf(initial.location.latitude.toString()) }
    var lngText by remember(initial) { mutableStateOf(initial.location.longitude.toString()) }
    var altText by remember(initial) { mutableStateOf(initial.location.altitude.toString()) }
    var enableJitter by remember(initial) { mutableStateOf(initial.location.enableJitter) }
    var selectedPresetId by remember(initial) { mutableStateOf(initial.location.presetId) }
    var selectedPresetName by remember(initial) { mutableStateOf(initial.location.presetName) }
    var isRoute by remember(initial) { mutableStateOf(initial.location.isRoute) }
    var routePoints by remember(initial) { mutableStateOf(initial.location.routePoints) }
    var routeSpeedMps by remember(initial) { mutableStateOf(initial.location.routeSpeedMps) }
    var routeSpeedMinMps by remember(initial) { mutableFloatStateOf(initial.location.effectiveRouteSpeedMinMps) }
    var routeSpeedMaxMps by remember(initial) { mutableFloatStateOf(initial.location.effectiveRouteSpeedMaxMps) }
    var routeRealSportEnabled by remember(initial) { mutableStateOf(initial.location.realSportEnabled) }
    var routeRealSportDistanceKm by remember(initial) { mutableFloatStateOf(initial.location.effectiveRealSportDistanceKm) }
    var routeLoop by remember(initial) { mutableStateOf(initial.location.routeLoop) }
    var routeLoopMode by remember(initial) { mutableStateOf(initial.location.effectiveLoopMode) }
    var routeDisableSensorSim by remember(initial) { mutableStateOf(initial.location.disableRouteSensorSim) }
    var routeRunSimEnabled by remember(initial) { mutableStateOf(initial.location.runSimEnabled) }
    var routeRunCadenceSpm by remember(initial) { mutableIntStateOf(initial.location.effectiveRunCadenceSpm) }
    var routeRunCadenceMinSpm by remember(initial) { mutableIntStateOf(initial.location.effectiveRunCadenceMinSpm) }
    var routeRunCadenceMaxSpm by remember(initial) { mutableIntStateOf(initial.location.effectiveRunCadenceMaxSpm) }
    var routeCadenceAutoAdjusted by remember(initial) { mutableStateOf(initial.location.cadenceAutoAdjusted) }
    var isCustomLocation by remember(initial) { mutableStateOf(initial.location.isCustomLocation) }
    var keepCellOnOverriddenLocation by remember(initial) { mutableStateOf(initial.location.keepCellOnOverriddenLocation) }
    var keepWifiOnOverriddenLocation by remember(initial) { mutableStateOf(initial.location.keepWifiOnOverriddenLocation) }
    var showKeepCellWarning by remember { mutableStateOf(false) }
    var showKeepWifiWarning by remember { mutableStateOf(false) }
    var showInlineMapPicker by remember(initial) { mutableStateOf(false) }

    var pendingSaveProfile by remember { mutableStateOf<EnvProfile?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    var ssid by remember(initial) { mutableStateOf(initial.wifi.connectedSsid) }
    var bssid by remember(initial) { mutableStateOf(initial.wifi.connectedBssid) }
    var rssiText by remember(initial) { mutableStateOf(initial.wifi.rssi.toString()) }

    var btName by remember(initial) { mutableStateOf(initial.bluetooth.adapterName) }
    var btAddr by remember(initial) { mutableStateOf(initial.bluetooth.adapterAddress) }

    val firstCell = initial.cell.cells.firstOrNull()
    var opName by remember(initial) { mutableStateOf(initial.cell.networkOperatorName) }
    var opCode by remember(initial) { mutableStateOf(initial.cell.networkOperator) }
    var tacText by remember(initial) { mutableStateOf((firstCell?.lacOrTac ?: 1001).toString()) }
    var cidText by remember(initial) { mutableStateOf((firstCell?.cidOrNci ?: 12345678L).toString()) }

    val isOverriddenLocation = isCustomLocation ||
        (isRoute && routePoints.size >= 2) ||
        !selectedPresetId.isNullOrBlank()

    fun buildEdited(): EnvProfile {
        val lat = latText.toDoubleOrNull() ?: initial.location.latitude
        val lng = lngText.toDoubleOrNull() ?: initial.location.longitude
        val alt = altText.toDoubleOrNull() ?: initial.location.altitude
        val rssi = rssiText.toIntOrNull() ?: initial.wifi.rssi
        val tac = tacText.toIntOrNull() ?: (firstCell?.lacOrTac ?: 1001)
        val cid = cidText.toLongOrNull() ?: (firstCell?.cidOrNci ?: 12345678L)

        val mcc = if (opCode.length >= 3) opCode.substring(0, 3) else "460"
        val mnc = if (opCode.length > 3) opCode.substring(3) else "00"

        val nextCells = if (initial.cell.cells.isNotEmpty()) {
            initial.cell.cells.mapIndexed { idx, cell ->
                if (idx == 0) cell.copy(mcc = mcc, mnc = mnc, lacOrTac = tac, cidOrNci = cid) else cell
            }
        } else {
            listOf(
                CellTowerSnapshot(
                    type = CellRadioType.LTE,
                    registered = true,
                    mcc = mcc,
                    mnc = mnc,
                    lacOrTac = tac,
                    cidOrNci = cid,
                ),
            )
        }

        val overridden = isCustomLocation ||
            (isRoute && routePoints.size >= 2) ||
            !selectedPresetId.isNullOrBlank()
        val preservedCapturedLat = initial.location.capturedLatitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.latitude else null
        val preservedCapturedLng = initial.location.capturedLongitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.longitude else null
        val preservedCapturedAlt = initial.location.capturedAltitude
            ?: if (!initial.location.isOverriddenFromCapture()) initial.location.altitude else null
        return initial.copy(
            name = name.trim().ifBlank { "未命名环境" },
            note = note.trim(),
            location = initial.location.copy(
                latitude = lat,
                longitude = lng,
                altitude = alt,
                accuracy = if (overridden && initial.location.accuracy > 12f) 4.5f else initial.location.accuracy,
                provider = if (overridden) "gps" else initial.location.provider,
                enableJitter = enableJitter,
                presetId = selectedPresetId,
                presetName = selectedPresetName,
                isRoute = isRoute && routePoints.size >= 2,
                routePoints = if (isRoute && routePoints.size >= 2) routePoints else emptyList(),
                routeSpeedMps = routeSpeedMps,
                routeSpeedMinMps = routeSpeedMinMps,
                routeSpeedMaxMps = routeSpeedMaxMps,
                realSportEnabled = routeRealSportEnabled && isRoute && routePoints.size >= 2,
                realSportDistanceKm = routeRealSportDistanceKm,
                routeLoop = routeLoop,
                routeLoopMode = routeLoopMode,
                routeStartTimeMs = if (isRoute && routePoints.size >= 2) System.currentTimeMillis() else 0L,
                isCustomLocation = overridden,
                capturedLatitude = preservedCapturedLat,
                capturedLongitude = preservedCapturedLng,
                capturedAltitude = preservedCapturedAlt,
                disableRouteSensorSim = routeDisableSensorSim,
                runSimEnabled = routeRunSimEnabled,
                runCadenceSpm = routeRunCadenceSpm,
                runCadenceMinSpm = routeRunCadenceMinSpm,
                runCadenceMaxSpm = routeRunCadenceMaxSpm,
                cadenceAutoAdjusted = routeCadenceAutoAdjusted,
                keepCellOnOverriddenLocation = if (overridden) keepCellOnOverriddenLocation else false,
                keepWifiOnOverriddenLocation = if (overridden) keepWifiOnOverriddenLocation else false,
            ),
            wifi = initial.wifi.copy(
                connectedSsid = ssid.trim(),
                connectedBssid = bssid.trim().ifBlank { "02:00:00:00:00:00" },
                rssi = rssi,
                isWifiConnected = ssid.isNotBlank(),
            ),
            bluetooth = initial.bluetooth.copy(
                adapterName = btName.trim().ifBlank { "Android" },
                adapterAddress = btAddr.trim().ifBlank { "02:00:00:00:00:00" },
            ),
            cell = initial.cell.copy(
                networkOperator = opCode.trim().ifBlank { "46000" },
                networkOperatorName = opName.trim().ifBlank { "China Mobile" },
                simOperator = opCode.trim().ifBlank { "46000" },
                simOperatorName = opName.trim().ifBlank { "China Mobile" },
                cells = nextCells,
            ),
        )
    }

    Os4PageScaffold(
        title = if (isNewCapture) "保存录制快照" else "编辑环境快照",
        onBack = onBack,
        extraBottomPadding = extraBottomPadding,
        dialogs = {
            Os4Dialog(
                show = pendingSaveProfile != null,
                title = "确认保存路径设置",
                summary = "当前正在模拟 保存预设会清空本次路程并从头开始，导致位置闪现，确认保存吗？",
                onDismissRequest = { pendingSaveProfile = null },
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
                            dismiss?.invoke()
                            pendingSaveProfile = null
                        },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "确认保存",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            pendingSaveProfile?.let { pending ->
                                ConfigRepository.saveProfile(pending, setActive = false)
                                AppToast.makeText(
                                    context,
                                    "已保存「${pending.name}」",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                dismiss?.invoke()
                                pendingSaveProfile = null
                                onBack()
                            } ?: run {
                                dismiss?.invoke()
                                pendingSaveProfile = null
                            }
                        },
                    )
                }
            }

            Os4Dialog(
                show = showDeleteDialog,
                title = "删除环境快照",
                summary = if (simplified) {
                    "确定删除「${initial.name}」？"
                } else {
                    "确定要删除「${initial.name}」吗？引用该快照的独立应用规则将切回跟随全局方案。"
                },
                onDismissRequest = { showDeleteDialog = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = { dismiss?.invoke() ?: run { showDeleteDialog = false } },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "删除",
                        role = Os4DialogButtonRole.Destructive,
                        onClick = {
                            ConfigRepository.deleteProfile(initial.id)
                            AppToast.makeText(
                                context,
                                "已删除「${initial.name}」",
                                Toast.LENGTH_SHORT,
                            ).show()
                            dismiss?.invoke()
                            showDeleteDialog = false
                            onBack()
                        },
                    )
                }
            }

            Os4Dialog(
                show = showKeepCellWarning,
                title = "保留基站信息提醒",
                summary = "开启后，使用模拟路线或自定义位置预设时将保留录制环境中的基站信息，不再置空。\n\n请注意：开启后应确保所选位置点或路线在录制点附近，否则基站位置与目标坐标距离过远，容易触发高德/系统融合定位将位置拉回录制点。",
                onDismissRequest = { showKeepCellWarning = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = { dismiss?.invoke() ?: run { showKeepCellWarning = false } },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "确定开启",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            keepCellOnOverriddenLocation = true
                            dismiss?.invoke() ?: run { showKeepCellWarning = false }
                        },
                    )
                }
            }

            Os4Dialog(
                show = showKeepWifiWarning,
                title = "保留预设 Wi-Fi 提醒",
                summary = "开启后，使用模拟路线或自定义位置预设时将保留环境预设中录制/配置的 Wi-Fi 信息与扫描列表，不再置空或匿名化 BSSID。\n\n请注意：开启后应确保所选位置点或路线在预设 Wi-Fi 实际覆盖区域附近，否则真实周边或远端 Wi-Fi 特征与位置不符，容易触发高德/系统网络定位将位置拉回原处。",
                onDismissRequest = { showKeepWifiWarning = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = { dismiss?.invoke() ?: run { showKeepWifiWarning = false } },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "确定开启",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            keepWifiOnOverriddenLocation = true
                            dismiss?.invoke() ?: run { showKeepWifiWarning = false }
                        },
                    )
                }
            }
        },
    ) {
        item(key = "basic_title") {
            Os4SmallTitle(text = "基础信息")
        }
        item(key = "basic_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = name,
                        onValueChange = { name = it },
                        label = "方案名称",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = note,
                        onValueChange = { note = it },
                        label = "备注",
                    )
                }
            }
        }

        item(key = "location_title") {
            Os4SmallTitle(text = "位置与路线")
        }
        if (mapApiConfigured || (isRoute && routePoints.size >= 2)) {
            item(key = "location_source_card") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    if (mapApiConfigured) {
                        val presetOptions = remember(locationPresets) {
                            listOf<LocationPreset?>(null) + locationPresets
                        }
                        val presetLabels = remember(locationPresets, isNewCapture, paceDisplay) {
                            listOf(if (isNewCapture) "录制位置 / 手动输入" else "手动坐标 / 自定义") +
                                locationPresets.map { p ->
                                    if (p.type == LocationPresetType.ROUTE) {
                                        val prefix = if (p.isDynamic) "[动态路线]" else "[路线]"
                                        val speedText = if (paceDisplay) {
                                            PaceFormat.formatPace(p.speedMps)
                                        } else {
                                            String.format(Locale.US, "%.1fm/s", p.speedMps)
                                        }
                                        "$prefix ${p.name} (${p.points.size}点 · $speedText)"
                                    } else {
                                        "[单点] ${p.name}"
                                    }
                                }
                        }
                        val selectedIdx = presetOptions.indexOfFirst { it?.id == selectedPresetId }.takeIf { it >= 0 } ?: 0
                        Os4DropdownPreference(
                            title = "位置来源",
                            items = presetLabels,
                            selectedIndex = selectedIdx,
                            onSelectedIndexChange = { idx ->
                                val chosen = presetOptions.getOrNull(idx)
                                if (chosen == null) {
                                    latText = originalLat.toString()
                                    lngText = originalLng.toString()
                                    altText = originalAlt.toString()
                                    selectedPresetId = null
                                    selectedPresetName = ""
                                    isRoute = false
                                    routePoints = emptyList()
                                    routeDisableSensorSim = false
                                    routeRunSimEnabled = false
                                    routeRunCadenceSpm = 160
                                    routeRunCadenceMinSpm = 160
                                    routeRunCadenceMaxSpm = 160
                                    routeCadenceAutoAdjusted = false
                                    routeSpeedMinMps = routeSpeedMps
                                    routeSpeedMaxMps = routeSpeedMps
                                    routeRealSportEnabled = false
                                    routeRealSportDistanceKm = 3.0f
                                    isCustomLocation = false
                                    keepCellOnOverriddenLocation = false
                                    keepWifiOnOverriddenLocation = false
                                } else {
                                    val pt = chosen.points.firstOrNull()
                                    if (pt != null) {
                                        latText = String.format(Locale.US, "%.6f", pt.latitude)
                                        lngText = String.format(Locale.US, "%.6f", pt.longitude)
                                        altText = String.format(Locale.US, "%.1f", pt.altitude)
                                    }
                                    selectedPresetId = chosen.id
                                    selectedPresetName = chosen.name
                                    val chosenIsRoute = chosen.type == LocationPresetType.ROUTE && chosen.points.size >= 2
                                    isRoute = chosenIsRoute
                                    routePoints = if (chosenIsRoute) chosen.points else emptyList()
                                    routeSpeedMps = chosen.speedMps
                                    routeSpeedMinMps = chosen.effectiveSpeedMinMps
                                    routeSpeedMaxMps = chosen.effectiveSpeedMaxMps
                                    routeRealSportEnabled = chosen.realSportEnabled
                                    routeRealSportDistanceKm = chosen.effectiveRealSportDistanceKm
                                    routeLoop = chosen.loopRoute
                                    routeLoopMode = chosen.effectiveLoopMode
                                    routeDisableSensorSim = chosen.disableRouteSensorSim
                                    routeRunSimEnabled = chosen.runSimEnabled
                                    routeRunCadenceSpm = chosen.effectiveRunCadenceSpm
                                    routeRunCadenceMinSpm = chosen.effectiveRunCadenceMinSpm
                                    routeRunCadenceMaxSpm = chosen.effectiveRunCadenceMaxSpm
                                    routeCadenceAutoAdjusted = chosen.cadenceAutoAdjusted
                                    isCustomLocation = true
                                    showInlineMapPicker = false
                                }
                            },
                        )
                    }
                    if (isRoute && routePoints.size >= 2) {
                        Os4SwitchPreference(
                            title = "首尾相接循环",
                            summary = if (simplified) {
                                null
                            } else if (initial.isDynamic) {
                                "开启后按该路径循环移动；动态录制检测到首尾接近时会自动开启"
                            } else {
                                "开启后到达终点会回到起点继续循环，关闭则停留在终点"
                            },
                            checked = routeLoop,
                            onCheckedChange = { checked ->
                                routeLoop = checked
                                routeLoopMode = if (checked) {
                                    if (routeLoopMode == RouteLoopMode.STOP) RouteLoopMode.CLOSED else routeLoopMode
                                } else {
                                    RouteLoopMode.STOP
                                }
                            },
                        )
                    }
                }
            }
        }
        item(key = "location_coords_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = latText,
                        onValueChange = {
                            latText = it
                            selectedPresetId = null
                            isRoute = false
                            routeDisableSensorSim = false
                            routeRunSimEnabled = false
                            routeRunCadenceSpm = 160
                            routeRunCadenceMinSpm = 160
                            routeRunCadenceMaxSpm = 160
                            routeCadenceAutoAdjusted = false
                            routeSpeedMinMps = routeSpeedMps
                            routeSpeedMaxMps = routeSpeedMps
                            routeRealSportEnabled = false
                            routeRealSportDistanceKm = 3.0f
                            isCustomLocation = true
                        },
                        label = "纬度 (Lat)",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = lngText,
                        onValueChange = {
                            lngText = it
                            selectedPresetId = null
                            isRoute = false
                            routeDisableSensorSim = false
                            routeRunSimEnabled = false
                            routeRunCadenceSpm = 160
                            routeRunCadenceMinSpm = 160
                            routeRunCadenceMaxSpm = 160
                            routeCadenceAutoAdjusted = false
                            routeSpeedMinMps = routeSpeedMps
                            routeSpeedMaxMps = routeSpeedMps
                            routeRealSportEnabled = false
                            routeRealSportDistanceKm = 3.0f
                            isCustomLocation = true
                        },
                        label = "经度 (Lng)",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = altText,
                        onValueChange = { altText = it },
                        label = "海拔 (m)",
                    )

                    if (mapApiConfigured) {
                        if (isRoute && routePoints.size >= 2) {
                            val routeSummary = buildString {
                                append("已选路线：「${selectedPresetName.ifBlank { "预设路线" }}」· ${routePoints.size} 点")
                                if (routeRealSportEnabled) {
                                    if (paceDisplay) {
                                        append(" · 真实运动 · 配速 ${PaceFormat.formatPace(routeSpeedMps)}")
                                    } else {
                                        append(" · 真实运动 · 均速 ${String.format(Locale.US, "%.1f", routeSpeedMps)} m/s")
                                    }
                                    append(" · 目标 ${String.format(Locale.US, "%.1f", routeRealSportDistanceKm)} km")
                                } else {
                                    val lo = minOf(routeSpeedMinMps, routeSpeedMaxMps)
                                    val hi = maxOf(routeSpeedMinMps, routeSpeedMaxMps)
                                    if (paceDisplay) {
                                        if (hi - lo > 0.01f) {
                                            append(" · 配速 ${PaceFormat.formatPaceRange(lo, hi)}")
                                        } else {
                                            append(" · 配速 ${PaceFormat.formatPace(routeSpeedMps)}")
                                        }
                                    } else if (hi - lo > 0.01f) {
                                        append(" · ${String.format(Locale.US, "%.1f", lo)}-${String.format(Locale.US, "%.1f", hi)} m/s")
                                    } else {
                                        append(" · ${String.format(Locale.US, "%.1f", routeSpeedMps)} m/s")
                                    }
                                }
                                append("（可在路线预设编辑中调速与步频）")
                            }
                            Text(
                                text = routeSummary,
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        }
                        Os4Button(
                            text = if (showInlineMapPicker) "收起地图自定义选点" else "地图自定义选点",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { showInlineMapPicker = !showInlineMapPicker },
                        )
                        if (showInlineMapPicker) {
                            val curLat = latText.toDoubleOrNull() ?: initial.location.latitude
                            val curLng = lngText.toDoubleOrNull() ?: initial.location.longitude
                            InteractiveMapPicker(
                                isRouteMode = false,
                                points = listOf(RoutePoint(curLat, curLng)),
                                onPointsChange = { pts ->
                                    pts.firstOrNull()?.let { picked ->
                                        latText = String.format(Locale.US, "%.6f", picked.latitude)
                                        lngText = String.format(Locale.US, "%.6f", picked.longitude)
                                        selectedPresetId = null
                                        selectedPresetName = ""
                                        isRoute = false
                                        routePoints = emptyList()
                                        routeDisableSensorSim = false
                                        routeRunSimEnabled = false
                                        routeRunCadenceSpm = 160
                                        routeRunCadenceMinSpm = 160
                                        routeRunCadenceMaxSpm = 160
                                        routeCadenceAutoAdjusted = false
                                        routeSpeedMinMps = routeSpeedMps
                                        routeSpeedMaxMps = routeSpeedMps
                                        routeRealSportEnabled = false
                                        routeRealSportDistanceKm = 3.0f
                                        isCustomLocation = true
                                    }
                                },
                                mapProvider = mapProvider,
                                amapKey = amapKey,
                                baiduKey = baiduKey,
                                googleKey = googleKey,
                                initialCenterLat = curLat,
                                initialCenterLng = curLng,
                                resetKey = initial.id,
                            )
                        }
                    }
                }
            }
        }
        item(key = "location_options_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Os4SwitchPreference(
                    title = "微幅随机漂移",
                    summary = if (simplified) null else "模拟真实 GPS 轻微波动，避免静态坐标特征",
                    checked = enableJitter,
                    onCheckedChange = { enableJitter = it },
                )

                AnimatedVisibility(visible = isOverriddenLocation) {
                    Column {
                        Os4SwitchPreference(
                            title = "模拟路线/预设时保留基站信息",
                            summary = if (simplified) null else "默认关闭以防基站冲突导致位置拉回；开启前请确认位置点在录制点附近",
                            checked = keepCellOnOverriddenLocation,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    showKeepCellWarning = true
                                } else {
                                    keepCellOnOverriddenLocation = false
                                }
                            },
                        )
                        Os4SwitchPreference(
                            title = "模拟路线/预设时保留预设 Wi-Fi",
                            summary = if (simplified) null else "默认关闭并匿名 BSSID/清空扫描以防 Wi-Fi 定位拉回；开启前请确认位置在录制点附近",
                            checked = keepWifiOnOverriddenLocation,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    showKeepWifiWarning = true
                                } else {
                                    keepWifiOnOverriddenLocation = false
                                }
                            },
                        )
                    }
                }
            }
        }

        item(key = "wifi_bt_title") {
            Os4SmallTitle(text = "Wi-Fi 与蓝牙")
        }
        item(key = "wifi_bt_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = ssid,
                        onValueChange = { ssid = it },
                        label = "已连 Wi-Fi SSID",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = bssid,
                        onValueChange = { bssid = it },
                        label = "Wi-Fi BSSID",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = rssiText,
                        onValueChange = { rssiText = it },
                        label = "RSSI",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = btName,
                        onValueChange = { btName = it },
                        label = "蓝牙名称",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = btAddr,
                        onValueChange = { btAddr = it },
                        label = "蓝牙 MAC",
                    )
                }
            }
        }

        item(key = "cell_title") {
            Os4SmallTitle(text = "基站信息")
        }
        item(key = "cell_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = opName,
                        onValueChange = { opName = it },
                        label = "运营商名称",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = opCode,
                        onValueChange = { opCode = it },
                        label = "MCC+MNC",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = tacText,
                        onValueChange = { tacText = it },
                        label = "基站 TAC/LAC",
                    )
                    Os4TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = cidText,
                        onValueChange = { cidText = it },
                        label = "基站 CID/NCI",
                    )
                    if (!simplified) {
                        Text(
                            text = "附带已扫描数据：${initial.wifi.scanResults.size} 个 Wi-Fi AP · ${initial.bluetooth.bondedDevices.size} 个已配对蓝牙 · ${initial.bluetooth.nearbyDevices.size} 个附近 BLE · ${initial.cell.cells.size} 个基站",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }

        item(key = "editor_actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Os4DialogButton(
                    modifier = Modifier.weight(1f),
                    text = "保存",
                    role = Os4DialogButtonRole.Primary,
                    onClick = {
                        val saved = buildEdited()
                        val activeRoute = saved.location.isRoute && saved.id in activeProfileIds
                        if (activeRoute) {
                            pendingSaveProfile = saved
                        } else {
                            ConfigRepository.saveProfile(saved, setActive = false)
                            AppToast.makeText(
                                context,
                                "已保存「${saved.name}」",
                                Toast.LENGTH_SHORT,
                            ).show()
                            onBack()
                        }
                    },
                )
                if (canDelete) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "删除",
                        role = Os4DialogButtonRole.Destructive,
                        onClick = { showDeleteDialog = true },
                    )
                } else {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = onBack,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
