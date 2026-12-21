package com.envspoofer.app

import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.LocationPresetType
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.SpoofConfigState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicBackupTest {

    @Test
    fun dynamicEnvironmentAndPathSurviveBackupRoundTrip() {
        val points = listOf(
            RoutePoint(30.0, 120.0, 10.0),
            RoutePoint(30.00002, 120.00002, 11.0),
            RoutePoint(30.00004, 120.00004, 12.0),
        )
        val preset = LocationPreset(
            name = "动态路线",
            type = LocationPresetType.ROUTE,
            points = points,
            loopRoute = true,
            isDynamic = true,
        )
        val profile = EnvProfile(
            name = "动态环境",
            isDynamic = true,
            location = LocationSnapshot(
                latitude = points.first().latitude,
                longitude = points.first().longitude,
                altitude = points.first().altitude,
                isRoute = true,
                routePoints = points,
                routeLoop = true,
                presetId = preset.id,
                presetName = preset.name,
                keepWifiOnOverriddenLocation = true,
                keepCellOnOverriddenLocation = true,
            ),
        )
        val state = SpoofConfigState(
            profiles = listOf(profile),
            locationPresets = listOf(preset),
        )
        val json = EnvJson.prettyGson.toJson(state)
        val parsed = EnvJson.gson.fromJson(json, SpoofConfigState::class.java)
        val merged = ConfigRepository.mergeImportedState(SpoofConfigState(), parsed)
        val importedPreset = merged.locationPresets.single()
        val importedProfile = merged.profiles.single()
        assertTrue(importedPreset.isDynamic)
        assertTrue(importedPreset.loopRoute)
        assertEquals(points, importedPreset.points)
        assertEquals(preset.id, importedProfile.location.presetId)
        assertTrue(importedProfile.isDynamic)
        assertTrue(importedProfile.location.routeLoop)
        assertEquals(points, importedProfile.location.routePoints)
        assertTrue(importedProfile.location.keepWifiOnOverriddenLocation)
        assertTrue(importedProfile.location.keepCellOnOverriddenLocation)
    }
}
