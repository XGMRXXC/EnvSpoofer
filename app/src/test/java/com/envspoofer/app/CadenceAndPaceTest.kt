package com.envspoofer.app

import com.envspoofer.app.model.CadenceAutoTuner
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RealSportPresets
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.ui.util.PaceFormat
import com.envspoofer.app.xposed.CadencePlans
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CadenceAndPaceTest {

    private fun realSportSnapshot(
        presetIds: List<String>,
        averageSpeed: Float = 2.5f,
    ): LocationSnapshot = LocationSnapshot(
        isRoute = true,
        routePoints = listOf(
            RoutePoint(30.0, 120.0, 0.0),
            RoutePoint(30.02, 120.0, 0.0),
            RoutePoint(30.02, 120.02, 0.0),
        ),
        routeSpeedMps = averageSpeed,
        routeLoop = true,
        realSportEnabled = true,
        realSportDistanceKm = 3.0f,
        realSportPresetIds = presetIds,
        routeStartTimeMs = 8_000_000L,
        cadenceAutoAdjusted = true,
    )

    @Test
    fun autoCadenceRangeExpandsForRunWalkPresets() {
        val even = CadenceAutoTuner.recommendedRange(2.5f, listOf("even"))
        val all = CadenceAutoTuner.recommendedRange(2.5f, RealSportPresets.defaultIds)
        assertTrue(
            "Expected a wider automatic cadence range for run/walk presets: even=$even all=$all",
            all.minSpm < even.minSpm || all.maxSpm > even.maxSpm,
        )
        assertTrue(CadenceAutoTuner.targetSpm(1.4f) < 130.0)
        assertTrue(CadenceAutoTuner.targetSpm(3.0f) > 150.0)
    }

    @Test
    fun cadencePlanFollowsRealSportSpeedSegments() {
        val snapshot = realSportSnapshot(listOf("negative_2_1"))
        val plan = CadencePlans.build(snapshot, humanize = false, fallbackMinSpm = 160, fallbackMaxSpm = 160)
        assertTrue(plan != null)
        val slow = plan!!.cursorAt(60.0).cadenceSpm
        val fast = plan.cursorAt(1100.0).cadenceSpm
        assertTrue("Expected faster cadence in fast tail: slow=$slow fast=$fast", fast - slow > 2.0)
    }

    @Test
    fun cadencePlanDropsForRunWalkSegments() {
        val snapshot = realSportSnapshot(listOf("run_walk"))
        val plan = CadencePlans.build(snapshot, humanize = false, fallbackMinSpm = 160, fallbackMaxSpm = 160)
        assertTrue(plan != null)
        var minimum = Double.MAX_VALUE
        var t = 0.0
        while (t < plan!!.totalTimeSec) {
            minimum = minOf(minimum, plan.cursorAt(t).cadenceSpm)
            t += 1.0
        }
        assertTrue("Expected slower walk cadence, got $minimum", minimum < 140.0)
    }

    @Test
    fun paceFormattingUsesMinuteSecondPerKilometer() {
        assertEquals("6:40/km", PaceFormat.formatPace(2.5f))
        assertEquals("5:00-6:40/km", PaceFormat.formatPaceRange(2.5f, 3.3334f))
    }
}
