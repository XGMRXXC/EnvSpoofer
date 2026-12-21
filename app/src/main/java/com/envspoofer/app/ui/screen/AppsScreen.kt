package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.AppToast
import com.envspoofer.app.ui.util.LocalAppLanguage

import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.root.RootShell
import com.envspoofer.app.ui.util.LocalBlurEnabled
import com.envspoofer.app.ui.util.LocalOs4Ui
import com.envspoofer.app.ui.util.LocalPageBackdrop
import com.envspoofer.app.ui.util.Os4BottomSheet
import com.envspoofer.app.ui.util.Os4Button
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4DropdownPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4Switch
import com.envspoofer.app.ui.util.Os4SwitchPreference
import com.envspoofer.app.ui.util.isGlasmioUi
import com.envspoofer.app.ui.util.isInDarkTheme
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.ui.GlasmioIconButton
import io.github.neoruaa.glasmio.ui.GlasmioMenu
import io.github.neoruaa.glasmio.ui.GlasmioMenuItem
import io.github.neoruaa.glasmio.ui.GlasmioSearchBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.InputField
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
)

/**
 * Process-wide cache for the installed-app list and icons.  The Apps screen is recreated when
 * switching tabs; keeping this data here avoids re-querying PackageManager and flashing the
 * loading state every time the user enters the list.
 */
private object InstalledAppCache {
    @Volatile
    var apps: List<InstalledAppItem>? = null
    val icons = mutableStateMapOf<String, ImageBitmap>()
}

