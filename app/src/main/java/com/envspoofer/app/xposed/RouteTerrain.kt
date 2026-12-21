package com.envspoofer.app.xposed

import com.envspoofer.app.model.RoutePoint
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class RouteTerrainSegment(
    val startMeters: Double,
    val endMeters: Double,
    val factor: Double,
    val gradeFactor: Double = factor,
    val turnFactor: Double = 1.0,
)

data class RouteTerrainProfile(
    val segments: List<RouteTerrainSegment>,
    val cycleMeters: Double,
)

/**
 * Route-aware pacing modifiers:
 *  - uphill segments are slightly slower, downhill slightly faster;
 *  - sharp corners receive a moderate slowdown factor.
 *
 * The factor is based on the route geometry rather than distance/time alone, so a 3 km target on a
 * hilly or turning route behaves differently from a flat straight route.
 */
object RouteTerrain {

    private const val TURN_ANTICIPATION_METERS = 18.0
    private const val GRADE_WINDOW_METERS = 5.0

    private data class Key(val points: List<RoutePoint>, val loop: Boolean, val smooth: Boolean)

    private val cache = ConcurrentHashMap<Key, RouteTerrainProfile>()

    fun build(points: List<RoutePoint>, loop: Boolean, smooth: Boolean): RouteTerrainProfile {
        if (points.size < 2) return RouteTerrainProfile(emptyList(), 0.0)
        val key = Key(points, loop, smooth)
        cache[key]?.let { return it }
        val pts = smoothAltitudes(
            if (smooth) RouteSmoother.smooth(points, loop) else points,
            loop,
        )
        val raw = ArrayList<Triple<RoutePoint, RoutePoint, Double>>(pts.size)
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
            val length = RouteNavigator.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            if (length > 0.01) raw += Triple(a, b, length)
        }
        if (loop) {
            val a = pts.last()
            val b = pts.first()
            val length = RouteNavigator.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            if (length > 0.01) raw += Triple(a, b, length)
        }
        if (raw.isEmpty()) return RouteTerrainProfile(emptyList(), 0.0)

        val bearings = raw.map { (a, b, _) ->
            RouteNavigator.computeBearingDeg(a.latitude, a.longitude, b.latitude, b.longitude)
        }
        val segments = ArrayList<RouteTerrainSegment>(raw.size)
        var distance = 0.0
        for (i in raw.indices) {
            val (a, b, length) = raw[i]
            val grade = (b.altitude - a.altitude) /
                length.coerceAtLeast(GRADE_WINDOW_METERS)
            val slopePercent = grade * 100.0
            val gradeFactor = (1.0 - 0.012 * slopePercent).coerceIn(0.82, 1.18)
            val nextBearing = if (i < raw.lastIndex) {
                bearings[i + 1]
            } else if (loop) {
                bearings.first()
            } else {
                bearings[i]
            }
            val rawTurn = abs(((nextBearing - bearings[i] + 540f) % 360f) - 180f)
            val turn = if (raw.size > 1) rawTurn.coerceIn(0f, 150f) else 0f
            val curveFactor = (1.0 - 0.18 * (turn / 90.0)).coerceIn(0.78, 1.0)
            segments += RouteTerrainSegment(
                startMeters = distance,
                endMeters = distance + length,
                factor = (gradeFactor * curveFactor).coerceIn(0.72, 1.18),
                gradeFactor = gradeFactor,
                turnFactor = curveFactor,
            )
            distance += length
        }
        val profile = RouteTerrainProfile(segments, distance)
        if (cache.size > 64) cache.clear()
        cache[key] = profile
        return profile
    }

    fun factorAtDistance(profile: RouteTerrainProfile, distanceMeters: Double, loop: Boolean): Double {
        if (profile.segments.isEmpty()) return 1.0
        val cycle = profile.cycleMeters.coerceAtLeast(1.0e-6)
        val distance = if (loop) {
            ((distanceMeters % cycle) + cycle) % cycle
        } else {
            distanceMeters.coerceIn(0.0, cycle)
        }
        return (profile.segments.firstOrNull { distance < it.endMeters } ?: profile.segments.last())
            .let { segment ->
                val nearTurn = segment.endMeters - distance <= TURN_ANTICIPATION_METERS
                val factor = if (nearTurn) {
                    segment.gradeFactor * segment.turnFactor
                } else {
                    segment.gradeFactor
                }
                factor.coerceIn(0.72, 1.18)
            }
    }

    /**
     * Low-pass the altitude channel only.  Map/recording altitudes can jump by several metres
     * between adjacent points; smoothing them keeps the grade model from producing fake hills.
     */
    private fun smoothAltitudes(points: List<RoutePoint>, loop: Boolean): List<RoutePoint> {
        if (points.size < 3) return points
        val n = points.size
        return points.mapIndexed { index, point ->
            var weighted = 0.0
            var totalWeight = 0.0
            for (offset in -2..2) {
                val rawIndex = index + offset
                val j = if (loop) {
                    ((rawIndex % n) + n) % n
                } else {
                    rawIndex.coerceIn(0, n - 1)
                }
                val weight = 3.0 - abs(offset)
                weighted += points[j].altitude * weight
                totalWeight += weight
            }
            point.copy(altitude = weighted / totalWeight)
        }
    }
}
