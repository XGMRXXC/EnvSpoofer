package com.envspoofer.app.xposed

import android.location.GnssClock
import android.location.GnssMeasurement
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.envspoofer.app.model.LocationSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class DriftCoords(
    val lat: Double,
    val lng: Double,
    val alt: Double,
    val accuracy: Float,
)

object RealismEngine {

    private const val MAX_DRIFT_DEG = 0.000018
    private const val UPDATE_INTERVAL_MS = 900L
    private const val MAX_CACHE_ENTRIES = 32

    private data class DriftState(
        var dLat: Double = 0.0,
        var dLng: Double = 0.0,
        var dAlt: Double = 0.0,
        var dAcc: Float = 0.0f,
        var lastUpdatedMs: Long = 0L,
        var lastOutLat: Double = Double.NaN,
        var lastOutLng: Double = Double.NaN,
        var microStepPhase: Int = 0,
    )

    private data class GnssSat(
        val constellation: Int,
        val svid: Int,
        val cn0: Float,
        val elevation: Float,
        val azimuth: Float,
        val used: Boolean,
        val carrierFrequency: Float,
    )

    private data class GnssState(
        val satellites: List<GnssSat>,
        val usedCount: Int,
    )

    private val driftStates = ConcurrentHashMap<String, DriftState>()
    private val random = Random()

    private fun safeElapsedMs(): Long = try {
        SystemClock.elapsedRealtime()
    } catch (_: Throwable) {
        System.currentTimeMillis()
    }

    private fun safeElapsedNanos(): Long = try {
        SystemClock.elapsedRealtimeNanos()
    } catch (_: Throwable) {
        System.nanoTime()
    }

    private fun gnssState(strongGps: Boolean, qualityOpt: Boolean = false): GnssState {
        val high = strongGps || qualityOpt
        val t = safeElapsedMs() / 1000.0
        val slow = sin(t * 0.035 + if (high) 0.6 else 1.8)
        val variation = ((slow + 1.0) * 0.5 * 2.2).roundToInt().coerceIn(0, 2)
        val usedCount = if (high) 18 + variation else 9 + variation
        val list = ArrayList<GnssSat>(if (high) 20 else 11)

        fun add(
            constellation: Int,
            svid: Int,
            cn0: Float,
            elevation: Float,
            azimuth: Float,
            carrierFrequency: Float,
        ) {
            val elevationAdjustedCn0 = (
                cn0 + (elevation - 45f) * 0.055f
                ).coerceIn(if (high) 25f else 18f, 50f)
            list += GnssSat(
                constellation = constellation,
                svid = svid,
                cn0 = elevationAdjustedCn0,
                elevation = elevation,
                azimuth = azimuth,
                used = false,
                carrierFrequency = carrierFrequency,
            )
        }

        if (high) {
            // 8 GPS + 7 BeiDou + 5 Galileo = 20 tracked; 18..20 used in the fix.
            for (i in 0 until 8) {
                add(
                    GnssStatus.CONSTELLATION_GPS,
                    i + 2,
                    (40.5 + sin(t * 0.22 + i * 0.7) * 2.5 + i * 0.45).toFloat().coerceIn(38.5f, 46.0f),
                    (34f + i * 6.5f + sin(t * 0.04 + i) * 2.0f).toFloat().coerceIn(12f, 84f),
                    ((i * 44f + 18f + t * 0.8) % 360f).toFloat(),
                    1575420000f,
                )
            }
            for (i in 0 until 7) {
                add(
                    GnssStatus.CONSTELLATION_BEIDOU,
                    i + 6,
                    (39.5 + sin(t * 0.18 + i * 0.9) * 2.4 + i * 0.4).toFloat().coerceIn(37.5f, 45.0f),
                    (30f + i * 7.5f + sin(t * 0.04 + i * 1.3) * 2.0f).toFloat().coerceIn(10f, 82f),
                    ((i * 51f + 35f + t * 0.7) % 360f).toFloat(),
                    1561098000f,
                )
            }
            for (i in 0 until 5) {
                add(
                    GnssStatus.CONSTELLATION_GALILEO,
                    i + 1,
                    (38.5 + sin(t * 0.16 + i * 1.2) * 2.2 + i * 0.4).toFloat().coerceIn(36.5f, 43.5f),
                    (28f + i * 10f + sin(t * 0.04 + i * 1.7) * 2.0f).toFloat().coerceIn(10f, 78f),
                    ((i * 71f + 12f + t * 0.6) % 360f).toFloat(),
                    1575420000f,
                )
            }
        } else {
            // 6 GPS + 5 BeiDou = 11 tracked; 9..11 used in the fix.
            for (i in 0 until 6) {
                add(
                    GnssStatus.CONSTELLATION_GPS,
                    i + 2,
                    (29.5 + sin(t * 0.25 + i * 0.8) * 4.5 + i * 0.6).toFloat().coerceIn(22f, 42f),
                    (28f + i * 8f + sin(t * 0.05 + i) * 3.0f).toFloat().coerceIn(8f, 82f),
                    ((i * 57f + 22f + t * 0.9) % 360f).toFloat(),
                    1575420000f,
                )
            }
            for (i in 0 until 5) {
                add(
                    GnssStatus.CONSTELLATION_BEIDOU,
                    i + 6,
                    (28.0 + sin(t * 0.2 + i * 1.1) * 4.2 + i * 0.5).toFloat().coerceIn(21f, 40f),
                    (24f + i * 10f + sin(t * 0.05 + i * 1.5) * 3.0f).toFloat().coerceIn(8f, 80f),
                    ((i * 68f + 45f + t * 0.8) % 360f).toFloat(),
                    1561098000f,
                )
            }
        }

        val withUsed = list.mapIndexed { index, sat ->
            sat.copy(used = index < usedCount)
        }
        return GnssState(withUsed, usedCount)
    }

