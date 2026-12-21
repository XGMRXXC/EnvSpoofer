package com.envspoofer.app.model

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.util.UUID

enum class LocationPresetType {
    POINT,
    ROUTE,
}

enum class RouteLoopMode {
    CLOSED,
    RETRACE,
    LINEAR_RETURN,
    STOP,
}

data class RoutePoint(
    val latitude: Double = 39.9042,
    val longitude: Double = 116.4074,
    val altitude: Double = 45.0,
)

data class LocationPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: LocationPresetType = LocationPresetType.POINT,
    val points: List<RoutePoint> = emptyList(),
    val address: String = "",
    val speedMps: Float = 1.5f,
    val speedMinMps: Float = 0f,
    val speedMaxMps: Float = 0f,
    val realSportEnabled: Boolean = false,
    val realSportDistanceKm: Float = 3.0f,
    val loopRoute: Boolean = true,
    val loopMode: RouteLoopMode? = null,
    val disableRouteSensorSim: Boolean = false,
    val runSimEnabled: Boolean = false,
    val runCadenceSpm: Int = 160,
    val runCadenceMinSpm: Int = 0,
    val runCadenceMaxSpm: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val isDynamic: Boolean = false,
    val cadenceAutoAdjusted: Boolean = false,
) {
    val isRouteSensorSimEnabled: Boolean get() = !disableRouteSensorSim
    val effectiveRunCadenceSpm: Int
        get() = runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
    val effectiveSpeedMinMps: Float
        get() {
            val fallback = speedMps.coerceIn(0.3f, 30.0f)
            val a = speedMinMps.takeIf { it > 0f } ?: fallback
            val b = speedMaxMps.takeIf { it > 0f } ?: fallback
            return minOf(a, b).coerceIn(0.3f, 30.0f)
        }
    val effectiveSpeedMaxMps: Float
        get() {
            val fallback = speedMps.coerceIn(0.3f, 30.0f)
            val a = speedMinMps.takeIf { it > 0f } ?: fallback
            val b = speedMaxMps.takeIf { it > 0f } ?: fallback
            return maxOf(a, b).coerceIn(0.3f, 30.0f)
        }
    val effectiveRunCadenceMinSpm: Int
        get() {
            val fallback = effectiveRunCadenceSpm
            val a = runCadenceMinSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            val b = runCadenceMaxSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            return minOf(a, b)
        }
    val effectiveRunCadenceMaxSpm: Int
        get() {
            val fallback = effectiveRunCadenceSpm
            val a = runCadenceMinSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            val b = runCadenceMaxSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            return maxOf(a, b)
        }
    val effectiveRealSportDistanceKm: Float
        get() = realSportDistanceKm.takeIf { it > 0f }?.coerceIn(0.1f, 100.0f) ?: 3.0f
    val effectiveLoopMode: RouteLoopMode
        get() = loopMode ?: if (loopRoute) RouteLoopMode.CLOSED else RouteLoopMode.STOP
}

