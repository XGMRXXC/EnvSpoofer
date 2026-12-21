package com.envspoofer.app.xposed

import com.envspoofer.app.model.CellSnapshot
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.NetworkEnvironmentSnapshot
import com.envspoofer.app.model.PublicNetworkSnapshot
import com.envspoofer.app.model.RouteLoopMode
import com.envspoofer.app.model.RouteNetworkSample
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.model.WifiSnapshot
import kotlin.math.abs

/**
 * Selects the recorded WiFi/cell environment for the current point on a simulated route.
 * The timeline is stored as lightweight samples referencing a deduplicated environment table,
 * so long recordings do not duplicate large WiFi/cell snapshots in the config JSON.
 */
object RouteNetworkTimeline {
    private const val CACHE_TTL_MS = 150L
    private const val MAX_ENVIRONMENTS = 32
    private const val MAX_SAMPLES = 720

    private data class CacheKey(
        val profileId: String,
        val routeStartTimeMs: Long,
        val routeHash: Int,
        val timelineSize: Int,
        val environmentSize: Int,
    )

    private var cacheKey: CacheKey? = null
    private var cacheAtMs: Long = 0L
    private var cacheSample: RouteNetworkSample? = null

    @Synchronized
    fun sampleFor(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): RouteNetworkSample? {
        val timeline = profile.routeNetworkTimeline
        if (timeline.isEmpty()) return null
        val key = CacheKey(
            profileId = profile.id,
            routeStartTimeMs = profile.location.routeStartTimeMs,
            routeHash = profile.location.routePoints.hashCode(),
            timelineSize = timeline.size,
            environmentSize = profile.networkEnvironments.size,
        )
        if (key == cacheKey && abs(nowMs - cacheAtMs) < CACHE_TTL_MS) {
            return cacheSample
        }
        val fraction = routeFraction(profile, nowMs)
        var best = timeline.first()
        var bestDiff = Float.MAX_VALUE
        for (sample in timeline) {
            val diff = abs(sample.routeFraction - fraction)
            if (diff < bestDiff) {
                best = sample
                bestDiff = diff
            }
        }
        cacheKey = key
        cacheAtMs = nowMs
        cacheSample = best
        return best
    }

    fun environmentFor(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): NetworkEnvironmentSnapshot? {
        val sample = sampleFor(profile, nowMs) ?: return null
        return profile.networkEnvironments.getOrNull(sample.environmentIndex)
    }

    fun wifiFor(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): WifiSnapshot = environmentFor(profile, nowMs)?.wifi ?: profile.wifi

    fun cellFor(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): CellSnapshot = environmentFor(profile, nowMs)?.cell ?: profile.cell

    fun publicNetworkFor(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): PublicNetworkSnapshot? =
        environmentFor(profile, nowMs)?.publicNetwork ?: profile.publicNetwork

    fun routeFraction(
        profile: EnvProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): Float {
        val location = profile.location
        val points = location.routePoints
        if (!location.isRoute || points.size < 2) return 0f
        val openDist = RouteNavigator.totalDistanceMeters(points, loopClosed = false)
        if (openDist <= 1.0e-3) return 0f
        val motion = RouteNavigator.evaluate(location, nowMs = nowMs, humanize = false)
        val cycleDist = motion.totalDistanceMeters.takeIf { it > 1.0e-3 } ?: openDist
        val dist = motion.progressRatio.coerceIn(0f, 1f) * cycleDist
        return when (location.effectiveLoopMode) {
            RouteLoopMode.STOP -> motion.progressRatio.coerceIn(0f, 1f)
            RouteLoopMode.CLOSED,
            RouteLoopMode.LINEAR_RETURN -> if (dist <= openDist) {
                (dist / openDist).toFloat().coerceIn(0f, 1f)
            } else {
                1f
            }
            RouteLoopMode.RETRACE -> if (dist <= openDist) {
                (dist / openDist).toFloat().coerceIn(0f, 1f)
            } else {
                ((cycleDist - dist) / openDist).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    /** Fractions of cumulative distance for raw recorded route points. */
    fun computeFractions(points: List<RoutePoint>): List<Float> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1) return listOf(0f)
        val cumulative = DoubleArray(points.size)
        var total = 0.0
        for (i in 1 until points.size) {
            total += RouteNavigator.haversineMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude,
            )
            cumulative[i] = total
        }
        if (total <= 1.0e-3) {
            return List(points.size) { i ->
                if (points.size <= 1) 0f else i.toFloat() / (points.size - 1).toFloat()
            }
        }
        return cumulative.map { (it / total).toFloat().coerceIn(0f, 1f) }
    }

    /**
     * Collapses unstable RSSI/level-only changes into a stable key. BSSIDs, cells and public
     * network identity are included, so a real change of network environment still creates a
     * new timeline environment entry.
     */
    fun environmentKey(
        wifi: WifiSnapshot,
        cell: CellSnapshot,
        publicNetwork: PublicNetworkSnapshot?,
    ): String = buildString {
        append(wifi.isWifiConnected).append('|')
        append(wifi.connectedBssid).append('|')
        append(wifi.connectedSsid).append('|')
        append(wifi.scanResults.map { it.bssid }.sorted().joinToString(",")).append('|')
        append(cell.networkOperator).append('|')
        append(cell.simOperator).append('|')
        append(cell.networkType).append('|')
        append(
            cell.cells.map {
                "${it.type}:${it.mcc}:${it.mnc}:${it.lacOrTac}:${it.cidOrNci}:${it.pciOrPsc}:${it.earfcnOrNrarfcn}"
            }.sorted().joinToString(","),
        ).append('|')
        append(publicNetwork?.publicIp.orEmpty()).append('|')
        append(publicNetwork?.transport.orEmpty()).append('|')
        append(publicNetwork?.operator.orEmpty())
    }

    fun capTimeline(samples: List<RouteNetworkSample>): List<RouteNetworkSample> {
        if (samples.size <= MAX_SAMPLES) return samples
        val stride = (samples.size + MAX_SAMPLES - 1) / MAX_SAMPLES
        return samples.filterIndexed { index, _ -> index % stride == 0 || index == samples.lastIndex }
    }

    fun maxEnvironments(): Int = MAX_ENVIRONMENTS
}