    private fun gnssUsedSatellites(strongGps: Boolean, qualityOpt: Boolean = false): List<GnssSat> {
        return gnssState(strongGps, qualityOpt).satellites.filter { it.used }
    }

    private fun gnssDop(
        strongGps: Boolean,
        qualityOpt: Boolean = false,
    ): Triple<Float, Float, Float> {
        val used = gnssUsedSatellites(strongGps, qualityOpt)
        if (used.isEmpty()) return Triple(0.9f, 1.3f, 1.6f)
        val high = strongGps || qualityOpt
        val meanElevation = used.map { it.elevation }.average().toFloat()
        val elevationPenalty = ((45f - meanElevation).coerceAtLeast(0f) / 45f) * 0.45f
        val base = if (high) 0.52f else 0.92f
        val hdop = (base + elevationPenalty).coerceIn(0.45f, 3.5f)
        val vdop = (hdop * 1.35f).coerceIn(0.65f, 5.0f)
        val pdop = kotlin.math.sqrt((hdop * hdop + vdop * vdop).toDouble()).toFloat()
            .coerceIn(0.7f, 6.0f)
        return Triple(hdop, vdop, pdop)
    }

    private fun gnssSummary(strongGps: Boolean, qualityOpt: Boolean = false): Triple<Int, Float, Float> {
        val used = gnssUsedSatellites(strongGps, qualityOpt)
        if (used.isEmpty()) return Triple(0, 30.0f, 38.0f)
        val mean = used.map { it.cn0 }.average().toFloat()
        return Triple(used.size, mean, used.maxOf { it.cn0 })
    }

    private fun gsaSatelliteIds(used: List<GnssSat>): String {
        return (0 until 12).joinToString(",") { idx ->
            used.getOrNull(idx)?.let { String.format(Locale.US, "%02d", it.svid) }.orEmpty()
        }
    }

