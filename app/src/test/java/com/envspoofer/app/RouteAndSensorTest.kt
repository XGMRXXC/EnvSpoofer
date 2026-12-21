package com.envspoofer.app

import com.envspoofer.app.map.CoordTransform
import com.envspoofer.app.map.MapProjection
import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.root.RootSensorDaemon
import com.envspoofer.app.xposed.RealSportPlanner
import com.envspoofer.app.xposed.RouteNavigator
import com.envspoofer.app.xposed.RoutePointSanitizer
import com.envspoofer.app.xposed.RouteTerrain
import com.envspoofer.app.xposed.SensorOrientationMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2

class RouteAndSensorTest {

    @Test
    fun coordRoundTripsRemainAccurate() {
        val lat = 29.913541
        val lng = 121.626173

        val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(lat, lng)
        val (wLat1, wLng1) = CoordTransform.gcj02ToWgs84(gcjLat, gcjLng)
        assertEquals(lat, wLat1, 1e-5)
        assertEquals(lng, wLng1, 1e-5)

        val (bdLat, bdLng) = CoordTransform.wgs84ToBd09(lat, lng)
        val (wLat2, wLng2) = CoordTransform.bd09ToWgs84(bdLat, bdLng)
        assertEquals(lat, wLat2, 1e-4)
        assertEquals(lng, wLng2, 1e-4)
    }

    @Test
    fun mapProjectionRoundTripsAccuratelyForAmapAndBaidu() {
        val cLat = 39.9042
        val cLng = 116.4074
        val tLat = 39.9062
        val tLng = 116.4114

        for (isBaidu in listOf(false, true)) {
            val (nx, ny) = MapProjection.latLngToNormalizedCanvas(
                lat = tLat,
                lng = tLng,
                centerLat = cLat,
                centerLng = cLng,
                zoom = 15,
                logicalWidth = 640,
                logicalHeight = 420,
                isBaidu = isBaidu,
            )
            assertTrue(nx in 0f..1f && ny in 0f..1f)
            val (rLat, rLng) = MapProjection.normalizedCanvasToLatLng(
                nx = nx,
                ny = ny,
                centerLat = cLat,
                centerLng = cLng,
                zoom = 15,
                logicalWidth = 640,
                logicalHeight = 420,
                isBaidu = isBaidu,
            )
            assertEquals(tLat, rLat, 1e-4)
            assertEquals(tLng, rLng, 1e-4)
        }
    }

    @Test
    fun routeNavigatorComputesForwardInterpolationLoopAndBearings() {
        val nBearing = RouteNavigator.computeBearingDeg(30.0, 120.0, 30.01, 120.0)
        assertEquals(0f, nBearing, 0.5f)
        val eBearing = RouteNavigator.computeBearingDeg(30.0, 120.0, 30.0, 120.01)
        assertEquals(90f, eBearing, 0.5f)
        val sBearing = RouteNavigator.computeBearingDeg(30.01, 120.0, 30.0, 120.0)
        assertEquals(180f, sBearing, 0.5f)
        val wBearing = RouteNavigator.computeBearingDeg(30.0, 120.01, 30.0, 120.0)
        assertEquals(270f, wBearing, 0.5f)

        val p0 = RoutePoint(30.0, 120.0, 10.0)
        val p1 = RoutePoint(30.001, 120.0, 20.0)
        val dist = RouteNavigator.haversineMeters(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
        val speed = (dist / 10.0).toFloat() // 10s one-way
        val startMs = 1_000_000L

        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(p0, p1),
            routeSpeedMps = speed,
            routeLoop = true,
            routeStartTimeMs = startMs,
        )

        val midFwd = RouteNavigator.evaluate(snap, startMs + 5_000L)
        assertEquals(30.0005, midFwd.latitude, 1e-5)
        assertEquals(0f, midFwd.bearingDeg, 1.0f)
        assertTrue(midFwd.isMoving)

        val midRev = RouteNavigator.evaluate(snap, startMs + 15_000L)
        assertEquals(30.0005, midRev.latitude, 1e-5)
        assertEquals(180f, midRev.bearingDeg, 1.0f)

        val nonLoop = snap.copy(routeLoop = false)
        val stopped = RouteNavigator.evaluate(nonLoop, startMs + 25_000L)
        assertEquals(p1.latitude, stopped.latitude, 1e-6)
        assertFalse(stopped.isMoving)
        assertEquals(0f, stopped.speedMps, 0.0f)
    }