data class LocationSnapshot(
    val latitude: Double = 39.9042,
    val longitude: Double = 116.4074,
    val altitude: Double = 45.0,
    val accuracy: Float = 8.0f,
    val bearing: Float = 0.0f,
    val speed: Float = 0.0f,
    val provider: String = "gps",
    val enableJitter: Boolean = true,
    val presetId: String? = null,
    val presetName: String = "",
    val isRoute: Boolean = false,
    val routePoints: List<RoutePoint> = emptyList(),
    val routeSpeedMps: Float = 1.5f,
    val routeSpeedMinMps: Float = 0f,
    val routeSpeedMaxMps: Float = 0f,
    val realSportEnabled: Boolean = false,
    val realSportDistanceKm: Float = 3.0f,
    val realSportPresetIds: List<String> = emptyList(),
    val routeLoop: Boolean = true,
    val routeLoopMode: RouteLoopMode? = null,
    val routeStartTimeMs: Long = 0L,
    val isCustomLocation: Boolean = false,
    val capturedLatitude: Double? = null,
    val capturedLongitude: Double? = null,
    val capturedAltitude: Double? = null,
    val disableRouteSensorSim: Boolean = false,
    val runSimEnabled: Boolean = false,
    val runCadenceSpm: Int = 160,
    val runCadenceMinSpm: Int = 0,
    val runCadenceMaxSpm: Int = 0,
    val cadenceAutoAdjusted: Boolean = false,
    val keepCellOnOverriddenLocation: Boolean = false,
    val keepWifiOnOverriddenLocation: Boolean = false,
) {
    val isRouteSensorSimEnabled: Boolean get() = !disableRouteSensorSim
    val effectiveRunCadenceSpm: Int
        get() = runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
    val effectiveRunCadenceMinSpm: Int
        get() {
            val fallback = effectiveRunCadenceSpm
            val a = runCadenceMinSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            val b = runCadenceMaxSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            return minOf(a, b)
        }
    val effectiveRunCadenceMaxSpm: Int
        get() {
            val fallback = effectiveRunCadenceSpm
            val a = runCadenceMinSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            val b = runCadenceMaxSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: fallback
            return maxOf(a, b)
        }
    val effectiveRouteSpeedMinMps: Float
        get() {
            val fallback = routeSpeedMps.coerceIn(0.3f, 30.0f)
            val a = routeSpeedMinMps.takeIf { it > 0f } ?: fallback
            val b = routeSpeedMaxMps.takeIf { it > 0f } ?: fallback
            return minOf(a, b).coerceIn(0.3f, 30.0f)
        }
    val effectiveRouteSpeedMaxMps: Float
        get() {
            val fallback = routeSpeedMps.coerceIn(0.3f, 30.0f)
            val a = routeSpeedMinMps.takeIf { it > 0f } ?: fallback
            val b = routeSpeedMaxMps.takeIf { it > 0f } ?: fallback
            return maxOf(a, b).coerceIn(0.3f, 30.0f)
        }
    val effectiveRealSportDistanceKm: Float
        get() = realSportDistanceKm.takeIf { it > 0f }?.coerceIn(0.1f, 100.0f) ?: 3.0f
    val effectiveLoopMode: RouteLoopMode
        get() = routeLoopMode ?: if (routeLoop) RouteLoopMode.CLOSED else RouteLoopMode.STOP

    fun isOverriddenFromCapture(): Boolean =
        isRoute || !presetId.isNullOrBlank() || isCustomLocation
}

data class WifiApSnapshot(
    val ssid: String = "",
    val bssid: String = "00:00:00:00:00:00",
    val capabilities: String = "[WPA2-PSK-CCMP][ESS]",
    val level: Int = -58,
    val frequency: Int = 5180,
    val channelWidth: Int = 1,
)

data class WifiSnapshot(
    val connectedSsid: String = "",
    val connectedBssid: String = "00:00:00:00:00:00",
    val macAddress: String = "02:00:00:00:00:00",
    val ipAddress: Int = 0,
    val linkSpeed: Int = 433,
    val frequency: Int = 5180,
    val rssi: Int = -52,
    val networkId: Int = 1,
    val isWifiConnected: Boolean = false,
    val scanResults: List<WifiApSnapshot> = emptyList(),
)

data class BtDeviceSnapshot(
    val name: String = "",
    val address: String = "00:00:00:00:00:00",
    val deviceClass: Int = 0x1F00,
    val bondState: Int = 10, // BluetoothDevice.BOND_NONE
    val type: Int = 2, // BluetoothDevice.DEVICE_TYPE_LE
    val rssi: Int = -65,
)

data class BluetoothSnapshot(
    val adapterName: String = "Android",
    val adapterAddress: String = "02:00:00:00:00:00",
    val isEnabled: Boolean = true,
    val bondedDevices: List<BtDeviceSnapshot> = emptyList(),
    val nearbyDevices: List<BtDeviceSnapshot> = emptyList(),
)

enum class CellRadioType {
    LTE,
    NR,
    GSM,
    WCDMA,
    CDMA,
}

data class CellTowerSnapshot(
    val type: CellRadioType = CellRadioType.LTE,
    val registered: Boolean = true,
    val mcc: String = "460",
    val mnc: String = "00",
    val lacOrTac: Int = 0,
    val cidOrNci: Long = 0L,
    val pciOrPsc: Int = 0,
    val earfcnOrNrarfcn: Int = 0,
    val dbm: Int = -85,
    val asuLevel: Int = 18,
    val level: Int = 3,
)

data class CellSnapshot(
    val networkOperator: String = "46000",
    val networkOperatorName: String = "China Mobile",
    val networkCountryIso: String = "cn",
    val simOperator: String = "46000",
    val simOperatorName: String = "China Mobile",
    val simCountryIso: String = "cn",
    val networkType: Int = 13, // TelephonyManager.NETWORK_TYPE_LTE
    val phoneType: Int = 1, // TelephonyManager.PHONE_TYPE_GSM
    val cells: List<CellTowerSnapshot> = emptyList(),
)

