package com.envspoofer.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.RealSportPresets
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.root.RootShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

object ConfigRepository {
    const val PREFS_NAME = "env_spoofer_config"
    const val KEY_STATE_JSON = "state_json"
    private const val UI_PREFS_NAME = "env_spoofer_ui"
    private const val KEY_UI_STYLE = "ui_style"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_BLUR_ENABLED = "blur_enabled"
    private const val KEY_CARD_HIGHLIGHT = "card_highlight_enabled"
    private const val KEY_SIMPLIFIED_UI = "simplified_ui_enabled"
    private const val KEY_PACE_DISPLAY = "pace_display_enabled"
    private const val KEY_DYNAMIC_RECORD_DEBUG = "dynamic_record_debug_enabled"
    private const val KEY_MAP_PROVIDER = "map_sdk_provider"
    private const val KEY_AMAP_KEY = "amap_api_key"
    private const val KEY_BAIDU_KEY = "baidu_api_key"
    private const val KEY_GOOGLE_MAPS_KEY = "google_maps_api_key"
    private const val KEY_APP_LANGUAGE = "app_language"
    const val ROOT_FALLBACK_PATH = "/data/local/tmp/env_spoofer_state.json"
    const val ZYGISK_STATE_PATH = "/data/misc/envspoofer/state.json"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(SpoofConfigState())
    val state: StateFlow<SpoofConfigState> = _state.asStateFlow()

    private val _worldReadableActive = MutableStateFlow(false)
    val worldReadableActive: StateFlow<Boolean> = _worldReadableActive.asStateFlow()

    private val _uiStyle = MutableStateFlow("MIUIX")
    val uiStyle: StateFlow<String> = _uiStyle.asStateFlow()

    private val _themeMode = MutableStateFlow("System")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _blurEnabled = MutableStateFlow(true)
    val blurEnabled: StateFlow<Boolean> = _blurEnabled.asStateFlow()

    private val _cardHighlightEnabled = MutableStateFlow(true)
    val cardHighlightEnabled: StateFlow<Boolean> = _cardHighlightEnabled.asStateFlow()

    private val _simplifiedUiEnabled = MutableStateFlow(false)
    val simplifiedUiEnabled: StateFlow<Boolean> = _simplifiedUiEnabled.asStateFlow()

    private val _paceDisplayEnabled = MutableStateFlow(false)
    val paceDisplayEnabled: StateFlow<Boolean> = _paceDisplayEnabled.asStateFlow()

    private val _dynamicRecordDebugEnabled = MutableStateFlow(false)
    val dynamicRecordDebugEnabled: StateFlow<Boolean> = _dynamicRecordDebugEnabled.asStateFlow()

    private val _mapSdkProvider = MutableStateFlow("AUTO")
    val mapSdkProvider: StateFlow<String> = _mapSdkProvider.asStateFlow()

    private val _amapApiKey = MutableStateFlow("")
    val amapApiKey: StateFlow<String> = _amapApiKey.asStateFlow()

    private val _baiduApiKey = MutableStateFlow("")
    val baiduApiKey: StateFlow<String> = _baiduApiKey.asStateFlow()

    private val _googleMapsApiKey = MutableStateFlow("")
    val googleMapsApiKey: StateFlow<String> = _googleMapsApiKey.asStateFlow()