    @Test
    fun routeNavigatorUsesClosedEndToStartLoop() {
        val p0 = RoutePoint(30.0, 120.0, 10.0)
        val p1 = RoutePoint(30.001, 120.0, 10.0)
        val p2 = RoutePoint(30.001, 120.001, 10.0)
        val pts = listOf(p0, p1, p2)

        val d01 = RouteNavigator.haversineMeters(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
        val d12 = RouteNavigator.haversineMeters(p1.latitude, p1.longitude, p2.latitude, p2.longitude)
        val d20 = RouteNavigator.haversineMeters(p2.latitude, p2.longitude, p0.latitude, p0.longitude)

        val openTotal = RouteNavigator.totalDistanceMeters(pts, loopClosed = false)
        val closedTotal = RouteNavigator.totalDistanceMeters(pts, loopClosed = true)
        assertEquals(d01 + d12, openTotal, 0.1)
        assertEquals(d01 + d12 + d20, closedTotal, 0.1)
        assertTrue(closedTotal > openTotal)

        val speed = 10.0f
        val startMs = 2_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = pts,
            routeSpeedMps = speed,
            routeLoop = true,
            routeStartTimeMs = startMs,
        )

        // Midpoint of closing segment P2 -> P0 (direct line back to start, not ping-pong via P1)
        val closingMidMs = startMs + (((d01 + d12 + d20 * 0.5) / speed) * 1000.0).toLong()
        val closingState = RouteNavigator.evaluate(snap, closingMidMs)
        assertEquals(30.0005, closingState.latitude, 1e-5)
        assertEquals(120.0005, closingState.longitude, 1e-5)
        val expectedClosingBearing = RouteNavigator.computeBearingDeg(p2.latitude, p2.longitude, p0.latitude, p0.longitude)
        assertEquals(expectedClosingBearing, closingState.bearingDeg, 1.0f)
        assertTrue(closingState.isMoving)

        // Wrap around full loop back onto P0 -> P1
        val wrapMs = startMs + (((closedTotal + d01 * 0.5) / speed) * 1000.0).toLong()
        val wrappedState = RouteNavigator.evaluate(snap, wrapMs)
        assertEquals(30.0005, wrappedState.latitude, 1e-5)
        assertEquals(120.0, wrappedState.longitude, 1e-5)
        assertEquals(0f, wrappedState.bearingDeg, 1.0f)

        // Non-loop stops at P2
        val stopped = RouteNavigator.evaluate(snap.copy(routeLoop = false), closingMidMs)
        assertEquals(p2.latitude, stopped.latitude, 1e-6)
        assertEquals(p2.longitude, stopped.longitude, 1e-6)
        assertFalse(stopped.isMoving)
    }

    @Test
    fun sensorOrientationMathMatchesAndroidAzimuthConvention() {
        for (heading in listOf(0f, 45f, 90f, 135f, 180f, 270f)) {
            val rv = FloatArray(5)
            SensorOrientationMath.fillRotationVector(heading, rv)
            val qx = rv[0]
            val qy = rv[1]
            val qz = rv[2]
            val qw = rv[3]
            val r1 = 2.0 * (qx * qy - qz * qw)
            val r4 = 1.0 - 2.0 * (qx * qx + qz * qz)
            val azimuthDeg = ((Math.toDegrees(atan2(r1, r4)) + 360.0) % 360.0)
            val diff = abs(((azimuthDeg - heading + 540.0) % 360.0) - 180.0)
            assertTrue("heading=$heading got=$azimuthDeg", diff < 0.2)

            val mag = FloatArray(3)
            SensorOrientationMath.fillMagneticField(heading, 0.0, mag)
            // Compute East = B x g_norm and North = g_norm x East (flat phone: g_norm = (0,0,1))
            val norm = kotlin.math.sqrt((mag[0] * mag[0] + mag[1] * mag[1]).toDouble())
            val eastX = mag[1] / norm
            val northX = -mag[0] / norm
            val magAzimuth = ((Math.toDegrees(atan2(-northX, eastX)) + 360.0) % 360.0)
            // Note R[1]=eastY? E = (mag[1], -mag[0], 0), N = g x E = (mag[0], mag[1], 0)? Wait: g=(0,0,1), E=(By,-Bx,0) => N=g x E=(Bx, By, 0); Wait R[1]=Ey=-Bx/norm, R[4]=Ny=By/norm
            val r1Mag = -mag[0] / norm
            val r4Mag = mag[1] / norm
            val computedAzimuth = ((Math.toDegrees(atan2(r1Mag, r4Mag)) + 360.0) % 360.0)
            val magDiff = abs(((computedAzimuth - heading + 540.0) % 360.0) - 180.0)
            assertTrue("mag heading=$heading got=$computedAzimuth", magDiff < 1.0)
        }

        val gyro = FloatArray(3)
        SensorOrientationMath.fillGyroscope(currHeadingDeg = 90f, prevHeadingDeg = 0f, dtSec = 1.0f, timeSec = 0.0, out = gyro)
        assertTrue(gyro[2] < -1.0f) // Clockwise turn (+90 deg) gives negative z rotation in Android sensor frame
    }

