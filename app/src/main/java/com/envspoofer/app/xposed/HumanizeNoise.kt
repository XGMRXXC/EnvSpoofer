package com.envspoofer.app.xposed

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Shared deterministic "human-like" noise used by route, location, NMEA and sensor emulation.
 *
 * The same timestamp always produces the same values, so the location, NMEA and accelerometer
 * consumers stay coherent while the generated motion is no longer a perfectly periodic signal.
 *
 * Only used when the user has enabled the module's "拟人化 / humanize" option.
 */
object HumanizeNoise {

    /**
     * Deterministic hash in [0, 1).  Used for per-step and per-session variation without
     * constructing an RNG on every sensor callback.
     */
    fun hash01(seed: Double, salt: Double = 0.0): Double {
        val s = (seed % 1_000_000.0) / 1_000_000.0
        val x = sin(s * 12.9898 + salt * 78.233) * 43758.5453
        return (x - floor(x)).coerceIn(0.0, 1.0)
    }

    // Speed modulation: 1.0 +/- ~7.2%.  The integral below is the exact integral of speedFactor(),
    // so route distance remains continuous when the instantaneous speed changes.
    private const val SPEED_A1 = 0.040
    private const val SPEED_W1 = 0.63
    private const val SPEED_P1 = 0.40
    private const val SPEED_A2 = 0.022
    private const val SPEED_W2 = 1.37
    private const val SPEED_P2 = 1.10
    private const val SPEED_A3 = 0.010
    private const val SPEED_W3 = 2.71
    private const val SPEED_P3 = 2.20

    /** Multiplicative speed factor around 1.0. */
    fun speedFactor(timeSec: Double, seed: Double = 0.0): Double {
        return 1.0 +
            SPEED_A1 * sin(SPEED_W1 * timeSec + SPEED_P1 + seed * 0.17) +
            SPEED_A2 * sin(SPEED_W2 * timeSec + SPEED_P2 + seed * 0.31) +
            SPEED_A3 * sin(SPEED_W3 * timeSec + SPEED_P3 + seed * 0.53)
    }

    /**
     * Integral of [speedFactor] from 0 to [timeSec].
     * Used as `distance = baseSpeed * speedIntegral(elapsedSec)`.
     */
    fun speedIntegral(timeSec: Double, seed: Double = 0.0): Double {
        val p1 = SPEED_P1 + seed * 0.17
        val p2 = SPEED_P2 + seed * 0.31
        val p3 = SPEED_P3 + seed * 0.53
        return timeSec +
            SPEED_A1 / SPEED_W1 * (cos(p1) - cos(SPEED_W1 * timeSec + p1)) +
            SPEED_A2 / SPEED_W2 * (cos(p2) - cos(SPEED_W2 * timeSec + p2)) +
            SPEED_A3 / SPEED_W3 * (cos(p3) - cos(SPEED_W3 * timeSec + p3))
    }

    /**
     * Smooth lateral offset in metres from the route centre line.
     * Peak magnitude is about 1.1 m, i.e. a plausible GPS/lane-level wobble, not a lane change.
     */
    fun routeLateralOffsetMeters(timeSec: Double, seed: Double = 0.0): Double {
        return 0.65 * sin(timeSec * 0.37 + 0.7 + seed * 0.23) +
            0.35 * sin(timeSec * 0.93 + 1.4 + seed * 0.41) +
            0.15 * sin(timeSec * 2.17 + 2.1 + seed * 0.67)
    }

    /**
     * Slow cadence phase modulation.  Its derivative contributes roughly +/- 3-5 spm, which is
     * within normal stride-to-stride range instead of a metronome.
     */
    fun cadencePhaseModRad(timeSec: Double, salt: Double = 0.0): Double {
        return 0.35 * sin(timeSec * 0.71 + salt + 0.2) +
            0.16 * sin(timeSec * 1.57 + salt + 1.2)
    }

    /**
     * Per-step phase jitter.  Step index is derived from the base cadence, so it keeps some
     * irregularity in individual step timing without jumping to a new random sequence on every
     * sensor callback.
     */
    fun stepPhaseJitterRad(
        timeSec: Double,
        baseHz: Double,
        salt: Double = 0.0,
        sessionSeed: Double = 0.0,
    ): Double {
        val stepIndex = floor(timeSec * baseHz.coerceAtLeast(0.1))
        val jitterA = hash01(sessionSeed + stepIndex * 0.37, salt)
        val jitterB = hash01(sessionSeed * 1.7 - stepIndex * 0.61, salt + 13.0)
        val jitterC = hash01(sessionSeed * 0.31 + stepIndex * 1.13, salt + 29.0)
        return (jitterA - 0.5) * 0.14 +
            (jitterB - 0.5) * 0.09 +
            (jitterC - 0.5) * 0.04
    }

