package com.envspoofer.app.xposed

import com.envspoofer.app.model.RoutePoint

/**
 * Removes only effectively identical consecutive samples.  Nearby but distinct samples are kept
 * intentionally; they are real trajectory samples and must not be treated as overlapping points.
 */
object RoutePointSanitizer {

    fun sanitize(points: List<RoutePoint>, minDistanceMeters: Double = 0.01): List<RoutePoint> {
        if (points.size < 2) return points
        val out = ArrayList<RoutePoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.size) {
            val previous = out.last()
            val next = points[i]
            val distance = RouteNavigator.haversineMeters(
                previous.latitude,
                previous.longitude,
                next.latitude,
                next.longitude,
            )
            if (distance >= minDistanceMeters) out.add(next)
        }
        return out
    }
}
