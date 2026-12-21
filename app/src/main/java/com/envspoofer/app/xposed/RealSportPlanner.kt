package com.envspoofer.app.xposed

import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RealSportPreset
import com.envspoofer.app.model.RealSportPresets
import com.envspoofer.app.model.RealSportSegment
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

data class RealSportProgress(
    val distanceMeters: Double,
    val speedMps: Double,
    val finished: Boolean,
)

data class RealSportPlanSegment(
    val timeStart: Double,
    val timeEnd: Double,
    val speedFactor: Double,
)

private const val PLAN_TRANSITION_SECONDS = 12.0
private const val START_RAMP_SECONDS = 10.0
private const val START_SPEED_FACTOR = 0.50

private fun smoothStep(u: Double): Double {
    val x = u.coerceIn(0.0, 1.0)
    return x * x * (3.0 - 2.0 * x)
}

private fun profileFactorAt(segments: List<RealSportPlanSegment>, timeSec: Double): Double {
    if (segments.isEmpty()) return 1.0
    if (segments.size == 1) return segments[0].speedFactor
    for (i in 0 until segments.lastIndex) {
        val current = segments[i]
        val next = segments[i + 1]
        val boundary = current.timeEnd
        val window = min(
            PLAN_TRANSITION_SECONDS,
            min(current.timeEnd - current.timeStart, next.timeEnd - next.timeStart) * 0.5,
        )
        if (window > 0.0 && abs(timeSec - boundary) < window) {
            val u = ((timeSec - (boundary - window)) / (2.0 * window)).coerceIn(0.0, 1.0)
            val s = smoothStep(u)
            return current.speedFactor + (next.speedFactor - current.speedFactor) * s
        }
    }
    return (segments.firstOrNull { timeSec < it.timeEnd } ?: segments.last()).speedFactor
}

private fun startFactorAt(timeSec: Double, totalTimeSec: Double): Double {
    val ramp = min(START_RAMP_SECONDS, totalTimeSec * 0.06).coerceAtLeast(1.0)
    if (timeSec >= ramp) return 1.0
    return START_SPEED_FACTOR + (1.0 - START_SPEED_FACTOR) * smoothStep(timeSec / ramp)
}

private fun fatigueFactorAt(timeSec: Double, totalTimeSec: Double): Double {
    val progress = (timeSec / totalTimeSec.coerceAtLeast(1.0e-6)).coerceIn(0.0, 1.0)
    // A small start-fast / finish-slow drift, normalized later by the plan's speed scale.
    return 1.03 - 0.06 * progress
}

private fun finishFactorAt(timeSec: Double, totalTimeSec: Double): Double {
    val taper = min(8.0, totalTimeSec * 0.05).coerceAtLeast(0.5)
    val remaining = (totalTimeSec - timeSec).coerceAtLeast(0.0)
    if (remaining >= taper) return 1.0
    return smoothStep(remaining / taper)
}

/**
 * Normalized real-sport plan for one route session.
 *
 * The preset is normalized so the time-weighted average speed equals the session average. The
 * segment boundaries are eased with smoothstep, a slow fatigue drift is applied, and optional
 * humanize velocity noise is integrated numerically. A final session scale keeps the target
 * average speed and total distance exact.
 */