data class PublicNetworkSnapshot(
    val publicIp: String = "",
    val city: String = "",
    val region: String = "",
    val country: String = "",
    val org: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val transport: String = "",
    val operator: String = "",
    val dnsServers: List<String> = emptyList(),
    val gateway: String = "",
    val interfaceName: String = "",
    val httpProxy: String = "",
    val capturedAtMs: Long = 0L,
    val error: String = "",
)

data class NetworkEnvironmentSnapshot(
    val wifi: WifiSnapshot = WifiSnapshot(),
    val cell: CellSnapshot = CellSnapshot(),
    val publicNetwork: PublicNetworkSnapshot? = null,
)

data class RouteNetworkSample(
    val routeFraction: Float = 0f,
    val elapsedMs: Long = 0L,
    val recordedAtMs: Long = 0L,
    val environmentIndex: Int = 0,
)

data class EnvProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val location: LocationSnapshot = LocationSnapshot(),
    val wifi: WifiSnapshot = WifiSnapshot(),
    val bluetooth: BluetoothSnapshot = BluetoothSnapshot(),
    val cell: CellSnapshot = CellSnapshot(),
    val isDynamic: Boolean = false,
    val publicNetwork: PublicNetworkSnapshot? = null,
    val networkEnvironments: List<NetworkEnvironmentSnapshot> = emptyList(),
    val routeNetworkTimeline: List<RouteNetworkSample> = emptyList(),
)

data class AppSpoofRule(
    val packageName: String = "",
    val enabled: Boolean = true,
    val profileId: String? = null, // null = follow activeProfileId
    val spoofLocation: Boolean = true,
    val spoofWifi: Boolean = true,
    val spoofBluetooth: Boolean = true,
    val spoofCell: Boolean = true,
)

data class EffectiveSpoofConfig(
    val profile: EnvProfile,
    val spoofLocation: Boolean,
    val spoofWifi: Boolean,
    val spoofBluetooth: Boolean,
    val spoofCell: Boolean,
    val stealthEnabled: Boolean = true,
    val routeSensorSimEnabled: Boolean = true,
    val keepCellOnOverriddenLocation: Boolean = false,
    val keepWifiOnOverriddenLocation: Boolean = false,
    val humanizeEnabled: Boolean = true,
    val runSimEnabled: Boolean = false,
    val runCadenceSpm: Int = 160,
    val runCadenceMinSpm: Int = 160,
    val runCadenceMaxSpm: Int = 160,
    val strongGpsSignal: Boolean = false,
    val trajectoryQualityOpt: Boolean = false,
    val outdoorSyntheticWifi: Boolean = false,
    val fuckMi: Boolean = false,
    val strictIsolation: Boolean = false,
    val isFallbackBlocked: Boolean = false,
    val hideSelfFromApps: Boolean = true,
) {
    val hasAnyEnabled: Boolean
        get() = spoofLocation || spoofWifi || spoofBluetooth || spoofCell
}

