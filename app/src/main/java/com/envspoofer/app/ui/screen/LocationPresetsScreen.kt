package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.map.MapApiClient
import com.envspoofer.app.map.ResolvedLocationInfo
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Button
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.ui.util.RouteProgress
import com.envspoofer.app.ui.util.SimulationProgress
import com.envspoofer.app.xposed.RouteNavigator
import top.yukonga.miuix.kmp.basic.Icon
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun LocationPresetsScreen(
    extraBottomPadding: Dp,
    onOpenPresetEditor: (preset: LocationPreset) -> Unit = {},
) {
    val context = LocalContext.current
    val config by ConfigRepository.state.collectAsState()
    val mapProvider by ConfigRepository.mapSdkProvider.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val simplified = LocalSimplifiedUi.current
    val activePresetIds = SimulationProgress.activePresetIds(config)
    val sortedPresets = SimulationProgress.sortPresets(config.locationPresets, activePresetIds)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val seedLat = config.activeProfile()?.location?.latitude
        ?: config.profiles.firstOrNull()?.location?.latitude
        ?: 39.9042
    val seedLng = config.activeProfile()?.location?.longitude
        ?: config.profiles.firstOrNull()?.location?.longitude
        ?: 116.4074

    Os4PageScaffold(
        title = "位置预设",
        extraBottomPadding = extraBottomPadding,
    ) {
        item(key = "preset_actions") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "创建位置或路线方案",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!simplified) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "在地图上直接选点或绘制连续移动路线，录制/新建环境时可直接选用。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Os4Button(
                            text = "新增单点位置",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                onOpenPresetEditor(
                                    LocationPreset(
                                        name = "单点预设",
                                        type = LocationPresetType.POINT,
                                        points = listOf(RoutePoint(seedLat, seedLng)),
                                    ),
                                )
                            },
                        )
                        Os4Button(
                            text = "绘制路线预设",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                onOpenPresetEditor(
                                    LocationPreset(
                                        name = "路线预设",
                                        type = LocationPresetType.ROUTE,
                                        points = listOf(RoutePoint(seedLat, seedLng)),
                                        speedMps = 1.5f,
                                        loopRoute = true,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }

        item(key = "presets_header") {
            Os4SmallTitle(text = "已保存的位置预设 (${config.locationPresets.size})")
        }

        if (config.locationPresets.isEmpty()) {
            item(key = "empty_presets") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("还没有保存的位置预设", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        if (!simplified) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "点击上方「新增单点位置」或「绘制路线预设」在地图上创建。",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        } else {
            items(sortedPresets, key = { it.id }) { preset ->
                val simulationActive = preset.id in activePresetIds
                val progress = if (simulationActive) {
                    SimulationProgress.presetProgress(preset, config, nowMs)
                } else {
                    null
                }
                PresetCard(
                    preset = preset,
                    simulationActive = simulationActive,
                    routeProgress = progress,
                    onRestart = { ConfigRepository.restartPresetRoutes(preset.id) },
                    mapProvider = mapProvider,
                    amapKey = amapKey,
                    baiduKey = baiduKey,
                    googleKey = googleKey,
                    onClick = {
                        onOpenPresetEditor(preset)
                    },
                )
            }
        }
    }
}

@Composable
private fun PresetCard(
    preset: LocationPreset,
    simulationActive: Boolean,
    routeProgress: RouteProgress?,
    onRestart: () -> Unit,
    mapProvider: String,
    amapKey: String,
    baiduKey: String,
    googleKey: String,
    onClick: () -> Unit,
) {
    var expanded by rememberSaveable(preset.id) { mutableStateOf(false) }
    val paceDisplay by ConfigRepository.paceDisplayEnabled.collectAsState()
    val chevronRotation by animateFloatAsState(if (expanded) 90f else 0f, label = "presetChevron")
    val chevronVec = remember { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val first = preset.points.firstOrNull()
    var resolvedPoint by remember(preset.id) { mutableStateOf<ResolvedLocationInfo?>(null) }
    var routeBmp by remember(preset.id) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(expanded, preset.id, preset.points, preset.type, mapProvider, amapKey, baiduKey, googleKey) {
        if (!expanded) return@LaunchedEffect
        if (preset.type == LocationPresetType.ROUTE && preset.points.size >= 2) {
            routeBmp = MapApiClient.fetchRoutePreviewBitmap(
                points = preset.points,
                providerPref = mapProvider,
                amapKey = amapKey,
                baiduKey = baiduKey,
                googleKey = googleKey,
            )
            resolvedPoint = null
        } else if (first != null) {
            routeBmp = null
            resolvedPoint = MapApiClient.resolveLocation(
                lat = first.latitude,
                lng = first.longitude,
                providerPref = mapProvider,
                amapKey = amapKey,
                baiduKey = baiduKey,
                fetchMapImage = true,
                googleKey = googleKey,
            )
        }
    }

    Os4Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.name.ifBlank { "未命名预设" },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (simulationActive) {
                        Text(
                            text = buildString {
                                append("正在模拟")
                                routeProgress?.let { append(" · ${it.text}") }
                            },
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (preset.isDynamic) {
                    Text(
                        text = "动态录制",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                if (simulationActive && routeProgress?.completed == true) {
                    Os4Button(
                        text = "重新开始",
                        compact = true,
                        onClick = onRestart,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Icon(
                    imageVector = chevronVec,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onClick)
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    val badge = if (preset.type == LocationPresetType.ROUTE) {
                        val dist = RouteNavigator.totalDistanceMeters(preset.points, loopClosed = preset.loopRoute)
                        val distStr = if (dist >= 1000.0) String.format(Locale.US, "%.2fkm", dist / 1000.0) else "${dist.toInt()}m"
                        val loopLabel = when (preset.effectiveLoopMode) {
            RouteLoopMode.CLOSED -> "闭环循环"
            RouteLoopMode.RETRACE -> "往返循环"
            RouteLoopMode.LINEAR_RETURN -> "直线回起"
            RouteLoopMode.STOP -> "单程"
        }
                        val speedLabel = if (paceDisplay) {
                            if (preset.realSportEnabled) {
                                "配速${PaceFormat.formatPace(preset.speedMps)}·真实运动(${String.format(Locale.US, "%.1f", preset.effectiveRealSportDistanceKm)}km)"
                            } else {
                                val lo = preset.effectiveSpeedMinMps
                                val hi = preset.effectiveSpeedMaxMps
                                if (hi - lo > 0.01f) {
                                    "配速${PaceFormat.formatPaceRange(lo, hi)}"
                                } else {
                                    "配速${PaceFormat.formatPace(preset.speedMps)}"
                                }
                            }
                        } else if (preset.realSportEnabled) {
                            "均速${String.format(Locale.US, "%.1f", preset.speedMps)}m/s·真实运动(${String.format(Locale.US, "%.1f", preset.effectiveRealSportDistanceKm)}km)"
                        } else {
                            val lo = preset.effectiveSpeedMinMps
                            val hi = preset.effectiveSpeedMaxMps
                            if (hi - lo > 0.01f) {
                                "${String.format(Locale.US, "%.1f", lo)}-${String.format(Locale.US, "%.1f", hi)}m/s"
                            } else {
                                "${String.format(Locale.US, "%.1f", preset.speedMps)}m/s"
                            }
                        }
                        val cadenceLabel = if (preset.runSimEnabled) {
                            val lo = preset.effectiveRunCadenceMinSpm
                            val hi = preset.effectiveRunCadenceMaxSpm
                            if (lo == hi) " · 步频${lo}spm" else " · 步频${lo}-${hi}spm"
                        } else {
                            ""
                        }
                        "路线 · ${preset.points.size}点 · $distStr · $speedLabel · $loopLabel$cadenceLabel"
                    } else {
                        "单点位置"
                    }
                    Text(
                        text = badge,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.primary,
                    )

                    if (first != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = String.format(Locale.US, "%.6f, %.6f", first.latitude, first.longitude),
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }

                    resolvedPoint?.address?.takeIf { it.isNotBlank() }?.let { addr ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = addr,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }

                    val previewBmp = routeBmp ?: resolvedPoint?.mapBitmap
                    if (previewBmp != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Image(
                            bitmap = previewBmp,
                            contentDescription = "预设预览图",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(128.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }
                }
            }
        }
    }
}