class RealSportPlan(
    val preset: RealSportPreset,
    val totalDistanceMeters: Double,
    val averageSpeedMps: Double,
    val totalTimeSec: Double,
    private val humanize: Boolean,
    private val speedSeed: Double,
    private val segments: List<RealSportPlanSegment>,
    private val sampleStepSec: Double,
    private val cumulativeDistance: DoubleArray,
    private val terrainFactors: DoubleArray,
    private val speedScale: Double,
) {
    fun progressAt(timeSec: Double): RealSportProgress {
        val t = timeSec.coerceAtLeast(0.0)
        if (t >= totalTimeSec) {
            return RealSportProgress(totalDistanceMeters, 0.0, true)
        }
        val samplePosition = (t / sampleStepSec)
            .coerceIn(0.0, (cumulativeDistance.lastIndex).toDouble())
        val index = samplePosition.toInt().coerceIn(0, (cumulativeDistance.lastIndex - 1).coerceAtLeast(0))
        val fraction = if (sampleStepSec > 0.0) {
            ((t - index * sampleStepSec) / sampleStepSec).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val terrainFactor = terrainFactors[index] +
            (terrainFactors[index + 1] - terrainFactors[index]) * fraction
        val rawFactor = profileFactorAt(segments, t) *
            startFactorAt(t, totalTimeSec) *
            fatigueFactorAt(t, totalTimeSec) *
            finishFactorAt(t, totalTimeSec) *
            (if (humanize) HumanizeNoise.speedFactor(t, speedSeed) else 1.0) *
            terrainFactor
        val speed = averageSpeedMps * speedScale * rawFactor
        val distance = (
            cumulativeDistance[index] +
                (cumulativeDistance[index + 1] - cumulativeDistance[index]) * fraction
            ).coerceIn(0.0, totalDistanceMeters)
        return RealSportProgress(distance, speed, false)
    }
}

object RealSportPlanner {

    private data class PlanKey(
        val presetId: String,
        val distanceMeters: Double,
        val averageSpeedMps: Double,
        val routeStartTimeMs: Long,
        val routeHash: Int,
        val routeLoop: Boolean,
        val humanize: Boolean,
    )

    private val cache = ConcurrentHashMap<PlanKey, RealSportPlan>()

    fun build(snapshot: LocationSnapshot, humanize: Boolean): RealSportPlan? {
        if (!snapshot.realSportEnabled) return null
        val distanceMeters = snapshot.effectiveRealSportDistanceKm.toDouble() * 1000.0
        val requestedAverage = snapshot.routeSpeedMps.toDouble().coerceIn(0.3, 30.0)
        if (distanceMeters <= 0.0 || requestedAverage <= 0.0) return null

        val selectedIds = snapshot.realSportPresetIds.orEmpty()
        val preset = RealSportPresets.pick(selectedIds, snapshot.routeStartTimeMs)
        val sessionSeed = snapshot.routeStartTimeMs / 1000.0
        val sessionBias = if (humanize) {
            (HumanizeNoise.hash01(sessionSeed, 7.0) - 0.5) * 0.03
        } else {
            0.0
        }
        val averageSpeed = (requestedAverage * (1.0 + sessionBias)).coerceIn(0.3, 30.0)
        val routeHash = snapshot.routePoints.hashCode()
        val routeLoop = snapshot.effectiveLoopMode != com.envspoofer.app.model.RouteLoopMode.STOP
        val key = PlanKey(
            presetId = preset.id,
            distanceMeters = distanceMeters,
            averageSpeedMps = averageSpeed,
            routeStartTimeMs = snapshot.routeStartTimeMs,
            routeHash = routeHash,
            routeLoop = routeLoop,
            humanize = humanize,
        )
        cache[key]?.let { return it }
        val plan = createPlan(
            preset = preset,
            distanceMeters = distanceMeters,
            averageSpeed = averageSpeed,
            routeStartTimeMs = snapshot.routeStartTimeMs,
            routePoints = snapshot.routePoints,
            routeLoop = routeLoop,
            humanize = humanize,
        )
        if (cache.size > 128) cache.clear()
        cache[key] = plan
        return plan
    }

    private fun createPlan(
        preset: RealSportPreset,
        distanceMeters: Double,
        averageSpeed: Double,
        routeStartTimeMs: Long,
        routePoints: List<com.envspoofer.app.model.RoutePoint>,
        routeLoop: Boolean,
        humanize: Boolean,
    ): RealSportPlan {
        val source = preset.segments
            .filter { it.share > 0f && it.speedScale > 0f }
            .ifEmpty { listOf(RealSportSegment(1f, 1f)) }
        val shareSum = source.sumOf { it.share.toDouble() }.coerceAtLeast(1.0e-6)
        val baseShares = source.map { it.share / shareSum }
        val baseRawSpeeds = source.map { it.speedScale.toDouble().coerceAtLeast(0.1) }
        val humanSeed = routeStartTimeMs / 1000.0
        val shares = if (humanize && baseShares.size > 1) {
            val jittered = baseShares.mapIndexed { i, share ->
                val factor = 0.94 + 0.12 * HumanizeNoise.hash01(humanSeed, 40.0 + i * 3.1)
                (share * factor).coerceAtLeast(1.0e-5)
            }
            val jitterSum = jittered.sum().coerceAtLeast(1.0e-6)
            jittered.map { it / jitterSum }
        } else {
            baseShares
        }
        val rawSpeeds = if (humanize) {
            baseRawSpeeds.mapIndexed { i, speed ->
                val factor = 0.96 + 0.08 * HumanizeNoise.hash01(humanSeed, 80.0 + i * 4.3)
                (speed * factor).coerceAtLeast(0.1)
            }
        } else {
            baseRawSpeeds
        }

        // Normalize so the time-weighted average speed factor is exactly 1.0.
        val k = shares.indices.sumOf { shares[it] / rawSpeeds[it] }.coerceAtLeast(1.0e-6)
        val timeShares = shares.indices.map { shares[it] / (k * rawSpeeds[it]) }
        val totalTime = distanceMeters / averageSpeed
        val speedSeed = (routeStartTimeMs / 1000.0) % 86400.0

        val segments = ArrayList<RealSportPlanSegment>(timeShares.size)
        var timeCursor = 0.0
        for (i in timeShares.indices) {
            val duration = timeShares[i] * totalTime
            segments += RealSportPlanSegment(
                timeStart = timeCursor,
                timeEnd = timeCursor + duration,
                speedFactor = rawSpeeds[i] * k,
            )
            timeCursor += duration
        }

        val sampleStep = (totalTime / 2000.0).coerceIn(0.25, 10.0)
        val sampleCount = ceil(totalTime / sampleStep).toInt().coerceAtLeast(1)
        val actualStep = totalTime / sampleCount
        val baseFactorAt = { t: Double ->
            profileFactorAt(segments, t) *
                startFactorAt(t, totalTime) *
                fatigueFactorAt(t, totalTime) *
                finishFactorAt(t, totalTime) *
                (if (humanize) HumanizeNoise.speedFactor(t, speedSeed) else 1.0)
        }

        // First pass: base profile without terrain, used to estimate the route distance at each
        // sample time.  This lets terrain factors be looked up without a circular dependency.
        val baseFactor = DoubleArray(sampleCount + 1) { i -> baseFactorAt(i * actualStep) }
        val baseIntegral = DoubleArray(sampleCount + 1)
        for (i in 1..sampleCount) {
            baseIntegral[i] = baseIntegral[i - 1] +
                (baseFactor[i - 1] + baseFactor[i]) * 0.5 * actualStep
        }
        val baseTotal = baseIntegral.last().coerceAtLeast(1.0e-9)
        val terrainProfile = RouteTerrain.build(routePoints, routeLoop, smooth = humanize)
        val terrainFactors = DoubleArray(sampleCount + 1) { i ->
            val baseDistance = distanceMeters * baseIntegral[i] / baseTotal
            RouteTerrain.factorAtDistance(terrainProfile, baseDistance, routeLoop)
        }

        // Second pass: include terrain/turn factors, then normalize to the target average speed.
        val rawIntegral = DoubleArray(sampleCount + 1)
        for (i in 1..sampleCount) {
            val weighted0 = baseFactor[i - 1] * terrainFactors[i - 1]
            val weighted1 = baseFactor[i] * terrainFactors[i]
            rawIntegral[i] = rawIntegral[i - 1] + (weighted0 + weighted1) * 0.5 * actualStep
        }
        val speedScale = if (rawIntegral.last() > 1.0e-9) {
            totalTime / rawIntegral.last()
        } else {
            1.0
        }
        val cumulativeDistance = DoubleArray(sampleCount + 1) { i ->
            averageSpeed * speedScale * rawIntegral[i]
        }
        return RealSportPlan(
            preset = preset,
            totalDistanceMeters = distanceMeters,
            averageSpeedMps = averageSpeed,
            totalTimeSec = totalTime,
            humanize = humanize,
            speedSeed = speedSeed,
            segments = segments,
            sampleStepSec = actualStep,
            cumulativeDistance = cumulativeDistance,
            terrainFactors = terrainFactors,
            speedScale = speedScale,
        )
    }
}