data class SpoofConfigState(
    val masterEnabled: Boolean = false,
    val singleAppMode: Boolean = false,
    val autoSyncScope: Boolean = false,
    val applyToAllScopedApps: Boolean = true,
    val disableStealth: Boolean = false,
    val disableRouteSensorSim: Boolean = false,
    val keepCellOnOverriddenLocation: Boolean = false,
    val keepWifiOnOverriddenLocation: Boolean = false,
    val disableHumanize: Boolean = false,
    val runSimEnabled: Boolean = false,
    val runCadenceSpm: Int = 160,
    val strongGpsSignalEnabled: Boolean = false,
    val trajectoryQualityOptEnabled: Boolean = false,
    val outdoorSyntheticWifiEnabled: Boolean = false,
    val fuckMiEnabled: Boolean = false,
    val strictIsolationEnabled: Boolean = false,
    val disableHideSelfFromApps: Boolean = false,
    val hideSuspiciousAppsEnabled: Boolean = false,
    val suspiciousHidePackages: List<String> = emptyList(),
    val selectedRealSportPresetIds: List<String> = RealSportPresets.defaultIds,
    val activeProfileId: String? = null,
    val globalSpoofLocation: Boolean = true,
    val globalSpoofWifi: Boolean = true,
    val globalSpoofBluetooth: Boolean = true,
    val globalSpoofCell: Boolean = true,
    val systemMockLocationEnabled: Boolean = false,
    val profiles: List<EnvProfile> = emptyList(),
    val locationPresets: List<LocationPreset> = emptyList(),
    val appRules: Map<String, AppSpoofRule> = emptyMap(),
) {
    val isStealthEnabled: Boolean get() = !disableStealth
    val isRouteSensorSimEnabled: Boolean get() = !disableRouteSensorSim
    val isHumanizeEnabled: Boolean get() = !disableHumanize
    val isHideSelfFromAppsEnabled: Boolean get() = !disableHideSelfFromApps

    fun activeProfile(): EnvProfile? =
        activeProfileId?.let { id -> profiles.firstOrNull { it.id == id } }

    fun resolveForSystemCaller(callingPackage: String): EffectiveSpoofConfig? {
        if (singleAppMode) return null
        if (callingPackage == "com.envspoofer.app") return null
        return resolveForPackage(callingPackage)
    }

    fun resolveForPackage(packageName: String): EffectiveSpoofConfig? {
        if (!masterEnabled) return null
        val rule = appRules[packageName]
        val legacyCadence = runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
        val effective = if (rule != null) {
            if (!rule.enabled) return null
            val targetId = rule.profileId ?: activeProfileId
            val profile = targetId?.let { id -> profiles.firstOrNull { it.id == id } }
            val resolvedProfile = profile ?: if (strictIsolationEnabled && packageName !in STRICT_PROTECTED_PACKAGES) {
                EnvProfile(id = STRICT_FALLBACK_PROFILE_ID)
            } else {
                return null
            }
            val loc = resolvedProfile.location
            val effRouteSensorSim = !loc.disableRouteSensorSim && !disableRouteSensorSim
            val effRunSim = loc.runSimEnabled || runSimEnabled
            val hasLocCadenceRange = loc.runCadenceMinSpm > 0 || loc.runCadenceMaxSpm > 0
            val effCadence = if (loc.runSimEnabled) loc.effectiveRunCadenceSpm else legacyCadence
            val effCadenceMin = if (loc.runSimEnabled || hasLocCadenceRange) loc.effectiveRunCadenceMinSpm else legacyCadence
            val effCadenceMax = if (loc.runSimEnabled || hasLocCadenceRange) loc.effectiveRunCadenceMaxSpm else legacyCadence
            val effKeepCell = loc.keepCellOnOverriddenLocation || keepCellOnOverriddenLocation
            val effKeepWifi = loc.keepWifiOnOverriddenLocation || keepWifiOnOverriddenLocation
            EffectiveSpoofConfig(
                profile = resolvedProfile,
                spoofLocation = rule.spoofLocation,
                spoofWifi = rule.spoofWifi,
                spoofBluetooth = rule.spoofBluetooth,
                spoofCell = rule.spoofCell,
                stealthEnabled = isStealthEnabled,
                routeSensorSimEnabled = effRouteSensorSim,
                keepCellOnOverriddenLocation = effKeepCell,
                keepWifiOnOverriddenLocation = effKeepWifi,
                humanizeEnabled = isHumanizeEnabled,
                runSimEnabled = effRunSim,
                runCadenceSpm = effCadence,
                runCadenceMinSpm = effCadenceMin,
                runCadenceMaxSpm = effCadenceMax,
                strongGpsSignal = strongGpsSignalEnabled,
                trajectoryQualityOpt = trajectoryQualityOptEnabled,
                outdoorSyntheticWifi = outdoorSyntheticWifiEnabled,
                fuckMi = fuckMiEnabled,
                strictIsolation = strictIsolationEnabled,
                isFallbackBlocked = profile == null,
                hideSelfFromApps = isStealthEnabled && isHideSelfFromAppsEnabled,
            )
        } else {
            if (!applyToAllScopedApps) return null
            val profile = activeProfile()
            val resolvedProfile = profile ?: if (strictIsolationEnabled && packageName !in STRICT_PROTECTED_PACKAGES) {
                EnvProfile(id = STRICT_FALLBACK_PROFILE_ID)
            } else {
                return null
            }
            val loc = resolvedProfile.location
            val effRouteSensorSim = !loc.disableRouteSensorSim && !disableRouteSensorSim
            val effRunSim = loc.runSimEnabled || runSimEnabled
            val hasLocCadenceRange = loc.runCadenceMinSpm > 0 || loc.runCadenceMaxSpm > 0
            val effCadence = if (loc.runSimEnabled) loc.effectiveRunCadenceSpm else legacyCadence
            val effCadenceMin = if (loc.runSimEnabled || hasLocCadenceRange) loc.effectiveRunCadenceMinSpm else legacyCadence
            val effCadenceMax = if (loc.runSimEnabled || hasLocCadenceRange) loc.effectiveRunCadenceMaxSpm else legacyCadence
            val effKeepCell = loc.keepCellOnOverriddenLocation || keepCellOnOverriddenLocation
            val effKeepWifi = loc.keepWifiOnOverriddenLocation || keepWifiOnOverriddenLocation
            EffectiveSpoofConfig(
                profile = resolvedProfile,
                spoofLocation = globalSpoofLocation,
                spoofWifi = globalSpoofWifi,
                spoofBluetooth = globalSpoofBluetooth,
                spoofCell = globalSpoofCell,
                stealthEnabled = isStealthEnabled,
                routeSensorSimEnabled = effRouteSensorSim,
                keepCellOnOverriddenLocation = effKeepCell,
                keepWifiOnOverriddenLocation = effKeepWifi,
                humanizeEnabled = isHumanizeEnabled,
                runSimEnabled = effRunSim,
                runCadenceSpm = effCadence,
                runCadenceMinSpm = effCadenceMin,
                runCadenceMaxSpm = effCadenceMax,
                strongGpsSignal = strongGpsSignalEnabled,
                trajectoryQualityOpt = trajectoryQualityOptEnabled,
                outdoorSyntheticWifi = outdoorSyntheticWifiEnabled,
                fuckMi = fuckMiEnabled,
                strictIsolation = strictIsolationEnabled,
                isFallbackBlocked = profile == null,
                hideSelfFromApps = isStealthEnabled && isHideSelfFromAppsEnabled,
            )
        }
        return if (effective.hasAnyEnabled) effective else null
    }

    fun shouldHideSelfFromPackage(packageName: String): Boolean {
        if (!isStealthEnabled || !isHideSelfFromAppsEnabled) return false
        if (packageName.isBlank() || packageName in HIDE_SELF_EXEMPT_PACKAGES) return false
        // App-package-name hiding is intentionally exempt from masterEnabled: it is a module
        // isolation feature, not a location/sensor simulation effect.
        val rule = appRules[packageName]
        return if (rule != null) {
            rule.enabled
        } else {
            applyToAllScopedApps
        }
    }

    fun isHideSuspiciousActive(): Boolean =
        masterEnabled &&
            isStealthEnabled &&
            isHideSelfFromAppsEnabled &&
            hideSuspiciousAppsEnabled

    fun hiddenTargetPackages(): Set<String> {
        if (!isStealthEnabled || !isHideSelfFromAppsEnabled) return emptySet()
        val out = LinkedHashSet<String>()
        // The module's own package name is hidden even before a simulation starts.
        out += SELF_PACKAGE
        // Other suspicious-app hiding is a simulation-only hardening effect.
        if (masterEnabled && hideSuspiciousAppsEnabled) {
            for (pkg in suspiciousHidePackages) {
                if (pkg.isNotBlank() && pkg !in HIDE_SELF_EXEMPT_PACKAGES) {
                    out += pkg
                }
            }
        }
        return out
    }

    fun shouldHideTargetFromCaller(targetPackage: String, callerPackage: String): Boolean {
        if (targetPackage.isBlank() || callerPackage.isBlank() || targetPackage == callerPackage) {
            return false
        }
        if (!shouldHideSelfFromPackage(callerPackage)) return false
        if (targetPackage == SELF_PACKAGE) return true
        return masterEnabled &&
            hideSuspiciousAppsEnabled &&
            targetPackage !in HIDE_SELF_EXEMPT_PACKAGES &&
            targetPackage in suspiciousHidePackages
    }

    companion object {
        const val SELF_PACKAGE = "com.envspoofer.app"
        const val MOCK_LOCATION_PERMISSION = "android.permission.ACCESS_MOCK_LOCATION"
        const val STRICT_FALLBACK_PROFILE_ID = "__strict_fallback__"
        private val STRICT_PROTECTED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.phone",
            "com.envspoofer.app",
        )
        val HIDE_SELF_EXEMPT_PACKAGES = setOf(
            "com.envspoofer.app",
            "android",
            "com.android.systemui",
            "com.android.phone",
            "com.android.shell",
            "com.android.settings",
            "com.miui.home",
            "com.android.launcher",
            "com.android.launcher3",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending",
            "com.xiaomi.market",
        )
    }
}

object EnvJson {
    val gson: Gson = GsonBuilder()
        .serializeSpecialFloatingPointValues()
        .create()

    val prettyGson: Gson = GsonBuilder()
        .setPrettyPrinting()
        .serializeSpecialFloatingPointValues()
        .create()
}
