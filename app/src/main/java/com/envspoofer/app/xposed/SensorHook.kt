package com.envspoofer.app.xposed

import android.hardware.Sensor
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

object SensorOrientationMath {

    /**
     * Keep the cadence center compatible with the average speed so stride length stays in a
     * plausible range.  The result is still clamped inside the user's min/max cadence range.
     */
    fun calibratedCadenceCenter(
        minSpm: Int,
        maxSpm: Int,
        averageSpeedMps: Float,
    ): Int {
        val lo = minOf(minSpm, maxSpm).coerceIn(50, 200)
        val hi = maxOf(minSpm, maxSpm).coerceIn(50, 200)
        val mid = (lo + hi) / 2.0
        if (averageSpeedMps <= 0.2f || hi <= lo) return mid.roundToInt().coerceIn(50, 200)
        val midHz = mid / 60.0
        val stride = averageSpeedMps.toDouble() / midHz
        val targetStride = when {
            stride > 1.35 -> 1.15
            stride < 0.65 -> 0.75
            else -> return mid.roundToInt().coerceIn(50, 200)
        }
        return (averageSpeedMps.toDouble() / targetStride * 60.0)
            .coerceIn(lo.toDouble(), hi.toDouble())
            .roundToInt()
            .coerceIn(50, 200)
    }

    fun shortestAngleDiffDeg(fromDeg: Float, toDeg: Float): Float {
        var diff = ((toDeg - fromDeg) % 360f + 540f) % 360f - 180f
        if (diff < -180f) diff += 360f
        return diff
    }

    fun humanizedHeadingDeg(
        baseHeadingDeg: Float,
        timeSec: Double,
        speedMps: Float,
        isMoving: Boolean,
        enabled: Boolean,
    ): Float {
        val normBase = ((baseHeadingDeg % 360f) + 360f) % 360f
        if (!enabled) return normBase
        val motionScale = if (isMoving && speedMps > 0.1f) 1.0 else 0.45
        val slowWander = sin(timeSec * 0.23) * 5.2 + cos(timeSec * 0.13 + 0.9) * 3.1
        val medSway = sin(timeSec * 0.71 + 0.4) * 2.4
        val stepSwing = if (isMoving && speedMps > 0.1f) sin(timeSec * 3.4) * 1.6 else 0.0
        val offset = ((slowWander + medSway + stepSwing) * motionScale).coerceIn(-14.0, 14.0)
        return ((normBase + offset.toFloat()) % 360f + 360f) % 360f
    }

    fun fillRotationVector(headingDeg: Float, out: FloatArray) {
        if (out.size < 3) return
        val rad = Math.toRadians(headingDeg.toDouble())
        val half = rad * 0.5
        out[0] = 0f
        out[1] = 0f
        out[2] = (-sin(half)).toFloat()
        if (out.size >= 4) {
            out[3] = cos(half).toFloat()
        }
        if (out.size >= 5) {
            out[4] = 0.05f
        }
    }

    fun fillMagneticField(headingDeg: Float, timeSec: Double, out: FloatArray) {
        if (out.size < 3) return
        val rad = Math.toRadians(headingDeg.toDouble())
        val noiseX = (sin(timeSec * 2.1) * 0.14).toFloat()
        val noiseY = (cos(timeSec * 1.7) * 0.14).toFloat()
        val noiseZ = (sin(timeSec * 1.3 + 0.6) * 0.12).toFloat()
        out[0] = (-35.0 * sin(rad)).toFloat() + noiseX
        out[1] = (35.0 * cos(rad)).toFloat() + noiseY
        out[2] = -35.0f + noiseZ
    }

