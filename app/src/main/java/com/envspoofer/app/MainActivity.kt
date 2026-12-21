package com.envspoofer.app

import com.envspoofer.app.ui.util.AppToast

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.ui.screen.AboutScreen
import com.envspoofer.app.ui.screen.AntiDetectSettingsScreen
import com.envspoofer.app.ui.screen.AppsScreen
import com.envspoofer.app.ui.screen.DynamicRecordScreen
import com.envspoofer.app.ui.screen.LocationPresetEditorScreen
import com.envspoofer.app.ui.screen.LocationPresetsScreen
import com.envspoofer.app.ui.screen.ZygiskSettingsScreen
import com.envspoofer.app.ui.screen.ProfileEditorScreen
import com.envspoofer.app.ui.screen.ProfilesPageMode
import com.envspoofer.app.ui.screen.ProfilesScreen
import com.envspoofer.app.ui.screen.RealSportSettingsScreen
import com.envspoofer.app.ui.screen.SdkSettingsScreen
import com.envspoofer.app.ui.screen.SelectiveTransferMode
import com.envspoofer.app.ui.screen.SelectiveTransferScreen
import com.envspoofer.app.ui.screen.SettingsScreen
import com.envspoofer.app.ui.screen.SpoofModulesSettingsScreen
import com.envspoofer.app.ui.screen.ThemeSettingsScreen
import com.envspoofer.app.ui.theme.EnvSpooferTheme
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.LocalAppLanguage
import com.envspoofer.app.ui.util.LocalBlurEnabled
import com.envspoofer.app.ui.util.LocalOs4Ui
import com.envspoofer.app.ui.util.LocalPageBackdrop
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.isGlasmioUi
import com.envspoofer.app.ui.util.isInDarkTheme
import com.envspoofer.app.ui.util.rememberBlurBackdrop
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.scaffold.GlasmioScaffold
import io.github.neoruaa.glasmio.ui.CompactBottomControlSize
import io.github.neoruaa.glasmio.ui.GlasmioNavigationBar
import io.github.neoruaa.glasmio.ui.GlasmioTabItem
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme

