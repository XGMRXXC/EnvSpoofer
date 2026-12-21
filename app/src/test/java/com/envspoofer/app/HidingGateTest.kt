package com.envspoofer.app

import com.envspoofer.app.model.AppSpoofRule
import com.envspoofer.app.model.SpoofConfigState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingGateTest {

    private fun state(masterEnabled: Boolean): SpoofConfigState = SpoofConfigState(
        masterEnabled = masterEnabled,
        disableStealth = false,
        disableHideSelfFromApps = false,
        hideSuspiciousAppsEnabled = true,
        suspiciousHidePackages = listOf("com.example.suspicious"),
        appRules = mapOf(
            "com.example.caller" to AppSpoofRule(
                packageName = "com.example.caller",
                enabled = true,
            ),
        ),
    )

    @Test
    fun appPackageNameHidingSurvivesSimulationStop() {
        val stopped = state(masterEnabled = false)
        assertTrue(stopped.shouldHideSelfFromPackage("com.example.caller"))
        assertTrue(stopped.hiddenTargetPackages().contains("com.envspoofer.app"))
        assertTrue(
            stopped.shouldHideTargetFromCaller(
                "com.envspoofer.app",
                "com.example.caller",
            ),
        )
    }

    @Test
    fun suspiciousAppHidingRequiresSimulation() {
        val stopped = state(masterEnabled = false)
        assertFalse(stopped.hiddenTargetPackages().contains("com.example.suspicious"))
        assertFalse(stopped.isHideSuspiciousActive())
        assertFalse(
            stopped.shouldHideTargetFromCaller(
                "com.example.suspicious",
                "com.example.caller",
            ),
        )

        val running = state(masterEnabled = true)
        assertTrue(running.hiddenTargetPackages().contains("com.example.suspicious"))
        assertTrue(running.isHideSuspiciousActive())
        assertTrue(
            running.shouldHideTargetFromCaller(
                "com.example.suspicious",
                "com.example.caller",
            ),
        )
    }
}
