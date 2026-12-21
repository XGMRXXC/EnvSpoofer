package com.envspoofer.app

import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.NetworkEnvironmentSnapshot
import com.envspoofer.app.model.PublicNetworkSnapshot
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RouteNetworkSample
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.WifiApSnapshot
import com.envspoofer.app.model.WifiSnapshot
import com.envspoofer.app.xposed.RouteNetworkTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteNetworkTimelineTest {

    private fun profile(
        startMs: Long,
        loop: Boolean = false,
        mode: RouteLoopMode = RouteLoopMode.STOP,
    ): EnvProfile = EnvProfile(
        id = "route",
        name = "Route",
        location = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.001, 120.0, 0.0),
            ),
            routeSpeedMps = 10.0f,
            routeLoop = loop,
            routeLoopMode = mode,
            routeStartTimeMs = startMs,
        ),
        wifi = WifiSnapshot(connectedSsid = "Fallback"),
        networkEnvironments = listOf(
            NetworkEnvironmentSnapshot(
                wifi = WifiSnapshot(connectedSsid = "StartWiFi"),
                publicNetwork = PublicNetworkSnapshot(publicIp = "1.1.1.1"),
            ),
            NetworkEnvironmentSnapshot(
                wifi = WifiSnapshot(connectedSsid = "EndWiFi"),
                publicNetwork = PublicNetworkSnapshot(publicIp = "2.2.2.2"),
            ),
        ),
        routeNetworkTimeline = listOf(
            RouteNetworkSample(routeFraction = 0f, elapsedMs = 0L, environmentIndex = 0),
            RouteNetworkSample(routeFraction = 1f, elapsedMs = 11_000L, environmentIndex = 1),
        ),
    )

    @Test
    fun selectsWifiEnvironmentByRouteProgress() {
        val start = 1_000_000L
        val p = profile(start)
        assertEquals("StartWiFi", RouteNetworkTimeline.wifiFor(p, start + 500L).connectedSsid)
        assertEquals("EndWiFi", RouteNetworkTimeline.wifiFor(p, start + 20_000L).connectedSsid)
        assertEquals("1.1.1.1", RouteNetworkTimeline.publicNetworkFor(p, start + 500L)?.publicIp)
        assertEquals("2.2.2.2", RouteNetworkTimeline.publicNetworkFor(p, start + 20_000L)?.publicIp)
    }

    @Test
    fun fractionsFollowCumulativeDistance() {
        val fractions = RouteNetworkTimeline.computeFractions(
            listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.001, 120.0, 0.0),
                RoutePoint(30.002, 120.0, 0.0),
            ),
        )
        assertEquals(3, fractions.size)
        assertEquals(0f, fractions[0], 0.001f)
        assertTrue(fractions[1] > 0.45f && fractions[1] < 0.55f)
        assertEquals(1f, fractions[2], 0.001f)
    }

    @Test
    fun environmentKeyIgnoresRssiButTracksBssid() {
        val ap = WifiApSnapshot(ssid = "A", bssid = "aa:bb:cc:dd:ee:ff", level = -50)
        val wifiA = WifiSnapshot(
            isWifiConnected = true,
            connectedBssid = ap.bssid,
            scanResults = listOf(ap),
        )
        val wifiB = wifiA.copy(
            scanResults = listOf(ap.copy(level = -75)),
            rssi = -80,
        )
        assertEquals(
            RouteNetworkTimeline.environmentKey(wifiA, pCell(), null),
            RouteNetworkTimeline.environmentKey(wifiB, pCell(), null),
        )
        val wifiC = wifiA.copy(scanResults = listOf(ap.copy(bssid = "aa:bb:cc:dd:ee:00")))
        assertNotEquals(
            RouteNetworkTimeline.environmentKey(wifiA, pCell(), null),
            RouteNetworkTimeline.environmentKey(wifiC, pCell(), null),
        )
    }

    @Test
    fun capTimelineKeepsEndpoints() {
        val samples = (0 until 1000).map {
            RouteNetworkSample(routeFraction = it / 999f, environmentIndex = 0)
        }
        val capped = RouteNetworkTimeline.capTimeline(samples)
        assertTrue(capped.size <= 721)
        assertEquals(0f, capped.first().routeFraction, 0.001f)
        assertEquals(1f, capped.last().routeFraction, 0.001f)
    }

    private fun pCell() = com.envspoofer.app.model.CellSnapshot()
}