    fun fillAccelerometer(
        speedMps: Float,
        isMoving: Boolean,
        timeSec: Double,
        out: FloatArray,
        humanize: Boolean = false,
        sessionSeed: Double = 0.0,
    ) {
        if (out.size < 3) return
        if (!isMoving || speedMps <= 0.1f) {
            out[0] = (sin(timeSec * 0.9) * 0.015).toFloat()
            out[1] = (cos(timeSec * 0.7) * 0.015).toFloat()
            out[2] = 9.80665f + (sin(timeSec * 1.1) * 0.02).toFloat()
            return
        }
        val baseHz = 1.6 + (speedMps.coerceIn(0.3f, 5.0f) * 0.35)
        val stepPhase = HumanizeNoise.cadencePhase(
            baseHz,
            timeSec,
            humanize,
            salt = 0.0,
            sessionSeed = sessionSeed,
        )
        val stridePhase = HumanizeNoise.cadencePhase(
            baseHz * 0.5,
            timeSec,
            humanize,
            salt = 1.3,
            sessionSeed = sessionSeed,
        )
        val ampMod = if (humanize) {
            (1.0 + 0.05 * sin(timeSec * 0.43) + 0.03 * cos(timeSec * 0.91)) *
                HumanizeNoise.stepAmplitudeJitter(sessionSeed, timeSec, baseHz, salt = 0.0)
        } else {
            1.0
        }
        val amp = ((0.18f + speedMps.coerceIn(0f, 3.0f) * 0.14f).coerceAtMost(0.65f) * ampMod)
        out[0] = (sin(stridePhase) * amp * 0.45f).toFloat()
        out[1] = (sin(stepPhase) * amp * 0.65f).toFloat()
        out[2] = 9.80665f + (cos(stepPhase) * amp).toFloat()
    }