    @Test
    fun viewportPanPinchAndTileContinuityAreAccurate() {
        val cLat = 39.9042
        val cLng = 116.4074
        val w = 640f
        val h = 420f

        // 1. Dragging finger right (+120px) and down (+80px) reveals map to the west and north
        val panned = MapProjection.commitViewport(
            centerLat = cLat,
            centerLng = cLng,
            zoom = 15,
            panX = 120f,
            panY = 80f,
            scale = 1f,
            widthPx = w,
            heightPx = h,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
        )
        assertEquals(15, panned.zoom)
        assertTrue(panned.centerLat > cLat)
        assertTrue(panned.centerLng < cLng)

        // Tile continuity right after commit: old tile must stay offset by (+120, +80)
        val overlay = MapProjection.computeTileOverlayTransform(
            tileCenterLat = cLat,
            tileCenterLng = cLng,
            tileZoom = 15,
            viewCenterLat = panned.centerLat,
            viewCenterLng = panned.centerLng,
            viewZoom = panned.zoom,
            gesturePanX = 0f,
            gesturePanY = 0f,
            gestureScale = 1f,
            widthPx = w,
            heightPx = h,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
        )
        assertEquals(120f, overlay.panX, 0.5f)
        assertEquals(80f, overlay.panY, 0.5f)
        assertEquals(1f, overlay.scale, 1e-4f)

        // 2. Pinch 2.0x centered around an off-center focal point keeps that geographic point anchored
        val focalX = w * 0.7f
        val focalY = h * 0.3f
        val (anchorLat, anchorLng) = MapProjection.normalizedCanvasToLatLng(
            nx = focalX / w,
            ny = focalY / h,
            centerLat = cLat,
            centerLng = cLng,
            zoom = 15,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
        )
        val tf2x = MapProjection.applyPinchTransform(
            panX = 0f,
            panY = 0f,
            scale = 1f,
            zoomChange = 2.0f,
            panChangeX = 0f,
            panChangeY = 0f,
            centroidX = focalX,
            centroidY = focalY,
            centerX = w / 2f,
            centerY = h / 2f,
            minScale = 0.25f,
            maxScale = 4.0f,
        )
        val zoomedIn = MapProjection.commitViewport(
            centerLat = cLat,
            centerLng = cLng,
            zoom = 15,
            panX = tf2x.panX,
            panY = tf2x.panY,
            scale = tf2x.scale,
            widthPx = w,
            heightPx = h,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
        )
        assertEquals(16, zoomedIn.zoom)
        val (afterLat, afterLng) = MapProjection.normalizedCanvasToLatLng(
            nx = focalX / w,
            ny = focalY / h,
            centerLat = zoomedIn.centerLat,
            centerLng = zoomedIn.centerLng,
            zoom = zoomedIn.zoom,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
        )
        assertEquals(anchorLat, afterLat, 1e-5)
        assertEquals(anchorLng, afterLng, 1e-5)

        // Pinch 0.5x & zoom clamping 5..18
        val zoomedOut = MapProjection.commitViewport(
            centerLat = cLat,
            centerLng = cLng,
            zoom = 5,
            panX = 0f,
            panY = 0f,
            scale = 0.5f,
            widthPx = w,
            heightPx = h,
            logicalWidth = 640,
            logicalHeight = 420,
            isBaidu = false,
            minZoom = 5,
            maxZoom = 18,
        )
        assertEquals(5, zoomedOut.zoom)
    }