    private fun buildGsvBody(talker: String, raw: String, state: GnssState): String? {
        val constellation = when (talker.uppercase(Locale.US)) {
            "GP" -> GnssStatus.CONSTELLATION_GPS
            "GB", "BD" -> GnssStatus.CONSTELLATION_BEIDOU
            "GA" -> GnssStatus.CONSTELLATION_GALILEO
            "GN" -> null
            else -> return null
        }
        val satellites = if (constellation == null) {
            state.satellites
        } else {
            state.satellites.filter { it.constellation == constellation }
        }
        if (satellites.isEmpty()) return null
        val fields = raw.trim().split(",")
        val page = fields.getOrNull(2)?.toIntOrNull() ?: 1
        val pageCount = ((satellites.size + 3) / 4).coerceAtLeast(1)
        if (page < 1 || page > pageCount) return null
        val subset = satellites.drop((page - 1) * 4).take(4)
        val tail = subset.joinToString("") { sat ->
            String.format(
                Locale.US,
                ",%02d,%02d,%03d,%02d",
                sat.svid,
                sat.elevation.roundToInt().coerceIn(0, 90),
                sat.azimuth.roundToInt().coerceIn(0, 359),
                sat.cn0.roundToInt().coerceIn(0, 99),
            )
        }
        return "${talker}GSV,$pageCount,$page,${satellites.size}$tail"
    }

    fun currentSatelliteCount(strongGps: Boolean = false, qualityOpt: Boolean = false): Int {
        return gnssState(strongGps, qualityOpt).usedCount
    }

    fun effectiveSpeed(motion: RouteMotionState, qualityOpt: Boolean = false): Float {
        if (motion.speedMps > 0.05f || !qualityOpt) return motion.speedMps
        val phase = sin(safeElapsedMs() / 2200.0)
        return (0.33 + phase * 0.11).toFloat().coerceIn(0.22f, 0.44f)
    }

    fun effectiveAltitude(rawAlt: Double, qualityOpt: Boolean = false): Double {
        if (!qualityOpt || abs(rawAlt) >= 0.5) return rawAlt
        return 24.5 + sin(safeElapsedMs() / 4000.0) * 0.4
    }

    fun effectiveBearing(rawBearing: Float, qualityOpt: Boolean = false): Float {
        if (!qualityOpt || rawBearing > 0.01f) return rawBearing
        val drift = (safeElapsedMs() / 1500.0) % 15.0
        return (18.0 + drift).toFloat()
    }

    fun effectiveAccuracy(
        snapshot: LocationSnapshot,
        provider: String = LocationManager.GPS_PROVIDER,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
    ): Float {
        if (strongGps) return 2.8f
        if (qualityOpt) return 3.6f
        val raw = snapshot.accuracy.coerceAtLeast(1.0f)
        return if (snapshot.isOverriddenFromCapture() ||
            provider == LocationManager.GPS_PROVIDER ||
            provider == "fused"
        ) {
            if (raw > 12.0f) 4.5f else raw.coerceIn(2.0f, 8.0f)
        } else {
            raw
        }
    }

