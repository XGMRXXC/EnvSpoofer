package com.envspoofer.app.ui.util

import java.util.Locale
import kotlin.math.roundToInt

object PaceFormat {

    fun paceSecondsPerKm(speedMps: Float): Float {
        if (speedMps <= 0.01f) return 0f
        return 1000f / speedMps
    }

    fun formatPace(speedMps: Float): String {
        if (speedMps <= 0.01f) return "--:--/km"
        return formatPaceShort(speedMps) + "/km"
    }

    fun formatPaceShort(speedMps: Float): String {
        if (speedMps <= 0.01f) return "--:--"
        val totalSeconds = paceSecondsPerKm(speedMps).roundToInt().coerceAtLeast(1)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    fun formatPaceRange(speedMinMps: Float, speedMaxMps: Float): String {
        val lo = minOf(speedMinMps, speedMaxMps).coerceAtLeast(0f)
        val hi = maxOf(speedMinMps, speedMaxMps).coerceAtLeast(0f)
        if (hi - lo <= 0.01f) return formatPace(hi)
        // A higher speed means a smaller (faster) pace number.
        return formatPaceShort(hi) + "-" + formatPaceShort(lo) + "/km"
    }
}