@Composable
fun AppsScreen(
    extraBottomPadding: Dp,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigRepository.state.collectAsState()
    val glasmio = isGlasmioUi()
    val os4 = LocalOs4Ui.current
    val blurEnabled = LocalBlurEnabled.current
    val simplified = LocalSimplifiedUi.current
    val language = LocalAppLanguage.current
    fun t(text: String): String = AppLanguage.translate(text, language)

    var query by remember { mutableStateOf("") }
    var searchTfv by remember { mutableStateOf(TextFieldValue("")) }
    var searchActive by remember { mutableStateOf(false) }
    var showSystemApps by remember { mutableStateOf(false) }
    var onlyEnabledApps by remember { mutableStateOf(false) }
    var allApps by remember { mutableStateOf<List<InstalledAppItem>?>(InstalledAppCache.apps) }
    val iconCache = InstalledAppCache.icons
    var editingApp by remember { mutableStateOf<InstalledAppItem?>(null) }
    var showAppSheet by remember { mutableStateOf(false) }

    val menuAnchor = rememberGlassPopupAnchor()
    var menuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (allApps != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0)
                .asSequence()
                .filter { it.packageName != context.packageName }
                .map { info ->
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName)
                    InstalledAppItem(
                        packageName = info.packageName,
                        label = label,
                        isSystem = isSys,
                    )
                }
                .sortedWith(compareBy<InstalledAppItem> { it.isSystem }.thenBy { it.label.lowercase() })
                .toList()
        }
        InstalledAppCache.apps = loaded
        allApps = loaded
    }

    val moreIcon = remember { MiuixIcons.Symbol.More.toImageVector() }

    Os4PageScaffold(
        title = "应用管理",
        extraBottomPadding = extraBottomPadding,
        listState = listState,
        actions = {
            if (glasmio) {
                val menuWidth = (LocalConfiguration.current.screenWidthDp - 32).coerceIn(260, 312).dp
                GlasmioMenu(
                    expanded = menuOpen,
                    onExpandedChange = { menuOpen = it },
                    itemCount = 3,
                    menuWidth = menuWidth,
                    heightOverride = if (simplified) 152.dp else 168.dp,
                    anchor = { openMenu ->
                        GlasmioIconButton(onClick = openMenu) {
                            SfIcon(
                                symbol = SfSymbol.Ellipsis,
                                contentDescription = "应用筛选与模式设置",
                                size = 20.dp,
                                tint = GlasmioTheme.colors.content,
                            )
                        }
                    },
                ) { _, _ ->
                    GlasmioMenuItem(
                        title = t("全局应用于全部作用域"),
                        systemName = "square.stack",
                        subtitle = if (simplified) {
                            null
                        } else if (config.applyToAllScopedApps) {
                            t("已开启 · 覆盖作用域内全部应用")
                        } else {
                            t("已关闭 · 仅单独启用的应用生效")
                        },
                        checked = config.applyToAllScopedApps,
                        onClick = {
                            ConfigRepository.setApplyToAllScopedApps(!config.applyToAllScopedApps)
                        },
                    )
                    GlasmioMenuItem(
                        title = t("显示系统应用"),
                        systemName = "eye",
                        checked = showSystemApps,
                        onClick = { showSystemApps = !showSystemApps },
                    )
                    GlasmioMenuItem(
                        title = t("仅显示已单独配置的应用"),
                        systemName = "slider.horizontal.3",
                        checked = onlyEnabledApps,
                        onClick = { onlyEnabledApps = !onlyEnabledApps },
                    )
                }
            } else if (os4) {
                GlassIconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.glassPopupAnchor(menuAnchor, cornerRadius = 22.dp),
                ) {
                    Icon(
                        imageVector = moreIcon,
                        contentDescription = "应用筛选与模式设置",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .size(24.dp)
                            .glassPopupAnchorContent(menuAnchor),
                    )
                }
            } else {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        imageVector = moreIcon,
                        contentDescription = "应用筛选与模式设置",
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        topBarBottomContent = { backdrop, state, _ ->
            if (glasmio) {
                GlasmioSearchBar(
                    query = searchTfv,
                    onQueryChange = { next ->
                        searchTfv = next
                        if (next.text != query) query = next.text
                    },
                    active = searchActive,
                    onActiveChange = { searchActive = it },
                    onClose = {
                        searchActive = false
                        query = ""
                        searchTfv = TextFieldValue("")
                    },
                    placeholder = t("搜索应用名称或包名"),
                    closeContentDescription = t("清除并关闭搜索"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else {
                val hasContentUnder by remember {
                    derivedStateOf {
                        state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0
                    }
                }
                val useGlassSearch = os4 && blurEnabled && backdrop != null && hasContentUnder
                val glassProgress by animateFloatAsState(
                    targetValue = if (useGlassSearch) 1f else 0f,
                    label = "SearchGlassProgress",
                )
                val isDark = isInDarkTheme()
                val pillShape = remember { GlassShape(24.dp) }
                val fallbackShape = remember { RoundedCornerShape(24.dp) }
                val solidBg = MiuixTheme.colorScheme.surfaceContainerHigh
                val fieldBg = lerp(solidBg, Color.Transparent, glassProgress)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .then(
                            if (os4 && blurEnabled && backdrop != null && glassProgress > 0.01f) {
                                Modifier.glassPanel(
                                    backdrop = backdrop,
                                    shape = pillShape,
                                    style = GlassDefaults.style(isDark),
                                    material = GlassSearchOverlayDefaults.material(),
                                    stroke = GlassSearchOverlayDefaults.stroke(),
                                    shadow = GlassSearchOverlayDefaults.shadow(),
                                    fallback = Modifier.background(solidBg, fallbackShape),
                                )
                            } else {
                                Modifier.background(solidBg, fallbackShape)
                            },
                        ),
                ) {
                    InputField(
                        modifier = Modifier.fillMaxWidth(),
                        query = query,
                        onQueryChange = { query = it },
                        label = t("搜索应用名称或包名"),
                        color = fieldBg,
                        expanded = false,
                        onExpandedChange = {},
                        onSearch = {},
                    )
                }
            }
        },
        dialogs = {
            if (os4 && !glasmio) {
                Box(modifier = Modifier.fillMaxSize()) {
                    GlassIconDropdownMenu(
                        show = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        anchor = menuAnchor,
                        collapseOnSelection = false,
                        anchorContent = {
                            Icon(
                                imageVector = moreIcon,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        },
                        backdrop = if (blurEnabled) LocalPageBackdrop.current else null,
                        entries = listOf(
                            DropdownEntry(
                                listOf(
                                    DropdownItem(
                                        text = t("全局应用于全部作用域"),
                                        summary = if (simplified) {
                                            null
                                        } else if (config.applyToAllScopedApps) {
                                            t("已开启 · 覆盖作用域内全部应用")
                                        } else {
                                            t("已关闭 · 仅单独启用的应用生效")
                                        },
                                        selected = config.applyToAllScopedApps,
                                        onClick = {
                                            ConfigRepository.setApplyToAllScopedApps(!config.applyToAllScopedApps)
                                        },
                                    ),
                                    DropdownItem(
                                        text = t("显示系统应用"),
                                        selected = showSystemApps,
                                        onClick = {
                                            showSystemApps = !showSystemApps
                                        },
                                    ),
                                    DropdownItem(
                                        text = t("仅显示已单独配置的应用"),
                                        selected = onlyEnabledApps,
                                        onClick = {
                                            onlyEnabledApps = !onlyEnabledApps
                                        },
                                    ),
                                ),
                            ),
                        ),
                    )
                }
            }

            val targetApp = editingApp
            val existingRule = if (targetApp != null) {
                config.appRules[targetApp.packageName] ?: AppSpoofRule(
                    packageName = targetApp.packageName,
                    enabled = true,
                    profileId = null,
                    spoofLocation = config.globalSpoofLocation,
                    spoofWifi = config.globalSpoofWifi,
                    spoofBluetooth = config.globalSpoofBluetooth,
                    spoofCell = config.globalSpoofCell,
                )
            } else {
                AppSpoofRule(packageName = "")
            }

            var ruleEnabled by remember(targetApp?.packageName) { mutableStateOf(existingRule.enabled) }
            var selectedProfileId by remember(targetApp?.packageName) { mutableStateOf(existingRule.profileId) }
            var locOn by remember(targetApp?.packageName) { mutableStateOf(existingRule.spoofLocation) }
            var wifiOn by remember(targetApp?.packageName) { mutableStateOf(existingRule.spoofWifi) }
            var btOn by remember(targetApp?.packageName) { mutableStateOf(existingRule.spoofBluetooth) }
            var cellOn by remember(targetApp?.packageName) { mutableStateOf(existingRule.spoofCell) }

            val profileOptions = remember(config.profiles) {
                listOf<String?>(null) + config.profiles.map { it.id }
            }
            val profileLabels = remember(config.profiles) {
                listOf("跟随全局当前方案") + config.profiles.map { it.name }
            }
            val selectedIndex = profileOptions.indexOf(selectedProfileId).takeIf { it >= 0 } ?: 0

            val scrollState = rememberScrollState()
            Os4BottomSheet(
                show = showAppSheet && targetApp != null,
                title = targetApp?.label.orEmpty(),
                scrollOffset = { scrollState.value.toFloat() },
                onDismissRequest = { showAppSheet = false },
                onDismissFinished = { editingApp = null },
            ) { sheetPadding ->
                if (targetApp != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(
                                top = sheetPadding.calculateTopPadding() + 8.dp,
                                bottom = sheetPadding.calculateBottomPadding(),
                            ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = targetApp.packageName,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )

                        Os4Card(modifier = Modifier.fillMaxWidth()) {
                            Os4SwitchPreference(
                                title = "对此应用启用伪装",
                                summary = if (simplified) null else "关闭则即使开启了全局模式也会排除此应用",
                                checked = ruleEnabled,
                                onCheckedChange = { ruleEnabled = it },
                            )

                            Os4DropdownPreference(
                                title = "使用的环境快照",
                                items = profileLabels,
                                selectedIndex = selectedIndex,
                                onSelectedIndexChange = { idx ->
                                    selectedProfileId = profileOptions.getOrNull(idx)
                                },
                            )

                            Os4SwitchPreference(
                                title = "覆盖位置 (GPS / 基站定位)",
                                checked = locOn,
                                onCheckedChange = { locOn = it },
                            )
                            Os4SwitchPreference(
                                title = "覆盖 Wi-Fi (SSID / BSSID / 扫描列表)",
                                checked = wifiOn,
                                onCheckedChange = { wifiOn = it },
                            )
                            Os4SwitchPreference(
                                title = "覆盖蓝牙 (适配器 / 已配对 / BLE 扫描)",
                                checked = btOn,
                                onCheckedChange = { btOn = it },
                            )
                            Os4SwitchPreference(
                                title = "覆盖基站 (运营商 / TAC / CID)",
                                checked = cellOn,
                                onCheckedChange = { cellOn = it },
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Os4Button(
                            modifier = Modifier.fillMaxWidth(),
                            text = "Root 强行停止该应用（立即生效）",
                            onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        RootShell.forceStopPackage(targetApp.packageName)
                                    }
                                    AppToast.makeText(
                                        context,
                                        if (ok) "已强行停止 ${targetApp.label}" else "强行停止失败（请检查 Root 权限）",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (config.appRules.containsKey(targetApp.packageName)) {
                                Os4DialogButton(
                                    modifier = Modifier.weight(1f),
                                    text = "重置规则",
                                    role = Os4DialogButtonRole.Destructive,
                                    onClick = {
                                        ConfigRepository.removeAppRule(targetApp.packageName)
                                        showAppSheet = false
                                    },
                                )
                            } else {
                                Os4DialogButton(
                                    modifier = Modifier.weight(1f),
                                    text = "取消",
                                    onClick = { showAppSheet = false },
                                )
                            }
                            Os4DialogButton(
                                modifier = Modifier.weight(1f),
                                text = "保存",
                                role = Os4DialogButtonRole.Primary,
                                onClick = {
                                    ConfigRepository.updateAppRule(
                                        AppSpoofRule(
                                            packageName = targetApp.packageName,
                                            enabled = ruleEnabled,
                                            profileId = selectedProfileId,
                                            spoofLocation = locOn,
                                            spoofWifi = wifiOn,
                                            spoofBluetooth = btOn,
                                            spoofCell = cellOn,
                                        )
                                    )
                                    if (ruleEnabled && !config.masterEnabled) {
                                        ConfigRepository.setMasterEnabled(true)
                                    }
                                    showAppSheet = false
                                },
                            )
                        }
                    }
                }
            }
        },
    ) {
        val loaded = allApps
        if (loaded == null) {
            item(key = "loading") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (glasmio) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = GlasmioTheme.colors.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp),
                        )
                    } else {
                        InfiniteProgressIndicator()
                    }
                    Text("正在加载已安装应用...")
                }
            }
        } else {
            val q = query.trim().lowercase()
            val filtered = loaded.filter { app ->
                val rule = config.appRules[app.packageName]
                val matchesSystem = showSystemApps || !app.isSystem || rule != null
                val matchesOnlyEnabled = !onlyEnabledApps || (rule != null && rule.enabled)
                val matchesQuery = q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                matchesSystem && matchesOnlyEnabled && matchesQuery
            }

            item(key = "apps_count") {
                val modeBadge = if (config.applyToAllScopedApps) "全局生效" else "仅单应用生效"
                Os4SmallTitle(text = "应用列表 (${filtered.size}) · $modeBadge")
            }

            items(filtered, key = { it.packageName }) { app ->
                LaunchedEffect(app.packageName) {
                    if (!iconCache.containsKey(app.packageName)) {
                        val bmp = withContext(Dispatchers.IO) {
                            runCatching {
                                context.packageManager.getApplicationIcon(app.packageName)
                                    .toBitmap(96, 96)
                                    .asImageBitmap()
                            }.getOrNull()
                        }
                        if (bmp != null) {
                            iconCache[app.packageName] = bmp
                        }
                    }
                }

                val rule = config.appRules[app.packageName]
                val effective = config.resolveForPackage(app.packageName)
                val switchChecked = rule?.enabled ?: false

                val statusDesc = when {
                    rule != null && !rule.enabled -> "已单独排除（不伪装）"
                    rule != null && rule.enabled -> {
                        val profileName = rule.profileId?.let { id ->
                            config.profiles.firstOrNull { it.id == id }?.name
                        } ?: config.activeProfile()?.name ?: "未指定方案"
                        val modules = buildList {
                            if (rule.spoofLocation) add("位置")
                            if (rule.spoofWifi) add("Wi-Fi")
                            if (rule.spoofBluetooth) add("蓝牙")
                            if (rule.spoofCell) add("基站")
                        }.joinToString("/")
                        "单独启用 · $profileName ($modules)"
                    }
                    effective != null -> "跟随全局 · ${effective.profile.name}"
                    else -> "未启用"
                }

                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingApp = app
                                showAppSheet = true
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val icon = iconCache[app.packageName]
                        if (icon != null) {
                            Image(
                                bitmap = icon,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(modifier = Modifier.size(40.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = statusDesc,
                                fontSize = 12.sp,
                                color = if (effective != null) {
                                    MiuixTheme.colorScheme.primary
                                } else {
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Os4Switch(
                            checked = switchChecked,
                            onCheckedChange = { checked ->
                                val nextRule = (rule ?: AppSpoofRule(packageName = app.packageName))
                                    .copy(enabled = checked)
                                ConfigRepository.updateAppRule(nextRule)
                                if (checked && !config.masterEnabled) {
                                    ConfigRepository.setMasterEnabled(true)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