    fun sampleCoords(
        snapshot: LocationSnapshot,
        motion: RouteMotionState? = null,
        provider: String = LocationManager.GPS_PROVIDER,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): DriftCoords {
        val motionState = motion ?: RouteNavigator.evaluate(snapshot, humanize = humanize)
        val baseAcc = effectiveAccuracy(snapshot, provider, strongGps, qualityOpt)
        if (!snapshot.enableJitter && !qualityOpt) {
            return DriftCoords(
                lat = motionState.latitude,
                lng = motionState.longitude,
                alt = motionState.altitude,
                accuracy = baseAcc,
            )
        }

        if (driftStates.size > MAX_CACHE_ENTRIES) {
            driftStates.clear()
        }
        val key = String.format(
            Locale.US,
            "%.6f,%.6f,%.1f",
            snapshot.latitude,
            snapshot.longitude,
            baseAcc,
        )
        val state = driftStates.computeIfAbsent(key) { DriftState() }
        val now = safeElapsedMs()
        synchronized(state) {
            if (now - state.lastUpdatedMs >= UPDATE_INTERVAL_MS || state.lastUpdatedMs == 0L) {
                val stepLat = random.nextGaussian() * 0.0000045
                val stepLng = random.nextGaussian() * 0.0000045
                val stepAlt = random.nextGaussian() * 0.14
                val stepAcc = random.nextGaussian().toFloat() * 0.25f

                state.dLat = (state.dLat * 0.82 + stepLat).coerceIn(-MAX_DRIFT_DEG, MAX_DRIFT_DEG)
                state.dLng = (state.dLng * 0.82 + stepLng).coerceIn(-MAX_DRIFT_DEG, MAX_DRIFT_DEG)
                state.dAlt = (state.dAlt * 0.82 + stepAlt).coerceIn(-0.35, 0.35)
                state.dAcc = (state.dAcc * 0.80f + stepAcc).coerceIn(-0.6f, 0.6f)
                state.lastUpdatedMs = now
            }
            var outLat = motionState.latitude + state.dLat
            var outLng = motionState.longitude + state.dLng
            val outAlt = effectiveAltitude(motionState.altitude + state.dAlt, qualityOpt)
            if (qualityOpt) {
                if (!state.lastOutLat.isNaN() && !state.lastOutLng.isNaN() &&
                    abs(outLat - state.lastOutLat) < 1e-8 && abs(outLng - state.lastOutLng) < 1e-8
                ) {
                    state.microStepPhase = (state.microStepPhase + 1) and 7
                    val step = 0.0000024 + (state.microStepPhase % 3) * 0.0000008
                    val signLat = if ((state.microStepPhase and 1) == 0) 1.0 else -1.0
                    val signLng = if ((state.microStepPhase and 2) == 0) 1.0 else -1.0
                    outLat += signLat * step
                    outLng += signLng * step
                }
                state.lastOutLat = outLat
                state.lastOutLng = outLng
            }
            val outAcc = when {
                strongGps -> (baseAcc + state.dAcc).coerceIn(1.8f, 3.8f)
                qualityOpt -> (baseAcc + state.dAcc).coerceIn(2.2f, 6.8f)
                else -> (baseAcc + state.dAcc).coerceAtLeast(1.5f)
            }
            return DriftCoords(
                lat = outLat,
                lng = outLng,
                alt = outAlt,
                accuracy = outAcc,
            )
        }
    }

