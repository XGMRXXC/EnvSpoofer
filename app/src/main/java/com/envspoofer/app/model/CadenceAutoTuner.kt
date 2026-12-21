package com.envspoofer.app.model

import kotlin.math.roundToInt

data class CadenceRange(
    val minSpm: Int,
    val maxSpm: Int,
)

/**
 * Automatic cadence suggestions for real-sport routes.
 *
 * Walking speeds use a walking cadence range; running speeds move toward 150-180 spm.  The
 * suggested range is widened by the fastest/slowest segments of the selected real-sport presets,
 * plus a small margin for terrain and finish/turn variation.
 */
object CadenceAutoTuner {

    fun targetSpm(speedMps: Float): Double {
        val speed = speedMps.coerceIn(0.0f, 30.0f).toDouble()
        if (speed <= 0.15) return 0.0
        val walk = (88.0 + speed * 22.0).coerceIn(85.0, 128.0)
        val run = (150.0 + (speed - 2.0) * 10.0).coerceIn(145.0, 200.0)
        return when {
            speed <= 1.3 -> walk
            speed >= 2.2 -> run
            else -> {
                val t = ((speed - 1.3) / 0.9).coerceIn(0.0, 1.0)
                walk * (1.0 - t) + run * t
            }
        }
    }

    fun recommendedRange(averageSpeedMps: Float, presetIds: List<String>?): CadenceRange {
        val average = averageSpeedMps.coerceIn(0.3f, 30.0f)
        val relative = RealSportPresets.relativeSpeedRange(presetIds)
        val minSpeed = (average * relative.start * 0.85).coerceAtLeast(0.2)
        val maxSpeed = (average * relative.endInclusive * 1.15).coerceAtMost(30.0)
        var lo = targetSpm(minSpeed.toFloat()) - 3.0
        var hi = targetSpm(maxSpeed.toFloat()) + 3.0
        if (hi - lo < 12.0) {
            val mid = (lo + hi) / 2.0
            lo = mid - 6.0
            hi = mid + 6.0
        }
        val minSpm = lo.roundToInt().coerceIn(50, 200)
        val maxSpm = hi.roundToInt().coerceIn(minSpm, 200)
        return CadenceRange(minSpm, maxSpm)
    }

    fun effectiveRange(
        averageSpeedMps: Float,
        presetIds: List<String>?,
        autoAdjusted: Boolean,
        fallbackMin: Int,
        fallbackMax: Int,
    ): CadenceRange {
        if (autoAdjusted) return recommendedRange(averageSpeedMps, presetIds)
        val lo = minOf(fallbackMin, fallbackMax).coerceIn(50, 200)
        val hi = maxOf(fallbackMin, fallbackMax).coerceIn(50, 200)
        return CadenceRange(lo, hi)
    }
}
