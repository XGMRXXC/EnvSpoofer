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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.CadenceAutoTuner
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
import com.envspoofer.app.ui.util.Os4RangeSlider
import com.envspoofer.app.ui.util.Os4Slider
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import com.envspoofer.app.ui.util.Os4TextField
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.ui.util.SimulationProgress
import com.envspoofer.app.ui.util.Text
import com.envspoofer.app.xposed.RouteNavigator
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun LocationPresetEditorScreen(
    initial: LocationPreset,
    onBack: () -> Unit,
    extraBottomPadding: Dp = 0.dp,
) {
    val context = LocalContext.current
    val config by ConfigRepository.state.collectAsState()
    val mapProvider by ConfigRepository.mapSdkProvider.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val paceDisplay by ConfigRepository.paceDisplayEnabled.collectAsState()
    val simplified = LocalSimplifiedUi.current

    val activePresetIds = SimulationProgress.activePresetIds(config)
    val canDelete = config.locationPresets.any { it.id == initial.id }
    val selectedRealSportPresetIds = config.selectedRealSportPresetIds
    val seedLat = config.activeProfile()?.location?.latitude
        ?: config.profiles.firstOrNull()?.location?.latitude
        ?: 39.9042
    val seedLng = config.activeProfile()?.location?.longitude
        ?: config.profiles.firstOrNull()?.location?.longitude
        ?: 116.4074

    var name by remember(initial) { mutableStateOf(initial.name) }
    var points by remember(initial) { mutableStateOf(initial.points) }
    var speedMps by remember(initial) { mutableFloatStateOf(initial.speedMps.coerceIn(0.3f, 30.0f)) }
    var speedMinMps by remember(initial) { mutableFloatStateOf(initial.effectiveSpeedMinMps) }
    var speedMaxMps by remember(initial) { mutableFloatStateOf(initial.effectiveSpeedMaxMps) }
    var realSportEnabled by remember(initial) { mutableStateOf(initial.realSportEnabled) }
    var realSportDistanceKm by remember(initial) { mutableFloatStateOf(initial.effectiveRealSportDistanceKm) }
    var loopRoute by remember(initial) { mutableStateOf(initial.loopRoute) }
    var loopMode by remember(initial) { mutableStateOf(initial.effectiveLoopMode) }
    var disableRouteSensorSim by remember(initial) { mutableStateOf(initial.disableRouteSensorSim) }
    var runSimEnabled by remember(initial) { mutableStateOf(initial.runSimEnabled) }
    var runCadenceSpm by remember(initial) { mutableIntStateOf(initial.effectiveRunCadenceSpm) }
    var runCadenceMinSpm by remember(initial) { mutableIntStateOf(initial.effectiveRunCadenceMinSpm) }
    var runCadenceMaxSpm by remember(initial) { mutableIntStateOf(initial.effectiveRunCadenceMaxSpm) }
    var cadenceAutoAdjusted by remember(initial) { mutableStateOf(initial.cadenceAutoAdjusted) }

    var pendingSavePreset by remember { mutableStateOf<LocationPreset?>(null) }
    var autoCadenceNotice by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val isRoute = initial.type == LocationPresetType.ROUTE

    Os4PageScaffold(
        title = if (isRoute) "编辑路线预设" else "编辑单点预设",
        onBack = onBack,
        extraBottomPadding = extraBottomPadding,
        dialogs = {
            Os4Dialog(
                show = pendingSavePreset != null,
                title = "确认保存路径预设",
                summary = "当前正在模拟 保存预设会清空本次路程并从头开始，导致位置闪现，确认保存吗？",
                onDismissRequest = { pendingSavePreset = null },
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
                            pendingSavePreset = null
                        },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "确认保存",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            pendingSavePreset?.let { pending ->
                                ConfigRepository.saveLocationPreset(pending)
                                AppToast.makeText(
                                    context,
                                    "已保存预设「${pending.name}」",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                dismiss?.invoke()
                                pendingSavePreset = null
                                onBack()
                            } ?: run {
                                dismiss?.invoke()
                                pendingSavePreset = null
                            }
                        },
                    )
                }
            }

            autoCadenceNotice?.let { (minSpm, maxSpm) ->
                Os4Dialog(
                    show = true,
                    title = "步频模拟已自动开启并调整",
                    summary = if (simplified) {
                        "已自动开启跑步步频模拟，并按当前配速设置步频：$minSpm - $maxSpm 步/分钟。"
                    } else {
                        "已自动开启跑步步频模拟，并根据当前配速和已勾选的真实运动预设，把步频上下限调整为 $minSpm - $maxSpm 步/分钟。\n\n实际运行时会随实时速度、坡度、转弯、跑走结合和终点减速继续适配。"
                    },
                    onDismissRequest = { autoCadenceNotice = null },
                ) {
                    val dismiss = LocalDismissState.current
                    Os4DialogButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = "知道了",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            dismiss?.invoke()
                            autoCadenceNotice = null
                        },
                    )
                }
            }

            Os4Dialog(
                show = showDeleteDialog,
                title = "删除位置预设",
                summary = if (simplified) {
                    "确定删除「${initial.name}」？"
                } else {
                    "确定要删除「${initial.name}」吗？已保存的环境快照仍会保留当前坐标。"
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
                            ConfigRepository.deleteLocationPreset(initial.id)
                            AppToast.makeText(
                                context,
                                "已删除预设「${initial.name}」",
                                Toast.LENGTH_SHORT,
                            ).show()
                            dismiss?.invoke()
                            showDeleteDialog = false
                            onBack()
                        },
                    )
                }
            }
        },
    ) {
        item(key = "preset_name_card") {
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
                }
            }
        }

        item(key = "preset_map_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InteractiveMapPicker(
                        isRouteMode = isRoute,
                        loopClosed = loopRoute,
                        points = points,
                        onPointsChange = { points = it },
                        mapProvider = mapProvider,
                        amapKey = amapKey,
                        baiduKey = baiduKey,
                        googleKey = googleKey,
                        initialCenterLat = initial.points.firstOrNull()?.latitude ?: seedLat,
                        initialCenterLng = initial.points.firstOrNull()?.longitude ?: seedLng,
                        resetKey = initial.id,
                    )
                }
            }
        }

        if (isRoute) {
            val distMeters = RouteNavigator.totalDistanceMeters(points, loopClosed = loopRoute)
            val openDistMeters = RouteNavigator.totalDistanceMeters(points, loopClosed = false)
            val closingMeters = maxOf(0.0, distMeters - openDistMeters)
            val rangeLo = minOf(speedMinMps, speedMaxMps).coerceIn(0.3f, 30.0f)
            val rangeHi = maxOf(speedMinMps, speedMaxMps).coerceIn(0.3f, 30.0f)
            val averageSpeed = if (realSportEnabled) {
                speedMps.coerceIn(0.3f, 30.0f)
            } else {
                ((rangeLo + rangeHi) / 2f).coerceIn(0.3f, 30.0f)
            }
            val targetMeters = if (realSportEnabled) realSportDistanceKm * 1000f else distMeters.toFloat()
            val durationSec = if (averageSpeed > 0f && targetMeters > 0f) (targetMeters / averageSpeed).toInt() else 0
            val distStr = if (distMeters >= 1000.0) {
                String.format(Locale.US, "%.2f km", distMeters / 1000.0)
            } else {
                String.format(Locale.US, "%.0f m", distMeters)
            }
            val targetStr = if (realSportDistanceKm >= 1f) {
                String.format(Locale.US, "%.2f km", realSportDistanceKm)
            } else {
                String.format(Locale.US, "%.0f m", realSportDistanceKm * 1000f)
            }

            item(key = "route_settings_title") {
                Os4SmallTitle(text = "路线与运动参数")
            }
            item(key = "route_speed_card") {
                LaunchedEffect(realSportEnabled, averageSpeed, selectedRealSportPresetIds) {
                    if (realSportEnabled) {
                        val range = CadenceAutoTuner.recommendedRange(
                            averageSpeed,
                            selectedRealSportPresetIds,
                        )
                        runCadenceMinSpm = range.minSpm
                        runCadenceMaxSpm = range.maxSpm
                        runCadenceSpm = ((range.minSpm + range.maxSpm) / 2.0)
                            .roundToInt()
                            .coerceIn(50, 200)
                        cadenceAutoAdjusted = true
                    }
                }
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (paceDisplay) {
                                if (realSportEnabled) {
                                    "平均配速：${PaceFormat.formatPace(averageSpeed)}"
                                } else {
                                    "配速范围：${PaceFormat.formatPaceRange(rangeLo, rangeHi)}"
                                }
                            } else if (realSportEnabled) {
                                String.format(Locale.US, "平均速度：%.1f m/s (%.1f km/h)", averageSpeed, averageSpeed * 3.6f)
                            } else {
                                String.format(Locale.US, "速度范围：%.1f - %.1f m/s", rangeLo, rangeHi)
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!simplified && distMeters > 0.0) {
                            Text(
                                text = if (realSportEnabled) {
                                    if (paceDisplay) {
                                        "真实运动目标 $targetStr · 平均配速约 ${PaceFormat.formatPace(averageSpeed)} · 预计约 ${durationSec} 秒"
                                    } else {
                                        "真实运动目标 $targetStr · 平均速度约 ${String.format(Locale.US, "%.1f", averageSpeed)} m/s · 预计约 ${durationSec} 秒"
                                    }
                                } else if (loopRoute) {
                                    "一圈路程 $distStr · 单圈约 ${durationSec} 秒"
                                } else {
                                    "总路程 $distStr · 单程约 ${durationSec} 秒"
                                },
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }

                        if (realSportEnabled) {
                            Os4Slider(
                                value = speedMps.coerceIn(0.3f, 30.0f),
                                onValueChange = { speedMps = it },
                                valueRange = 0.3f..30.0f,
                            )
                        } else {
                            val speedRangeFormatter: (Float) -> String = if (paceDisplay) {
                                { PaceFormat.formatPace(it) }
                            } else {
                                { String.format(Locale.US, "%.1f", it) }
                            }
                            Os4RangeSlider(
                                minValue = rangeLo,
                                maxValue = rangeHi,
                                onMinChange = { next ->
                                    speedMinMps = next.coerceIn(0.3f, 30.0f)
                                    speedMaxMps = maxOf(speedMaxMps, speedMinMps).coerceIn(0.3f, 30.0f)
                                    speedMps = ((speedMinMps + speedMaxMps) / 2f).coerceIn(0.3f, 30.0f)
                                },
                                onMaxChange = { next ->
                                    speedMaxMps = next.coerceIn(0.3f, 30.0f)
                                    speedMinMps = minOf(speedMinMps, speedMaxMps).coerceIn(0.3f, 30.0f)
                                    speedMps = ((speedMinMps + speedMaxMps) / 2f).coerceIn(0.3f, 30.0f)
                                },
                                valueRange = 0.3f..30.0f,
                                minLabel = if (paceDisplay) "最慢" else "下限",
                                maxLabel = if (paceDisplay) "最快" else "上限",
                                valueFormatter = speedRangeFormatter,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("步行" to 1.4f, "慢跑" to 2.8f, "骑行" to 5.5f, "驾车" to 13.9f).forEach { (label, valMps) ->
                                Os4Button(
                                    text = label,
                                    modifier = Modifier.weight(1f),
                                    primary = if (realSportEnabled) {
                                        kotlin.math.abs(speedMps - valMps) < 0.25f
                                    } else {
                                        valMps in (rangeLo - 0.2f)..(rangeHi + 0.2f)
                                    },
                                    compact = true,
                                    onClick = {
                                        if (realSportEnabled) {
                                            speedMps = valMps
                                        } else {
                                            speedMinMps = valMps
                                            speedMaxMps = valMps
                                            speedMps = valMps
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item(key = "route_real_sport_card") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Os4SwitchPreference(
                        title = "真实运动",
                        summary = if (simplified) null else "按勾选的真实跑步节奏预设模拟全程：平均速度保持设定值附近，按里程分段变速；若路线长度大于目标里程，以目标里程为准并在到达时停止；需在『设置 → 真实运动设置』中勾选至少一个预设",
                        checked = realSportEnabled,
                        onCheckedChange = { checked ->
                            realSportEnabled = checked
                            if (checked) {
                                val nextSpeed = ((rangeLo + rangeHi) / 2f).coerceIn(0.3f, 30.0f)
                                speedMps = nextSpeed
                                runSimEnabled = true
                                val range = CadenceAutoTuner.recommendedRange(
                                    nextSpeed,
                                    selectedRealSportPresetIds,
                                )
                                runCadenceMinSpm = range.minSpm
                                runCadenceMaxSpm = range.maxSpm
                                runCadenceSpm = ((range.minSpm + range.maxSpm) / 2.0)
                                    .roundToInt()
                                    .coerceIn(50, 200)
                                cadenceAutoAdjusted = true
                                autoCadenceNotice = range.minSpm to range.maxSpm
                            } else {
                                speedMinMps = speedMps.coerceIn(0.3f, 30.0f)
                                speedMaxMps = speedMps.coerceIn(0.3f, 30.0f)
                                cadenceAutoAdjusted = false
                            }
                        },
                    )

                    AnimatedVisibility(visible = realSportEnabled) {
                        Column(
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = String.format(Locale.US, "总里程：%.2f km", realSportDistanceKm),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Os4Slider(
                                value = realSportDistanceKm.coerceIn(0.5f, 50.0f),
                                onValueChange = { realSportDistanceKm = it.coerceIn(0.5f, 50.0f) },
                                valueRange = 0.5f..50.0f,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("3 km" to 3f, "5 km" to 5f, "10 km" to 10f, "半马" to 21.0975f).forEach { (label, km) ->
                                    Os4Button(
                                        text = label,
                                        modifier = Modifier.weight(1f),
                                        primary = kotlin.math.abs(realSportDistanceKm - km) < 0.1f,
                                        compact = true,
                                        onClick = { realSportDistanceKm = km },
                                    )
                                }
                            }
                            if (!simplified) {
                                Text(
                                    text = "开始模拟时会从已勾选的真实运动预设中随机抽取一种；例如勾选『前慢后快 2:1』时，3 km 会表现为前 2/3 里程慢、最后 1/3 里程加速。若单程路线长度大于目标里程，会在达到目标里程时停止，不会跑完整个路线。",
                                    fontSize = 11.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                if (!loopRoute && realSportDistanceKm * 1000f > distMeters && distMeters > 0.0) {
                                    Text(
                                        text = "当前关闭了循环，且目标里程超过单程路线长度；模拟会在路线终点提前停止，建议开启首尾循环。",
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "route_motion_prefs_card") {
                val loopModes = listOf(
                    RouteLoopMode.CLOSED,
                    RouteLoopMode.RETRACE,
                    RouteLoopMode.LINEAR_RETURN,
                    RouteLoopMode.STOP,
                )
                val loopLabels = listOf("闭环循环", "往返循环", "直线回起", "到终点停止")
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Os4DropdownPreference(
                        title = "循环方式",
                        summary = if (simplified) null else "控制到达终点后的移动方式；往返不会补直线闭合段",
                        items = loopLabels,
                        selectedIndex = loopModes.indexOf(loopMode).takeIf { it >= 0 } ?: 0,
                        onSelectedIndexChange = { index ->
                            val next = loopModes[index]
                            loopMode = next
                            loopRoute = next != RouteLoopMode.STOP
                        },
                    )
                    if ((loopMode == RouteLoopMode.CLOSED || loopMode == RouteLoopMode.LINEAR_RETURN) &&
                        openDistMeters > 0.0 &&
                        closingMeters > maxOf(openDistMeters * 0.3, 100.0)
                    ) {
                        Text(
                            text = "路线首尾相距较远，这两种循环方式会在终点与起点之间补一段闭合线，可能显得不自然；可改用往返循环或真正闭合的路线。",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }

                    Os4SwitchPreference(
                        title = "模拟陀螺仪/加速度朝向向前",
                        summary = if (simplified) null else "按路线前进方向实时模拟方向、陀螺仪、磁场与步态加速度（系统框架模式下在系统 SensorService 内按应用独立生效）",
                        checked = !disableRouteSensorSim,
                        onCheckedChange = { disableRouteSensorSim = !it },
                    )

                    Os4SwitchPreference(
                        title = "开启跑步步频模拟",
                        summary = if (simplified) null else "通过加速度 XYZ 与陀螺仪模拟真实跑步步频与摆臂节奏，可为不同预设分别配置并在多应用中同时独立运行",
                        checked = runSimEnabled,
                        onCheckedChange = { runSimEnabled = it },
                    )

                    AnimatedVisibility(visible = runSimEnabled) {
                        Column(
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val cadenceLo = minOf(runCadenceMinSpm, runCadenceMaxSpm).coerceIn(50, 200)
                            val cadenceHi = maxOf(runCadenceMinSpm, runCadenceMaxSpm).coerceIn(50, 200)
                            Text(
                                text = "模拟步频：$cadenceLo - $cadenceHi 步/min",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Os4RangeSlider(
                                minValue = cadenceLo.toFloat(),
                                maxValue = cadenceHi.toFloat(),
                                onMinChange = { next ->
                                    runCadenceMinSpm = next.roundToInt().coerceIn(50, 200)
                                    runCadenceMaxSpm = maxOf(runCadenceMaxSpm, runCadenceMinSpm)
                                        .coerceIn(50, 200)
                                    runCadenceSpm = ((runCadenceMinSpm + runCadenceMaxSpm) / 2.0)
                                        .roundToInt()
                                        .coerceIn(50, 200)
                                    cadenceAutoAdjusted = false
                                },
                                onMaxChange = { next ->
                                    runCadenceMaxSpm = next.roundToInt().coerceIn(50, 200)
                                    runCadenceMinSpm = minOf(runCadenceMinSpm, runCadenceMaxSpm)
                                        .coerceIn(50, 200)
                                    runCadenceSpm = ((runCadenceMinSpm + runCadenceMaxSpm) / 2.0)
                                        .roundToInt()
                                        .coerceIn(50, 200)
                                    cadenceAutoAdjusted = false
                                },
                                valueRange = 50f..200f,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("慢走 80" to 80, "快走 115" to 115, "慢跑 155" to 155, "快跑 180" to 180).forEach { (label, spm) ->
                                    Os4Button(
                                        text = label,
                                        modifier = Modifier.weight(1f),
                                        primary = spm in cadenceLo..cadenceHi,
                                        compact = true,
                                        onClick = {
                                            runCadenceMinSpm = (spm - 5).coerceAtLeast(50)
                                            runCadenceMaxSpm = (spm + 5).coerceAtMost(200)
                                            runCadenceSpm = spm
                                            cadenceAutoAdjusted = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "preset_editor_actions") {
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
                        if (isRoute && points.size < 2) {
                            AppToast.makeText(context, "路线预设至少需要点击添加 2 个节点", Toast.LENGTH_SHORT).show()
                            return@Os4DialogButton
                        }
                        if (!isRoute && points.isEmpty()) {
                            AppToast.makeText(context, "请先在地图上选择一个坐标点", Toast.LENGTH_SHORT).show()
                            return@Os4DialogButton
                        }
                        val rangeLo = minOf(speedMinMps, speedMaxMps).coerceIn(0.3f, 30.0f)
                        val rangeHi = maxOf(speedMinMps, speedMaxMps).coerceIn(0.3f, 30.0f)
                        val cadenceLo = minOf(runCadenceMinSpm, runCadenceMaxSpm).coerceIn(50, 200)
                        val cadenceHi = maxOf(runCadenceMinSpm, runCadenceMaxSpm).coerceIn(50, 200)
                        val savedAverageSpeed = if (realSportEnabled) {
                            speedMps.coerceIn(0.3f, 30.0f)
                        } else {
                            ((rangeLo + rangeHi) / 2f).coerceIn(0.3f, 30.0f)
                        }
                        val saved = initial.copy(
                            name = name.trim().ifBlank { if (isRoute) "路线预设" else "单点预设" },
                            points = points,
                            speedMps = savedAverageSpeed,
                            speedMinMps = rangeLo,
                            speedMaxMps = rangeHi,
                            realSportEnabled = realSportEnabled,
                            realSportDistanceKm = realSportDistanceKm.coerceIn(0.5f, 50.0f),
                            loopRoute = loopRoute,
                            loopMode = loopMode,
                            disableRouteSensorSim = disableRouteSensorSim,
                            runSimEnabled = runSimEnabled,
                            runCadenceSpm = ((cadenceLo + cadenceHi) / 2.0)
                                .roundToInt()
                                .coerceIn(50, 200),
                            runCadenceMinSpm = cadenceLo,
                            runCadenceMaxSpm = cadenceHi,
                            cadenceAutoAdjusted = cadenceAutoAdjusted,
                        )
                        val activeRoute = saved.type == LocationPresetType.ROUTE &&
                            saved.points.size >= 2 &&
                            saved.id in activePresetIds
                        if (activeRoute) {
                            pendingSavePreset = saved
                        } else {
                            ConfigRepository.saveLocationPreset(saved)
                            AppToast.makeText(context, "已保存预设「${saved.name}」", Toast.LENGTH_SHORT).show()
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
