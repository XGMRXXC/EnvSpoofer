package com.envspoofer.app

import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.model.BluetoothSnapshot
import com.envspoofer.app.model.BtDeviceSnapshot
import com.envspoofer.app.model.CellRadioType
import com.envspoofer.app.model.CellSnapshot
import com.envspoofer.app.model.CellTowerSnapshot
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.model.WifiApSnapshot
import com.envspoofer.app.model.WifiSnapshot
import com.envspoofer.app.xposed.CellHook
import com.envspoofer.app.xposed.WifiHook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoofConfigResolveTest {

    private val officeProfile = EnvProfile(
        id = "office",
        name = "公司",
        location = LocationSnapshot(latitude = 31.2304, longitude = 121.4737),
        wifi = WifiSnapshot(
            connectedSsid = "Office-5G",
            connectedBssid = "AA:BB:CC:DD:EE:01",
            isWifiConnected = true,
            scanResults = listOf(WifiApSnapshot(ssid = "Office-5G", bssid = "AA:BB:CC:DD:EE:01")),
        ),
        bluetooth = BluetoothSnapshot(
            adapterName = "MyPhone",
            bondedDevices = listOf(BtDeviceSnapshot(name = "Watch", address = "11:22:33:44:55:66")),
        ),
        cell = CellSnapshot(
            networkOperator = "46000",
            cells = listOf(CellTowerSnapshot(type = CellRadioType.LTE, lacOrTac = 1234, cidOrNci = 567890L)),
        ),
    )

    private val homeProfile = EnvProfile(
        id = "home",
        name = "家",
        location = LocationSnapshot(latitude = 39.9042, longitude = 116.4074),
    )

    @Test
    fun masterDisabled_returnsNull() {
        val state = SpoofConfigState(
            masterEnabled = false,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile),
        )
        assertNull(state.resolveForPackage("com.example.target"))
    }

    @Test
    fun globalMode_appliesActiveProfileToUnlistedApp() {
        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            globalSpoofLocation = true,
            globalSpoofWifi = true,
            globalSpoofBluetooth = false,
            globalSpoofCell = true,
            profiles = listOf(officeProfile, homeProfile),
        )
        val effective = state.resolveForPackage("com.example.target")
        assertNotNull(effective)
        assertEquals("office", effective!!.profile.id)
        assertTrue(effective.spoofLocation)
        assertTrue(effective.spoofWifi)
        assertFalse(effective.spoofBluetooth)
        assertTrue(effective.spoofCell)
    }

    @Test
    fun perAppOnlyMode_ignoresUnlistedApp_appliesListedApp() {
        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = false,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile, homeProfile),
            appRules = mapOf(
                "com.example.only" to AppSpoofRule(
                    packageName = "com.example.only",
                    enabled = true,
                    profileId = homeProfile.id,
                    spoofLocation = true,
                    spoofWifi = false,
                    spoofBluetooth = true,
                    spoofCell = false,
                ),
            ),
        )
        assertNull(state.resolveForPackage("com.example.other"))

        val only = state.resolveForPackage("com.example.only")
        assertNotNull(only)
        assertEquals("home", only!!.profile.id)
        assertTrue(only.spoofLocation)
        assertFalse(only.spoofWifi)
        assertTrue(only.spoofBluetooth)
        assertFalse(only.spoofCell)
    }

    @Test
    fun perAppDisabledRule_excludesAppEvenInGlobalMode() {
        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile),
            appRules = mapOf(
                "com.example.excluded" to AppSpoofRule(
                    packageName = "com.example.excluded",
                    enabled = false,
                ),
            ),
        )
        assertNull(state.resolveForPackage("com.example.excluded"))
        assertNotNull(state.resolveForPackage("com.example.included"))
    }

    @Test
    fun allModulesOffInRule_returnsNull() {
        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = false,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile),
            appRules = mapOf(
                "com.example.noop" to AppSpoofRule(
                    packageName = "com.example.noop",
                    enabled = true,
                    spoofLocation = false,
                    spoofWifi = false,
                    spoofBluetooth = false,
                    spoofCell = false,
                ),
            ),
        )
        assertNull(state.resolveForPackage("com.example.noop"))
    }

    @Test
    fun gsonRoundTrip_preservesAllFields() {
        val original = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = false,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile, homeProfile),
            appRules = mapOf(
                "com.example.app" to AppSpoofRule(
                    packageName = "com.example.app",
                    enabled = true,
                    profileId = "home",
                ),
            ),
        )
        val json = EnvJson.gson.toJson(original)
        val restored = EnvJson.gson.fromJson(json, SpoofConfigState::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun systemCallerMode_resolvesWhenSingleAppModeOff_andSkipsWhenOn() {
        val systemModeState = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile),
        )
        assertNotNull(systemModeState.resolveForSystemCaller("com.example.target"))
        assertNull(systemModeState.resolveForSystemCaller("com.envspoofer.app"))

        val singleModeState = systemModeState.copy(singleAppMode = true)
        assertNull(singleModeState.resolveForSystemCaller("com.example.target"))
    }

    @Test
    fun keepCellOnOverriddenLocation_controlsCellSuppression() {
        val routeProfile = officeProfile.copy(
            location = officeProfile.location.copy(isRoute = true),
        )
        val defaultState = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = routeProfile.id,
            profiles = listOf(routeProfile),
        )
        val defaultCfg = defaultState.resolveForPackage("com.example.target")!!
        assertTrue(CellHook.shouldSuppressCellForLocation(defaultCfg))

        val keepCfg = defaultState.copy(keepCellOnOverriddenLocation = true)
            .resolveForPackage("com.example.target")!!
        assertFalse(CellHook.shouldSuppressCellForLocation(keepCfg))
    }

    @Test
    fun keepWifiOnOverriddenLocation_controlsWifiSuppression() {
        val routeProfile = officeProfile.copy(
            location = officeProfile.location.copy(isRoute = true),
        )
        val defaultState = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = routeProfile.id,
            profiles = listOf(routeProfile),
        )
        val defaultCfg = defaultState.resolveForPackage("com.example.target")!!
        assertTrue(WifiHook.shouldSuppressWifiForLocation(defaultCfg))

        val keepCfg = defaultState.copy(keepWifiOnOverriddenLocation = true)
            .resolveForPackage("com.example.target")!!
        assertFalse(WifiHook.shouldSuppressWifiForLocation(keepCfg))
    }

    @Test
    fun strictIsolation_returnsFallbackBlockedWhenProfileMissing_andRespectsExclusions() {
        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            strictIsolationEnabled = true,
            activeProfileId = null,
            profiles = emptyList(),
            appRules = mapOf(
                "com.example.excluded" to AppSpoofRule(packageName = "com.example.excluded", enabled = false),
                "com.example.missing" to AppSpoofRule(
                    packageName = "com.example.missing",
                    enabled = true,
                    profileId = "deleted-profile-id",
                ),
            ),
        )

        val globalMissing = state.resolveForPackage("com.example.unlisted")
        assertNotNull(globalMissing)
        assertTrue(globalMissing!!.strictIsolation)
        assertTrue(globalMissing.isFallbackBlocked)
        assertTrue(WifiHook.shouldBlockWifiStrict(globalMissing))
        assertTrue(CellHook.shouldBlockCellStrict(globalMissing))

        val ruleMissing = state.resolveForPackage("com.example.missing")
        assertNotNull(ruleMissing)
        assertTrue(ruleMissing!!.isFallbackBlocked)

        // Excluded rule or disabled master must still return null
        assertNull(state.resolveForPackage("com.example.excluded"))
        assertNull(state.copy(masterEnabled = false).resolveForPackage("com.example.unlisted"))

        // Critical system processes remain protected even when strict isolation lacks a global profile
        assertNull(state.resolveForPackage("android"))
        assertNull(state.resolveForPackage("com.android.systemui"))
    }

    @Test
    fun hideSelfFromApps_targetsCheckedAppsAndExemptsSystemAndLaunchers() {
        val checkedRuleOnly = SpoofConfigState(
            masterEnabled = false,
            applyToAllScopedApps = false,
            activeProfileId = null,
            appRules = mapOf(
                "com.example.checked" to AppSpoofRule(packageName = "com.example.checked", enabled = true),
                "com.example.unchecked" to AppSpoofRule(packageName = "com.example.unchecked", enabled = false),
            ),
        )
        assertTrue(checkedRuleOnly.shouldHideSelfFromPackage("com.example.checked"))
        assertFalse(checkedRuleOnly.shouldHideSelfFromPackage("com.example.unchecked"))
        assertFalse(checkedRuleOnly.shouldHideSelfFromPackage("com.example.other"))

        assertFalse(checkedRuleOnly.copy(disableStealth = true).shouldHideSelfFromPackage("com.example.checked"))
        assertFalse(checkedRuleOnly.copy(disableHideSelfFromApps = true).shouldHideSelfFromPackage("com.example.checked"))

        val globalHide = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile),
        )
        assertTrue(globalHide.shouldHideSelfFromPackage("com.example.bank"))
        for (exempt in listOf(
            "com.envspoofer.app",
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.miui.home",
            "com.miui.packageinstaller",
            "com.android.shell",
        )) {
            assertFalse("Expected $exempt to be exempt from self-hide", globalHide.shouldHideSelfFromPackage(exempt))
        }

        val legacyParsed = EnvJson.gson.fromJson("{\"masterEnabled\":true}", SpoofConfigState::class.java)
        assertTrue(legacyParsed.isHideSelfFromAppsEnabled)
        assertFalse(legacyParsed.hideSuspiciousAppsEnabled)
    }

    @Test
    fun hideSuspiciousApps_hidesMockLocationTargetsFromCheckedApps_neverFromSelf() {
        val base = SpoofConfigState(
            masterEnabled = false,
            applyToAllScopedApps = false,
            hideSuspiciousAppsEnabled = false,
            suspiciousHidePackages = listOf("com.fake.gps", "com.envspoofer.app", "com.android.shell"),
            appRules = mapOf(
                "com.gotokeep.keep" to AppSpoofRule(packageName = "com.gotokeep.keep", enabled = true),
                "com.fake.gps" to AppSpoofRule(packageName = "com.fake.gps", enabled = true),
                "com.example.unchecked" to AppSpoofRule(packageName = "com.example.unchecked", enabled = false),
            ),
        )

        // When hideSuspiciousAppsEnabled is false, only self is hidden from checked apps
        assertTrue(base.shouldHideTargetFromCaller("com.envspoofer.app", "com.gotokeep.keep"))
        assertFalse(base.shouldHideTargetFromCaller("com.fake.gps", "com.gotokeep.keep"))
        assertEquals(setOf("com.envspoofer.app"), base.hiddenTargetPackages())

        // When enabled, checked apps hide self + suspicious mock apps, excluding exempt & self-query
        val enabled = base.copy(masterEnabled = true, hideSuspiciousAppsEnabled = true)
        assertEquals(setOf("com.envspoofer.app", "com.fake.gps"), enabled.hiddenTargetPackages())
        assertTrue(enabled.shouldHideTargetFromCaller("com.envspoofer.app", "com.gotokeep.keep"))
        assertTrue(enabled.shouldHideTargetFromCaller("com.fake.gps", "com.gotokeep.keep"))
        assertFalse(enabled.shouldHideTargetFromCaller("com.android.shell", "com.gotokeep.keep"))
        assertFalse(enabled.shouldHideTargetFromCaller("com.fake.gps", "com.fake.gps"))
        assertFalse(enabled.shouldHideTargetFromCaller("com.fake.gps", "com.example.unchecked"))

        // Disabling parent switches disables suspicious hiding as well
        assertTrue(enabled.copy(disableHideSelfFromApps = true).hiddenTargetPackages().isEmpty())
        assertFalse(enabled.copy(disableHideSelfFromApps = true).shouldHideTargetFromCaller("com.fake.gps", "com.gotokeep.keep"))
        assertFalse(enabled.copy(disableStealth = true).shouldHideTargetFromCaller("com.fake.gps", "com.gotokeep.keep"))
    }

    @Test
    fun perProfileKeepCellAndKeepWifi_isolatedPerApp() {
        val keepBothProfile = officeProfile.copy(
            id = "keep_both",
            location = officeProfile.location.copy(
                isRoute = true,
                keepCellOnOverriddenLocation = true,
                keepWifiOnOverriddenLocation = true,
            ),
        )
        val suppressBothProfile = homeProfile.copy(
            id = "suppress_both",
            location = homeProfile.location.copy(
                isRoute = true,
                keepCellOnOverriddenLocation = false,
                keepWifiOnOverriddenLocation = false,
            ),
        )

        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = false,
            profiles = listOf(keepBothProfile, suppressBothProfile),
            appRules = mapOf(
                "com.example.keep" to AppSpoofRule(packageName = "com.example.keep", enabled = true, profileId = "keep_both"),
                "com.example.suppress" to AppSpoofRule(packageName = "com.example.suppress", enabled = true, profileId = "suppress_both"),
            ),
        )

        val keepCfg = state.resolveForPackage("com.example.keep")!!
        assertFalse(CellHook.shouldSuppressCellForLocation(keepCfg))
        assertFalse(WifiHook.shouldSuppressWifiForLocation(keepCfg))

        val suppressCfg = state.resolveForPackage("com.example.suppress")!!
        assertTrue(CellHook.shouldSuppressCellForLocation(suppressCfg))
        assertTrue(WifiHook.shouldSuppressWifiForLocation(suppressCfg))

        // Legacy Gson JSON missing new Boolean defaults must keep routeSensorSimEnabled = true
        val legacySnap = EnvJson.gson.fromJson("{\"isRoute\":true}", com.envspoofer.app.model.LocationSnapshot::class.java)
        assertTrue(legacySnap.isRouteSensorSimEnabled)
        assertEquals(160, legacySnap.effectiveRunCadenceSpm)
        assertNull(legacySnap.capturedLatitude)
        assertNull(legacySnap.capturedLongitude)
        assertNull(legacySnap.capturedAltitude)
    }

    @Test
    fun mergeImportedState_mergesNewAndNewerItemsWhilePreservingCurrentAndToggles() {
        val currentExisting = officeProfile.copy(name = "本地办公室-旧版本", updatedAt = 100L)
        val currentUntouched = homeProfile.copy(name = "本地家里", updatedAt = 300L)
        val presetA = com.envspoofer.app.model.LocationPreset(id = "preset_a", name = "本地预设A", updatedAt = 200L)
        val current = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            activeProfileId = currentExisting.id,
            strictIsolationEnabled = true,
            profiles = listOf(currentExisting, currentUntouched),
            locationPresets = listOf(presetA),
            suspiciousHidePackages = listOf("com.local.mock"),
            appRules = mapOf(
                "com.example.existing" to AppSpoofRule(packageName = "com.example.existing", enabled = true, profileId = "home"),
            ),
        )

        val impUpdatedOffice = officeProfile.copy(name = "导入办公室-更新", updatedAt = 500L)
        val impStaleHome = homeProfile.copy(name = "导入家里-较旧应忽略", updatedAt = 150L)
        val impNewProfile = EnvProfile(id = "gym", name = "健身房", updatedAt = 400L)
        val impStalePresetA = presetA.copy(name = "旧预设A应忽略", updatedAt = 100L)
        val impNewPresetB = com.envspoofer.app.model.LocationPreset(id = "preset_b", name = "新预设B", updatedAt = 400L)
        val imported = SpoofConfigState(
            masterEnabled = false,
            singleAppMode = true,
            activeProfileId = "gym",
            strictIsolationEnabled = false,
            profiles = listOf(impUpdatedOffice, impStaleHome, impNewProfile),
            locationPresets = listOf(impStalePresetA, impNewPresetB),
            suspiciousHidePackages = listOf("com.local.mock", "com.imp.mock"),
            appRules = mapOf(
                "com.example.existing" to AppSpoofRule(packageName = "com.example.existing", enabled = false, profileId = "gym"),
                "com.example.newapp" to AppSpoofRule(packageName = "com.example.newapp", enabled = true, profileId = "gym"),
                "com.example.dangling" to AppSpoofRule(packageName = "com.example.dangling", enabled = true, profileId = "missing_id"),
            ),
        )

        val merged = com.envspoofer.app.data.ConfigRepository.mergeImportedState(current, imported)

        // Live toggles & active selection stay untouched
        assertTrue(merged.masterEnabled)
        assertFalse(merged.singleAppMode)
        assertEquals(currentExisting.id, merged.activeProfileId)
        assertTrue(merged.strictIsolationEnabled)

        // Profiles: office updated (newer), home kept (local newer), gym appended
        assertEquals(3, merged.profiles.size)
        assertEquals("导入办公室-更新", merged.profiles.first { it.id == "office" }.name)
        assertEquals("本地家里", merged.profiles.first { it.id == "home" }.name)
        assertEquals("健身房", merged.profiles.first { it.id == "gym" }.name)

        // Presets: preset_a kept (local newer), preset_b appended
        assertEquals(2, merged.locationPresets.size)
        assertEquals("本地预设A", merged.locationPresets.first { it.id == "preset_a" }.name)
        assertEquals("新预设B", merged.locationPresets.first { it.id == "preset_b" }.name)

        // Rules: existing rule untouched, newapp added, dangling profileId cleared
        assertTrue(merged.appRules["com.example.existing"]!!.enabled)
        assertEquals("home", merged.appRules["com.example.existing"]!!.profileId)
        assertEquals("gym", merged.appRules["com.example.newapp"]!!.profileId)
        assertNull(merged.appRules["com.example.dangling"]!!.profileId)

        // Suspicious packages unioned
        assertEquals(listOf("com.local.mock", "com.imp.mock"), merged.suspiciousHidePackages)
    }

    @Test
    fun capturedOriginCoordinates_roundTripThroughGson() {
        val snap = com.envspoofer.app.model.LocationSnapshot(
            latitude = 31.23,
            longitude = 121.47,
            altitude = 12.0,
            capturedLatitude = 30.32,
            capturedLongitude = 120.15,
            capturedAltitude = 25.5,
            isCustomLocation = true,
        )
        val restored = EnvJson.gson.fromJson(EnvJson.gson.toJson(snap), com.envspoofer.app.model.LocationSnapshot::class.java)
        assertEquals(snap, restored)
    }

    @Test
    fun fuckMi_defaultsOff_andResolvesForGlobalAndPerAppRules() {
        val defaultState = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            activeProfileId = officeProfile.id,
            profiles = listOf(officeProfile, homeProfile),
            appRules = mapOf(
                "com.example.runner" to AppSpoofRule(
                    packageName = "com.example.runner",
                    enabled = true,
                    profileId = homeProfile.id,
                ),
            ),
        )
        assertFalse(defaultState.fuckMiEnabled)
        assertFalse(defaultState.resolveForPackage("com.example.global")!!.fuckMi)
        assertFalse(defaultState.resolveForPackage("com.example.runner")!!.fuckMi)

        val enabledState = defaultState.copy(fuckMiEnabled = true)
        assertTrue(enabledState.resolveForPackage("com.example.global")!!.fuckMi)
        assertTrue(enabledState.resolveForPackage("com.example.runner")!!.fuckMi)

        val legacyJson = """{"masterEnabled":true,"activeProfileId":"office"}"""
        val parsed = EnvJson.gson.fromJson(legacyJson, SpoofConfigState::class.java)
        assertFalse(parsed.fuckMiEnabled)
    }
}