    private val _appLanguage = MutableStateFlow("zh-CN")
    val appLanguage: StateFlow<String> = _appLanguage.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext != null) return
        appContext = app

        val uiPrefs = app.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
        _uiStyle.value = uiPrefs.getString(KEY_UI_STYLE, "MIUIX") ?: "MIUIX"
        _themeMode.value = uiPrefs.getString(KEY_THEME_MODE, "System") ?: "System"
        _blurEnabled.value = uiPrefs.getBoolean(KEY_BLUR_ENABLED, true)
        _cardHighlightEnabled.value = uiPrefs.getBoolean(KEY_CARD_HIGHLIGHT, true)
        _simplifiedUiEnabled.value = uiPrefs.getBoolean(KEY_SIMPLIFIED_UI, false)
        _paceDisplayEnabled.value = uiPrefs.getBoolean(KEY_PACE_DISPLAY, false)
        _dynamicRecordDebugEnabled.value = uiPrefs.getBoolean(KEY_DYNAMIC_RECORD_DEBUG, false)
        _mapSdkProvider.value = uiPrefs.getString(KEY_MAP_PROVIDER, "AUTO") ?: "AUTO"
        _amapApiKey.value = uiPrefs.getString(KEY_AMAP_KEY, "") ?: ""
        _baiduApiKey.value = uiPrefs.getString(KEY_BAIDU_KEY, "") ?: ""
        _googleMapsApiKey.value = uiPrefs.getString(KEY_GOOGLE_MAPS_KEY, "") ?: ""
        _appLanguage.value = uiPrefs.getString(KEY_APP_LANGUAGE, "zh-CN") ?: "zh-CN"

        val prefs = openConfigPrefs(app)
        val raw = prefs.getString(KEY_STATE_JSON, null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                EnvJson.gson.fromJson(raw, SpoofConfigState::class.java)
            }.getOrNull()?.let { loaded ->
                val sanitized = sanitizeState(loaded)
                // The process cold start is a hard stop for simulation: never resume an old
                // session just because the app was reopened. Profiles and preset selections
                // remain saved; the user must explicitly start simulation again.
                val coldStartState = sanitized.copy(masterEnabled = false)
                _state.value = coldStartState
                if (coldStartState != loaded) {
                    updateAndPersist { coldStartState }
                } else {
                    val json = EnvJson.gson.toJson(coldStartState)
                    ioScope.launch { RootShell.syncWorldReadableState(app, json) }
                }
            }
        } else {
            val json = EnvJson.gson.toJson(_state.value)
            ioScope.launch { RootShell.syncWorldReadableState(app, json) }
        }
        if (_state.value.hideSuspiciousAppsEnabled) {
            ioScope.launch {
                val refreshed = scanMockLocationApps(app).map { it.first }
                if (refreshed != _state.value.suspiciousHidePackages) {
                    updateAndPersist { cur ->
                        cur.copy(suspiciousHidePackages = refreshed)
                    }
                }
            }
        }
    }

    private fun openConfigPrefs(context: Context): SharedPreferences {
        _worldReadableActive.value = false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeState(loaded: SpoofConfigState): SpoofConfigState {
        val legacyCadence = loaded.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
        val selectedRealSportIds = RealSportPresets.sanitizeIds(loaded.selectedRealSportPresetIds)
        val migrateRunSim = loaded.runSimEnabled
        val migrateDisableRouteSensorSim = loaded.disableRouteSensorSim
        val migrateKeepCell = loaded.keepCellOnOverriddenLocation
        val migrateKeepWifi = loaded.keepWifiOnOverriddenLocation

        val safeProfiles = (loaded.profiles ?: emptyList()).map { p ->
            val loc = p.location
            val isRoute = loc.isRoute && (loc.routePoints ?: emptyList()).size >= 2
            val isOverridden = loc.isOverriddenFromCapture()
            val normalizedCadence = loc.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
            p.copy(
                location = loc.copy(
                    routePoints = loc.routePoints ?: emptyList(),
                    routeSpeedMps = loc.routeSpeedMps.coerceIn(0.3f, 30.0f),
                    routeSpeedMinMps = if (loc.routeSpeedMinMps > 0f) loc.routeSpeedMinMps.coerceIn(0.3f, 30.0f) else 0f,
                    routeSpeedMaxMps = if (loc.routeSpeedMaxMps > 0f) loc.routeSpeedMaxMps.coerceIn(0.3f, 30.0f) else 0f,
                    realSportDistanceKm = loc.effectiveRealSportDistanceKm,
                    realSportPresetIds = selectedRealSportIds,
                    runCadenceMinSpm = if (loc.runCadenceMinSpm > 0) loc.runCadenceMinSpm.coerceIn(50, 200) else 0,
                    runCadenceMaxSpm = if (loc.runCadenceMaxSpm > 0) loc.runCadenceMaxSpm.coerceIn(50, 200) else 0,
                    disableRouteSensorSim = loc.disableRouteSensorSim || (migrateDisableRouteSensorSim && isRoute),
                    runSimEnabled = loc.runSimEnabled || (migrateRunSim && isRoute),
                    runCadenceSpm = if (!loc.runSimEnabled && migrateRunSim && isRoute) legacyCadence else normalizedCadence,
                    keepCellOnOverriddenLocation = loc.keepCellOnOverriddenLocation || (migrateKeepCell && isOverridden),
                    keepWifiOnOverriddenLocation = loc.keepWifiOnOverriddenLocation || (migrateKeepWifi && isOverridden),
                ),
            )
        }
        val safePresets = (loaded.locationPresets ?: emptyList()).map { preset ->
            val isRoutePreset = preset.type == LocationPresetType.ROUTE
            val normalizedCadence = preset.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
            preset.copy(
                points = preset.points ?: emptyList(),
                speedMps = preset.speedMps.coerceIn(0.3f, 30.0f),
                speedMinMps = if (preset.speedMinMps > 0f) preset.speedMinMps.coerceIn(0.3f, 30.0f) else 0f,
                speedMaxMps = if (preset.speedMaxMps > 0f) preset.speedMaxMps.coerceIn(0.3f, 30.0f) else 0f,
                realSportDistanceKm = preset.effectiveRealSportDistanceKm,
                runCadenceMinSpm = if (preset.runCadenceMinSpm > 0) preset.runCadenceMinSpm.coerceIn(50, 200) else 0,
                runCadenceMaxSpm = if (preset.runCadenceMaxSpm > 0) preset.runCadenceMaxSpm.coerceIn(50, 200) else 0,
                disableRouteSensorSim = preset.disableRouteSensorSim || (migrateDisableRouteSensorSim && isRoutePreset),
                runSimEnabled = preset.runSimEnabled || (migrateRunSim && isRoutePreset),
                runCadenceSpm = if (!preset.runSimEnabled && migrateRunSim && isRoutePreset) legacyCadence else normalizedCadence,
            )
        }
        return loaded.copy(
            singleAppMode = false,
            autoSyncScope = false,
            disableRouteSensorSim = false,
            keepCellOnOverriddenLocation = false,
            keepWifiOnOverriddenLocation = false,
            runSimEnabled = false,
            runCadenceSpm = legacyCadence,
            selectedRealSportPresetIds = selectedRealSportIds,
            profiles = safeProfiles,
            locationPresets = safePresets,
            appRules = loaded.appRules ?: emptyMap(),
            suspiciousHidePackages = loaded.suspiciousHidePackages ?: emptyList(),
        )
    }

    private fun updateAndPersist(transform: (SpoofConfigState) -> SpoofConfigState) {
        val next = transform(_state.value)
        _state.value = next
        val ctx = appContext ?: return
        val json = EnvJson.gson.toJson(next)
        openConfigPrefs(ctx).edit().putString(KEY_STATE_JSON, json).apply()
        ioScope.launch {
            RootShell.syncWorldReadableState(ctx, json)
        }
    }

    fun exportRawStateJson(): String = EnvJson.gson.toJson(_state.value)

    fun setUiStyle(style: String) {
        val normalized = if (style == "GLASMIO") "GLASMIO" else "MIUIX"
        _uiStyle.value = normalized
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_UI_STYLE, normalized)
            ?.apply()
    }

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_THEME_MODE, mode)
            ?.apply()
    }

    fun setBlurEnabled(enabled: Boolean) {
        _blurEnabled.value = enabled
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_BLUR_ENABLED, enabled)
            ?.apply()
    }

    fun setCardHighlightEnabled(enabled: Boolean) {
        _cardHighlightEnabled.value = enabled
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_CARD_HIGHLIGHT, enabled)
            ?.apply()
    }

    fun setSimplifiedUiEnabled(enabled: Boolean) {
        _simplifiedUiEnabled.value = enabled
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_SIMPLIFIED_UI, enabled)
            ?.apply()
    }

    fun setPaceDisplayEnabled(enabled: Boolean) {
        _paceDisplayEnabled.value = enabled
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_PACE_DISPLAY, enabled)
            ?.apply()
    }

    fun setDynamicRecordDebugEnabled(enabled: Boolean) {
        _dynamicRecordDebugEnabled.value = enabled
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_DYNAMIC_RECORD_DEBUG, enabled)
            ?.apply()
    }

    fun setMapSdkProvider(provider: String) {
        _mapSdkProvider.value = provider
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_MAP_PROVIDER, provider)
            ?.apply()
    }

    fun setAmapApiKey(key: String) {
        val trimmed = key.trim()
        _amapApiKey.value = trimmed
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_AMAP_KEY, trimmed)
            ?.apply()
    }

    fun setBaiduApiKey(key: String) {
        val trimmed = key.trim()
        _baiduApiKey.value = trimmed
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_BAIDU_KEY, trimmed)
            ?.apply()
    }

    fun setGoogleMapsApiKey(key: String) {
        val trimmed = key.trim()
        _googleMapsApiKey.value = trimmed
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_GOOGLE_MAPS_KEY, trimmed)
            ?.apply()
    }

    fun setAppLanguage(language: String) {
        val normalized = if (language.equals("en", ignoreCase = true)) "en" else "zh-CN"
        _appLanguage.value = normalized
        appContext?.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_APP_LANGUAGE, normalized)
            ?.apply()
    }

    fun restartProfileRoute(profileId: String) {
        val now = System.currentTimeMillis()
        updateAndPersist { cur ->
            cur.copy(
                profiles = cur.profiles.map { profile ->
                    if (profile.id == profileId && profile.location.isRoute) {
                        profile.copy(
                            location = profile.location.copy(routeStartTimeMs = now),
                        )
                    } else {
                        profile
                    }
                },
            )
        }
    }

    fun restartPresetRoutes(presetId: String) {
        val now = System.currentTimeMillis()
        updateAndPersist { cur ->
            cur.copy(
                profiles = cur.profiles.map { profile ->
                    if (profile.location.isRoute && profile.location.presetId == presetId) {
                        profile.copy(
                            location = profile.location.copy(routeStartTimeMs = now),
                        )
                    } else {
                        profile
                    }
                },
            )
        }
    }

    fun setMasterEnabled(enabled: Boolean) {
        val now = System.currentTimeMillis()
        updateAndPersist { cur ->
            val updatedProfiles = if (enabled) {
                cur.profiles.map { profile ->
                    if (profile.location.isRoute) {
                        profile.copy(
                            location = profile.location.copy(routeStartTimeMs = now),
                        )
                    } else {
                        profile
                    }
                }
            } else {
                cur.profiles
            }
            cur.copy(
                masterEnabled = enabled,
                profiles = updatedProfiles,
            )
        }
    }

    fun setSingleAppMode(enabled: Boolean) {
        updateAndPersist { it.copy(singleAppMode = false, autoSyncScope = false) }
    }

    fun setAutoSyncScope(enabled: Boolean) {
        updateAndPersist { it.copy(autoSyncScope = false) }
    }

    fun setApplyToAllScopedApps(enabled: Boolean) {
        updateAndPersist { it.copy(applyToAllScopedApps = enabled) }
    }

    fun setStealthEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(disableStealth = !enabled) }
    }

    fun setRouteSensorSimEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(disableRouteSensorSim = !enabled) }
    }

    fun setKeepCellOnOverriddenLocation(enabled: Boolean) {
        updateAndPersist { it.copy(keepCellOnOverriddenLocation = enabled) }
    }

    fun setKeepWifiOnOverriddenLocation(enabled: Boolean) {
        updateAndPersist { it.copy(keepWifiOnOverriddenLocation = enabled) }
    }

    fun setHumanizeEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(disableHumanize = !enabled) }
    }

    fun setRunSimEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(runSimEnabled = enabled) }
    }

    fun setRunCadenceSpm(spm: Int) {
        val clamped = spm.coerceIn(50, 200)
        updateAndPersist { it.copy(runCadenceSpm = clamped) }
    }

    fun setStrongGpsSignalEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(strongGpsSignalEnabled = enabled) }
    }

    fun setTrajectoryQualityOptEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(trajectoryQualityOptEnabled = enabled) }
    }

    fun setStrictIsolationEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(strictIsolationEnabled = enabled) }
    }

    fun setOutdoorSyntheticWifiEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(outdoorSyntheticWifiEnabled = enabled) }
    }

    fun setFuckMiEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(fuckMiEnabled = enabled) }
    }

    fun setHideSelfFromAppsEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(disableHideSelfFromApps = !enabled) }
    }

    fun setHideSuspiciousAppsEnabled(
        enabled: Boolean,
        suspiciousPackages: List<String>? = null,
    ) {
        updateAndPersist { cur ->
            cur.copy(
                hideSuspiciousAppsEnabled = enabled,
                suspiciousHidePackages = suspiciousPackages ?: cur.suspiciousHidePackages,
            )
        }
    }

    fun setSelectedRealSportPresetIds(ids: List<String>) {
        val safe = RealSportPresets.sanitizeIds(ids)
        updateAndPersist { cur ->
            cur.copy(
                selectedRealSportPresetIds = safe,
                profiles = cur.profiles.map { profile ->
                    profile.copy(
                        location = profile.location.copy(realSportPresetIds = safe),
                    )
                },
            )
        }
    }

    @Suppress("DEPRECATION")
    fun scanMockLocationApps(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
                )
            } else {
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }
        }.getOrDefault(emptyList())

        return packages.asSequence()
            .filter { pkgInfo ->
                val pkgName = pkgInfo.packageName ?: return@filter false
                if (pkgName == SpoofConfigState.SELF_PACKAGE) return@filter false
                if (pkgName in SpoofConfigState.HIDE_SELF_EXEMPT_PACKAGES) return@filter false
                val perms = pkgInfo.requestedPermissions ?: return@filter false
                perms.any { it == SpoofConfigState.MOCK_LOCATION_PERMISSION }
            }
            .map { pkgInfo ->
                val label = pkgInfo.applicationInfo?.let { ai ->
                    runCatching { ai.loadLabel(pm).toString() }.getOrNull()
                }?.takeIf { it.isNotBlank() } ?: pkgInfo.packageName
                pkgInfo.packageName to label
            }
            .sortedWith(compareBy<Pair<String, String>> { it.second.lowercase() }.thenBy { it.first })
            .toList()
    }

    fun setSystemMockLocationEnabled(enabled: Boolean) {
        updateAndPersist { it.copy(systemMockLocationEnabled = enabled) }
    }

    fun updateGlobalToggles(
        location: Boolean? = null,
        wifi: Boolean? = null,
        bluetooth: Boolean? = null,
        cell: Boolean? = null,
    ) {
        updateAndPersist { cur ->
            cur.copy(
                globalSpoofLocation = location ?: cur.globalSpoofLocation,
                globalSpoofWifi = wifi ?: cur.globalSpoofWifi,
                globalSpoofBluetooth = bluetooth ?: cur.globalSpoofBluetooth,
                globalSpoofCell = cell ?: cur.globalSpoofCell,
            )
        }
    }

    fun saveProfile(profile: EnvProfile, setActive: Boolean = false) {
        val now = System.currentTimeMillis()
        val stamped = profile.copy(updatedAt = now)
        updateAndPersist { cur ->
            val stampedProfile = stamped.copy(
                location = stamped.location.copy(
                    realSportDistanceKm = stamped.location.effectiveRealSportDistanceKm,
                    realSportPresetIds = cur.selectedRealSportPresetIds,
                ),
            )
            val exists = cur.profiles.any { it.id == stampedProfile.id }
            val updatedList = if (exists) {
                cur.profiles.map { if (it.id == stampedProfile.id) stampedProfile else it }
            } else {
                listOf(stampedProfile) + cur.profiles
            }
            cur.copy(
                profiles = updatedList,
                activeProfileId = if (setActive) stampedProfile.id else cur.activeProfileId,
            )
        }
    }

    fun deleteProfile(profileId: String) {
        updateAndPersist { cur ->
            val remaining = cur.profiles.filterNot { it.id == profileId }
            val nextActive = if (cur.activeProfileId == profileId) null else cur.activeProfileId
            val nextRules = cur.appRules.mapValues { (_, rule) ->
                if (rule.profileId == profileId) rule.copy(profileId = null) else rule
            }
            cur.copy(
                profiles = remaining,
                activeProfileId = nextActive,
                appRules = nextRules,
            )
        }
    }

    fun saveLocationPreset(preset: LocationPreset) {
        val now = System.currentTimeMillis()
        val stamped = preset.copy(
            name = preset.name.trim().ifBlank { "未命名预设" },
            speedMps = preset.speedMps.coerceIn(0.3f, 30.0f),
            speedMinMps = preset.effectiveSpeedMinMps,
            speedMaxMps = preset.effectiveSpeedMaxMps,
            realSportDistanceKm = preset.effectiveRealSportDistanceKm,
            runCadenceSpm = ((preset.effectiveRunCadenceMinSpm + preset.effectiveRunCadenceMaxSpm) / 2.0)
                .roundToInt()
                .coerceIn(50, 200),
            runCadenceMinSpm = preset.effectiveRunCadenceMinSpm,
            runCadenceMaxSpm = preset.effectiveRunCadenceMaxSpm,
            updatedAt = now,
        )
        updateAndPersist { cur ->
            val exists = cur.locationPresets.any { it.id == stamped.id }
            val updatedPresets = if (exists) {
                cur.locationPresets.map { if (it.id == stamped.id) stamped else it }
            } else {
                listOf(stamped) + cur.locationPresets
            }
            val firstPt = stamped.points.firstOrNull()
            val isRoute = stamped.type == LocationPresetType.ROUTE && stamped.points.size >= 2
            val previousPreset = cur.locationPresets.firstOrNull { it.id == stamped.id }
            val routeRestartNeeded = isRoute && (
                previousPreset == null ||
                    previousPreset.realSportEnabled != stamped.realSportEnabled ||
                    previousPreset.realSportDistanceKm != stamped.realSportDistanceKm ||
                    previousPreset.points != stamped.points ||
                    previousPreset.speedMps != stamped.speedMps ||
                    previousPreset.speedMinMps != stamped.speedMinMps ||
                    previousPreset.speedMaxMps != stamped.speedMaxMps ||
                    previousPreset.loopRoute != stamped.loopRoute ||
                    previousPreset.loopMode != stamped.loopMode
                )
            val updatedProfiles = cur.profiles.map { profile ->
                if (profile.location.presetId == stamped.id) {
                    profile.copy(
                        updatedAt = now,
                        location = profile.location.copy(
                            latitude = firstPt?.latitude ?: profile.location.latitude,
                            longitude = firstPt?.longitude ?: profile.location.longitude,
                            altitude = firstPt?.altitude ?: profile.location.altitude,
                            accuracy = if (profile.location.accuracy > 12f) 4.5f else profile.location.accuracy,
                            provider = "gps",
                            presetName = stamped.name,
                            routeStartTimeMs = if (routeRestartNeeded) now else profile.location.routeStartTimeMs,
                            isRoute = isRoute,
                            routePoints = if (isRoute) stamped.points else emptyList(),
                            routeSpeedMps = stamped.speedMps,
                            routeSpeedMinMps = stamped.speedMinMps,
                            routeSpeedMaxMps = stamped.speedMaxMps,
                            realSportEnabled = stamped.realSportEnabled,
                            realSportDistanceKm = stamped.realSportDistanceKm,
                            realSportPresetIds = cur.selectedRealSportPresetIds,
                            routeLoop = stamped.loopRoute,
                            routeLoopMode = stamped.loopMode,
                            disableRouteSensorSim = stamped.disableRouteSensorSim,
                            runSimEnabled = stamped.runSimEnabled,
                            runCadenceSpm = stamped.runCadenceSpm,
                            runCadenceMinSpm = stamped.runCadenceMinSpm,
                            runCadenceMaxSpm = stamped.runCadenceMaxSpm,
                            cadenceAutoAdjusted = stamped.cadenceAutoAdjusted,
                            isCustomLocation = true,
                        ),
                    )
                } else {
                    profile
                }
            }
            cur.copy(
                locationPresets = updatedPresets,
                profiles = updatedProfiles,
            )
        }
    }

    fun deleteLocationPreset(presetId: String) {
        updateAndPersist { cur ->
            val remaining = cur.locationPresets.filterNot { it.id == presetId }
            val updatedProfiles = cur.profiles.map { profile ->
                if (profile.location.presetId == presetId) {
                    profile.copy(
                        location = profile.location.copy(presetId = null),
                    )
                } else {
                    profile
                }
            }
            cur.copy(
                locationPresets = remaining,
                profiles = updatedProfiles,
            )
        }
    }

    fun updatePresetSpeed(presetId: String, speedMps: Float, loopRoute: Boolean? = null) {
        val clamped = speedMps.coerceIn(0.3f, 50.0f)
        val now = System.currentTimeMillis()
        updateAndPersist { cur ->
            val updatedPresets = cur.locationPresets.map { p ->
                if (p.id == presetId) {
                    p.copy(
                        speedMps = clamped,
                        loopRoute = loopRoute ?: p.loopRoute,
                        updatedAt = now,
                    )
                } else {
                    p
                }
            }
            val updatedProfiles = cur.profiles.map { profile ->
                if (profile.location.presetId == presetId) {
                    profile.copy(
                        location = profile.location.copy(
                            routeSpeedMps = clamped,
                            routeLoop = loopRoute ?: profile.location.routeLoop,
                        ),
                    )
                } else {
                    profile
                }
            }
            cur.copy(
                locationPresets = updatedPresets,
                profiles = updatedProfiles,
            )
        }
    }

    fun setActiveProfile(profileId: String?, enableMaster: Boolean = true) {
        val now = System.currentTimeMillis()
        updateAndPersist { cur ->
            val updatedProfiles = if (profileId != null) {
                cur.profiles.map { p ->
                    if (p.id == profileId && p.location.isRoute) {
                        p.copy(
                            location = p.location.copy(
                                routeStartTimeMs = now,
                                realSportPresetIds = cur.selectedRealSportPresetIds,
                            ),
                        )
                    } else {
                        p
                    }
                }
            } else {
                cur.profiles
            }
            cur.copy(
                profiles = updatedProfiles,
                activeProfileId = profileId,
                masterEnabled = when {
                    profileId != null && enableMaster -> true
                    profileId == null && !enableMaster -> false
                    else -> cur.masterEnabled
                },
            )
        }
    }

    fun updateAppRule(rule: AppSpoofRule) {
        updateAndPersist { cur ->
            val map = cur.appRules.toMutableMap()
            map[rule.packageName] = rule
            cur.copy(appRules = map)
        }
    }

    fun removeAppRule(packageName: String) {
        updateAndPersist { cur ->
            val map = cur.appRules.toMutableMap()
            map.remove(packageName)
            cur.copy(appRules = map)
        }
    }

    fun syncToRootNow(onDone: (Boolean) -> Unit = {}) {
        val ctx = appContext ?: return onDone(false)
        val json = EnvJson.gson.toJson(_state.value)
        openConfigPrefs(ctx).edit().putString(KEY_STATE_JSON, json).apply()
        ioScope.launch {
            val ok = RootShell.syncWorldReadableState(ctx, json)
            onDone(ok)
        }
    }

    fun exportJson(): String = EnvJson.prettyGson.toJson(_state.value)

    fun exportSelectedJson(profileIds: Set<String>, presetIds: Set<String>): String {
        val current = _state.value
        return EnvJson.prettyGson.toJson(
            current.copy(
                profiles = current.profiles.filter { it.id in profileIds },
                locationPresets = current.locationPresets.filter { it.id in presetIds },
                appRules = emptyMap(),
                suspiciousHidePackages = emptyList(),
            )
        )
    }

    fun parseImportedStateJson(json: String): SpoofConfigState? {
        val parsed = runCatching {
            EnvJson.gson.fromJson(json, SpoofConfigState::class.java)
        }.getOrNull() ?: return null
        return sanitizeState(parsed)
    }

    fun importSelectedState(
        imported: SpoofConfigState,
        profileIds: Set<String>,
        presetIds: Set<String>,
    ): Boolean {
        val selected = imported.copy(
            profiles = imported.profiles.filter { it.id in profileIds },
            locationPresets = imported.locationPresets.filter { it.id in presetIds },
            appRules = emptyMap(),
            suspiciousHidePackages = emptyList(),
        )
        if (selected.profiles.isEmpty() && selected.locationPresets.isEmpty()) return false
        updateAndPersist { cur -> mergeImportedState(cur, selected) }
        return true
    }

    internal fun mergeImportedState(current: SpoofConfigState, imported: SpoofConfigState): SpoofConfigState {
        val mergedProfiles = current.profiles.toMutableList()
        val profileIndexById = HashMap<String, Int>(mergedProfiles.size)
        mergedProfiles.forEachIndexed { idx, profile -> profileIndexById[profile.id] = idx }
        for (imp in imported.profiles) {
            val existingIdx = profileIndexById[imp.id]
            if (existingIdx == null) {
                profileIndexById[imp.id] = mergedProfiles.size
                mergedProfiles += imp
            } else if (imp.updatedAt > mergedProfiles[existingIdx].updatedAt) {
                mergedProfiles[existingIdx] = imp
            }
        }

        val mergedPresets = current.locationPresets.toMutableList()
        val presetIndexById = HashMap<String, Int>(mergedPresets.size)
        mergedPresets.forEachIndexed { idx, preset -> presetIndexById[preset.id] = idx }
        for (imp in imported.locationPresets) {
            val existingIdx = presetIndexById[imp.id]
            if (existingIdx == null) {
                presetIndexById[imp.id] = mergedPresets.size
                mergedPresets += imp
            } else if (imp.updatedAt > mergedPresets[existingIdx].updatedAt) {
                mergedPresets[existingIdx] = imp
            }
        }

        val validProfileIds = mergedProfiles.mapTo(HashSet(mergedProfiles.size)) { it.id }
        val mergedRules = current.appRules.toMutableMap()
        for ((pkg, rule) in imported.appRules) {
            if (!mergedRules.containsKey(pkg)) {
                val safeProfileId = rule.profileId?.takeIf { it in validProfileIds }
                mergedRules[pkg] = rule.copy(
                    packageName = rule.packageName.ifBlank { pkg },
                    profileId = safeProfileId,
                )
            }
        }

        val mergedSuspicious = (current.suspiciousHidePackages + imported.suspiciousHidePackages).distinct()
        return current.copy(
            profiles = mergedProfiles,
            locationPresets = mergedPresets,
            appRules = mergedRules,
            suspiciousHidePackages = mergedSuspicious,
        )
    }

    fun importJson(json: String): Boolean {
        val safeImported = parseImportedStateJson(json) ?: return false
        updateAndPersist { cur -> mergeImportedState(cur, safeImported) }
        return true
    }
}