    /** Per-step amplitude multiplier, around 0.94..1.06. */
    fun stepAmplitudeJitter(sessionSeed: Double, timeSec: Double, baseHz: Double, salt: Double = 0.0): Double {
        val stepIndex = floor(timeSec * baseHz.coerceAtLeast(0.1))
        val jitter = hash01(sessionSeed + stepIndex * 0.53, salt + 41.0)
        return 0.94 + jitter * 0.12
    }

    /** Phase in radians for a periodic walk/run signal. */
    fun cadencePhase(
        baseHz: Double,
        timeSec: Double,
        humanize: Boolean,
        salt: Double = 0.0,
        sessionSeed: Double = 0.0,
    ): Double {
        val base = 2.0 * PI * baseHz * timeSec
        if (!humanize) return base
        return base +
            cadencePhaseModRad(timeSec, salt) +
            stepPhaseJitterRad(timeSec, baseHz, salt, sessionSeed)
    }

    // Smooth speed-range oscillation used when "真实运动" is off and the preset specifies a
    // min/max speed range.  The two frequencies are intentionally not harmonically related.
    private const val RANGE_W1 = 0.13
    private const val RANGE_W2 = 0.31
    private const val RANGE_W3 = 0.57
    private const val RANGE_MIX = 0.35
    private const val RANGE_MIX2 = 0.20

    private fun rangeFreqs(seed: Double): Triple<Double, Double, Double> {
        val w1 = (RANGE_W1 + (hash01(seed, 11.0) - 0.5) * 0.035).coerceAtLeast(0.03)
        val w2 = (RANGE_W2 + (hash01(seed, 17.0) - 0.5) * 0.07).coerceAtLeast(0.05)
        val w3 = (RANGE_W3 + (hash01(seed, 23.0) - 0.5) * 0.11).coerceAtLeast(0.08)
        return Triple(w1, w2, w3)
    }

    private fun rangeWave(timeSec: Double, seed: Double): Double {
        val (w1, w2, w3) = rangeFreqs(seed)
        val phase1 = seed * 0.11
        val phase2 = seed * 0.23
        val phase3 = seed * 0.37
        return (
            sin(w1 * timeSec + phase1) +
                RANGE_MIX * sin(w2 * timeSec + phase2) +
                RANGE_MIX2 * sin(w3 * timeSec + phase3)
            ) / (1.0 + RANGE_MIX + RANGE_MIX2)
    }

    private fun rangeWaveIntegral(timeSec: Double, seed: Double): Double {
        val (w1, w2, w3) = rangeFreqs(seed)
        val phase1 = seed * 0.11
        val phase2 = seed * 0.23
        val phase3 = seed * 0.37
        return (
            (cos(phase1) - cos(w1 * timeSec + phase1)) / w1 +
                RANGE_MIX * (cos(phase2) - cos(w2 * timeSec + phase2)) / w2 +
                RANGE_MIX2 * (cos(phase3) - cos(w3 * timeSec + phase3)) / w3
            ) / (1.0 + RANGE_MIX + RANGE_MIX2)
    }

    /** Instantaneous speed within [minSpeedMps, maxSpeedMps]. */
    fun rangeSpeedAt(
        timeSec: Double,
        minSpeedMps: Float,
        maxSpeedMps: Float,
        seed: Double = 0.0,
    ): Double {
        val lo = minOf(minSpeedMps, maxSpeedMps).toDouble()
        val hi = maxOf(minSpeedMps, maxSpeedMps).toDouble()
        val mid = (lo + hi) * 0.5
        val half = (hi - lo) * 0.5
        return mid + half * rangeWave(timeSec, seed)
    }

    /** Integral of [rangeSpeedAt] from 0 to [timeSec]. */
    fun rangeSpeedIntegral(
        timeSec: Double,
        minSpeedMps: Float,
        maxSpeedMps: Float,
        seed: Double = 0.0,
    ): Double {
        val lo = minOf(minSpeedMps, maxSpeedMps).toDouble()
        val hi = maxOf(minSpeedMps, maxSpeedMps).toDouble()
        val mid = (lo + hi) * 0.5
        val half = (hi - lo) * 0.5
        return mid * timeSec + half * rangeWaveIntegral(timeSec, seed)
    }

    /**
     * Phase offset that swings a run cadence between (centerSpm - halfRangeSpm) and
     * (centerSpm + halfRangeSpm).  Derivative of this term is 2*pi*deltaHz*sin(...).
     */
    fun cadenceRangePhase(
        timeSec: Double,
        halfRangeSpm: Double,
        salt: Double = 0.0,
        sessionSeed: Double = 0.0,
    ): Double {
        if (halfRangeSpm <= 0.0) return 0.0
        val deltaHz = halfRangeSpm / 60.0
        val w = (0.17 + (hash01(sessionSeed, 31.0) - 0.5) * 0.05).coerceAtLeast(0.05)
        val phase = salt + sessionSeed * 0.13
        return 2.0 * PI * deltaHz / w * (1.0 - cos(w * timeSec + phase))
    }
}