    @Test
    fun rootSensorDaemonActivationMatchesSystemModeAndRoute() {
        val routeProfile = EnvProfile(
            id = "p1",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(RoutePoint(30.0, 120.0), RoutePoint(30.001, 120.0)),
            ),
        )
        val state = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            disableRouteSensorSim = false,
            activeProfileId = "p1",
            profiles = listOf(routeProfile),
        )
        assertTrue(RootSensorDaemon.shouldInjectFromState(state))
        assertFalse(RootSensorDaemon.shouldInjectFromState(state.copy(singleAppMode = true)))
        assertFalse(RootSensorDaemon.shouldInjectFromState(state.copy(masterEnabled = false)))
        assertFalse(RootSensorDaemon.shouldInjectFromState(state.copy(disableRouteSensorSim = true)))
        assertFalse(
            RootSensorDaemon.shouldInjectFromState(
                state.copy(
                    profiles = listOf(
                        routeProfile.copy(location = LocationSnapshot(isRoute = false)),
                    ),
                ),
            ),
        )
    }

    @Test
    fun humanizedHeadingFloatsNaturallyWhenEnabledAndLocksWhenDisabled() {
        val base = 90f
        for (t in listOf(0.0, 2.5, 6.0, 11.5, 17.0)) {
            assertEquals(
                base,
                SensorOrientationMath.humanizedHeadingDeg(
                    baseHeadingDeg = base,
                    timeSec = t,
                    speedMps = 1.6f,
                    isMoving = true,
                    enabled = false,
                ),
                1e-4f,
            )
        }

        val samples = (0..40).map { i ->
            SensorOrientationMath.humanizedHeadingDeg(
                baseHeadingDeg = base,
                timeSec = i * 0.5,
                speedMps = 1.6f,
                isMoving = true,
                enabled = true,
            )
        }
        val minVal = samples.minOrNull()!!
        val maxVal = samples.maxOrNull()!!
        assertTrue("Expected natural drift spread >= 4 deg, got ${maxVal - minVal}", maxVal - minVal >= 4.0f)
        assertTrue(samples.all { abs(SensorOrientationMath.shortestAngleDiffDeg(base, it)) <= 14.5f })

        val legacyParsed = EnvJson.gson.fromJson("{\"masterEnabled\":true}", SpoofConfigState::class.java)
        assertTrue(legacyParsed.isHumanizeEnabled)
    }

    @Test
    fun runningCadenceProducesExpectedStepPeaksAndGyroSwing() {
        fun countZPeaks(spm: Int, seconds: Double = 5.0): Pair<Int, FloatArray> {
            val dt = 0.02 // 50Hz
            val steps = (seconds / dt).toInt()
            val zSamples = FloatArray(steps)
            val xSamples = FloatArray(steps)
            val ySamples = FloatArray(steps)
            val buf = FloatArray(3)
            for (i in 0 until steps) {
                SensorOrientationMath.fillRunningAccelerometer(spm, i * dt, humanize = false, out = buf)
                xSamples[i] = buf[0]
                ySamples[i] = buf[1]
                zSamples[i] = buf[2]
            }
            var peaks = 0
            for (i in 1 until steps - 1) {
                if (zSamples[i] > 10.5f && zSamples[i] > zSamples[i - 1] && zSamples[i] >= zSamples[i + 1]) {
                    peaks++
                }
            }
            val zRange = zSamples.maxOrNull()!! - zSamples.minOrNull()!!
            val xRange = xSamples.maxOrNull()!! - xSamples.minOrNull()!!
            val yRange = ySamples.maxOrNull()!! - ySamples.minOrNull()!!
            assertTrue("Expected Z peak > 11.5, got ${zSamples.maxOrNull()}", zSamples.maxOrNull()!! > 11.5f)
            assertTrue("Expected Z trough < 8.0, got ${zSamples.minOrNull()}", zSamples.minOrNull()!! < 8.0f)
            assertTrue("Expected Z range > 4.0, got $zRange", zRange > 4.0f)
            assertTrue("Expected X range > 1.5, got $xRange", xRange > 1.5f)
            assertTrue("Expected Y range > 2.5, got $yRange", yRange > 2.5f)
            return peaks to zSamples
        }

        val (peaks120, _) = countZPeaks(120)
        assertTrue("Expected ~10 peaks in 5s at 120 spm, got $peaks120", peaks120 in 9..11)

        val (peaks180, _) = countZPeaks(180)
        assertTrue("Expected ~15 peaks in 5s at 180 spm, got $peaks180", peaks180 in 14..16)

        val gyro = FloatArray(3)
        var maxAbsGyroX = 0f
        for (i in 0 until 100) {
            SensorOrientationMath.fillRunningGyroscope(
                currHeadingDeg = 90f,
                prevHeadingDeg = 90f,
                dtSec = 0.02f,
                cadenceSpm = 170,
                timeSec = i * 0.02,
                humanize = true,
                out = gyro,
            )
            maxAbsGyroX = maxOf(maxAbsGyroX, abs(gyro[0]))
        }
        assertTrue("Expected clear running gyro arm swing > 0.4 rad/s, got $maxAbsGyroX", maxAbsGyroX > 0.4f)

        val nonRouteState = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            runSimEnabled = true,
            activeProfileId = "p1",
            profiles = listOf(EnvProfile(id = "p1", location = LocationSnapshot(isRoute = false))),
        )
        assertTrue(RootSensorDaemon.shouldInjectFromState(nonRouteState))
    }

    @Test
    fun rootSensorDaemonSupportsPerAppProfilesWithoutGlobalActiveProfile() {
        val route1 = EnvProfile(
            id = "p1",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(RoutePoint(30.0, 120.0), RoutePoint(30.001, 120.0)),
            ),
        )
        val route2 = EnvProfile(
            id = "p2",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(RoutePoint(31.0, 121.0), RoutePoint(31.0, 121.001)),
            ),
        )
        val staticProfile = EnvProfile(
            id = "p_static",
            location = LocationSnapshot(isRoute = false),
        )

        // Only per-app rules active, no global activeProfileId & applyToAllScopedApps = false
        val perAppOnly = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            applyToAllScopedApps = false,
            activeProfileId = null,
            profiles = listOf(route1, route2, staticProfile),
            appRules = mapOf(
                "com.app.a" to AppSpoofRule(packageName = "com.app.a", enabled = true, profileId = "p1"),
                "com.app.b" to AppSpoofRule(packageName = "com.app.b", enabled = true, profileId = "p2"),
                "com.app.static" to AppSpoofRule(packageName = "com.app.static", enabled = true, profileId = "p_static"),
                "com.app.off" to AppSpoofRule(packageName = "com.app.off", enabled = false, profileId = "p1"),
            ),
        )
        assertTrue(RootSensorDaemon.shouldInjectFromState(perAppOnly))
        val plan = RootSensorDaemon.buildSensorTargetPlan(perAppOnly)!!
        assertEquals(null, plan.defaultProfileId)
        assertEquals(mapOf("com.app.a" to "p1", "com.app.b" to "p2"), plan.packageProfileIds)
        assertTrue("com.app.off" in plan.denyPackages)
        assertFalse("com.app.static" in plan.packageProfileIds)

        // Mixed global route + static app override => static app must be denied from global sensor motion
        val mixedGlobal = perAppOnly.copy(
            applyToAllScopedApps = true,
            activeProfileId = "p1",
        )
        val mixedPlan = RootSensorDaemon.buildSensorTargetPlan(mixedGlobal)!!
        assertEquals("p1", mixedPlan.defaultProfileId)
        assertTrue("com.app.static" in mixedPlan.denyPackages)

        // Strict isolation with missing profile populates strictFallback sets
        val strictMissing = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            applyToAllScopedApps = true,
            strictIsolationEnabled = true,
            activeProfileId = null,
            profiles = emptyList(),
            appRules = mapOf(
                "com.app.missing" to AppSpoofRule(packageName = "com.app.missing", enabled = true, profileId = "gone"),
            ),
        )
        val strictPlan = RootSensorDaemon.buildSensorTargetPlan(strictMissing)!!
        assertTrue(strictPlan.strictFallbackAll)
        assertTrue("com.app.missing" in strictPlan.strictFallbackPackages)
    }

    @Test
    fun multiPresetPerAppRunCadenceAndSensorFlagsWorkSimultaneously() {
        val routeRun155 = EnvProfile(
            id = "p_jog",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(RoutePoint(30.0, 120.0), RoutePoint(30.001, 120.0)),
                disableRouteSensorSim = false,
                runSimEnabled = true,
                runCadenceSpm = 155,
            ),
        )
        val staticRun185 = EnvProfile(
            id = "p_sprint",
            location = LocationSnapshot(
                isRoute = false,
                runSimEnabled = true,
                runCadenceSpm = 185,
            ),
        )
        val routeNoSensor = EnvProfile(
            id = "p_nosensor",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(RoutePoint(31.0, 121.0), RoutePoint(31.001, 121.0)),
                disableRouteSensorSim = true,
                runSimEnabled = false,
            ),
        )

        val state = SpoofConfigState(
            masterEnabled = true,
            singleAppMode = false,
            applyToAllScopedApps = false,
            activeProfileId = null,
            profiles = listOf(routeRun155, staticRun185, routeNoSensor),
            appRules = mapOf(
                "com.app.jog" to AppSpoofRule(packageName = "com.app.jog", enabled = true, profileId = "p_jog"),
                "com.app.sprint" to AppSpoofRule(packageName = "com.app.sprint", enabled = true, profileId = "p_sprint"),
                "com.app.nosensor" to AppSpoofRule(packageName = "com.app.nosensor", enabled = true, profileId = "p_nosensor"),
            ),
        )

        val plan = RootSensorDaemon.buildSensorTargetPlan(state)!!
        assertEquals(mapOf("com.app.jog" to "p_jog", "com.app.sprint" to "p_sprint"), plan.packageProfileIds)
        assertFalse("com.app.nosensor" in plan.packageProfileIds)

        assertTrue(RootSensorDaemon.effectiveRunSimEnabled(state, routeRun155))
        assertEquals(155, RootSensorDaemon.effectiveRunCadenceSpm(state, routeRun155))
        assertTrue(RootSensorDaemon.effectiveRunSimEnabled(state, staticRun185))
        assertEquals(185, RootSensorDaemon.effectiveRunCadenceSpm(state, staticRun185))
        assertFalse(RootSensorDaemon.effectiveRunSimEnabled(state, routeNoSensor))
        assertFalse(RootSensorDaemon.effectiveRouteSensorSim(state, routeNoSensor))

        val cfgJog = state.resolveForPackage("com.app.jog")!!
        assertTrue(cfgJog.runSimEnabled)
        assertEquals(155, cfgJog.runCadenceSpm)
        val cfgSprint = state.resolveForPackage("com.app.sprint")!!
        assertTrue(cfgSprint.runSimEnabled)
        assertEquals(185, cfgSprint.runCadenceSpm)
        val cfgNoSensor = state.resolveForPackage("com.app.nosensor")!!
        assertFalse(cfgNoSensor.runSimEnabled)
        assertFalse(cfgNoSensor.routeSensorSimEnabled)
    }

    @Test
    fun humanizeAddsSpeedVariationAndLateralRouteOffset() {
        val p0 = RoutePoint(30.0, 120.0, 10.0)
        val p1 = RoutePoint(30.002, 120.0, 10.0)
        val startMs = 2_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(p0, p1),
            routeSpeedMps = 2.0f,
            routeLoop = false,
            routeStartTimeMs = startMs,
        )

        val base = RouteNavigator.evaluate(snap, startMs + 10_000L, humanize = false)
        val humanized = listOf(2_000L, 10_000L, 12_500L, 20_000L).map {
            RouteNavigator.evaluate(snap, startMs + it, humanize = true)
        }

        assertEquals(2.0f, base.speedMps, 1e-6f)
        assertTrue(humanized.any { abs(it.speedMps - 2.0f) > 0.005f })
        assertTrue(humanized.zipWithNext().any { (a, b) -> abs(a.speedMps - b.speedMps) > 1e-4f })
        // A northbound route should receive a perpendicular (longitude) offset when humanized.
        assertTrue(humanized.any { abs(it.longitude - 120.0) > 1e-6 })
    }

    @Test
    fun realSportPlanKeepsAverageAndFinishesAtTargetDistance() {
        val startMs = 3_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 3.0f,
            realSportPresetIds = listOf("negative_2_1"),
            routeLoop = true,
            routeStartTimeMs = startMs,
        )
        val plan = RealSportPlanner.build(snap, humanize = false)!!
        assertEquals(3000.0, plan.totalDistanceMeters, 0.01)
        assertEquals(1200.0, plan.totalTimeSec, 0.01)

        val early = plan.progressAt(60.0)
        val late = plan.progressAt(1100.0)
        assertTrue(early.speedMps < 2.5)
        assertTrue(late.speedMps > 2.5)

        val finished = plan.progressAt(1200.0)
        assertTrue(finished.finished)
        assertEquals(3000.0, finished.distanceMeters, 0.01)
        assertEquals(0.0, finished.speedMps, 0.001)
    }

    @Test
    fun routeTerrainSlowdownsUphillAndSharpTurn() {
        val flat = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 3.0f,
            realSportPresetIds = listOf("even"),
            routeLoop = true,
            routeStartTimeMs = 7_000_000L,
        )
        val hilly = flat.copy(
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 100.0),
            ),
        )
        val flatPlan = RealSportPlanner.build(flat, humanize = false)!!
        val hillyPlan = RealSportPlanner.build(hilly, humanize = false)!!
        assertTrue(hillyPlan.progressAt(60.0).speedMps < flatPlan.progressAt(60.0).speedMps)

        val turnProfile = RouteTerrain.build(
            listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.001, 120.0, 0.0),
                RoutePoint(30.001, 120.001, 0.0),
            ),
            loop = false,
            smooth = false,
        )
        assertTrue(turnProfile.segments.any { it.factor < 0.95 })
    }

    @Test
    fun realSportPlanSmoothlyTransitionsAtSegmentBoundary() {
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 3.0f,
            realSportPresetIds = listOf("negative_2_1"),
            routeLoop = true,
            routeStartTimeMs = 6_000_000L,
        )
        val plan = RealSportPlanner.build(snap, humanize = false)!!
        val speeds = (0..30).map { i -> plan.progressAt(860.0 + i).speedMps }
        val maxDelta = speeds.zipWithNext().maxOf { (a, b) -> abs(a - b) }
        assertTrue(maxDelta < 0.2)
    }

    @Test
    fun realSportRouteStopsWhenTargetDistanceIsReached() {
        val startMs = 5_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 0.1f,
            realSportPresetIds = listOf("even"),
            routeLoop = false,
            routeStartTimeMs = startMs,
        )
        val running = RouteNavigator.evaluate(snap, startMs + 10_000L, humanize = false)
        val stopped = RouteNavigator.evaluate(snap, startMs + 60_000L, humanize = false)
        assertTrue(running.isMoving)
        assertFalse(stopped.isMoving)
        assertEquals(0f, stopped.speedMps, 0.001f)
    }

    @Test
    fun speedRangeStaysInsideConfiguredBounds() {
        val startMs = 4_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            routeSpeedMinMps = 2.0f,
            routeSpeedMaxMps = 3.0f,
            routeLoop = true,
            routeStartTimeMs = startMs,
        )
        val speeds = listOf(5_000L, 20_000L, 60_000L, 120_000L).map { offset ->
            RouteNavigator.evaluate(snap, startMs + offset, humanize = false).speedMps
        }
        assertTrue(speeds.all { it in 1.95f..3.05f })
        assertTrue(speeds.any { abs(it - 2.5f) > 0.05f })
    }

    @Test
    fun cadenceRangeChangesRunningWaveformWithoutHumanize() {
        val plain = FloatArray(3)
        val ranged = FloatArray(3)
        SensorOrientationMath.fillRunningAccelerometer(160, 12.345, false, plain)
        SensorOrientationMath.fillRunningAccelerometer(
            cadenceSpm = 160,
            timeSec = 12.345,
            humanize = false,
            out = ranged,
            cadenceRangeSpm = 20,
        )
        assertTrue(abs(plain[1] - ranged[1]) > 1e-6f || abs(plain[2] - ranged[2]) > 1e-6f)
    }

    @Test
    fun humanizeChangesCadenceWaveform() {
        val plain = FloatArray(3)
        val human = FloatArray(3)
        SensorOrientationMath.fillAccelerometer(2.5f, true, 12.345, plain, humanize = false)
        SensorOrientationMath.fillAccelerometer(2.5f, true, 12.345, human, humanize = true)
        assertTrue(abs(plain[1] - human[1]) > 1e-6f || abs(plain[2] - human[2]) > 1e-6f)

        val runPlain = FloatArray(3)
        val runHuman = FloatArray(3)
        SensorOrientationMath.fillRunningAccelerometer(160, 12.345, false, runPlain)
        SensorOrientationMath.fillRunningAccelerometer(160, 12.345, true, runHuman)
        assertTrue(abs(runPlain[1] - runHuman[1]) > 1e-6f || abs(runPlain[2] - runHuman[2]) > 1e-6f)
    }

    @Test
    fun realSportPlanMovesAlongRouteBeforeTarget() {
        val startMs = 8_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 3.0f,
            realSportPresetIds = listOf("even"),
            routeLoop = true,
            routeStartTimeMs = startMs,
        )
        val plan = RealSportPlanner.build(snap, humanize = false)!!
        assertTrue(plan.progressAt(60.0).distanceMeters > plan.progressAt(10.0).distanceMeters)
        val early = RouteNavigator.evaluate(snap, startMs + 10_000L, humanize = true)
        val later = RouteNavigator.evaluate(snap, startMs + 60_000L, humanize = true)
        assertTrue(
            RouteNavigator.haversineMeters(
                early.latitude,
                early.longitude,
                later.latitude,
                later.longitude,
            ) > 1.0,
        )
    }

    @Test
    fun finishedRealSportRouteDoesNotWobbleLaterally() {
        val startMs = 9_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(
                RoutePoint(30.0, 120.0, 0.0),
                RoutePoint(30.02, 120.0, 0.0),
            ),
            routeSpeedMps = 2.5f,
            realSportEnabled = true,
            realSportDistanceKm = 0.1f,
            realSportPresetIds = listOf("even"),
            routeLoop = true,
            routeStartTimeMs = startMs,
        )
        val a = RouteNavigator.evaluate(snap, startMs + 60_000L, humanize = true)
        val b = RouteNavigator.evaluate(snap, startMs + 61_000L, humanize = true)
        assertFalse(a.isMoving)
        assertFalse(b.isMoving)
        assertEquals(a.latitude, b.latitude, 1e-9)
        assertEquals(a.longitude, b.longitude, 1e-9)
    }

    @Test
    fun routeNavigatorRetracesForwardAndBack() {
        val p0 = RoutePoint(30.0, 120.0, 0.0)
        val p1 = RoutePoint(30.001, 120.0, 0.0)
        val distance = RouteNavigator.haversineMeters(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
        val speed = 2.0f
        val startMs = 4_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(p0, p1),
            routeSpeedMps = speed,
            routeLoop = true,
            routeLoopMode = RouteLoopMode.RETRACE,
            routeStartTimeMs = startMs,
        )
        val halfReturnMs = startMs + ((distance * 1.5 / speed) * 1000.0).toLong()
        val state = RouteNavigator.evaluate(snap, halfReturnMs, humanize = false)
        assertTrue(state.isMoving)
        assertEquals(distance * 2.0, state.totalDistanceMeters, 0.5)
        assertEquals(30.0005, state.latitude, 1e-4)
    }

    @Test
    fun routePointSanitizerKeepsNearbyDistinctPoints() {
        val points = listOf(
            RoutePoint(30.0, 120.0, 0.0),
            RoutePoint(30.000001, 120.0, 0.0),
            RoutePoint(30.000001, 120.0, 0.0),
        )
        val sanitized = RoutePointSanitizer.sanitize(points)
        assertEquals(2, sanitized.size)
    }

    @Test
    fun routeNavigatorAcceptsTwoVeryCloseSamplePoints() {
        val p0 = RoutePoint(30.0, 120.0, 10.0)
        val p1 = RoutePoint(30.000001, 120.0, 10.0)
        val startMs = 3_000_000L
        val snap = LocationSnapshot(
            isRoute = true,
            routePoints = listOf(p0, p1),
            routeSpeedMps = 1.5f,
            routeLoop = true,
            routeStartTimeMs = startMs,
        )
        val state = RouteNavigator.evaluate(snap, startMs + 500L, humanize = false)
        assertTrue(state.isMoving)
        assertTrue("Expected close points to remain a valid route", state.totalDistanceMeters > 0.1)
    }
}
