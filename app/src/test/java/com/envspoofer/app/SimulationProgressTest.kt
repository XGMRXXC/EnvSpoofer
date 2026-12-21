package com.envspoofer.app

import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.ui.util.SimulationProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulationProgressTest {

    @Test
    fun activeProfileIdsRequireSimulationAndIncludePerAppProfiles() {
        val profiles = listOf(
            EnvProfile(id = "active", name = "Active"),
            EnvProfile(id = "app", name = "App"),
        )
        val stopped = SpoofConfigState(
            masterEnabled = false,
            activeProfileId = "active",
            profiles = profiles,
            appRules = mapOf(
                "com.example.app" to AppSpoofRule(
                    packageName = "com.example.app",
                    profileId = "app",
                ),
            ),
        )
        assertTrue(SimulationProgress.activeProfileIds(stopped).isEmpty())

        val running = stopped.copy(masterEnabled = true)
        assertEquals(
            setOf("active", "app"),
            SimulationProgress.activeProfileIds(running),
        )
    }

    @Test
    fun activeProfilesArePinnedAndSortedByLetter() {
        val profiles = listOf(
            EnvProfile(id = "c", name = "c"),
            EnvProfile(id = "b", name = "b"),
            EnvProfile(id = "a", name = "a"),
        )
        val sorted = SimulationProgress.sortProfiles(profiles, setOf("b", "c"))
        assertEquals(listOf("b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun nonLoopRouteWithoutRealSportShowsPointProgress() {
        val start = 1_000_000L
        val profile = EnvProfile(
            id = "route",
            name = "Route",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(
                    RoutePoint(30.0, 120.0, 0.0),
                    RoutePoint(30.001, 120.0, 0.0),
                ),
                routeSpeedMps = 2.0f,
                routeLoop = false,
                routeLoopMode = RouteLoopMode.STOP,
                routeStartTimeMs = start,
            ),
        )
        val early = SimulationProgress.profileProgress(profile, start + 10_000L)
        assertNotNull(early)
        assertTrue(early!!.text.endsWith("/2 点"))
        assertFalse(early.completed)

        val done = SimulationProgress.profileProgress(profile, start + 90_000L)
        assertNotNull(done)
        assertEquals("2/2 点", done!!.text)
        assertTrue(done.completed)
    }

    @Test
    fun realSportProgressUsesKilometresAndCompletesAtTarget() {
        val start = 2_000_000L
        val profile = EnvProfile(
            id = "real",
            name = "Real",
            location = LocationSnapshot(
                isRoute = true,
                routePoints = listOf(
                    RoutePoint(30.0, 120.0, 0.0),
                    RoutePoint(30.01, 120.0, 0.0),
                ),
                routeSpeedMps = 2.5f,
                realSportEnabled = true,
                realSportDistanceKm = 0.1f,
                realSportPresetIds = listOf("even"),
                routeLoop = true,
                routeStartTimeMs = start,
            ),
        )
        val done = SimulationProgress.profileProgress(profile, start + 60_000L)
        assertNotNull(done)
        assertTrue(done!!.text.contains("km"))
        assertTrue(done.completed)
        assertEquals(1f, done.fraction, 0.01f)
    }
}