    fun buildRealisticLocation(
        provider: String,
        snapshot: LocationSnapshot,
        stealth: Boolean = true,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): Location {
        val motion = RouteNavigator.evaluate(snapshot, humanize = humanize)
        val coords = sampleCoords(snapshot, motion, provider, strongGps, qualityOpt, humanize)
        val highQuality = strongGps || qualityOpt
        return Location(provider).apply {
            latitude = coords.lat
            longitude = coords.lng
            altitude = effectiveAltitude(coords.alt, qualityOpt)
            accuracy = coords.accuracy
            bearing = effectiveBearing(motion.bearingDeg, qualityOpt)
            speed = effectiveSpeed(motion, qualityOpt)
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = safeElapsedNanos()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                isMock = false
            }
            if (stealth || highQuality) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    verticalAccuracyMeters = if (highQuality) {
                        (coords.accuracy * 1.15f).coerceIn(2.0f, 4.5f)
                    } else {
                        (coords.accuracy * 1.35f).coerceAtLeast(2.0f)
                    }
                    speedAccuracyMetersPerSecond = if (highQuality) 0.25f else 0.45f
                    bearingAccuracyDegrees = if (highQuality) 5.0f else 12.0f
                }
                if (highQuality || provider == LocationManager.GPS_PROVIDER || provider == "fused") {
                    extras = Bundle().apply {
                        val summary = gnssSummary(strongGps, qualityOpt)
                        val (hdop, vdop, pdop) = gnssDop(strongGps, qualityOpt)
                        putInt("satellites", summary.first)
                        putFloat("meanCn0", summary.second)
                        putFloat("maxCn0", summary.third)
                        putFloat("hdop", hdop)
                        putFloat("vdop", vdop)
                        putFloat("pdop", pdop)
                    }
                }
            }
        }
    }

    fun sanitizeExtras(
        existing: Bundle?,
        provider: String?,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
    ): Bundle {
        val cleaned = if (existing != null) Bundle(existing) else Bundle()
        cleaned.remove("mockLocation")
        cleaned.remove("mock")
        cleaned.remove("isMock")
        if (strongGps || qualityOpt) {
            val summary = gnssSummary(strongGps, qualityOpt)
            val (hdop, vdop, pdop) = gnssDop(strongGps, qualityOpt)
            cleaned.putInt("satellites", summary.first)
            cleaned.putFloat("meanCn0", summary.second)
            cleaned.putFloat("maxCn0", summary.third)
            cleaned.putFloat("hdop", hdop)
            cleaned.putFloat("vdop", vdop)
            cleaned.putFloat("pdop", pdop)
        } else if ((provider == LocationManager.GPS_PROVIDER || provider == "fused") &&
            !cleaned.containsKey("satellites")
        ) {
            val summary = gnssSummary(false)
            val (hdop, vdop, pdop) = gnssDop(false)
            cleaned.putInt("satellites", currentSatelliteCount(false))
            cleaned.putFloat("meanCn0", summary.second)
            cleaned.putFloat("maxCn0", summary.third)
            cleaned.putFloat("hdop", hdop)
            cleaned.putFloat("vdop", vdop)
            cleaned.putFloat("pdop", pdop)
        }
        return cleaned
    }

    fun jitterRssi(
        baseDbm: Int,
        salt: Int,
        minDbm: Int = -115,
        maxDbm: Int = -25,
    ): Int {
        val slot = (safeElapsedMs() / 2000L).toDouble()
        val delta = (sin(slot * 0.9 + salt * 1.37) * 2.1).roundToInt().coerceIn(-2, 2)
        return (baseDbm + delta).coerceIn(minDbm, maxDbm)
    }

    fun rewriteNmea(
        raw: String,
        snapshot: LocationSnapshot,
        timeMs: Long = System.currentTimeMillis(),
        strongGps: Boolean = false,
        humanize: Boolean = false,
    ): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("$") || trimmed.length < 6) return raw

        val headerEnd = trimmed.indexOf(',')
        val header = if (headerEnd > 0) trimmed.substring(1, headerEnd) else trimmed.substring(1).substringBefore('*')
        if (header.length < 5) return raw

        val talker = header.substring(0, 2)
        val sentence = header.substring(2).uppercase(Locale.US)
        val isGsa = sentence == "GSA" && strongGps
        if (sentence != "GGA" && sentence != "RMC" && sentence != "GLL" &&
            !isGsa && sentence != "GSV"
        ) {
            return raw
        }

        val motion = RouteNavigator.evaluate(snapshot, timeMs, humanize = humanize)
        val coords = sampleCoords(snapshot, motion, strongGps = strongGps, humanize = humanize)
        val (latField, latHemi) = formatNmeaLat(coords.lat)
        val (lngField, lngHemi) = formatNmeaLng(coords.lng)
        val utcFmt = SimpleDateFormat("HHmmss.00", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val dateFmt = SimpleDateFormat("ddMMyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val dateObj = Date(timeMs)
        val utcTime = utcFmt.format(dateObj)
        val utcDate = dateFmt.format(dateObj)

        val body = when (sentence) {
            "GGA" -> {
                val sats = String.format(Locale.US, "%02d", currentSatelliteCount(strongGps))
                val hdop = String.format(Locale.US, "%.2f", gnssDop(strongGps).first)
                val alt = String.format(Locale.US, "%.1f", coords.alt)
                "${talker}GGA,$utcTime,$latField,$latHemi,$lngField,$lngHemi,1,$sats,$hdop,$alt,M,0.0,M,,"
            }
            "RMC" -> {
                val knots = String.format(Locale.US, "%.1f", motion.speedMps.coerceAtLeast(0f) * 1.943844f)
                val course = String.format(Locale.US, "%.1f", motion.bearingDeg.coerceIn(0f, 360f))
                "${talker}RMC,$utcTime,A,$latField,$latHemi,$lngField,$lngHemi,$knots,$course,$utcDate,,,A"
            }
            "GSA" -> {
                val ids = gsaSatelliteIds(gnssUsedSatellites(strongGps))
                val (hdop, vdop, pdop) = gnssDop(strongGps)
                "${talker}GSA,A,3,$ids,${String.format(Locale.US, "%.2f", pdop)}," +
                    "${String.format(Locale.US, "%.2f", hdop)}," +
                    "${String.format(Locale.US, "%.2f", vdop)}"
            }
            "GSV" -> {
                buildGsvBody(talker, raw, gnssState(strongGps)) ?: return raw
            }
            else -> {
                "${talker}GLL,$latField,$latHemi,$lngField,$lngHemi,$utcTime,A,A"
            }
        }
        val checksum = computeNmeaChecksum(body)
        return "$$body*$checksum\r\n"
    }

    /**
     * Minimal 2-sentence `$GPGGA` + `$GPRMC` fix pair for low-latency pre-GPS NMEA sync
     * (Baidu Location SDK `com.baidu.location.c.d` only parses `$GPGGA,` and `$GPRMC,`).
     */
    fun buildSyntheticFixNmeaPair(
        snapshot: LocationSnapshot,
        timeMs: Long = System.currentTimeMillis(),
        strongGps: Boolean = true,
        humanize: Boolean = false,
    ): List<String> = listOf(
        rewriteNmea("\$GPGGA,000000.00,0000.0000,N,00000.0000,E,1,12,0.8,0.0,M,0.0,M,,*00", snapshot, timeMs, strongGps, humanize),
        rewriteNmea("\$GPRMC,000000.00,A,0000.0000,N,00000.0000,E,0.0,0.0,010125,,,A*00", snapshot, timeMs, strongGps, humanize),
    )

    fun buildSyntheticNmeaSentences(
        snapshot: LocationSnapshot,
        timeMs: Long = System.currentTimeMillis(),
        strongGps: Boolean = true,
        humanize: Boolean = false,
    ): List<String> = buildList {
        addAll(buildSyntheticFixNmeaPair(snapshot, timeMs, strongGps, humanize))
        add(rewriteNmea("\$GNGGA,000000.00,0000.0000,N,00000.0000,E,1,12,0.8,0.0,M,0.0,M,,*00", snapshot, timeMs, strongGps, humanize))
        add(rewriteNmea("\$GNRMC,000000.00,A,0000.0000,N,00000.0000,E,0.0,0.0,010125,,,A*00", snapshot, timeMs, strongGps, humanize))
        if (strongGps) {
            add(rewriteNmea("\$GNGSA,A,3,02,03,04,05,06,07,08,09,10,11,12,13,1.0,0.6,0.8*00", snapshot, timeMs, true, humanize))
        }
        val state = gnssState(strongGps)
        val talkers = if (strongGps) listOf("GP", "GB", "GA") else listOf("GP", "GB")
        talkers.forEach { talker ->
            val count = when (talker) {
                "GP" -> state.satellites.count { it.constellation == GnssStatus.CONSTELLATION_GPS }
                "GB" -> state.satellites.count { it.constellation == GnssStatus.CONSTELLATION_BEIDOU }
                "GA" -> state.satellites.count { it.constellation == GnssStatus.CONSTELLATION_GALILEO }
                else -> 0
            }
            val pages = ((count + 3) / 4).coerceAtLeast(1)
            for (page in 1..pages) {
                add(
                    rewriteNmea(
                        "\$${talker}GSV,$pages,$page,00*00",
                        snapshot,
                        timeMs,
                        strongGps,
                        humanize,
                    ),
                )
            }
        }
    }

    fun computeNmeaChecksum(body: String): String {
        var xor = 0
        for (ch in body) {
            xor = xor xor (ch.code and 0xFF)
        }
        return String.format(Locale.US, "%02X", xor)
    }

    private fun formatNmeaLat(lat: Double): Pair<String, String> {
        val hemi = if (lat >= 0.0) "N" else "S"
        val a = abs(lat)
        val deg = a.toInt()
        val mins = (a - deg) * 60.0
        return String.format(Locale.US, "%02d%07.4f", deg, mins) to hemi
    }

    private fun formatNmeaLng(lng: Double): Pair<String, String> {
        val hemi = if (lng >= 0.0) "E" else "W"
        val a = abs(lng)
        val deg = a.toInt()
        val mins = (a - deg) * 60.0
        return String.format(Locale.US, "%03d%07.4f", deg, mins) to hemi
    }

    fun buildRealisticGnssStatus(strongGps: Boolean = false): GnssStatus? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val state = gnssState(strongGps)
            val builder = GnssStatus.Builder()
            state.satellites.forEach { sat ->
                builder.addSatellite(
                    sat.constellation,
                    sat.svid,
                    sat.cn0,
                    sat.elevation,
                    sat.azimuth,
                    true,
                    true,
                    sat.used,
                    true,
                    sat.carrierFrequency,
                    true,
                    (sat.cn0 - 1.5f).coerceAtLeast(33f),
                )
            }
            builder.build()
        }.getOrNull()
    }

    /**
     * Synthesizes a physically consistent [GnssMeasurementsEvent] (clock + per-satellite pseudorange
     * measurements) matching [gnssState], so apps checking raw GNSS measurements receive realistic
     * callbacks rather than zero-callback silence.
     */
    fun buildSyntheticGnssMeasurementsEvent(
        snapshot: LocationSnapshot,
        timestampMs: Long = System.currentTimeMillis(),
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): GnssMeasurementsEvent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val state = gnssState(strongGps, qualityOpt)
            val motion = RouteNavigator.evaluate(snapshot, timestampMs, humanize = humanize)
            val speedMps = effectiveSpeed(motion, qualityOpt).toDouble()
            val bearingRad = Math.toRadians(effectiveBearing(motion.bearingDeg, qualityOpt).toDouble())
            val tSec = safeElapsedMs() / 1000.0

            // GPS epoch = 1980-01-06T00:00:00Z (315964800000 ms) + 18 leap seconds.
            val gpsTimeNanos = (timestampMs - 315_964_800_000L + 18_000L) * 1_000_000L
            val clockTimeNanos = safeElapsedNanos()
            val fullBiasNanos = clockTimeNanos - gpsTimeNanos
            val weekNanos = 604_800_000_000_000L
            val gpsTowNanos = ((gpsTimeNanos % weekNanos) + weekNanos) % weekNanos

            val clock = GnssClock::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            HookBridge.callMethod(clock, "setTimeNanos", clockTimeNanos)
            HookBridge.callMethod(clock, "setFullBiasNanos", fullBiasNanos)
            HookBridge.callMethod(clock, "setBiasNanos", (random.nextGaussian() * 1.2).coerceIn(-4.0, 4.0))
            HookBridge.callMethod(clock, "setBiasUncertaintyNanos", if (strongGps || qualityOpt) 10.5 else 24.0)
            HookBridge.callMethod(clock, "setDriftNanosPerSecond", (random.nextGaussian() * 1.8).coerceIn(-6.0, 6.0))
            HookBridge.callMethod(clock, "setDriftUncertaintyNanosPerSecond", 4.5)
            HookBridge.callMethod(clock, "setHardwareClockDiscontinuityCount", 0)

            val measCtor = GnssMeasurement::class.java.getDeclaredConstructor().apply { isAccessible = true }
            val measurements = ArrayList<GnssMeasurement>(state.satellites.size)
            for (sat in state.satellites) {
                val m = measCtor.newInstance()
                val azRad = Math.toRadians(sat.azimuth.toDouble())
                // Typical MEO satellite light travel time: ~67..85 ms depending on elevation.
                val travelNanos = 68_000_000L + ((90.0 - sat.elevation.coerceIn(5f, 89f)) * 185_000.0).toLong()
                val rxSvTimeNanos = (gpsTowNanos - travelNanos + weekNanos) % weekNanos
                val doppler = sin(tSec * 0.045 + sat.svid * 0.9) * 380.0 -
                    speedMps * cos(azRad - bearingRad) * cos(Math.toRadians(sat.elevation.toDouble()))

                HookBridge.callMethod(m, "setSvid", sat.svid)
                HookBridge.callMethod(m, "setConstellationType", sat.constellation)
                HookBridge.callMethod(m, "setTimeOffsetNanos", 0.0)
                // CODE_LOCK (1) | BIT_SYNC (2) | SUBFRAME_SYNC (4) | TOW_DECODED (8) = 15
                HookBridge.callMethod(m, "setState", 15)
                HookBridge.callMethod(m, "setReceivedSvTimeNanos", rxSvTimeNanos)
                HookBridge.callMethod(m, "setReceivedSvTimeUncertaintyNanos", if (strongGps || qualityOpt) 16L else 38L)
                HookBridge.callMethod(m, "setCn0DbHz", sat.cn0.toDouble())
                HookBridge.callMethod(m, "setPseudorangeRateMetersPerSecond", doppler)
                HookBridge.callMethod(
                    m,
                    "setPseudorangeRateUncertaintyMetersPerSecond",
                    if (strongGps || qualityOpt) 0.08 else 0.22,
                )
                HookBridge.callMethod(m, "setAccumulatedDeltaRangeState", GnssMeasurement.ADR_STATE_VALID)
                HookBridge.callMethod(m, "setAccumulatedDeltaRangeMeters", 0.0)
                HookBridge.callMethod(m, "setAccumulatedDeltaRangeUncertaintyMeters", 0.025)
                HookBridge.callMethod(m, "setCarrierFrequencyHz", sat.carrierFrequency)
                HookBridge.callMethod(
                    m,
                    "setMultipathIndicator",
                    GnssMeasurement.MULTIPATH_INDICATOR_NOT_DETECTED,
                )
                measurements += m
            }

            GnssMeasurementsEvent.Builder()
                .setClock(clock)
                .setMeasurements(measurements)
                .build()
        }.getOrNull()
    }

    /**
     * International Standard Atmosphere barometric pressure (hPa) for a given altitude (meters),
     * with a gentle session-seeded sea-level offset and optional micro-drift for humanization.
     */
    fun barometricPressureHpa(
        altitudeMeters: Double,
        timeSec: Double,
        sessionSeed: Double = 0.0,
        humanize: Boolean = true,
    ): Float {
        val h = altitudeMeters.coerceIn(-500.0, 9000.0)
        val seaLevelOffset = if (humanize) {
            (HumanizeNoise.hash01(sessionSeed, 17.3) - 0.5) * 5.0
        } else {
            0.0
        }
        val base = (1013.25 + seaLevelOffset) * (1.0 - 2.25577e-5 * h).pow(5.25588)
        val microNoise = if (humanize) {
            sin(timeSec * 0.13 + sessionSeed) * 0.025 + sin(timeSec * 0.41 + sessionSeed * 0.7) * 0.012
        } else {
            0.0
        }
        return (base + microNoise).toFloat().coerceIn(300f, 1100f)
    }
}