    fun fillLinearAcceleration(
        speedMps: Float,
        isMoving: Boolean,
        timeSec: Double,
        out: FloatArray,
        humanize: Boolean = false,
        sessionSeed: Double = 0.0,
    ) {
        if (out.size < 3) return
        if (!isMoving || speedMps <= 0.1f) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
        }
        val baseHz = 1.6 + (speedMps.coerceIn(0.3f, 5.0f) * 0.35)
        val stepPhase = HumanizeNoise.cadencePhase(
            baseHz,
            timeSec,
            humanize,
            salt = 0.0,
            sessionSeed = sessionSeed,
        )
        val stridePhase = HumanizeNoise.cadencePhase(
            baseHz * 0.5,
            timeSec,
            humanize,
            salt = 1.3,
            sessionSeed = sessionSeed,
        )
        val ampMod = if (humanize) {
            (1.0 + 0.05 * sin(timeSec * 0.43) + 0.03 * cos(timeSec * 0.91)) *
                HumanizeNoise.stepAmplitudeJitter(sessionSeed, timeSec, baseHz, salt = 1.7)
        } else {
            1.0
        }
        val amp = ((0.18f + speedMps.coerceIn(0f, 3.0f) * 0.14f).coerceAtMost(0.65f) * ampMod)
        out[0] = (sin(stridePhase) * amp * 0.40f).toFloat()
        out[1] = (sin(stepPhase) * amp * 0.60f).toFloat()
        out[2] = (cos(stepPhase) * amp * 0.85f).toFloat()
    }

    fun fillGyroscope(
        currHeadingDeg: Float,
        prevHeadingDeg: Float,
        dtSec: Float,
        timeSec: Double,
        out: FloatArray,
    ) {
        if (out.size < 3) return
        val deltaDeg = shortestAngleDiffDeg(prevHeadingDeg, currHeadingDeg)
        val safeDt = dtSec.coerceIn(0.01f, 2.0f)
        val turnRateZ = if (kotlin.math.abs(deltaDeg) > 0.05f) {
            (-Math.toRadians(deltaDeg.toDouble()) / safeDt).toFloat().coerceIn(-3.0f, 3.0f)
        } else {
            0f
        }
        out[0] = (sin(timeSec * 1.9) * 0.008).toFloat()
        out[1] = (cos(timeSec * 1.4) * 0.008).toFloat()
        out[2] = turnRateZ + (sin(timeSec * 1.1 + 0.5) * 0.006).toFloat()
    }

    @Suppress("DEPRECATION")
    fun fillOrientation(headingDeg: Float, out: FloatArray) {
        if (out.size < 3) return
        out[0] = headingDeg
        out[1] = -5.0f
        out[2] = 0.0f
    }

    fun fillRunningLinearAcceleration(
        cadenceSpm: Int,
        timeSec: Double,
        humanize: Boolean,
        out: FloatArray,
        cadenceRangeSpm: Int = 0,
        sessionSeed: Double = 0.0,
        walking: Boolean = false,
        walkingWeight: Float = if (walking) 1f else 0f,
        strideMeters: Float = 0f,
        stepPhaseOverride: Double = Double.NaN,
        stridePhaseOverride: Double = Double.NaN,
    ) {
        if (out.size < 3) return
        if (cadenceSpm <= 0) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
        }
        val spm = cadenceSpm.coerceIn(50, 200)
        val halfRange = cadenceRangeSpm.coerceIn(0, 200).toDouble()
        val fStep = spm / 60.0
        val fStride = fStep * 0.5
        val intensity = ((spm - 50.0) / 150.0).coerceIn(0.0, 1.0)
        val ampMod = if (humanize) {
            (1.0 + 0.06 * sin(timeSec * 0.43) + 0.04 * cos(timeSec * 0.91)) *
                HumanizeNoise.stepAmplitudeJitter(sessionSeed, timeSec, fStep, salt = 5.0)
        } else {
            1.0
        }
        val gaitScale = 1.0 - 0.45 * walkingWeight.coerceIn(0f, 1f)
        val strideScale = if (strideMeters > 0.05f) {
            (strideMeters / 0.9f).coerceIn(0.75f, 1.25f)
        } else {
            1.0f
        }
        // When an explicit cadence range is present it owns the frequency variation, so the
        // extra humanize phase modulation is not allowed to push cadence outside the limits.
        val phaseHumanize = humanize && halfRange <= 0.0
        val generatedStepPhase = HumanizeNoise.cadencePhase(
            fStep,
            timeSec,
            phaseHumanize,
            salt = 0.0,
            sessionSeed = sessionSeed,
        ) + HumanizeNoise.cadenceRangePhase(
            timeSec,
            halfRange,
            salt = 0.0,
            sessionSeed = sessionSeed,
        )
        val generatedStridePhase = HumanizeNoise.cadencePhase(
            fStride,
            timeSec,
            phaseHumanize,
            salt = 1.3,
            sessionSeed = sessionSeed,
        ) + HumanizeNoise.cadenceRangePhase(
            timeSec,
            halfRange * 0.5,
            salt = 1.3,
            sessionSeed = sessionSeed,
        )
        val stepPhase = if (stepPhaseOverride.isNaN()) generatedStepPhase else stepPhaseOverride
        val stridePhase = if (stridePhaseOverride.isNaN()) generatedStridePhase else stridePhaseOverride
        val stepNumber = floor(abs(stepPhase) / Math.PI).toLong()
        val sideScale = if ((stepNumber and 1L) == 0L) 1.0f else 0.985f

        val xAmp = (1.0 + 1.8 * intensity) * ampMod * gaitScale * strideScale * sideScale
        val yAmp = (1.6 + 2.8 * intensity) * ampMod * gaitScale * strideScale * sideScale
        val zAmp = (2.4 + 4.4 * intensity) * ampMod * gaitScale * strideScale * sideScale

        out[0] = (xAmp * (0.80 * sin(stridePhase + 0.35) + 0.20 * cos(stepPhase))).toFloat()
        out[1] = (yAmp * (0.65 * sin(stepPhase + 0.85) + 0.35 * sin(stridePhase))).toFloat()
        val strikeBase = sin(stepPhase)
        val contactStrike = if (strikeBase > 0.0) {
            strikeBase * strikeBase * strikeBase * strikeBase * strikeBase * strikeBase
        } else {
            0.0
        }
        out[2] = (zAmp * (0.78 * sin(stepPhase) + 0.28 * sin(2.0 * stepPhase - 0.55)) +
            zAmp * 0.16 * contactStrike).toFloat()
    }

    fun fillRunningAccelerometer(
        cadenceSpm: Int,
        timeSec: Double,
        humanize: Boolean,
        out: FloatArray,
        cadenceRangeSpm: Int = 0,
        sessionSeed: Double = 0.0,
        walking: Boolean = false,
        walkingWeight: Float = if (walking) 1f else 0f,
        strideMeters: Float = 0f,
        stepPhaseOverride: Double = Double.NaN,
        stridePhaseOverride: Double = Double.NaN,
    ) {
        if (out.size < 3) return
        fillRunningLinearAcceleration(
            cadenceSpm = cadenceSpm,
            timeSec = timeSec,
            humanize = humanize,
            out = out,
            cadenceRangeSpm = cadenceRangeSpm,
            sessionSeed = sessionSeed,
            walking = walking,
            walkingWeight = walkingWeight,
            strideMeters = strideMeters,
            stepPhaseOverride = stepPhaseOverride,
            stridePhaseOverride = stridePhaseOverride,
        )
        out[2] += 9.80665f
    }

    fun fillRunningGyroscope(
        currHeadingDeg: Float,
        prevHeadingDeg: Float,
        dtSec: Float,
        cadenceSpm: Int,
        timeSec: Double,
        humanize: Boolean,
        out: FloatArray,
        cadenceRangeSpm: Int = 0,
        sessionSeed: Double = 0.0,
        walking: Boolean = false,
        walkingWeight: Float = if (walking) 1f else 0f,
        strideMeters: Float = 0f,
        stridePhaseOverride: Double = Double.NaN,
    ) {
        if (out.size < 3) return
        if (cadenceSpm <= 0) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
        }
        val deltaDeg = shortestAngleDiffDeg(prevHeadingDeg, currHeadingDeg)
        val safeDt = dtSec.coerceIn(0.01f, 2.0f)
        val turnRateZ = if (kotlin.math.abs(deltaDeg) > 0.05f) {
            (-Math.toRadians(deltaDeg.toDouble()) / safeDt).toFloat().coerceIn(-3.0f, 3.0f)
        } else {
            0f
        }
        val spm = cadenceSpm.coerceIn(50, 200)
        val halfRange = cadenceRangeSpm.coerceIn(0, 200).toDouble()
        val fStride = (spm / 60.0) * 0.5
        val intensity = ((spm - 50.0) / 150.0).coerceIn(0.0, 1.0)
        val ampMod = if (humanize) {
            (1.0 + 0.07 * sin(timeSec * 0.51)) *
                HumanizeNoise.stepAmplitudeJitter(sessionSeed, timeSec, fStride, salt = 9.0)
        } else {
            1.0
        }
        val gaitScale = 1.0 - 0.45 * walkingWeight.coerceIn(0f, 1f)
        val strideScale = if (strideMeters > 0.05f) {
            (strideMeters / 0.9f).coerceIn(0.75f, 1.25f)
        } else {
            1.0f
        }
        val phaseHumanize = humanize && halfRange <= 0.0
        val generatedStridePhase = HumanizeNoise.cadencePhase(
            fStride,
            timeSec,
            phaseHumanize,
            salt = 2.1,
            sessionSeed = sessionSeed,
        ) + HumanizeNoise.cadenceRangePhase(
            timeSec,
            halfRange * 0.5,
            salt = 2.1,
            sessionSeed = sessionSeed,
        )
        val stridePhase = if (stridePhaseOverride.isNaN()) generatedStridePhase else stridePhaseOverride

        out[0] = ((0.55 + 1.15 * intensity) * ampMod * gaitScale * strideScale * cos(stridePhase)).toFloat()
        out[1] = ((0.30 + 0.65 * intensity) * ampMod * gaitScale * strideScale * sin(stridePhase + 0.6)).toFloat()
        out[2] = turnRateZ + ((0.22 + 0.48 * intensity) * ampMod * gaitScale * strideScale * sin(stridePhase + 1.2)).toFloat()
    }
}

