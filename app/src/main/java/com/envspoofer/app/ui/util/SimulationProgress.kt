package com.envspoofer.app.ui.util

import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationPreset
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.SpoofConfigState
import com.envspoofer.app.xposed.RealSportPlanner
import com.envspoofer.app.xposed.RouteNavigator
import java.text.Collator
import java.util.Locale

data class RouteProgress(
    val text: String,
    val completed: Boolean,
    val fraction: Float,
)

/**
 * Read-only helpers for the "currently simulating" list displayed by the UI.
 * All calculations use the same route model as the hook side, without mutating config.
 */
object SimulationProgress {

    fun activeProfileIds(state: SpoofConfigState): Set<String> {
        if (!state.masterEnabled) return emptySet()
        val validIds = state.profiles.mapTo(HashSet()) { it.id }
        val result = LinkedHashSet<String>()
        state.activeProfileId?.let { id ->
            if (id in validIds) result += id
        }
        for (rule in state.appRules.values) {
            if (!rule.enabled) continue
            val profileId = rule.profileId ?: state.activeProfileId ?: continue
            if (profileId in validIds) result += profileId
        }
        return result
    }

    fun activePresetIds(state: SpoofConfigState): Set<String> {
        val activeProfiles = activeProfileIds(state)
        val presetIds = state.locationPresets.mapTo(HashSet()) { it.id }
        val result = LinkedHashSet<String>()
        for (profile in state.profiles) {
            if (profile.id !in activeProfiles) continue
            val presetId = profile.location.presetId ?: continue
            if (presetId in presetIds) result += presetId
        }
        return result
    }

    fun profileProgress(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): RouteProgress? {
        val location = profile.location
        if (!location.isRoute || location.routePoints.size < 2) return null
        val startMs = location.routeStartTimeMs.takeIf { it > 0L } ?: nowMs
        val elapsedSec = ((nowMs - startMs).coerceAtLeast(0L) / 1000.0)

        if (location.realSportEnabled) {
            val plan = RealSportPlanner.build(location, humanize = false) ?: return null
            val progress = plan.progressAt(elapsedSec)
            val totalKm = plan.totalDistanceMeters / 1000.0
            val currentKm = progress.distanceMeters / 1000.0
            return RouteProgress(
                text = String.format(Locale.US, "%.2f/%.2f km", currentKm, totalKm),
                completed = progress.finished,
                fraction = if (plan.totalDistanceMeters > 0.0) {
                    (progress.distanceMeters / plan.totalDistanceMeters).toFloat().coerceIn(0f, 1f)
                } else {
                    0f
                },
            )
        }

        // A closed/retrace/linear-return route does not have a natural completion point when
        // real sport is disabled, so it intentionally has no progress row.
        if (location.effectiveLoopMode != RouteLoopMode.STOP) return null
        val motion = RouteNavigator.evaluate(location, nowMs = nowMs, humanize = false)
        val currentPoint = pointIndexAtDistance(
            location.routePoints,
            motion.progressRatio * motion.totalDistanceMeters,
        )
        return RouteProgress(
            text = "$currentPoint/${location.routePoints.size} 点",
            completed = motion.progressRatio >= 0.999f,
            fraction = motion.progressRatio.coerceIn(0f, 1f),
        )
    }

    fun presetProgress(
        preset: LocationPreset,
        state: SpoofConfigState,
        nowMs: Long = System.currentTimeMillis(),
    ): RouteProgress? {
        val activeProfileIds = activeProfileIds(state)
        val linked = state.profiles
            .filter { it.id in activeProfileIds && it.location.isRoute && it.location.presetId == preset.id }
            .sortedWith(profileNameComparator)
            .firstOrNull()
        return linked?.let { profileProgress(it, nowMs) }
    }

    fun sortProfiles(
        profiles: List<EnvProfile>,
        activeIds: Set<String>,
    ): List<EnvProfile> {
        return profiles.sortedWith { a, b ->
            compareActiveFirst(a.id in activeIds, b.id in activeIds, a.name, b.name)
        }
    }

    fun sortPresets(
        presets: List<LocationPreset>,
        activeIds: Set<String>,
    ): List<LocationPreset> {
        return presets.sortedWith { a, b ->
            compareActiveFirst(a.id in activeIds, b.id in activeIds, a.name, b.name)
        }
    }

    private fun compareActiveFirst(
        activeA: Boolean,
        activeB: Boolean,
        nameA: String,
        nameB: String,
    ): Int {
        if (activeA != activeB) return if (activeA) -1 else 1
        if (!activeA) return 0
        return nameCollator.compare(
            nameA.ifBlank { "未命名" },
            nameB.ifBlank { "未命名" },
        )
    }

    private fun pointIndexAtDistance(points: List<RoutePoint>, distanceMeters: Double): Int {
        if (points.size < 2) return 0
        var cumulative = 0.0
        var index = 1
        for (i in 1 until points.size) {
            cumulative += RouteNavigator.haversineMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude,
            )
            if (distanceMeters + 0.01 >= cumulative) index = i + 1
        }
        return index.coerceIn(1, points.size)
    }

    private val nameCollator: Collator = Collator.getInstance(Locale.CHINA)
    private val profileNameComparator = Comparator<EnvProfile> { a, b ->
        nameCollator.compare(a.name.ifBlank { "未命名" }, b.name.ifBlank { "未命名" })
    }
}
