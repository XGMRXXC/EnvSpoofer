package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.AppToast
import com.envspoofer.app.ui.util.LocalAppLanguage

import android.os.Build
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.capture.EnvCaptureManager
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.map.MapApiClient
import com.envspoofer.app.map.ResolvedLocationInfo
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.root.RootShell
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.ui.util.RouteProgress
import com.envspoofer.app.ui.util.SimulationProgress
import com.envspoofer.app.ui.util.isGlasmioUi
import com.envspoofer.app.xposed.ModuleStatus
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.neoruaa.glasmio.core.GlasmioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AuthenticityCheck
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Power
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import java.util.Locale

enum class ProfilesPageMode {
    Combined,
    RecordOnly,
    SavedOnly,
}

@Composable
fun ProfilesScreen(
    extraBottomPadding: Dp,
    hasCapturePermissions: Boolean,
    onRequestCapturePermissions: () -> Unit,
    onOpenDynamicRecord: () -> Unit = {},
    onOpenProfileEditor: (profile: EnvProfile, isNewCapture: Boolean) -> Unit = { _, _ -> },
    mode: ProfilesPageMode = ProfilesPageMode.Combined,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val mapProvider by ConfigRepository.mapSdkProvider.collectAsState()
    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val simplified = LocalSimplifiedUi.current
    val activeProfileIds = SimulationProgress.activeProfileIds(config)
    val sortedProfiles = SimulationProgress.sortProfiles(config.profiles, activeProfileIds)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val isZygiskActive = remember { ModuleStatus.isModuleActive() }
    var isRootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var showDynamicRecordDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isRootAvailable = withContext(Dispatchers.IO) { RootShell.isRootAvailable() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val pageTitle = when (mode) {
        ProfilesPageMode.Combined -> "环境快照"
        ProfilesPageMode.RecordOnly -> "记录"
        ProfilesPageMode.SavedOnly -> "环境"
    }

    Os4PageScaffold(
        title = pageTitle,
        extraBottomPadding = extraBottomPadding,
        dialogs = {
            Os4Dialog(
                show = showDynamicRecordDialog,
                title = "开始动态录制",
                summary = if (simplified) {
                    "进入动态录制并每 1 秒同时采样环境和路径，双击页面结束；结束后路径会自动加入位置预设。"
                } else {
                    "将进入动态录制页面，实时采集当前位置、Wi-Fi、蓝牙和基站状态，每 1 秒同时记录环境与路径点。\n\n录制期间请保持页面在前台，双击页面上的结束区域即可完成录制。\n\n结束后会自动生成动态环境快照，并把录制的路径加入位置预设，可在路径预设中继续编辑。"
                },
                onDismissRequest = { showDynamicRecordDialog = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = { dismiss?.invoke() ?: run { showDynamicRecordDialog = false } },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "开始录制",
                        role = Os4DialogButtonRole.Primary,
                        onClick = {
                            dismiss?.invoke()
                            showDynamicRecordDialog = false
                            onOpenDynamicRecord()
                        },
                    )
                }
            }
        },
    ) {
        if (mode != ProfilesPageMode.SavedOnly) {
            item(key = "status_card") {
                val glasmio = isGlasmioUi()
                val activeProfile = config.activeProfile()
                val enabled = config.masterEnabled
                val heroBgColor = when {
                    glasmio && enabled -> GlasmioTheme.colors.accent
                    glasmio -> GlasmioTheme.colors.elevatedBackground
                    enabled -> MiuixTheme.colorScheme.primary
                    else -> MiuixTheme.colorScheme.surfaceContainer
                }
                val titleColor = when {
                    glasmio && enabled -> Color.White
                    glasmio -> GlasmioTheme.colors.content
                    enabled -> MiuixTheme.colorScheme.onPrimary
                    else -> MiuixTheme.colorScheme.onSurface
                }
                val subColor = when {
                    glasmio && enabled -> Color.White.copy(alpha = 0.85f)
                    glasmio -> GlasmioTheme.colors.secondaryContent
                    enabled -> MiuixTheme.colorScheme.onPrimary.copy(alpha = 0.82f)
                    else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                }
                val activeIcon = remember { MiuixIcons.Symbol.AuthenticityCheck.toImageVector() }
                val powerIcon = remember { MiuixIcons.Symbol.Power.toImageVector() }
                val lspText = if (isZygiskActive) "Zygisk 已激活" else "Zygisk 未激活"
                val modeText = "LSPlant 系统框架"
                val rootText = when (isRootAvailable) {
                    true -> "Root 已授权"
                    false -> "Root 不可用"
                    null -> "Root 检测中..."
                }
                val prefsText = if (isRootAvailable == true) "配置已同步" else "需 Root 同步"
                val scopeSummary = if (config.applyToAllScopedApps) {
                    "覆盖全部作用域应用（可在应用管理中单独覆盖）"
                } else {
                    "仅对单独启用的应用生效"
                }
                val toggleMaster: () -> Unit = {
                    val nextEnabled = !enabled
                    val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        if (nextEnabled) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
                    } else {
                        HapticFeedbackConstants.CONTEXT_CLICK
                    }
                    view.performHapticFeedback(feedback)
                    ConfigRepository.setMasterEnabled(nextEnabled)
                }

                if (glasmio) {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        com.envspoofer.app.ui.util.Os4SwitchPreference(
                            title = when {
                                enabled && activeProfile != null -> "伪装已启用 · ${activeProfile.name}"
                                enabled -> "伪装已启用 · 未选择全局环境"
                                else -> "伪装未启用"
                            },
                            summary = if (simplified) {
                                "$lspText ($modeText) · $rootText"
                            } else {
                                "$lspText ($modeText) · $rootText · $prefsText\n$scopeSummary"
                            },
                            checked = enabled,
                            onCheckedChange = { next ->
                                if (next != enabled) toggleMaster()
                            },
                        )
                    }
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(color = heroBgColor),
                        pressFeedbackType = PressFeedbackType.Tilt,
                        showIndication = true,
                        onClick = toggleMaster,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Icon(
                                imageVector = if (enabled) activeIcon else powerIcon,
                                contentDescription = if (enabled) "伪装已启用" else "伪装未启用",
                                tint = titleColor,
                                modifier = Modifier.size(30.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = when {
                                        enabled && activeProfile != null -> "伪装已启用 · ${activeProfile.name}"
                                        enabled -> "伪装已启用 · 未选择全局环境"
                                        else -> "伪装未启用"
                                    },
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$lspText ($modeText) · $rootText · $prefsText",
                                    fontSize = 12.sp,
                                    color = subColor,
                                )
                                Text(
                                    text = if (simplified) {
                                        if (enabled) "点击卡片关闭伪装" else "点击卡片开启伪装"
                                    } else {
                                        "$scopeSummary · 点击卡片${if (enabled) "关闭" else "开启"}"
                                    },
                                    fontSize = 12.sp,
                                    color = subColor,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "capture_actions") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "采集与创建",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!simplified) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "一键记录当前位置的 GPS 坐标、Wi-Fi 热点与周边 AP、蓝牙设备及基站信号参数。",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            com.envspoofer.app.ui.util.Os4Button(
                                text = if (isCapturing) "正在扫描环境..." else "录制当前环境",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isCapturing,
                                primary = true,
                                onClick = {
                                    if (!hasCapturePermissions && isRootAvailable != true) {
                                        onRequestCapturePermissions()
                                        return@Os4Button
                                    }
                                    isCapturing = true
                                    scope.launch {
                                        val captured = EnvCaptureManager.captureAll(
                                            context = context,
                                            useRootFallback = isRootAvailable == true,
                                        )
                                        isCapturing = false
                                        onOpenProfileEditor(captured, true)
                                    }
                                },
                            )
                            com.envspoofer.app.ui.util.Os4Button(
                                text = "动态录制",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isCapturing,
                                onClick = {
                                    if (!hasCapturePermissions && isRootAvailable != true) {
                                        onRequestCapturePermissions()
                                        return@Os4Button
                                    }
                                    showDynamicRecordDialog = true
                                },
                            )
                            com.envspoofer.app.ui.util.Os4Button(
                                text = "手动新建",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    onOpenProfileEditor(EnvProfile(name = "自定义环境"), false)
                                },
                            )
                        }
                        if (!hasCapturePermissions) {
                            Spacer(modifier = Modifier.height(8.dp))
                            if (isGlasmioUi()) {
                                com.envspoofer.app.ui.util.Os4Button(
                                    modifier = Modifier.fillMaxWidth(),
                                    text = "授予定位/蓝牙/电话权限以采集完整信息",
                                    compact = true,
                                    onClick = onRequestCapturePermissions,
                                )
                            } else {
                                TextButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    text = AppLanguage.translate(
                                        "授予定位/蓝牙/电话权限以采集完整信息",
                                        LocalAppLanguage.current,
                                    ),
                                    onClick = onRequestCapturePermissions,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (mode != ProfilesPageMode.RecordOnly) {
            item(key = "profiles_header") {
                Os4SmallTitle(
                    text = if (mode == ProfilesPageMode.SavedOnly) {
                        "已保存的环境 (${config.profiles.size})"
                    } else {
                        "已保存的环境快照 (${config.profiles.size})"
                    },
                )
            }

            if (config.profiles.isEmpty()) {
                item(key = "empty_profiles") {
                    Os4Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "还没有保存的环境快照",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (!simplified) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (mode == ProfilesPageMode.SavedOnly) {
                                        "可在「记录」页录制或手动新建环境快照。"
                                    } else {
                                        "点击上方「录制当前环境」即可抓取当前位置、Wi-Fi、蓝牙和基站信息。"
                                    },
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
            } else {
                items(sortedProfiles, key = { it.id }) { profile ->
                    val isActive = config.activeProfileId == profile.id
                    val simulationActive = profile.id in activeProfileIds
                    val progress = if (simulationActive) {
                        SimulationProgress.profileProgress(profile, nowMs)
                    } else {
                        null
                    }
                    ProfileCard(
                        profile = profile,
                        isActive = isActive,
                        simulationActive = simulationActive,
                        routeProgress = progress,
                        onRestart = { ConfigRepository.restartProfileRoute(profile.id) },
                        mapProvider = mapProvider,
                        amapKey = amapKey,
                        baiduKey = baiduKey,
                        googleKey = googleKey,
                        onToggleApply = {
                            if (isActive) {
                                ConfigRepository.setActiveProfile(null, enableMaster = false)
                                AppToast.makeText(context, "已取消全局应用", Toast.LENGTH_SHORT).show()
                            } else {
                                ConfigRepository.setActiveProfile(profile.id, enableMaster = true)
                                AppToast.makeText(context, "已应用「${profile.name}」", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onEdit = {
                            onOpenProfileEditor(profile, false)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(
    profile: EnvProfile,
    isActive: Boolean,
    simulationActive: Boolean,
    routeProgress: RouteProgress?,
    onRestart: () -> Unit,
    mapProvider: String,
    amapKey: String,
    baiduKey: String,
    googleKey: String,
    onToggleApply: () -> Unit,
    onEdit: () -> Unit,
) {
    val paceDisplay by ConfigRepository.paceDisplayEnabled.collectAsState()
    var expanded by rememberSaveable(profile.id) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(if (expanded) 90f else 0f, label = "profileChevron")
    val chevronVec = remember { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    var resolvedLoc by remember(profile.id) { mutableStateOf<ResolvedLocationInfo?>(null) }
    var routeBmp by remember(profile.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(
        expanded,
        profile.id,
        profile.location.latitude,
        profile.location.longitude,
        profile.location.isRoute,
        profile.location.routePoints,
        mapProvider,
        amapKey,
        baiduKey,
        googleKey,
    ) {
        if (!expanded) return@LaunchedEffect
        if (profile.location.isRoute && profile.location.routePoints.size >= 2) {
            routeBmp = MapApiClient.fetchRoutePreviewBitmap(
                points = profile.location.routePoints,
                providerPref = mapProvider,
                amapKey = amapKey,
                baiduKey = baiduKey,
                googleKey = googleKey,
            )
            resolvedLoc = null
        } else {
            routeBmp = null
            resolvedLoc = MapApiClient.resolveLocation(
                lat = profile.location.latitude,
                lng = profile.location.longitude,
                providerPref = mapProvider,
                amapKey = amapKey,
                baiduKey = baiduKey,
                fetchMapImage = true,
                googleKey = googleKey,
            )
        }
    }

    Os4Card(
        modifier = Modifier.fillMaxWidth(),
        activeAccent = isActive,
        colors = if (isActive) {
            CardDefaults.defaultColors(color = MiuixTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
        } else {
            CardDefaults.defaultColors()
        },
    ) {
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
                        text = profile.name.ifBlank { "未命名环境" },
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
                if (profile.isDynamic) {
                    Text(
                        text = "动态录制",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                if (simulationActive && routeProgress?.completed == true) {
                    com.envspoofer.app.ui.util.Os4Button(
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
                        .clickable(onClick = onEdit)
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    if (profile.note.isNotBlank() || isActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = profile.note,
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.weight(1f),
                            )
                            if (isActive) {
                                Text(
                                    text = "当前应用",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    val latStr = String.format(Locale.US, "%.6f", profile.location.latitude)
                    val lngStr = String.format(Locale.US, "%.6f", profile.location.longitude)
                    val cadenceTag = if (profile.location.runSimEnabled) {
                        val lo = profile.location.effectiveRunCadenceMinSpm
                        val hi = profile.location.effectiveRunCadenceMaxSpm
                        if (lo == hi) " · 步频 ${lo} spm" else " · 步频 ${lo}-${hi} spm"
                    } else {
                        ""
                    }
                    if (profile.location.isRoute && profile.location.routePoints.size >= 2) {
                        val rName = profile.location.presetName.ifBlank { "预设路线" }
                        val speedTag = if (profile.location.realSportEnabled) {
                            if (paceDisplay) {
                                " · 真实运动 · 配速 ${PaceFormat.formatPace(profile.location.routeSpeedMps)} · 目标 ${String.format(Locale.US, "%.1f", profile.location.effectiveRealSportDistanceKm)} km"
                            } else {
                                " · 真实运动 · 均速 ${String.format(Locale.US, "%.1f", profile.location.routeSpeedMps)} m/s · 目标 ${String.format(Locale.US, "%.1f", profile.location.effectiveRealSportDistanceKm)} km"
                            }
                        } else {
                            val lo = profile.location.effectiveRouteSpeedMinMps
                            val hi = profile.location.effectiveRouteSpeedMaxMps
                            if (paceDisplay) {
                                if (hi - lo > 0.01f) {
                                    " · 配速 ${PaceFormat.formatPaceRange(lo, hi)}"
                                } else {
                                    " · 配速 ${PaceFormat.formatPace(profile.location.routeSpeedMps)}"
                                }
                            } else if (hi - lo > 0.01f) {
                                " · ${String.format(Locale.US, "%.1f", lo)}-${String.format(Locale.US, "%.1f", hi)} m/s"
                            } else {
                                " · ${String.format(Locale.US, "%.1f", profile.location.routeSpeedMps)} m/s"
                            }
                        }
                        Text(
                            text = "路线：$rName (${profile.location.routePoints.size}点$speedTag$cadenceTag)",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    } else {
                        Text(
                            text = "位置：$latStr, $lngStr (±${profile.location.accuracy.toInt()}m)$cadenceTag",
                            fontSize = 13.sp,
                        )
                    }

                    resolvedLoc?.let { info ->
                        if (!info.address.isNullOrBlank()) {
                            Text(
                                text = "地标：${info.address}（${info.providerLabel}）",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        } else if (!info.error.isNullOrBlank()) {
                            Text(
                                text = "${info.providerLabel}解析失败：${info.error}",
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }

                    val cardPreviewBmp = routeBmp ?: resolvedLoc?.mapBitmap
                    cardPreviewBmp?.let { bmp ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Image(
                            bitmap = bmp,
                            contentDescription = "目标位置地图预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(124.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }

                    val wifiLabel = profile.wifi.connectedSsid.ifBlank { "未连接" }
                    Text(
                        text = "Wi-Fi：$wifiLabel (${profile.wifi.connectedBssid}) · 扫描到 ${profile.wifi.scanResults.size} 个 AP",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )

                    Text(
                        text = "蓝牙：${profile.bluetooth.adapterName} · 已配对 ${profile.bluetooth.bondedDevices.size} / 附近 ${profile.bluetooth.nearbyDevices.size}",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )

                    val primaryCell = profile.cell.cells.firstOrNull()
                    val cellSummary = if (primaryCell != null) {
                        val locInfo = buildList {
                            if (primaryCell.lacOrTac > 0) add("TAC=${primaryCell.lacOrTac}")
                            if (primaryCell.cidOrNci > 0) add("CID=${primaryCell.cidOrNci}")
                            if (primaryCell.pciOrPsc > 0) add("PCI=${primaryCell.pciOrPsc}")
                            if (primaryCell.dbm < 0 && primaryCell.dbm > -150) add("${primaryCell.dbm}dBm")
                        }.joinToString(" ")
                        "${profile.cell.networkOperatorName} (${primaryCell.type.name} $locInfo) · 共 ${profile.cell.cells.size} 个基站"
                    } else {
                        "${profile.cell.networkOperatorName} (${profile.cell.networkOperator}) · 0 个基站"
                    }
                    Text(
                        text = "基站：$cellSummary",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )

                    profile.publicNetwork?.let { net ->
                        val locationLabel = listOf(net.country, net.region, net.city)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        Text(
                            text = "出口：${net.publicIp.ifBlank { "未知" }} · ${net.transport.ifBlank { "未知" }}${if (locationLabel.isNotBlank()) " · $locationLabel" else ""}",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    if (profile.routeNetworkTimeline.isNotEmpty()) {
                        Text(
                            text = "网络时间线：${profile.routeNetworkTimeline.size} 个采样 · ${profile.networkEnvironments.size} 个环境",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    com.envspoofer.app.ui.util.Os4Button(
                        text = if (isActive) "取消应用" else "应用此环境",
                        modifier = Modifier.fillMaxWidth(),
                        primary = !isActive,
                        onClick = onToggleApply,
                    )
                }
            }
        }
    }
}
