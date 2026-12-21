package com.envspoofer.app.xposed

import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.RoutePoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class RouteMotionState(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val bearingDeg: Float,
    val speedMps: Float,
    val isMoving: Boolean,
    val totalDistanceMeters: Double,
    val progressRatio: Float,
)

object RouteNavigator {
    private const val EARTH_RADIUS_METERS = 6371000.0

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLat = rLat2 - rLat1
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2.0).pow(2.0) + cos(rLat1) * cos(rLat2) * sin(dLng / 2.0).pow(2.0)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun totalDistanceMeters(points: List<RoutePoint>, loopClosed: Boolean = false): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            sum += haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }
        if (loopClosed) {
            val last = points.last()
            val first = points.first()
            sum += haversineMeters(last.latitude, last.longitude, first.latitude, first.longitude)
        }
        return sum
    }

    fun computeBearingDeg(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        if (lat1 == lat2 && lng1 == lng2) return 0f
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLng = Math.toRadians(lng2 - lng1)
        val y = sin(dLng) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLng)
        val deg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        return deg.toFloat()
    }

    fun evaluate(
        snapshot: LocationSnapshot,
        nowMs: Long = System.currentTimeMillis(),
        humanize: Boolean = false,
    ): RouteMotionState {
        val pts = if (humanize) {
            RouteSmoother.smooth(snapshot.routePoints, snapshot.routeLoop)
        } else {
            snapshot.routePoints
        }
        if (!snapshot.isRoute || pts.size < 2) {
            val baseSpeed = snapshot.speed
            val speedNow = if (humanize && baseSpeed > 0.05f) {
                (baseSpeed * HumanizeNoise.speedFactor(nowMs / 1000.0)).toFloat()
            } else {
                baseSpeed
            }
            return RouteMotionState(
                latitude = snapshot.latitude,
                longitude = snapshot.longitude,
                altitude = snapshot.altitude,
                bearingDeg = snapshot.bearing,
                speedMps = speedNow,
                isMoving = speedNow > 0.1f,
                totalDistanceMeters = 0.0,
                progressRatio = 0f,
            )
        }

        val segments = ArrayList<Triple<RoutePoint, RoutePoint, Double>>(pts.size)
        var openDist = 0.0
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
            val len = haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            segments.add(Triple(a, b, len))
            openDist += len
        }

        val loopMode = snapshot.effectiveLoopMode
        val repeating = loopMode != com.envspoofer.app.model.RouteLoopMode.STOP
        val cycleDist = when (loopMode) {
            com.envspoofer.app.model.RouteLoopMode.RETRACE -> {
                for (i in pts.lastIndex downTo 1) {
                    val a = pts[i]
                    val b = pts[i - 1]
                    val len = haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                    segments.add(Triple(a, b, len))
                }
                openDist * 2.0
            }
            com.envspoofer.app.model.RouteLoopMode.CLOSED,
            com.envspoofer.app.model.RouteLoopMode.LINEAR_RETURN -> {
                val last = pts.last()
                val first = pts.first()
                val closingLen = haversineMeters(last.latitude, last.longitude, first.latitude, first.longitude)
                if (closingLen > 1e-6) {
                    segments.add(Triple(last, first, closingLen))
                    openDist + closingLen
                } else {
                    openDist
                }
            }
            com.envspoofer.app.model.RouteLoopMode.STOP -> openDist
        }

        if (cycleDist < 1.0e-3) {
            val first = pts.first()
            return RouteMotionState(
                latitude = first.latitude,
                longitude = first.longitude,
                altitude = first.altitude,
                bearingDeg = snapshot.bearing,
                speedMps = 0f,
                isMoving = false,
                totalDistanceMeters = cycleDist,
                progressRatio = 0f,
            )
        }

        val speed = snapshot.routeSpeedMps.coerceIn(0.1f, 80.0f)
        val startMs = if (snapshot.routeStartTimeMs > 0L) snapshot.routeStartTimeMs else nowMs
        val elapsedSec = ((nowMs - startMs).coerceAtLeast(0L)) / 1000.0
        // Seed from route start time so each route session gets a different noise phase; a fresh
        // run reusing the same route no longer replays the identical speed/offset pattern.
        val noiseSeed = ((snapshot.routeStartTimeMs / 1000.0) % 86400.0)

        val realPlan = RealSportPlanner.build(snapshot, humanize)
        val rangeMin = snapshot.effectiveRouteSpeedMinMps
        val rangeMax = snapshot.effectiveRouteSpeedMaxMps
        val hasSpeedRange = rangeMax - rangeMin > 0.01f
        var stoppedByRealSport = false
        val rawDist: Double
        val speedNow: Float
        when {
            realPlan != null -> {
                val progress = realPlan.progressAt(elapsedSec)
                rawDist = progress.distanceMeters
                speedNow = if (progress.finished) 0f else progress.speedMps.toFloat()
                stoppedByRealSport = progress.finished
            }
            hasSpeedRange -> {
                rawDist = HumanizeNoise.rangeSpeedIntegral(
                    elapsedSec,
                    rangeMin,
                    rangeMax,
                    noiseSeed,
                )
                speedNow = HumanizeNoise.rangeSpeedAt(
                    elapsedSec,
                    rangeMin,
                    rangeMax,
                    noiseSeed,
                ).toFloat()
            }
            else -> {
                // When humanization is enabled, vary the instantaneous speed but integrate it for
                // distance so the route position stays continuous (no pace jumps at phase changes).
                rawDist = if (humanize) {
                    speed.toDouble() * HumanizeNoise.speedIntegral(elapsedSec, noiseSeed)
                } else {
                    elapsedSec * speed.toDouble()
                }
                speedNow = if (humanize) {
                    (speed * HumanizeNoise.speedFactor(elapsedSec, noiseSeed)).toFloat()
                } else {
                    speed
                }
            }
        }

        if (!repeating && rawDist >= cycleDist) {
            val endPt = pts.last()
            val prevPt = pts[pts.lastIndex - 1]
            val finalBearing = computeBearingDeg(prevPt.latitude, prevPt.longitude, endPt.latitude, endPt.longitude)
            return RouteMotionState(
                latitude = endPt.latitude,
                longitude = endPt.longitude,
                altitude = endPt.altitude,
                bearingDeg = finalBearing,
                speedMps = 0f,
                isMoving = false,
                totalDistanceMeters = cycleDist,
                progressRatio = 1f,
            )
        }

        val distAlong = if (repeating) rawDist % cycleDist else rawDist
        var accum = 0.0
        for (idx in segments.indices) {
            val (a, b, segLen) = segments[idx]
            if (distAlong <= accum + segLen || idx == segments.lastIndex) {
                val frac = if (segLen > 1e-6) {
                    ((distAlong - accum) / segLen).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                var lat = a.latitude + (b.latitude - a.latitude) * frac
                var lng = a.longitude + (b.longitude - a.longitude) * frac
                val alt = a.altitude + (b.altitude - a.altitude) * frac
                val bearing = computeBearingDeg(a.latitude, a.longitude, b.latitude, b.longitude)
                if (humanize && !stoppedByRealSport && speedNow > 0.05f) {
                    // Small, smooth lateral offset (about +/-1.1 m max) instead of always riding the
                    // exact centre line.  This is GPS/lane-level noise, not a teleport.  Do not
                    // keep wobbling laterally after a real-sport target has finished.
                    val offsetMeters = HumanizeNoise.routeLateralOffsetMeters(elapsedSec, noiseSeed)
                    val bearingRad = Math.toRadians(bearing.toDouble())
                    val latOffset = -sin(bearingRad) * offsetMeters / 111320.0
                    val lngOffset = cos(bearingRad) * offsetMeters /
                        (111320.0 * cos(Math.toRadians(lat)).coerceAtLeast(1.0e-6))
                    lat += latOffset
                    lng += lngOffset
                }
                val ratio = (distAlong / cycleDist).toFloat().coerceIn(0f, 1f)
                return RouteMotionState(
                    latitude = lat,
                    longitude = lng,
                    altitude = alt,
                    bearingDeg = bearing,
                    speedMps = if (stoppedByRealSport) 0f else speedNow,
                    isMoving = !stoppedByRealSport,
                    totalDistanceMeters = cycleDist,
                    progressRatio = if (stoppedByRealSport) 1f else ratio,
                )
            }
            accum += segLen
        }

        val last = pts.last()
        return RouteMotionState(
            latitude = last.latitude,
            longitude = last.longitude,
            altitude = last.altitude,
            bearingDeg = snapshot.bearing,
            speedMps = 0f,
            isMoving = false,
            totalDistanceMeters = cycleDist,
            progressRatio = 1f,
        )
    }
}