object SensorHook {

    private val handleToType = ConcurrentHashMap<Int, Int>()

    @Volatile
    private var prevHeadingDeg: Float? = null

    @Volatile
    private var prevHeadingTimeMs: Long = 0L

    fun install(pkg: String, cl: ClassLoader) {
        val queueClass = HookBridge.findClassIfExists(
            "android.hardware.SystemSensorManager\$SensorEventQueue",
            cl,
        ) ?: return

        HookBridge.hookAllMethods(queueClass, "dispatchSensorEvent", before = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val snap = cfg.profile.location
            val hasRouteSim = cfg.routeSensorSimEnabled && snap.isRoute && snap.routePoints.size >= 2
            val needsNeutralStrict = cfg.isFallbackBlocked && cfg.strictIsolation && (cfg.routeSensorSimEnabled || cfg.runSimEnabled)
            if (!hasRouteSim && !cfg.runSimEnabled && !needsNeutralStrict) return@hookAllMethods

            val handle = ctx.args.getOrNull(0) as? Int ?: return@hookAllMethods
            val values = ctx.args.getOrNull(1) as? FloatArray ?: return@hookAllMethods
            val sensorType = resolveSensorType(ctx.thisObject, handle) ?: return@hookAllMethods
            if (needsNeutralStrict) {
                fillNeutralValues(sensorType, values)
                return@hookAllMethods
            }

            val nowMs = System.currentTimeMillis()
            val motion = RouteNavigator.evaluate(snap, nowMs, humanize = cfg.humanizeEnabled)
            val baseHeading = if (snap.isRoute && snap.routePoints.size >= 2) motion.bearingDeg else snap.bearing
            val isMovingForHeading = (snap.isRoute && motion.isMoving) || cfg.runSimEnabled
            val speedForHeading = if (cfg.runSimEnabled && motion.speedMps < 1.0f) 2.5f else motion.speedMps
            val timeSec = try {
                SystemClock.elapsedRealtime() / 1000.0
            } catch (_: Throwable) {
                nowMs / 1000.0
            }
            val sessionSeed = if (snap.routeStartTimeMs > 0L) {
                (snap.routeStartTimeMs / 1000.0) % 86400.0
            } else {
                timeSec
            }
            val walkingGait = cfg.runSimEnabled && motion.speedMps < 1.8f
            val cadenceMin = cfg.runCadenceMinSpm.coerceIn(50, 200)
            val cadenceMax = cfg.runCadenceMaxSpm.coerceIn(50, 200).coerceAtLeast(cadenceMin)
            val referenceSpeed = if (snap.isRoute) snap.routeSpeedMps else motion.speedMps
            val cadenceCenter = SensorOrientationMath.calibratedCadenceCenter(
                cadenceMin,
                cadenceMax,
                referenceSpeed,
            )
            val cadenceHalfRange = minOf(
                cadenceCenter - cadenceMin,
                cadenceMax - cadenceCenter,
            ).coerceAtLeast(0)
            val cadencePlan = if (cfg.runSimEnabled && snap.realSportEnabled) {
                CadencePlans.build(
                    snapshot = snap,
                    humanize = cfg.humanizeEnabled,
                    fallbackMinSpm = cadenceMin,
                    fallbackMaxSpm = cadenceMax,
                )
            } else {
                null
            }
            val cadenceCursor = cadencePlan?.let { plan ->
                val startMs = if (snap.routeStartTimeMs > 0L) snap.routeStartTimeMs else nowMs
                val elapsedSec = (nowMs - startMs).coerceAtLeast(0L) / 1000.0
                plan.cursorAt(elapsedSec)
            }
            val cadenceNow = cadenceCursor?.cadenceSpm ?: cadenceCenter.toDouble()
            val cadenceNowInt = if (cadenceCursor != null) {
                cadenceNow.roundToInt().coerceIn(0, 200)
            } else {
                cadenceCenter
            }
            val cadenceHalfForFill = if (cadenceCursor != null) 0 else cadenceHalfRange
            val stepPhaseOverride = cadenceCursor?.stepPhaseRad ?: Double.NaN
            val stridePhaseOverride = cadenceCursor?.stridePhaseRad ?: Double.NaN
            val walkingWeight = ((2.1f - motion.speedMps) / 0.6f).coerceIn(0f, 1f)
            val strideMeters = if (cadenceNow > 0.1) {
                (motion.speedMps / (cadenceNow / 60.0)).toFloat().coerceIn(0.35f, 2.5f)
            } else {
                0f
            }
            val heading = SensorOrientationMath.humanizedHeadingDeg(
                baseHeadingDeg = baseHeading,
                timeSec = timeSec,
                speedMps = speedForHeading,
                isMoving = isMovingForHeading,
                enabled = cfg.humanizeEnabled,
            )

            when (sensorType) {
                Sensor.TYPE_ROTATION_VECTOR,
                Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR,
                Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    SensorOrientationMath.fillRotationVector(heading, values)
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    SensorOrientationMath.fillMagneticField(heading, timeSec, values)
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    if (cfg.runSimEnabled) {
                        SensorOrientationMath.fillRunningAccelerometer(
                            cadenceNowInt,
                            timeSec,
                            cfg.humanizeEnabled,
                            values,
                            cadenceRangeSpm = cadenceHalfForFill,
                            sessionSeed = sessionSeed,
                            walking = walkingGait,
                            walkingWeight = walkingWeight,
                            strideMeters = strideMeters,
                            stepPhaseOverride = stepPhaseOverride,
                            stridePhaseOverride = stridePhaseOverride,
                        )
                    } else {
                        SensorOrientationMath.fillAccelerometer(
                            motion.speedMps,
                            motion.isMoving,
                            timeSec,
                            values,
                            humanize = cfg.humanizeEnabled,
                            sessionSeed = sessionSeed,
                        )
                    }
                }
                Sensor.TYPE_GRAVITY -> {
                    if (cfg.runSimEnabled && values.size >= 3) {
                        values[0] = 0f
                        values[1] = 0f
                        values[2] = 9.80665f
                    } else {
                        SensorOrientationMath.fillAccelerometer(
                            motion.speedMps,
                            motion.isMoving,
                            timeSec,
                            values,
                            humanize = cfg.humanizeEnabled,
                            sessionSeed = sessionSeed,
                        )
                    }
                }
                Sensor.TYPE_LINEAR_ACCELERATION -> {
                    if (cfg.runSimEnabled) {
                        SensorOrientationMath.fillRunningLinearAcceleration(
                            cadenceNowInt,
                            timeSec,
                            cfg.humanizeEnabled,
                            values,
                            cadenceRangeSpm = cadenceHalfForFill,
                            sessionSeed = sessionSeed,
                            walking = walkingGait,
                            walkingWeight = walkingWeight,
                            strideMeters = strideMeters,
                            stepPhaseOverride = stepPhaseOverride,
                            stridePhaseOverride = stridePhaseOverride,
                        )
                    } else {
                        SensorOrientationMath.fillLinearAcceleration(
                            motion.speedMps,
                            motion.isMoving,
                            timeSec,
                            values,
                            humanize = cfg.humanizeEnabled,
                            sessionSeed = sessionSeed,
                        )
                    }
                }
                Sensor.TYPE_GYROSCOPE -> {
                    val prev = prevHeadingDeg ?: heading
                    val dt = if (prevHeadingTimeMs > 0L) {
                        ((nowMs - prevHeadingTimeMs).coerceAtLeast(10L)) / 1000.0f
                    } else {
                        0.05f
                    }
                    if (cfg.runSimEnabled) {
                        SensorOrientationMath.fillRunningGyroscope(
                            currHeadingDeg = heading,
                            prevHeadingDeg = prev,
                            dtSec = dt,
                            cadenceSpm = cadenceNowInt,
                            timeSec = timeSec,
                            humanize = cfg.humanizeEnabled,
                            out = values,
                            cadenceRangeSpm = cadenceHalfForFill,
                            sessionSeed = sessionSeed,
                            walking = walkingGait,
                            walkingWeight = walkingWeight,
                            strideMeters = strideMeters,
                            stridePhaseOverride = stridePhaseOverride,
                        )
                    } else {
                        SensorOrientationMath.fillGyroscope(heading, prev, dt, timeSec, values)
                    }
                    prevHeadingDeg = heading
                    prevHeadingTimeMs = nowMs
                }
                @Suppress("DEPRECATION")
                Sensor.TYPE_ORIENTATION -> {
                    SensorOrientationMath.fillOrientation(heading, values)
                }
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun fillNeutralValues(sensorType: Int, values: FloatArray) {
        when (sensorType) {
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR,
            Sensor.TYPE_GAME_ROTATION_VECTOR -> SensorOrientationMath.fillRotationVector(0f, values)
            Sensor.TYPE_MAGNETIC_FIELD -> if (values.size >= 3) {
                values[0] = 0f
                values[1] = 35f
                values[2] = -35f
            }
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GRAVITY -> if (values.size >= 3) {
                values[0] = 0f
                values[1] = 0f
                values[2] = 9.80665f
            }
            Sensor.TYPE_LINEAR_ACCELERATION,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_ORIENTATION -> if (values.size >= 3) {
                values[0] = 0f
                values[1] = 0f
                values[2] = 0f
            }
        }
    }

    private fun resolveSensorType(queue: Any?, handle: Int): Int? {
        handleToType[handle]?.let { return it }
        val q = queue ?: return null
        val manager = runCatching { HookBridge.getObjectField(q, "mManager") }.getOrNull() ?: return null
        val sensor = runCatching { HookBridge.callMethod(manager, "getSensorByHandle", handle) as? Sensor }.getOrNull()
            ?: return null
        val type = sensor.type
        handleToType[handle] = type
        return type
    }
}