sealed interface AppRoute : NavKey {
    data object Home : AppRoute
    data object SpoofModulesSettings : AppRoute
    data object AntiDetectSettings : AppRoute
    data object ThemeSettings : AppRoute
    data object ZygiskSettings : AppRoute
    data object SdkSettings : AppRoute
    data object RealSportSettings : AppRoute
    data object DynamicRecord : AppRoute
    data object SelectiveExport : AppRoute
    data object SelectiveImport : AppRoute
    data object About : AppRoute
    data object ProfileEditor : AppRoute
    data object LocationPresetEditor : AppRoute
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        setContent {
            val uiStyle by ConfigRepository.uiStyle.collectAsState()
            val themeMode by ConfigRepository.themeMode.collectAsState()
            val blurEnabled by ConfigRepository.blurEnabled.collectAsState()
            val cardHighlight by ConfigRepository.cardHighlightEnabled.collectAsState()
            val simplifiedUi by ConfigRepository.simplifiedUiEnabled.collectAsState()
            val appLanguage by ConfigRepository.appLanguage.collectAsState()

            CompositionLocalProvider(LocalAppLanguage provides appLanguage) {
            EnvSpooferTheme(
                uiStyleName = uiStyle,
                themeModeName = themeMode,
                blurEnabled = blurEnabled,
                cardHighlightEnabled = cardHighlight,
                simplifiedUiEnabled = simplifiedUi,
            ) {
                val backStack = rememberSaveable(
                    saver = listSaver(
                        save = { list ->
                            list.filterNot { it is AppRoute.ProfileEditor || it is AppRoute.LocationPresetEditor }.map {
                                when (it) {
                                    is AppRoute.SpoofModulesSettings -> "spoof_modules"
                                    is AppRoute.AntiDetectSettings -> "anti_detect"
                                    is AppRoute.ThemeSettings -> "theme"
                                    is AppRoute.ZygiskSettings -> "zygisk"
                                    is AppRoute.SdkSettings -> "sdk"
                                    is AppRoute.RealSportSettings -> "real_sport"
                                    is AppRoute.DynamicRecord -> "dynamic_record"
                                    is AppRoute.SelectiveExport -> "selective_export"
                                    is AppRoute.SelectiveImport -> "selective_import"
                                    is AppRoute.About -> "about"
                                    else -> "home"
                                }
                            }
                        },
                        restore = { saved ->
                            val restored = saved.map {
                                when (it) {
                                    "spoof_modules" -> AppRoute.SpoofModulesSettings
                                    "anti_detect" -> AppRoute.AntiDetectSettings
                                    "theme" -> AppRoute.ThemeSettings
                                    "zygisk", "lsp" -> AppRoute.ZygiskSettings
                                    "sdk" -> AppRoute.SdkSettings
                                    "real_sport" -> AppRoute.RealSportSettings
                                    "dynamic_record" -> AppRoute.DynamicRecord
                                    "selective_export" -> AppRoute.SelectiveExport
                                    "selective_import" -> AppRoute.SelectiveImport
                                    "about" -> AppRoute.About
                                    else -> AppRoute.Home
                                }
                            }
                            navBackStackOf(*(restored.ifEmpty { listOf(AppRoute.Home) }).toTypedArray())
                        },
                    ),
                ) {
                    navBackStackOf(AppRoute.Home)
                }
                val navController = remember(backStack) { NavController(backStack) }
                var profileEditorDraft by remember { mutableStateOf<Pair<EnvProfile, Boolean>?>(null) }
                var presetEditorDraft by remember { mutableStateOf<LocationPreset?>(null) }

                fun pushRoute(route: AppRoute) {
                    if (navController.backStack.lastOrNull() != route) {
                        navController.push(route)
                    }
                }

                NavDisplay(
                    navController = navController,
                    transition = NavTransitions.MiuixDefault,
                    onBack = { navController.pop() },
                ) {
                    entry<AppRoute.Home> {
                        MainTabsContent(
                            onOpenSpoofModulesSettings = { pushRoute(AppRoute.SpoofModulesSettings) },
                            onOpenAntiDetectSettings = { pushRoute(AppRoute.AntiDetectSettings) },
                            onOpenThemeSettings = { pushRoute(AppRoute.ThemeSettings) },
                            onOpenZygiskSettings = { pushRoute(AppRoute.ZygiskSettings) },
                            onOpenSdkSettings = { pushRoute(AppRoute.SdkSettings) },
                            onOpenRealSportSettings = { pushRoute(AppRoute.RealSportSettings) },
                            onOpenDynamicRecord = { pushRoute(AppRoute.DynamicRecord) },
                            onOpenAbout = { pushRoute(AppRoute.About) },
                            onOpenProfileEditor = { profile, isNewCapture ->
                                profileEditorDraft = profile to isNewCapture
                                pushRoute(AppRoute.ProfileEditor)
                            },
                            onOpenPresetEditor = { preset ->
                                presetEditorDraft = preset
                                pushRoute(AppRoute.LocationPresetEditor)
                            },
                            onOpenSelectiveTransfer = { mode ->
                                pushRoute(
                                    if (mode == SelectiveTransferMode.EXPORT) {
                                        AppRoute.SelectiveExport
                                    } else {
                                        AppRoute.SelectiveImport
                                    }
                                )
                            },
                        )
                    }
                    entry<AppRoute.SpoofModulesSettings> {
                        SpoofModulesSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.AntiDetectSettings> {
                        AntiDetectSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.ThemeSettings> {
                        ThemeSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.ZygiskSettings> {
                        ZygiskSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.SdkSettings> {
                        SdkSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.RealSportSettings> {
                        RealSportSettingsScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.DynamicRecord> {
                        DynamicRecordScreen(onFinished = { navController.pop() })
                    }
                    entry<AppRoute.SelectiveExport> {
                        SelectiveTransferScreen(
                            mode = SelectiveTransferMode.EXPORT,
                            onBack = { navController.pop() },
                        )
                    }
                    entry<AppRoute.SelectiveImport> {
                        SelectiveTransferScreen(
                            mode = SelectiveTransferMode.IMPORT,
                            onBack = { navController.pop() },
                        )
                    }
                    entry<AppRoute.About> {
                        AboutScreen(onBack = { navController.pop() })
                    }
                    entry<AppRoute.ProfileEditor> {
                        val draft = profileEditorDraft
                        if (draft != null) {
                            ProfileEditorScreen(
                                initial = draft.first,
                                isNewCapture = draft.second,
                                onBack = {
                                    navController.pop()
                                    profileEditorDraft = null
                                },
                            )
                        } else {
                            LaunchedEffect(Unit) { navController.pop() }
                        }
                    }
                    entry<AppRoute.LocationPresetEditor> {
                        val draft = presetEditorDraft
                        if (draft != null) {
                            LocationPresetEditorScreen(
                                initial = draft,
                                onBack = {
                                    navController.pop()
                                    presetEditorDraft = null
                                },
                            )
                        } else {
                            LaunchedEffect(Unit) { navController.pop() }
                        }
                    }
                }
            }
            }
        }
    }
}

private enum class HomeTab {
    COMBINED_PROFILES,
    RECORD,
    SAVED_ENVS,
    LOCATION_PRESETS,
    APPS,
    SETTINGS,
}

@Composable
private fun MainTabsContent(
    onOpenSpoofModulesSettings: () -> Unit,
    onOpenAntiDetectSettings: () -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenZygiskSettings: () -> Unit,
    onOpenSdkSettings: () -> Unit,
    onOpenRealSportSettings: () -> Unit,
    onOpenDynamicRecord: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenProfileEditor: (EnvProfile, Boolean) -> Unit,
    onOpenPresetEditor: (LocationPreset) -> Unit,
    onOpenSelectiveTransfer: (SelectiveTransferMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appLanguage by ConfigRepository.appLanguage.collectAsState()
    val os4 = LocalOs4Ui.current
    val blurEnabled = LocalBlurEnabled.current
    val simplifiedUi = LocalSimplifiedUi.current

    val amapKey by ConfigRepository.amapApiKey.collectAsState()
    val baiduKey by ConfigRepository.baiduApiKey.collectAsState()
    val googleKey by ConfigRepository.googleMapsApiKey.collectAsState()
    val mapApiConfigured = amapKey.isNotBlank() || baiduKey.isNotBlank() || googleKey.isNotBlank()
    var zygiskActive by remember { mutableStateOf(com.envspoofer.app.xposed.ModuleStatus.isModuleActive()) }
    var showZygiskInactiveDialog by rememberSaveable { mutableStateOf(false) }
    var checkedZygiskStatus by rememberSaveable { mutableStateOf(false) }
    var showMissingSdkDialog by rememberSaveable { mutableStateOf(!mapApiConfigured) }

    LaunchedEffect(Unit) {
        if (!checkedZygiskStatus) {
            if (!com.envspoofer.app.xposed.ModuleStatus.isModuleActive()) {
                kotlinx.coroutines.delay(250)
            }
            val active = com.envspoofer.app.xposed.ModuleStatus.isModuleActive()
            zygiskActive = active
            if (!active) {
                showZygiskInactiveDialog = true
            }
            checkedZygiskStatus = true
        }
    }

    val tabs = remember(simplifiedUi, mapApiConfigured) {
        buildList {
            if (simplifiedUi) {
                add(HomeTab.RECORD)
                add(HomeTab.SAVED_ENVS)
            } else {
                add(HomeTab.COMBINED_PROFILES)
            }
            if (mapApiConfigured) {
                add(HomeTab.LOCATION_PRESETS)
            }
            add(HomeTab.APPS)
            add(HomeTab.SETTINGS)
        }
    }

    val pagerState = rememberPagerState(pageCount = { tabs.size })
    var activeTabName by rememberSaveable { mutableStateOf(tabs.first().name) }
    var initializedTab by remember { mutableStateOf(false) }

    LaunchedEffect(tabs) {
        val desired = runCatching { HomeTab.valueOf(activeTabName) }.getOrDefault(tabs.first())
        val mapped = when {
            tabs.contains(desired) -> desired
            desired == HomeTab.COMBINED_PROFILES && tabs.contains(HomeTab.RECORD) -> HomeTab.RECORD
            (desired == HomeTab.RECORD || desired == HomeTab.SAVED_ENVS) &&
                tabs.contains(HomeTab.COMBINED_PROFILES) -> HomeTab.COMBINED_PROFILES
            else -> tabs.first()
        }
        val targetIdx = tabs.indexOf(mapped).coerceAtLeast(0)
        if (!initializedTab || pagerState.currentPage != targetIdx) {
            pagerState.scrollToPage(targetIdx)
            initializedTab = true
        }
        activeTabName = mapped.name
    }

    LaunchedEffect(pagerState.currentPage, tabs) {
        tabs.getOrNull(pagerState.currentPage)?.let { tab ->
            activeTabName = tab.name
        }
    }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }.toTypedArray()
    }

    fun checkPermissionsGranted(): Boolean = requiredPermissions.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    var hasPermissions by remember { mutableStateOf(checkPermissionsGranted()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasPermissions = checkPermissionsGranted()
        AppToast.makeText(
            context,
            if (hasPermissions) "采集权限已全部授予" else "部分权限未授予，可尝试在设置中用 Root 一键授权",
            Toast.LENGTH_SHORT,
        ).show()
    }

    val homeIcon = remember { MiuixIcons.Symbol.HomeScreen.toImageVector() }
    val locationIcon = remember { MiuixIcons.Symbol.Location.toImageVector() }
    val compassIcon = remember { MiuixIcons.Symbol.Compass.toImageVector() }
    val gridIcon = remember { MiuixIcons.Symbol.GridView.toImageVector() }
    val settingsIcon = remember { MiuixIcons.Symbol.Settings.toImageVector() }

    val labels = remember(tabs, appLanguage) {
        tabs.map { tab ->
            when (tab) {
                HomeTab.COMBINED_PROFILES -> AppLanguage.choose(appLanguage, "环境快照", "Environments")
                HomeTab.RECORD -> AppLanguage.choose(appLanguage, "记录", "Record")
                HomeTab.SAVED_ENVS -> AppLanguage.choose(appLanguage, "环境", "Environments")
                HomeTab.LOCATION_PRESETS -> AppLanguage.choose(appLanguage, "位置预设", "Location Presets")
                HomeTab.APPS -> AppLanguage.choose(appLanguage, "应用管理", "Apps")
                HomeTab.SETTINGS -> AppLanguage.choose(appLanguage, "设置", "Settings")
            }
        }
    }
    val icons = remember(tabs) {
        tabs.map { tab ->
            when (tab) {
                HomeTab.COMBINED_PROFILES, HomeTab.RECORD -> homeIcon
                HomeTab.SAVED_ENVS -> locationIcon
                HomeTab.LOCATION_PRESETS -> compassIcon
                HomeTab.APPS -> gridIcon
                HomeTab.SETTINGS -> settingsIcon
            }
        }
    }
    val glasmio = isGlasmioUi()
    val maxBarWidth = (LocalConfiguration.current.screenWidthDp - 24).coerceAtLeast(240).dp

    val surfaceColor = MiuixTheme.colorScheme.surface
    val rootBackdrop = rememberBlurBackdrop()
    val effectiveBackdrop = if (blurEnabled) rootBackdrop else null
    val imeVisible = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp

    if (glasmio) {
        val glasmioItems = remember(tabs, labels) {
            tabs.mapIndexed { idx, tab ->
                val symbol = when (tab) {
                    HomeTab.COMBINED_PROFILES, HomeTab.RECORD -> SfSymbol.HouseFilled
                    HomeTab.SAVED_ENVS -> SfSymbol.Layers
                    HomeTab.LOCATION_PRESETS -> SfSymbol.SafariFilled
                    HomeTab.APPS -> SfSymbol.SquareStackFilled
                    HomeTab.SETTINGS -> SfSymbol.Gearshape
                }
                GlasmioTabItem(key = tab, label = labels[idx], symbol = symbol)
            }
        }
        val compactProgress = remember { mutableFloatStateOf(0f) }
        val selectedTab = tabs.getOrElse(pagerState.currentPage) { tabs.first() }

        GlasmioScaffold(
            edgeBlur = blurEnabled,
            containerColor = GlasmioTheme.colors.groupedBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!imeVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        GlasmioNavigationBar(
                            items = glasmioItems,
                            selectedKey = selectedTab,
                            onSelected = { tab ->
                                val idx = tabs.indexOf(tab)
                                if (idx >= 0) {
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                            },
                            onExpand = {},
                            compactProgress = compactProgress,
                            compactSize = CompactBottomControlSize,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
        ) { innerPadding ->
            val bottomPadding = innerPadding.calculateBottomPadding()
            Box(modifier = Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    overscrollEffect = null,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    when (tabs.getOrNull(page) ?: HomeTab.COMBINED_PROFILES) {
                        HomeTab.COMBINED_PROFILES -> ProfilesScreen(
                            mode = ProfilesPageMode.Combined,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.RECORD -> ProfilesScreen(
                            mode = ProfilesPageMode.RecordOnly,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.SAVED_ENVS -> ProfilesScreen(
                            mode = ProfilesPageMode.SavedOnly,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.LOCATION_PRESETS -> LocationPresetsScreen(
                            extraBottomPadding = bottomPadding,
                            onOpenPresetEditor = onOpenPresetEditor,
                        )
                        HomeTab.APPS -> AppsScreen(extraBottomPadding = bottomPadding)
                        HomeTab.SETTINGS -> SettingsScreen(
                            extraBottomPadding = bottomPadding,
                            onOpenSpoofModulesSettings = onOpenSpoofModulesSettings,
                            onOpenAntiDetectSettings = onOpenAntiDetectSettings,
                            onOpenThemeSettings = onOpenThemeSettings,
                            onOpenZygiskSettings = onOpenZygiskSettings,
                            onOpenSdkSettings = onOpenSdkSettings,
                            onOpenRealSportSettings = onOpenRealSportSettings,
                            onOpenSelectiveTransfer = onOpenSelectiveTransfer,
                            onOpenAbout = onOpenAbout,
                        )
                    }
                }

                Os4Dialog(
                    show = showZygiskInactiveDialog && !zygiskActive,
                    title = "Zygisk 模块未连接",
                    summary = "未检测到 EnvSpoofer Zygisk (LSPlant) 模块运行，当前环境伪装不会生效。\n\n请在 KernelSU 管理器中确认已启用 Zygisk Next 与 EnvSpoofer Zygisk 模块，刷入后执行软重启或重启设备。",
                    onDismissRequest = { showZygiskInactiveDialog = false },
                ) {
                    val dismiss = LocalDismissState.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "我知道了",
                            onClick = { dismiss?.invoke() ?: run { showZygiskInactiveDialog = false } },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "查看状态",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                dismiss?.invoke() ?: run { showZygiskInactiveDialog = false }
                                onOpenZygiskSettings()
                            },
                        )
                    }
                }

                Os4Dialog(
                    show = !showZygiskInactiveDialog && showMissingSdkDialog && !mapApiConfigured,
                    title = "未配置地图 SDK",
                    summary = "当前尚未填写高德或百度地图 API Key / AK。\n\n填写 SDK 后方可使用地图选点、位置预设、路线绘制及中文地址解析等完整功能。",
                    onDismissRequest = { showMissingSdkDialog = false },
                ) {
                    val dismiss = LocalDismissState.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "稍后再说",
                            onClick = { dismiss?.invoke() ?: run { showMissingSdkDialog = false } },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "前往填写",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                dismiss?.invoke() ?: run { showMissingSdkDialog = false }
                                onOpenSdkSettings()
                            },
                        )
                    }
                }
            }
        }
        return
    }

    Scaffold(
        bottomBar = {
            if (os4) {
                val glassItems = remember(labels, icons) {
                    List(labels.size) { i ->
                        GlassNavigationItem(
                            icon = icons[i],
                            label = labels[i],
                        )
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    GlassNavigationBar(
                        items = glassItems,
                        selectedIndex = pagerState.currentPage,
                        onSelect = { index ->
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                        backdrop = effectiveBackdrop,
                        modifier = Modifier.width(((labels.size * 84).dp + 16.dp).coerceAtMost(maxBarWidth)),
                        visible = !imeVisible,
                        style = GlassDefaults.style(isInDarkTheme()),
                    )
                }
            } else if (!imeVisible) {
                NavigationBar {
                    labels.forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = pagerState.currentPage == index,
                            onClick = {
                                scope.launch { pagerState.animateScrollToPage(index) }
                            },
                            icon = icons[index],
                            label = label,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val bottomPadding = innerPadding.calculateBottomPadding()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (effectiveBackdrop != null) Modifier.layerBackdrop(effectiveBackdrop) else Modifier)
                .background(surfaceColor),
        ) {
            CompositionLocalProvider(LocalPageBackdrop provides effectiveBackdrop) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    overscrollEffect = null,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    when (tabs.getOrNull(page) ?: HomeTab.COMBINED_PROFILES) {
                        HomeTab.COMBINED_PROFILES -> ProfilesScreen(
                            mode = ProfilesPageMode.Combined,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.RECORD -> ProfilesScreen(
                            mode = ProfilesPageMode.RecordOnly,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.SAVED_ENVS -> ProfilesScreen(
                            mode = ProfilesPageMode.SavedOnly,
                            extraBottomPadding = bottomPadding,
                            hasCapturePermissions = hasPermissions,
                            onRequestCapturePermissions = { permissionLauncher.launch(requiredPermissions) },
                            onOpenDynamicRecord = onOpenDynamicRecord,
                            onOpenProfileEditor = onOpenProfileEditor,
                        )
                        HomeTab.LOCATION_PRESETS -> LocationPresetsScreen(
                            extraBottomPadding = bottomPadding,
                            onOpenPresetEditor = onOpenPresetEditor,
                        )
                        HomeTab.APPS -> AppsScreen(extraBottomPadding = bottomPadding)
                        HomeTab.SETTINGS -> SettingsScreen(
                            extraBottomPadding = bottomPadding,
                            onOpenSpoofModulesSettings = onOpenSpoofModulesSettings,
                            onOpenAntiDetectSettings = onOpenAntiDetectSettings,
                            onOpenThemeSettings = onOpenThemeSettings,
                            onOpenZygiskSettings = onOpenZygiskSettings,
                            onOpenSdkSettings = onOpenSdkSettings,
                            onOpenRealSportSettings = onOpenRealSportSettings,
                            onOpenSelectiveTransfer = onOpenSelectiveTransfer,
                            onOpenAbout = onOpenAbout,
                        )
                    }
                }

                Os4Dialog(
                    show = showZygiskInactiveDialog && !zygiskActive,
                    title = "Zygisk 模块未连接",
                    summary = "未检测到 EnvSpoofer Zygisk (LSPlant) 模块运行，当前环境伪装不会生效。\n\n请在 KernelSU 管理器中确认已启用 Zygisk Next 与 EnvSpoofer Zygisk 模块，刷入后执行软重启或重启设备。",
                    onDismissRequest = { showZygiskInactiveDialog = false },
                ) {
                    val dismiss = LocalDismissState.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "我知道了",
                            onClick = { dismiss?.invoke() ?: run { showZygiskInactiveDialog = false } },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "查看状态",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                dismiss?.invoke() ?: run { showZygiskInactiveDialog = false }
                                onOpenZygiskSettings()
                            },
                        )
                    }
                }

                Os4Dialog(
                    show = !showZygiskInactiveDialog && showMissingSdkDialog && !mapApiConfigured,
                    title = "未配置地图 SDK",
                    summary = "当前尚未填写高德或百度地图 API Key / AK。\n\n填写 SDK 后方可使用地图选点、位置预设、路线绘制及中文地址解析等完整功能。",
                    onDismissRequest = { showMissingSdkDialog = false },
                ) {
                    val dismiss = LocalDismissState.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "稍后再说",
                            onClick = { dismiss?.invoke() ?: run { showMissingSdkDialog = false } },
                        )
                        Os4DialogButton(
                            modifier = Modifier.weight(1f),
                            text = "前往填写",
                            role = Os4DialogButtonRole.Primary,
                            onClick = {
                                dismiss?.invoke() ?: run { showMissingSdkDialog = false }
                                onOpenSdkSettings()
                            },
                        )
                    }
                }
            }
        }
    }
}
