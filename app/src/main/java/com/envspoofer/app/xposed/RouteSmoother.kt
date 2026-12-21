package com.envspoofer.app.xposed

import com.envspoofer.app.model.RoutePoint
import java.util.concurrent.ConcurrentHashMap

/**
 * Catmull-Rom interpolation for simulated route motion.  Linear interpolation between map points
 * creates sharp polygonal turns and bearing jumps; Catmull-Rom keeps positions, bearings and the
 * altitude-derived grade smoother while preserving the start/end or closed-loop topology.
 */
object RouteSmoother {

    private const val SAMPLES_PER_SEGMENT = 6

    private data class Key(val points: List<RoutePoint>, val loop: Boolean)

    private val cache = ConcurrentHashMap<Key, List<RoutePoint>>()

    fun smooth(points: List<RoutePoint>, loop: Boolean): List<RoutePoint> {
        if (points.size < 3) return points
        val key = Key(points, loop)
        cache[key]?.let { return it }
        val smoothed = if (loop) {
            catmullRomClosed(points)
        } else {
            catmullRomOpen(points)
        }
        if (cache.size > 64) cache.clear()
        cache[key] = smoothed
        return smoothed
    }

    private fun catmullRom(
        p0: RoutePoint,
        p1: RoutePoint,
        p2: RoutePoint,
        p3: RoutePoint,
        t: Double,
    ): RoutePoint {
        val t2 = t * t
        val t3 = t2 * t
        fun value(a: Double, b: Double, c: Double, d: Double): Double {
            return 0.5 * (
                2.0 * b +
                    (-a + c) * t +
                    (2.0 * a - 5.0 * b + 4.0 * c - d) * t2 +
                    (-a + 3.0 * b - 3.0 * c + d) * t3
                )
        }
        return RoutePoint(
            latitude = value(p0.latitude, p1.latitude, p2.latitude, p3.latitude),
            longitude = value(p0.longitude, p1.longitude, p2.longitude, p3.longitude),
            altitude = value(p0.altitude, p1.altitude, p2.altitude, p3.altitude),
        )
    }

    private fun catmullRomOpen(points: List<RoutePoint>): List<RoutePoint> {
        val out = ArrayList<RoutePoint>(points.size * SAMPLES_PER_SEGMENT)
        out.add(points.first())
        for (i in 0 until points.lastIndex) {
            val p0 = points[(i - 1).coerceAtLeast(0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[(i + 2).coerceAtMost(points.lastIndex)]
            for (sample in 1..SAMPLES_PER_SEGMENT) {
                out.add(catmullRom(p0, p1, p2, p3, sample.toDouble() / SAMPLES_PER_SEGMENT))
            }
        }
        return out
    }

    private fun catmullRomClosed(points: List<RoutePoint>): List<RoutePoint> {
        val n = points.size
        val out = ArrayList<RoutePoint>(n * SAMPLES_PER_SEGMENT)
        for (i in 0 until n) {
            val p0 = points[(i - 1 + n) % n]
            val p1 = points[i]
            val p2 = points[(i + 1) % n]
            val p3 = points[(i + 2) % n]
            for (sample in 1..SAMPLES_PER_SEGMENT) {
                out.add(catmullRom(p0, p1, p2, p3, sample.toDouble() / SAMPLES_PER_SEGMENT))
            }
        }
        return out
    }
}
