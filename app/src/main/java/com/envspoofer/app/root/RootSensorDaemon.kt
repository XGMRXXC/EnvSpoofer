package com.envspoofer.app.root

import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.SpoofConfigState

data class SensorTargetPlan(
    val defaultProfileId: String?,
    val packageProfileIds: Map<String, String>,
    val denyPackages: Set<String>,
    val strictFallbackAll: Boolean = false,
    val strictFallbackPackages: Set<String> = emptySet(),
)

object RootSensorDaemon {

    fun effectiveRouteSensorSim(state: SpoofConfigState, profile: EnvProfile): Boolean =
        !profile.location.disableRouteSensorSim && !state.disableRouteSensorSim

    fun effectiveRunSimEnabled(state: SpoofConfigState, profile: EnvProfile): Boolean =
        profile.location.runSimEnabled || state.runSimEnabled

    fun effectiveRunCadenceSpm(state: SpoofConfigState, profile: EnvProfile): Int =
        if (profile.location.runSimEnabled) {
            profile.location.effectiveRunCadenceSpm
        } else {
            state.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
        }

    fun effectiveRunCadenceMinSpm(state: SpoofConfigState, profile: EnvProfile): Int {
        val loc = profile.location
        return if (loc.runSimEnabled || loc.runCadenceMinSpm > 0 || loc.runCadenceMaxSpm > 0) {
            loc.effectiveRunCadenceMinSpm
        } else {
            state.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
        }
    }

    fun effectiveRunCadenceMaxSpm(state: SpoofConfigState, profile: EnvProfile): Int {
        val loc = profile.location
        return if (loc.runSimEnabled || loc.runCadenceMinSpm > 0 || loc.runCadenceMaxSpm > 0) {
            loc.effectiveRunCadenceMaxSpm
        } else {
            state.runCadenceSpm.takeIf { it > 0 }?.coerceIn(50, 200) ?: 160
        }
    }

    fun profileNeedsSensorSim(state: SpoofConfigState, profile: EnvProfile): Boolean {
        if (effectiveRunSimEnabled(state, profile)) return true
        val loc = profile.location
        return effectiveRouteSensorSim(state, profile) && loc.isRoute && loc.routePoints.size >= 2
    }

    fun buildSensorTargetPlan(state: SpoofConfigState?): SensorTargetPlan? {
        if (state == null || !state.masterEnabled || state.singleAppMode) return null
        val profileMap = state.profiles.associateBy { it.id }

        val globalProfile = if (state.applyToAllScopedApps && state.globalSpoofLocation) {
            state.activeProfile()
        } else {
            null
        }
        val defaultProfileId = globalProfile?.takeIf { profileNeedsSensorSim(state, it) }?.id

        val packageProfileIds = linkedMapOf<String, String>()
        val denyPackages = linkedSetOf<String>()
        val strictFallbackPackages = linkedSetOf<String>()

        for (rule in state.appRules.values) {
            val pkg = rule.packageName
            if (pkg.isBlank()) continue
            if (!rule.enabled || !rule.spoofLocation) {
                denyPackages += pkg
                continue
            }
            val targetId = rule.profileId ?: state.activeProfileId
            val resolved = targetId?.let { profileMap[it] }
            if (resolved == null) {
                if (state.strictIsolationEnabled && (state.runSimEnabled || state.isRouteSensorSimEnabled)) {
                    strictFallbackPackages += pkg
                } else if (defaultProfileId != null) {
                    denyPackages += pkg
                }
            } else if (profileNeedsSensorSim(state, resolved)) {
                packageProfileIds[pkg] = resolved.id
            } else if (defaultProfileId != null) {
                denyPackages += pkg
            }
        }

        val strictFallbackAll = state.strictIsolationEnabled &&
            state.applyToAllScopedApps &&
            state.globalSpoofLocation &&
            state.activeProfile() == null &&
            (state.runSimEnabled || state.isRouteSensorSimEnabled)

        if (defaultProfileId == null &&
            packageProfileIds.isEmpty() &&
            !strictFallbackAll &&
            strictFallbackPackages.isEmpty()
        ) {
            return null
        }

        return SensorTargetPlan(
            defaultProfileId = defaultProfileId,
            packageProfileIds = packageProfileIds,
            denyPackages = denyPackages,
            strictFallbackAll = strictFallbackAll,
            strictFallbackPackages = strictFallbackPackages,
        )
    }

    internal fun shouldInjectFromState(state: SpoofConfigState?): Boolean =
        buildSensorTargetPlan(state) != null
}
