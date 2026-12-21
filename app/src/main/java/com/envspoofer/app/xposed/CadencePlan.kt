package com.envspoofer.app.xposed

import com.envspoofer.app.model.CadenceAutoTuner
import com.envspoofer.app.model.LocationSnapshot
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

data class CadenceCursor(
    val cadenceSpm: Double,
    val stepPhaseRad: Double,
    val stridePhaseRad: Double,
)

/**
 * A cadence curve synchronized with the real-sport speed curve.  Cadence is derived from the
 * instantaneous speed (walking speeds use walking cadence, running speeds use running cadence)
 * and the phase is integrated so changing cadence never causes a phase jump.
 */
class CadencePlan(
    val totalTimeSec: Double,
    private val sampleStepSec: Double,
    private val cadenceSpm: DoubleArray,
    private val phaseRad: DoubleArray,
    val minSpm: Int,
    val maxSpm: Int,
) {
    fun cursorAt(timeSec: Double): CadenceCursor {
        val t = timeSec.coerceAtLeast(0.0)
        if (t >= totalTimeSec) {
            val last = cadenceSpm.lastIndex
            return CadenceCursor(cadenceSpm[last], phaseRad[last], phaseRad[last] * 0.5)
        }
        val position = (t / sampleStepSec).coerceIn(0.0, (cadenceSpm.lastIndex).toDouble())
        val index = position.toInt().coerceIn(0, (cadenceSpm.lastIndex - 1).coerceAtLeast(0))
        val fraction = ((t - index * sampleStepSec) / sampleStepSec).coerceIn(0.0, 1.0)
        val cadence = cadenceSpm[index] + (cadenceSpm[index + 1] - cadenceSpm[index]) * fraction
        val phase = phaseRad[index] + (phaseRad[index + 1] - phaseRad[index]) * fraction
        return CadenceCursor(cadence, phase, phase * 0.5)
    }
}

object CadencePlans {

    private data class Key(
        val presetId: String,
        val distanceMeters: Double,
        val averageSpeedMps: Double,
        val routeStartTimeMs: Long,
        val routeHash: Int,
        val routeLoop: Boolean,
        val humanize: Boolean,
        val minSpm: Int,
        val maxSpm: Int,
    )

    private val cache = ConcurrentHashMap<Key, CadencePlan>()

    fun build(
        snapshot: LocationSnapshot,
        humanize: Boolean,
        fallbackMinSpm: Int,
        fallbackMaxSpm: Int,
    ): CadencePlan? {
        if (!snapshot.realSportEnabled) return null
        val realPlan = RealSportPlanner.build(snapshot, humanize) ?: return null
        val range = CadenceAutoTuner.effectiveRange(
            averageSpeedMps = realPlan.averageSpeedMps.toFloat(),
            presetIds = snapshot.realSportPresetIds,
            autoAdjusted = snapshot.cadenceAutoAdjusted,
            fallbackMin = fallbackMinSpm,
            fallbackMax = fallbackMaxSpm,
        )
        val key = Key(
            presetId = realPlan.preset.id,
            distanceMeters = realPlan.totalDistanceMeters,
            averageSpeedMps = realPlan.averageSpeedMps,
            routeStartTimeMs = snapshot.routeStartTimeMs,
            routeHash = snapshot.routePoints.hashCode(),
            routeLoop = snapshot.routeLoop,
            humanize = humanize,
            minSpm = range.minSpm,
            maxSpm = range.maxSpm,
        )
        cache[key]?.let { return it }
        val plan = create(
            realPlan = realPlan,
            minSpm = range.minSpm,
            maxSpm = range.maxSpm,
            humanize = humanize,
            sessionSeed = (snapshot.routeStartTimeMs / 1000.0) % 86400.0,
        )
        if (cache.size > 128) cache.clear()
        cache[key] = plan
        return plan
    }

    private fun create(
        realPlan: RealSportPlan,
        minSpm: Int,
        maxSpm: Int,
        humanize: Boolean,
        sessionSeed: Double,
    ): CadencePlan {
        val totalTime = realPlan.totalTimeSec
        val sampleStep = (totalTime / 2000.0).coerceIn(0.25, 5.0)
        val sampleCount = ceil(totalTime / sampleStep).toInt().coerceAtLeast(1)
        val actualStep = totalTime / sampleCount
        val cadence = DoubleArray(sampleCount + 1)
        val phase = DoubleArray(sampleCount + 1)
        for (i in 0..sampleCount) {
            val t = i * actualStep
            val speed = realPlan.progressAt(t).speedMps
            val target = CadenceAutoTuner.targetSpm(speed.toFloat())
            cadence[i] = if (speed <= 0.15 || target <= 0.0) {
                0.0
            } else {
                target.coerceIn(minSpm.toDouble(), maxSpm.toDouble())
            }
        }
        for (i in 1..sampleCount) {
            val averageCadence = (cadence[i - 1] + cadence[i]) * 0.5
            phase[i] = phase[i - 1] + 2.0 * Math.PI * (averageCadence / 60.0) * actualStep
        }
        if (humanize) {
            val jittered = DoubleArray(sampleCount + 1)
            for (i in 0..sampleCount) {
                val t = i * actualStep
                val jitter = if (cadence[i] > 0.0) {
                    HumanizeNoise.stepPhaseJitterRad(
                        timeSec = t,
                        baseHz = (cadence[i] / 60.0).coerceAtLeast(0.1),
                        salt = 0.0,
                        sessionSeed = sessionSeed,
                    )
                } else {
                    0.0
                }
                jittered[i] = phase[i] + jitter
            }
            jittered.copyInto(phase)
        }
        return CadencePlan(
            totalTimeSec = totalTime,
            sampleStepSec = actualStep,
            cadenceSpm = cadence,
            phaseRad = phase,
            minSpm = minSpm,
            maxSpm = maxSpm,
        )
    }
}
