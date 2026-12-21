package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.capture.EnvCaptureManager
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.CellSnapshot
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.NetworkEnvironmentSnapshot
import com.envspoofer.app.model.PublicNetworkSnapshot
import com.envspoofer.app.model.RouteNetworkSample
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.WifiSnapshot
import com.envspoofer.app.root.RootShell
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.xposed.RouteNavigator
import com.envspoofer.app.xposed.RouteNetworkTimeline
import com.envspoofer.app.xposed.RoutePointSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RawNetworkSample(
    val elapsedMs: Long,
    val recordedAtMs: Long,
    val wifi: WifiSnapshot,
    val cell: CellSnapshot,
    val publicNetwork: PublicNetworkSnapshot?,
)

@Composable
fun DynamicRecordScreen(
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val paceDisplay by ConfigRepository.paceDisplayEnabled.collectAsState()
    val dynamicDebug by ConfigRepository.dynamicRecordDebugEnabled.collectAsState()

    var samples by remember { mutableStateOf<List<RoutePoint>>(emptyList()) }
    var networkSamples by remember { mutableStateOf<List<RawNetworkSample>>(emptyList()) }
    var latest by remember { mutableStateOf<EnvProfile?>(null) }
    var publicNetwork by remember { mutableStateOf<PublicNetworkSnapshot?>(null) }
    var elapsedSeconds by remember { mutableStateOf(0.0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var finishing by remember { mutableStateOf(false) }
    var recordJob by remember { mutableStateOf<Job?>(null) }
    var timerJob by remember { mutableStateOf<Job?>(null) }
    var publicJob by remember { mutableStateOf<Job?>(null) }
    var startedAtMs by remember { mutableStateOf(0L) }

    fun finishRecording() {
        if (finishing) return
        if (samples.size < 2) {
            AppToast.makeText(context, "至少需要 2 个采样点，继续录制中", Toast.LENGTH_SHORT).show()
            return
        }
        val routeSamples = RoutePointSanitizer.sanitize(samples)
        if (routeSamples.size < 2) {
            AppToast.makeText(context, "采样点几乎完全重合，请移动后继续录制", Toast.LENGTH_SHORT).show()
            return
        }
        finishing = true
        recordJob?.cancel()
        timerJob?.cancel()
        publicJob?.cancel()

        val endMs = System.currentTimeMillis()
        elapsedSeconds = (endMs - startedAtMs).coerceAtLeast(0L) / 1000.0
        val durationMs = (endMs - startedAtMs).coerceAtLeast(1000L)
        val durationSec = durationMs / 1000.0
        val distanceMeters = routeSamples.zipWithNext().sumOf { (a, b) ->
            RouteNavigator.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }
        val measuredSpeed = if (distanceMeters > 1.0) {
            (distanceMeters / durationSec).toFloat().coerceIn(0.3f, 30.0f)
        } else {
            1.5f
        }
        val first = routeSamples.first()
        val last = routeSamples.last()
        val isClosed = routeSamples.size >= 3 &&
            RouteNavigator.haversineMeters(
                first.latitude,
                first.longitude,
                last.latitude,
                last.longitude,
            ) < 30.0
        val presetName = "动态录制 " + SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val note = String.format(
            Locale.US,
            "动态录制 · %d 点 · %.0f 秒 · 约 %.0f 米",
            routeSamples.size,
            durationSec,
            distanceMeters,
        )

        val preset = LocationPreset(
            name = presetName,
            type = LocationPresetType.ROUTE,
            points = routeSamples,
            speedMps = measuredSpeed,
            loopRoute = isClosed,
            loopMode = if (isClosed) com.envspoofer.app.model.RouteLoopMode.CLOSED else com.envspoofer.app.model.RouteLoopMode.STOP,
            disableRouteSensorSim = false,
            runSimEnabled = false,
            runCadenceSpm = 160,
            isDynamic = true,
        )
        ConfigRepository.saveLocationPreset(preset)

        val baseProfile = latest ?: EnvProfile(name = presetName)
        val fractions = RouteNetworkTimeline.computeFractions(samples)
        val environments = mutableListOf<NetworkEnvironmentSnapshot>()
        val environmentIndex = HashMap<String, Int>()
        var lastEnvironmentIndex = -1
        val rawTimeline = networkSamples.mapIndexed { index, raw ->
            val key = RouteNetworkTimeline.environmentKey(
                raw.wifi,
                raw.cell,
                raw.publicNetwork,
            )
            var envIndex = environmentIndex[key]
            if (envIndex == null) {
                if (environments.size < RouteNetworkTimeline.maxEnvironments()) {
                    envIndex = environments.size
                    environments += NetworkEnvironmentSnapshot(
                        wifi = raw.wifi,
                        cell = raw.cell,
                        publicNetwork = raw.publicNetwork,
                    )
                    environmentIndex[key] = envIndex
                } else {
                    envIndex = lastEnvironmentIndex.coerceAtLeast(0)
                }
            }
            lastEnvironmentIndex = envIndex
            RouteNetworkSample(
                routeFraction = fractions.getOrElse(index) {
                    fractions.lastOrNull() ?: 0f
                },
                elapsedMs = raw.elapsedMs,
                recordedAtMs = raw.recordedAtMs,
                environmentIndex = envIndex,
            )
        }
        val timeline = RouteNetworkTimeline.capTimeline(rawTimeline)
        val finalPublicNetwork = publicNetwork
            ?: networkSamples.lastOrNull()?.publicNetwork
            ?: baseProfile.publicNetwork

        val dynamicProfile = baseProfile.copy(
            name = presetName,
            note = note,
            isDynamic = true,
            location = baseProfile.location.copy(
                latitude = first.latitude,
                longitude = first.longitude,
                altitude = first.altitude,
                provider = "gps",
                isRoute = true,
                routePoints = routeSamples,
                routeSpeedMps = preset.speedMps,
                routeSpeedMinMps = preset.speedMinMps,
                routeSpeedMaxMps = preset.speedMaxMps,
                realSportEnabled = preset.realSportEnabled,
                realSportDistanceKm = preset.realSportDistanceKm,
                realSportPresetIds = config.selectedRealSportPresetIds,
                routeLoop = preset.loopRoute,
                routeLoopMode = preset.loopMode,
                routeStartTimeMs = System.currentTimeMillis(),
                keepCellOnOverriddenLocation = true,
                keepWifiOnOverriddenLocation = true,
                presetId = preset.id,
                presetName = preset.name,
                disableRouteSensorSim = preset.disableRouteSensorSim,
                runSimEnabled = preset.runSimEnabled,
                runCadenceSpm = preset.runCadenceSpm,
                runCadenceMinSpm = preset.runCadenceMinSpm,
                runCadenceMaxSpm = preset.runCadenceMaxSpm,
                isCustomLocation = true,
            ),
            publicNetwork = finalPublicNetwork,
            networkEnvironments = environments,
            routeNetworkTimeline = timeline,
        )
        ConfigRepository.saveProfile(dynamicProfile, setActive = false)
        AppToast.makeText(context, "动态录制已保存，路径已加入位置预设", Toast.LENGTH_SHORT).show()
        onFinished()
    }

    val finishAction = rememberUpdatedState(newValue = { finishRecording() })
    val debugEnvJson = remember(latest, dynamicDebug) {
        if (!dynamicDebug) "" else latest?.let { EnvJson.prettyGson.toJson(it) } ?: "null"
    }
    val debugPathJson = remember(samples, dynamicDebug) {
        if (!dynamicDebug) "" else EnvJson.prettyGson.toJson(samples)
    }

    LaunchedEffect(Unit) {
        val rootAvailable = withContext(Dispatchers.IO) { RootShell.isRootAvailable() }
        val startMs = System.currentTimeMillis()
        startedAtMs = startMs
        timerJob = scope.launch {
            while (isActive) {
                elapsedSeconds = ((System.currentTimeMillis() - startMs) / 1000.0)
                delay(100L)
            }
        }
        publicJob = scope.launch {
            while (isActive) {
                val snapshot = runCatching {
                    EnvCaptureManager.capturePublicNetwork(
                        context = context,
                        force = publicNetwork == null,
                        ttlMs = 10_000L,
                    )
                }.getOrNull()
                if (snapshot != null) publicNetwork = snapshot
                delay(10_000L)
            }
        }
        recordJob = scope.launch {
            while (isActive) {
                val cycleStart = SystemClock.elapsedRealtime()
                try {
                    val captured = EnvCaptureManager.captureAll(
                        context = context,
                        useRootFallback = rootAvailable,
                    )
                    if (!isActive) break
                    latest = captured
                    val loc = captured.location
                    if (loc.latitude != 0.0 || loc.longitude != 0.0) {
                        val now = System.currentTimeMillis()
                        samples = samples + RoutePoint(loc.latitude, loc.longitude, loc.altitude)
                        networkSamples = networkSamples + RawNetworkSample(
                            elapsedMs = (now - startMs).coerceAtLeast(0L),
                            recordedAtMs = now,
                            wifi = captured.wifi,
                            cell = captured.cell,
                            publicNetwork = publicNetwork,
                        )
                    }
                    errorMessage = null
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    errorMessage = t.message ?: "环境采集失败"
                }
                val spent = SystemClock.elapsedRealtime() - cycleStart
                val waitMs = (1000L - spent).coerceAtLeast(100L)
                delay(waitMs)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { finishAction.value() })
            },
    ) {
        Os4PageScaffold(
            title = "动态录制",
            onBack = onFinished,
        ) {
            item(key = "dynamic_status") {
                Os4Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { finishAction.value() })
                        },
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.FiberManualRecord,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.error,
                            )
                            Text(
                                text = "正在动态录制",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            text = "采样点：${samples.size} · 采样时间 ${String.format(Locale.US, "%.1f", elapsedSeconds)} 秒",
                            fontSize = 13.sp,
                        )
                        Text(
                            text = "每 1 秒同时记录环境和路径；双击本页结束并保存",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            item(key = "dynamic_finish_hint") {
                Os4Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { finishAction.value() })
                        },
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "双击结束录制",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary,
                        )
                        Text(
                            text = "结束后会自动生成动态环境快照，并把当前路径加入位置预设。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            errorMessage?.let { message ->
                item(key = "dynamic_error") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = message,
                            color = MiuixTheme.colorScheme.error,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }

            val current = latest
            item(key = "dynamic_location") {
                Os4SmallTitle(text = "当前定位")
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    if (current == null) {
                        Text(
                            text = "正在采集位置和环境信息...",
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DynamicInfoLine(
                                "经纬度",
                                String.format(
                                    Locale.US,
                                    "%.6f, %.6f",
                                    current.location.latitude,
                                    current.location.longitude,
                                ),
                            )
                            DynamicInfoLine(
                                "精度 / 方向",
                                String.format(
                                    Locale.US,
                                    "%.1f m / %.0f°",
                                    current.location.accuracy,
                                    current.location.bearing,
                                ),
                            )
                            DynamicInfoLine(
                                if (paceDisplay) "高度 / 配速" else "高度 / 速度",
                                if (paceDisplay) {
                                    String.format(
                                        Locale.US,
                                        "%.1f m / %s",
                                        current.location.altitude,
                                        PaceFormat.formatPace(current.location.speed),
                                    )
                                } else {
                                    String.format(
                                        Locale.US,
                                        "%.1f m / %.1f m/s",
                                        current.location.altitude,
                                        current.location.speed,
                                    )
                                },
                            )
                        }
                    }
                }
            }

            item(key = "dynamic_network") {
                Os4SmallTitle(text = "当前网络与射频环境")
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    val p = current
                    if (p == null) {
                        Text(
                            text = "等待下一轮采样...",
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DynamicInfoLine(
                                "Wi-Fi",
                                "SSID ${p.wifi.connectedSsid.ifBlank { "未连接" }} · 周边 ${p.wifi.scanResults.size} 个 AP",
                            )
                            DynamicInfoLine(
                                "蓝牙",
                                "适配器 ${p.bluetooth.adapterName.ifBlank { "未知" }} · 周边 ${p.bluetooth.nearbyDevices.size} 个",
                            )
                            DynamicInfoLine(
                                "基站",
                                "运营商 ${p.cell.networkOperatorName.ifBlank { "未知" }} · ${p.cell.cells.size} 个小区",
                            )
                            val publicNet = publicNetwork
                            DynamicInfoLine(
                                "公网 IP",
                                publicNet?.publicIp?.takeIf { it.isNotBlank() }
                                    ?: publicNet?.error?.takeIf { it.isNotBlank() }
                                    ?: "读取中",
                            )
                            DynamicInfoLine(
                                "出口环境",
                                buildString {
                                    val transport = publicNet?.transport.orEmpty()
                                    if (transport.isNotBlank()) append(transport)
                                    val city = listOf(
                                        publicNet?.country.orEmpty(),
                                        publicNet?.region.orEmpty(),
                                        publicNet?.city.orEmpty(),
                                    ).filter { it.isNotBlank() }.joinToString(" ")
                                    if (city.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(city)
                                    }
                                    val org = publicNet?.org.orEmpty()
                                    if (org.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(org)
                                    }
                                    if (isEmpty()) append("等待网络环境")
                                },
                            )
                            DynamicInfoLine(
                                "网络时间线",
                                "${networkSamples.size} 个采样 · ${networkSamples.map { it.wifi.scanResults.size }.distinct().size} 类 Wi-Fi 列表",
                            )
                        }
                    }
                }
            }

            if (dynamicDebug) {
                item(key = "dynamic_debug_header") {
                    Os4SmallTitle(text = "动态录制 Debug")
                }
                item(key = "dynamic_debug_env") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "环境 JSON",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            SelectionContainer {
                                Text(
                                    text = debugEnvJson,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
                item(key = "dynamic_debug_path") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "路径 JSON",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            SelectionContainer {
                                Text(
                                    text = debugPathJson,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DynamicInfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}
