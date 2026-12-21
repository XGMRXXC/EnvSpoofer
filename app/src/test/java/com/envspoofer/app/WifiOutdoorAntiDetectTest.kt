package com.envspoofer.app

import com.envspoofer.app.model.EffectiveSpoofConfig
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.model.WifiApSnapshot
import com.envspoofer.app.model.WifiSnapshot
import com.envspoofer.app.xposed.WifiHook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiOutdoorAntiDetectTest {

    private fun overriddenRouteProfile(startMs: Long = 1_700_000_000_000L): EnvProfile = EnvProfile(
        id = "route-profile-1",
        name = "Test Route",
        location = LocationSnapshot(
            latitude = 29.9127,
            longitude = 121.6245,
            isCustomLocation = true,
            isRoute = true,
            routeStartTimeMs = startMs,
            routeSpeedMps = 3.0f,
            routePoints = listOf(
                RoutePoint(29.9127, 121.6245, 25.0),
                RoutePoint(29.9137, 121.6255, 26.0),
                RoutePoint(29.9147, 121.6245, 25.0),
            ),
            keepWifiOnOverriddenLocation = false,
        ),
        wifi = WifiSnapshot(
            isWifiConnected = true,
            connectedSsid = "DormWiFi",
            connectedBssid = "50:92:6a:a5:35:53",
            rssi = -42,
            scanResults = listOf(
                WifiApSnapshot(ssid = "DormWiFi", bssid = "50:92:6a:a5:35:52", level = -40),
            ),
        ),
    )

    @Test
    fun suppressedWifiUsesAuthenticDisconnectedStateWithoutAnonymousMac() {
        val cfg = EffectiveSpoofConfig(
            profile = overriddenRouteProfile(),
            spoofLocation = true,
            spoofWifi = true,
            spoofBluetooth = false,
            spoofCell = false,
            outdoorSyntheticWifi = false,
        )
        assertTrue(WifiHook.shouldSuppressWifiForLocation(cfg))
        val wifi = WifiHook.effectiveWifiForConfig(cfg, 1_700_000_010_000L)
        assertFalse(wifi.isWifiConnected)
        assertEquals("", wifi.connectedSsid)
        assertEquals("", wifi.connectedBssid)
        assertNotEquals("02:00:00:00:00:00", wifi.connectedBssid)
        assertEquals(-127, wifi.rssi)
        assertEquals(-1, wifi.networkId)
        assertTrue(WifiHook.effectiveScanResultsForConfig(cfg, 1_700_000_010_000L).isEmpty())
    }

    @Test
    fun outdoorSyntheticWifiGeneratesWeakLaaApsAndRespectsStrictBlock() {
        val startMs = 1_700_000_000_000L
        val profile = overriddenRouteProfile(startMs)
        val state = SpoofConfigState(
            masterEnabled = true,
            activeProfileId = profile.id,
            profiles = listOf(profile),
            outdoorSyntheticWifiEnabled = true,
        )
        val cfg = state.resolveForPackage("com.example.runner")!!
        assertTrue(cfg.outdoorSyntheticWifi)

        val apsT0 = WifiHook.effectiveScanResultsForConfig(cfg, startMs + 5_000L)
        assertTrue("Expected 3..6 APs, got ${apsT0.size}", apsT0.size in 3..6)
        assertEquals(apsT0.size, apsT0.map { it.bssid }.toSet().size)
        for (ap in apsT0) {
            val firstByte = ap.bssid.substringBefore(':').toInt(16)
            assertEquals("Expected unicast LAA MAC for ${ap.bssid}", 0x02, firstByte and 0x03)
            assertTrue("RSSI ${ap.level} out of -92..-78", ap.level in -92..-78)
            assertTrue("SSID must not be blank", ap.ssid.isNotBlank())
        }

        // Strict fallback must still suppress synthetic APs.
        val blocked = cfg.copy(isFallbackBlocked = true)
        assertTrue(WifiHook.effectiveScanResultsForConfig(blocked, startMs + 5_000L).isEmpty())

        // Advancing time along route smoothly rotates AP membership / signal levels.
        val apsT1 = WifiHook.effectiveScanResultsForConfig(cfg, startMs + 120_000L)
        assertTrue(apsT1.size in 3..6)
        assertNotEquals(apsT0.map { it.bssid }, apsT1.map { it.bssid })
    }
}
