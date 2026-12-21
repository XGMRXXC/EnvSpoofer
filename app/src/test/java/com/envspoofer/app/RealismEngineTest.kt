package com.envspoofer.app

import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.xposed.RealismEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RealismEngineTest {

    @Test
    fun rewriteNmeaRewritesCoordinatesAndFixesChecksum() {
        val snap = LocationSnapshot(
            latitude = 29.913541,
            longitude = 121.626173,
            altitude = 18.4,
            enableJitter = false,
        )
        val fixedTs = 1734172800000L // 2024-12-14 10:40:00 UTC

        val gga = RealismEngine.rewriteNmea(
            "\$GNGGA,000000.00,3954.2520,N,11624.4440,E,1,08,1.0,40.0,M,0.0,M,,*00\r\n",
            snap,
            fixedTs,
        )
        assertTrue(gga.startsWith("\$GNGGA,"))
        assertTrue(",N," in gga)
        assertTrue(",E," in gga)
        val ggaBody = gga.substringAfter('$').substringBefore('*')
        val ggaCs = gga.substringAfter('*').trim()
        assertEquals(RealismEngine.computeNmeaChecksum(ggaBody), ggaCs)
        assertFalse(gga.contains("3954.2520"))

        val rmc = RealismEngine.rewriteNmea(
            "\$GPRMC,000000.00,A,3954.2520,N,11624.4440,E,0.0,0.0,010124,,,A*00",
            snap,
            fixedTs,
        )
        assertTrue(rmc.startsWith("\$GPRMC,"))
        assertTrue(",A," in rmc)
        val rmcBody = rmc.substringAfter('$').substringBefore('*')
        val rmcCs = rmc.substringAfter('*').trim()
        assertEquals(RealismEngine.computeNmeaChecksum(rmcBody), rmcCs)

        val gll = RealismEngine.rewriteNmea(
            "\$GNGLL,3954.2520,N,11624.4440,E,000000.00,A,A*00",
            snap,
            fixedTs,
        )
        assertTrue(gll.startsWith("\$GNGLL,"))
        val gllBody = gll.substringAfter('$').substringBefore('*')
        val gllCs = gll.substringAfter('*').trim()
        assertEquals(RealismEngine.computeNmeaChecksum(gllBody), gllCs)

        val gsaRaw = "\$GPGSA,A,3,01,02,03,,,,,,,,,1.8,1.0,1.5*34\r\n"
        assertEquals(gsaRaw, RealismEngine.rewriteNmea(gsaRaw, snap, fixedTs))
    }

    @Test
    fun sampleCoordsBoundsDriftAndRespectsDisableJitter() {
        val exactSnap = LocationSnapshot(
            latitude = 31.2304,
            longitude = 121.4737,
            altitude = 12.0,
            accuracy = 6.0f,
            enableJitter = false,
        )
        val exact = RealismEngine.sampleCoords(exactSnap)
        assertEquals(31.2304, exact.lat, 0.0)
        assertEquals(121.4737, exact.lng, 0.0)
        assertEquals(12.0, exact.alt, 0.0)
        assertEquals(6.0f, exact.accuracy, 0.0f)

        val jitterSnap = exactSnap.copy(enableJitter = true)
        repeat(10) {
            val sampled = RealismEngine.sampleCoords(jitterSnap)
            assertTrue(abs(sampled.lat - jitterSnap.latitude) <= 0.000019)
            assertTrue(abs(sampled.lng - jitterSnap.longitude) <= 0.000019)
            assertTrue(sampled.accuracy >= 1.5f)
        }
        assertNotEquals(0, RealismEngine.currentSatelliteCount())
    }

    @Test
    fun jitterRssiStaysBoundedNearBaseDbm() {
        for (salt in 0 until 20) {
            val v = RealismEngine.jitterRssi(baseDbm = -68, salt = salt, minDbm = -115, maxDbm = -25)
            assertTrue(v in -70..-66)
        }
        assertEquals(-25, RealismEngine.jitterRssi(baseDbm = -20, salt = 1, minDbm = -115, maxDbm = -25))
    }

    @Test
    fun stealthDefaultsTrueWhenMissingFromLegacyJson() {
        val json = """{"masterEnabled":true,"applyToAllScopedApps":true}"""
        val state = EnvJson.gson.fromJson(json, SpoofConfigState::class.java)
        assertTrue(state.isStealthEnabled)
        assertFalse(state.disableStealth)
    }

    @Test
    fun overriddenLocationAndEffectiveAccuracyBehaveCorrectly() {
        val rawNetwork = LocationSnapshot(
            accuracy = 43.0f,
            provider = "network",
            isRoute = false,
            presetId = null,
            isCustomLocation = false,
        )
        assertFalse(rawNetwork.isOverriddenFromCapture())
        assertEquals(43.0f, RealismEngine.effectiveAccuracy(rawNetwork, "network"), 0.01f)
        // Even raw capture clamped when delivered via GPS/fused provider
        assertEquals(4.5f, RealismEngine.effectiveAccuracy(rawNetwork, "gps"), 0.01f)

        val customSnap = rawNetwork.copy(isCustomLocation = true)
        assertTrue(customSnap.isOverriddenFromCapture())
        assertEquals(4.5f, RealismEngine.effectiveAccuracy(customSnap, "network"), 0.01f)

        val presetSnap = rawNetwork.copy(presetId = "preset-1")
        assertTrue(presetSnap.isOverriddenFromCapture())

        val routeSnap = rawNetwork.copy(isRoute = true)
        assertTrue(routeSnap.isOverriddenFromCapture())

        val fineSnap = customSnap.copy(accuracy = 6.0f)
        assertEquals(6.0f, RealismEngine.effectiveAccuracy(fineSnap, "gps"), 0.01f)
    }

    @Test
    fun gnssNmeaUsesTheSameSatelliteStateAsCurrentSatelliteCount() {
        val snap = LocationSnapshot(
            latitude = 29.913541,
            longitude = 121.626173,
            altitude = 18.4,
            enableJitter = false,
        )
        val fixedTs = 1734172800000L
        val gga = RealismEngine.rewriteNmea(
            "\$GNGGA,000000.00,0000.0000,N,00000.0000,E,1,05,2.5,10.0,M,0.0,M,,*00",
            snap,
            fixedTs,
            strongGps = true,
        )
        val ggaSatellites = gga.substringBefore('*').split(",")[7].toIntOrNull() ?: 0
        assertEquals(RealismEngine.currentSatelliteCount(strongGps = true), ggaSatellites)
        val gsv = RealismEngine.rewriteNmea(
            "\$GPGSV,2,1,00*00",
            snap,
            fixedTs,
            strongGps = true,
        )
        assertTrue(gsv.contains("GPGSV"))
    }

    @Test
    fun strongGpsSignalEnhancesAccuracySatellitesNmeaAndConfigPropagation() {
        val rawNetwork = LocationSnapshot(
            latitude = 29.913541,
            longitude = 121.626173,
            altitude = 20.0,
            accuracy = 48.0f,
            provider = "network",
            enableJitter = false,
        )
        assertEquals(2.8f, RealismEngine.effectiveAccuracy(rawNetwork, "network", strongGps = true), 0.01f)
        assertTrue(RealismEngine.currentSatelliteCount(strongGps = true) in 18..21)

        val fixedTs = 1734172800000L
        val strongGga = RealismEngine.rewriteNmea(
            "\$GNGGA,000000.00,0000.0000,N,00000.0000,E,1,05,2.5,10.0,M,0.0,M,,*00",
            rawNetwork,
            fixedTs,
            strongGps = true,
        )
        val strongGgaFields = strongGga.substringBefore('*').split(",")
        assertTrue(strongGgaFields[8].toFloat() in 0.4f..2.0f)

        val strongGsa = RealismEngine.rewriteNmea(
            "\$GNGSA,A,1,,,,,,,,,,,,,99.9,99.9,99.9*00",
            rawNetwork,
            fixedTs,
            strongGps = true,
        )
        assertTrue(strongGsa.startsWith("\$GNGSA,A,3,"))
        val gsaBody = strongGsa.substringAfter('$').substringBefore('*')
        val gsaCs = strongGsa.substringAfter('*').trim()
        assertEquals(RealismEngine.computeNmeaChecksum(gsaBody), gsaCs)

        val syntheticList = RealismEngine.buildSyntheticNmeaSentences(rawNetwork, fixedTs, strongGps = true)
        assertTrue(syntheticList.size >= 5)
        assertTrue(syntheticList.any { it.startsWith("\$GPGGA,") } && syntheticList.any { it.startsWith("\$GPRMC,") })
        assertTrue(syntheticList.any { it.startsWith("\$GNGGA,") } && syntheticList.any { it.startsWith("\$GNRMC,") })
        assertTrue(syntheticList.any { "GSA" in it } && syntheticList.any { "GSV" in it })
        val fixPair = RealismEngine.buildSyntheticFixNmeaPair(rawNetwork, fixedTs, strongGps = true)
        assertEquals(2, fixPair.size)
        assertTrue(fixPair[0].startsWith("\$GPGGA,") && fixPair[1].startsWith("\$GPRMC,"))
        for (line in fixPair) {
            val body = line.substringAfter('$').substringBefore('*')
            val cs = line.substringAfter('*').trim()
            assertEquals(RealismEngine.computeNmeaChecksum(body), cs)
        }

        val legacyParsed = EnvJson.gson.fromJson("{\"masterEnabled\":true}", SpoofConfigState::class.java)
        assertFalse(legacyParsed.strongGpsSignalEnabled)

        val cfgState = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            strongGpsSignalEnabled = true,
            activeProfileId = "p1",
            profiles = listOf(EnvProfile(id = "p1")),
        )
        assertTrue(cfgState.resolveForPackage("com.example.target")!!.strongGpsSignal)
    }

    @Test
    fun trajectoryQualityOpt_preventsDuplicateCoordsEnsuresAccuracyBelow10AndNonZeroKinematics() {
        val staticZeroSnap = LocationSnapshot(
            latitude = 30.321001,
            longitude = 120.155002,
            altitude = 0.0,
            accuracy = 42.0f,
            bearing = 0f,
            speed = 0f,
            provider = "network",
            enableJitter = false,
        )

        val points = mutableListOf<Pair<Double, Double>>()
        repeat(6) {
            val coords = RealismEngine.sampleCoords(staticZeroSnap, provider = "gps", qualityOpt = true)
            assertTrue("Expected accuracy < 10f under qualityOpt, got ${coords.accuracy}", coords.accuracy < 10.0f)
            assertTrue("Expected non-zero altitude under qualityOpt", abs(coords.alt) >= 1.0)
            points += coords.lat to coords.lng
        }
        for (i in 1 until points.size) {
            val same = abs(points[i].first - points[i - 1].first) < 1e-9 &&
                abs(points[i].second - points[i - 1].second) < 1e-9
            assertFalse("Rapid consecutive points #$i and #${i - 1} must not match", same)
        }

        assertTrue(RealismEngine.currentSatelliteCount(strongGps = false, qualityOpt = true) >= 15)
        assertEquals(3.6f, RealismEngine.effectiveAccuracy(staticZeroSnap, "gps", strongGps = false, qualityOpt = true), 0.01f)

        val zeroMotion = com.envspoofer.app.xposed.RouteNavigator.evaluate(staticZeroSnap)
        assertTrue(RealismEngine.effectiveSpeed(zeroMotion, qualityOpt = true) > 0f)
        assertTrue(RealismEngine.effectiveAltitude(0.0, qualityOpt = true) >= 1.0)
        assertTrue(RealismEngine.effectiveBearing(0f, qualityOpt = true) > 0f)

        val legacyParsed = EnvJson.gson.fromJson("{\"masterEnabled\":true}", SpoofConfigState::class.java)
        assertFalse(legacyParsed.trajectoryQualityOptEnabled)

        val state = SpoofConfigState(
            masterEnabled = true,
            applyToAllScopedApps = true,
            trajectoryQualityOptEnabled = true,
            activeProfileId = "p1",
            profiles = listOf(EnvProfile(id = "p1")),
        )
        assertTrue(state.resolveForPackage("com.example.target")!!.trajectoryQualityOpt)
    }
}
