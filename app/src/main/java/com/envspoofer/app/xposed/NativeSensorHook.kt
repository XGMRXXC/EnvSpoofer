package com.envspoofer.app.xposed

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.envspoofer.app.root.RootSensorDaemon
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.floor
import kotlin.math.roundToInt
import java.util.concurrent.atomic.AtomicInteger

object NativeSensorHook {

    private const val MODULE_PACKAGE = "com.envspoofer.app"
    private const val LIB_NAME = "envsensorhook"
    private const val FEED_INTERVAL_MS = 20L
    private const val RETRY_INTERVAL_MS = 2000L
    private const val MAX_RETRY_ATTEMPTS = 30
    private const val MAX_PROFILES = 16
    private const val FLOATS_PER_PROFILE = 21

    private val started = AtomicBoolean(false)
    private val libLoaded = AtomicBoolean(false)
    private val wasActive = AtomicBoolean(false)
    private val loggedFirstActive = AtomicBoolean(false)
    private val stepHandlesRegistered = AtomicBoolean(false)
    private val stepKeepAliveActive = AtomicBoolean(false)
    private val stepKeepAliveListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {}
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "EnvSpoofer-SysSensorFeed").apply { isDaemon = true }
    }

    @Volatile
    private var retryFuture: ScheduledFuture<*>? = null

    @Volatile
    private var feedFuture: ScheduledFuture<*>? = null

    @JvmStatic
    external fun nativeInstall(): Int

    @JvmStatic
    external fun nativeUninstall(): Int

    fun shutdownForHotReload(uninstallNative: Boolean = true) {
        retryFuture?.cancel(false)
        retryFuture = null
        feedFuture?.cancel(false)
        feedFuture = null
        updateStepWakeupKeepAlive(false)
        if (uninstallNative) {
            runCatching { nativeUninstall() }
        } else if (libLoaded.get()) {
            runCatching {
                nativeUpdateState(
                    active = false,
                    applyToAll = false,
                    defaultProfileIndex = -1,
                    profileCount = 0,
                    packedProfiles = FloatArray(0),
                    profileStepCounts = LongArray(0),
                    profileStepActive = BooleanArray(0),
                    allowPackages = emptyArray(),
                    allowProfileIndices = IntArray(0),
                    denyPackages = emptyArray(),
                    strictIsolation = false,
                    strictAll = false,
                    strictAllowPackages = emptyArray(),
                )
            }
        }
        wasActive.set(false)
        started.set(false)
        runCatching { scheduler.shutdownNow() }
    }

    @JvmStatic
    external fun nativeSetStepHandles(
        counterHandles: IntArray,
        detectorHandles: IntArray,
    )

    @JvmStatic
    external fun nativeUpdateState(
        active: Boolean,
        applyToAll: Boolean,
        defaultProfileIndex: Int,
        profileCount: Int,
        packedProfiles: FloatArray,
        profileStepCounts: LongArray,
        profileStepActive: BooleanArray,
        allowPackages: Array<String>,
        allowProfileIndices: IntArray,
        denyPackages: Array<String>,
        strictIsolation: Boolean,
        strictAll: Boolean,
        strictAllowPackages: Array<String>,
    )

    private fun resolveSystemSensorManager(): SensorManager? {
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val thread = HookBridge.callStaticMethod(at, "currentActivityThread") ?: return@runCatching null
            val sysCtx = HookBridge.callMethod(thread, "getSystemContext") as? Context ?: return@runCatching null
            sysCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        }.getOrNull()
    }

    /**
     * Keeps SensorService::threadLoop waking at ~5 Hz (SENSOR_DELAY_NORMAL) while step simulation
     * is active, so apps listening ONLY to TYPE_STEP_COUNTER / TYPE_STEP_DETECTOR still receive
     * synthetic step injections even when the phone is stationary and no other continuous sensor
     * is registered. Package "android" is skipped by isIgnoredSystemPackage() in native code.
     */
    private fun updateStepWakeupKeepAlive(shouldBeActive: Boolean) {
        if (shouldBeActive) {
            if (!stepKeepAliveActive.compareAndSet(false, true)) return
            val sm = resolveSystemSensorManager()
            val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val ok = if (sm != null && accel != null) {
                runCatching {
                    sm.registerListener(stepKeepAliveListener, accel, SensorManager.SENSOR_DELAY_NORMAL)
                }.getOrDefault(false)
            } else {
                false
            }
            if (!ok) {
                stepKeepAliveActive.set(false)
            }
        } else {
            if (!stepKeepAliveActive.compareAndSet(true, false)) return
            runCatching {
                resolveSystemSensorManager()?.unregisterListener(stepKeepAliveListener)
            }
        }
    }

    private fun tryRegisterStepSensorHandles() {
        if (stepHandlesRegistered.get()) return
        runCatching {
            val sm = resolveSystemSensorManager() ?: return
            val getHandleMethod = Sensor::class.java.getDeclaredMethod("getHandle").apply {
                isAccessible = true
            }
            val counterHandles = sm.getSensorList(Sensor.TYPE_STEP_COUNTER)
                .mapNotNull { runCatching { (getHandleMethod.invoke(it) as? Int) }.getOrNull() }
                .distinct()
                .toIntArray()
            val detectorHandles = sm.getSensorList(Sensor.TYPE_STEP_DETECTOR)
                .mapNotNull { runCatching { (getHandleMethod.invoke(it) as? Int) }.getOrNull() }
                .distinct()
                .toIntArray()
            if (counterHandles.isNotEmpty() || detectorHandles.isNotEmpty()) {
                nativeSetStepHandles(counterHandles, detectorHandles)
                stepHandlesRegistered.set(true)
                HookBridge.log(
                    "NativeSensorHook step handles: counter=${counterHandles.joinToString()} detector=${detectorHandles.joinToString()}",
                )
            }
        }
    }

    @JvmStatic
    fun markNativePreRegistered() {
        libLoaded.set(true)
    }

    fun loadNativeLibrary(logFailure: Boolean = true): Boolean {
        if (libLoaded.get()) return true

        val errors = mutableListOf<String>()

        if (runCatching { System.loadLibrary(LIB_NAME); true }
                .onFailure { errors += "loadLibrary=${it.message}" }
                .getOrDefault(false)
        ) {
            libLoaded.set(true)
            return true
        }

        val clPath = runCatching {
            val cl = NativeSensorHook::class.java.classLoader
            val m = cl?.javaClass?.methods?.firstOrNull {
                it.name == "findLibrary" && it.parameterCount == 1
            }
            m?.invoke(cl, LIB_NAME) as? String
        }.getOrNull()
        if (!clPath.isNullOrBlank()) {
            if (tryLoadPath(clPath, errors)) return true
        }

        for (candidate in collectCandidateSoPaths()) {
            if (tryLoadPath(candidate, errors)) return true
        }

        if (logFailure) {
            HookBridge.log("NativeSensorHook load failed: ${errors.distinct().joinToString(" | ")}")
        }
        return false
    }

    private fun tryLoadPath(path: String, errors: MutableList<String>): Boolean {
        if (!path.contains("!/")) {
            val file = File(path)
            if (!file.exists()) return false
        }
        return runCatching {
            System.load(path)
            libLoaded.set(true)
            HookBridge.log("NativeSensorHook loaded from $path")
            true
        }.onFailure { err ->
            errors += "$path->${err.message}"
        }.getOrDefault(false)
    }

    fun installInSystemServer(): Boolean {
        if (!started.compareAndSet(false, true)) return true

        val attempts = AtomicInteger(0)
        retryFuture = scheduler.scheduleWithFixedDelay(
            {
                val attempt = attempts.incrementAndGet()
                val shouldLog = (attempt == 1 || attempt == 5)
                if (!loadNativeLibrary(logFailure = shouldLog)) {
                    if (attempt >= MAX_RETRY_ATTEMPTS) {
                        HookBridge.log("NativeSensorHook gave up loading after $attempt attempts")
                        retryFuture?.cancel(false)
                    }
                    return@scheduleWithFixedDelay
                }

                val rc = runCatching { nativeInstall() }.getOrElse { err ->
                    HookBridge.log("NativeSensorHook nativeInstall threw: $err")
                    -99
                }
                if (rc == 0) {
                    HookBridge.log("NativeSensorHook nativeInstall rc=0 (attempt=$attempt)")
                    retryFuture?.cancel(false)
                    startFeedLoop()
                } else if (shouldLog || attempt >= MAX_RETRY_ATTEMPTS) {
                    HookBridge.log("NativeSensorHook nativeInstall rc=$rc (attempt=$attempt)")
                    if (attempt >= MAX_RETRY_ATTEMPTS) {
                        retryFuture?.cancel(false)
                    }
                }
            },
            0L,
            RETRY_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
        return true
    }

    private fun startFeedLoop() {
        val prevHeadings = HashMap<String, Float>()
        val prevHeadingTimes = HashMap<String, Long>()
        val profileStepAccum = HashMap<String, Double>()
        val profileLastRealPhaseSteps = HashMap<String, Double>()
        val profileTotalSteps = HashMap<String, Long>()
        val accel = FloatArray(3)
        val gyro = FloatArray(3)
        val mag = FloatArray(3)
        val rotVec = FloatArray(5)
        val orientation = FloatArray(3)
        val linearAccel = FloatArray(3)
        var stepHandleProbeTick = 0

        feedFuture = scheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    if (!stepHandlesRegistered.get() && (stepHandleProbeTick++ % 50 == 0)) {
                        tryRegisterStepSensorHandles()
                    }
                    val state = HookConfigReader.getState()
                    val plan = RootSensorDaemon.buildSensorTargetPlan(state)
                    if (state == null || plan == null) {
                        if (wasActive.compareAndSet(true, false)) {
                            loggedFirstActive.set(false)
                            updateStepWakeupKeepAlive(false)
                            nativeUpdateState(
                                active = false,
                                applyToAll = false,
                                defaultProfileIndex = -1,
                                profileCount = 0,
                                packedProfiles = FloatArray(0),
                                profileStepCounts = LongArray(0),
                                profileStepActive = BooleanArray(0),
                                allowPackages = emptyArray(),
                                allowProfileIndices = IntArray(0),
                                denyPackages = emptyArray(),
                                strictIsolation = false,
                                strictAll = false,
                                strictAllowPackages = emptyArray(),
                            )
                        }
                        prevHeadings.clear()
                        prevHeadingTimes.clear()
                        profileLastRealPhaseSteps.clear()
                        return@runCatching
                    }

                    val orderedIds = linkedSetOf<String>()
                    plan.defaultProfileId?.let { orderedIds += it }
                    for (id in plan.packageProfileIds.values) {
                        if (orderedIds.size >= MAX_PROFILES) break
                        orderedIds += id
                    }

                    val idList = orderedIds.toList()
                    val idToIndex = idList.withIndex().associate { (i, id) -> id to i }
                    val profileMap = state.profiles.associateBy { it.id }

                    val nowMs = System.currentTimeMillis()
                    val timeSec = SystemClock.elapsedRealtime() / 1000.0
                    val packed = FloatArray(idList.size * FLOATS_PER_PROFILE)
                    val stepCounts = LongArray(idList.size)
                    val stepActiveArr = BooleanArray(idList.size)
                    var firstHeading = 0f

                    idList.forEachIndexed { idx, profileId ->
                        val profile = profileMap[profileId] ?: return@forEachIndexed
                        val snap = profile.location
                        val profileRunSim = RootSensorDaemon.effectiveRunSimEnabled(state, profile)
                        val cadenceMin = RootSensorDaemon.effectiveRunCadenceMinSpm(state, profile)
                        val cadenceMax = RootSensorDaemon.effectiveRunCadenceMaxSpm(state, profile)
                            .coerceAtLeast(cadenceMin)
                        val profileCadenceSpm = SensorOrientationMath.calibratedCadenceCenter(
                            cadenceMin,
                            cadenceMax,
                            snap.routeSpeedMps,
                        )
                        val cadenceHalfRange = minOf(
                            profileCadenceSpm - cadenceMin,
                            cadenceMax - profileCadenceSpm,
                        ).coerceAtLeast(0)
                        val cadencePlan = if (profileRunSim && snap.realSportEnabled) {
                            CadencePlans.build(
                                snapshot = snap,
                                humanize = state.isHumanizeEnabled,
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
                        val cadenceNow = cadenceCursor?.cadenceSpm ?: profileCadenceSpm.toDouble()
                        val cadenceNowInt = if (cadenceCursor != null) {
                            cadenceNow.roundToInt().coerceIn(0, 200)
                        } else {
                            profileCadenceSpm
                        }
                        val cadenceHalfForFill = if (cadenceCursor != null) 0 else cadenceHalfRange
                        val stepPhaseOverride = cadenceCursor?.stepPhaseRad ?: Double.NaN
                        val stridePhaseOverride = cadenceCursor?.stridePhaseRad ?: Double.NaN
                        val motion = RouteNavigator.evaluate(snap, nowMs, humanize = state.isHumanizeEnabled)
                        val sessionSeed = if (snap.routeStartTimeMs > 0L) {
                            (snap.routeStartTimeMs / 1000.0) % 86400.0
                        } else {
                            timeSec
                        }
                        val walkingGait = profileRunSim && motion.speedMps < 1.8f
                        val walkingWeight = ((2.1f - motion.speedMps) / 0.6f).coerceIn(0f, 1f)
                        val strideMeters = if (cadenceNow > 0.1) {
                            (motion.speedMps / (cadenceNow / 60.0)).toFloat().coerceIn(0.35f, 2.5f)
                        } else {
                            0f
                        }
                        val isRoute = snap.isRoute && snap.routePoints.size >= 2
                        val baseHeading = if (isRoute) motion.bearingDeg else snap.bearing
                        val isMoving = (isRoute && motion.isMoving) || profileRunSim
                        val speedForHeading = if (profileRunSim && motion.speedMps < 1.0f) 2.5f else motion.speedMps
                        val heading = SensorOrientationMath.humanizedHeadingDeg(
                            baseHeadingDeg = baseHeading,
                            timeSec = timeSec,
                            speedMps = speedForHeading,
                            isMoving = isMoving,
                            enabled = state.isHumanizeEnabled,
                        )
                        if (idx == 0) firstHeading = heading
                        val prevH = prevHeadings[profileId] ?: heading
                        val prevMs = prevHeadingTimes[profileId] ?: 0L
                        val dtSec = if (prevMs > 0L) {
                            ((nowMs - prevMs).coerceAtLeast(10L)) / 1000.0f
                        } else {
                            0.02f
                        }

                        if (profileRunSim) {
                            SensorOrientationMath.fillRunningAccelerometer(
                                cadenceSpm = cadenceNowInt,
                                timeSec = timeSec,
                                humanize = state.isHumanizeEnabled,
                                out = accel,
                                cadenceRangeSpm = cadenceHalfForFill,
                                sessionSeed = sessionSeed,
                                walking = walkingGait,
                                walkingWeight = walkingWeight,
                                strideMeters = strideMeters,
                                stepPhaseOverride = stepPhaseOverride,
                                stridePhaseOverride = stridePhaseOverride,
                            )
                            SensorOrientationMath.fillRunningLinearAcceleration(
                                cadenceSpm = cadenceNowInt,
                                timeSec = timeSec,
                                humanize = state.isHumanizeEnabled,
                                out = linearAccel,
                                cadenceRangeSpm = cadenceHalfForFill,
                                sessionSeed = sessionSeed,
                                walking = walkingGait,
                                walkingWeight = walkingWeight,
                                strideMeters = strideMeters,
                                stepPhaseOverride = stepPhaseOverride,
                                stridePhaseOverride = stridePhaseOverride,
                            )
                            SensorOrientationMath.fillRunningGyroscope(
                                currHeadingDeg = heading,
                                prevHeadingDeg = prevH,
                                dtSec = dtSec,
                                cadenceSpm = cadenceNowInt,
                                timeSec = timeSec,
                                humanize = state.isHumanizeEnabled,
                                out = gyro,
                                cadenceRangeSpm = cadenceHalfForFill,
                                sessionSeed = sessionSeed,
                                walking = walkingGait,
                                walkingWeight = walkingWeight,
                                strideMeters = strideMeters,
                                stridePhaseOverride = stridePhaseOverride,
                            )
                        } else {
                            SensorOrientationMath.fillAccelerometer(
                                motion.speedMps,
                                motion.isMoving,
                                timeSec,
                                accel,
                                humanize = state.isHumanizeEnabled,
                                sessionSeed = sessionSeed,
                            )
                            SensorOrientationMath.fillLinearAcceleration(
                                motion.speedMps,
                                motion.isMoving,
                                timeSec,
                                linearAccel,
                                humanize = state.isHumanizeEnabled,
                                sessionSeed = sessionSeed,
                            )
                            SensorOrientationMath.fillGyroscope(heading, prevH, dtSec, timeSec, gyro)
                        }
                        SensorOrientationMath.fillMagneticField(heading, timeSec, mag)
                        SensorOrientationMath.fillRotationVector(heading, rotVec)
                        SensorOrientationMath.fillOrientation(heading, orientation)

                        val offset = idx * FLOATS_PER_PROFILE
                        System.arraycopy(accel, 0, packed, offset + 0, 3)
                        System.arraycopy(gyro, 0, packed, offset + 3, 3)
                        System.arraycopy(mag, 0, packed, offset + 6, 3)
                        System.arraycopy(rotVec, 0, packed, offset + 9, 5)
                        System.arraycopy(orientation, 0, packed, offset + 14, 3)
                        System.arraycopy(linearAccel, 0, packed, offset + 17, 3)
                        val effAlt = RealismEngine.effectiveAltitude(motion.altitude, state.trajectoryQualityOptEnabled)
                        packed[offset + 20] = RealismEngine.barometricPressureHpa(
                            altitudeMeters = effAlt,
                            timeSec = timeSec,
                            sessionSeed = sessionSeed,
                            humanize = state.isHumanizeEnabled,
                        )

                        val stepSimActive = profileRunSim && (!isRoute || motion.isMoving) && cadenceNow > 0.1
                        stepActiveArr[idx] = stepSimActive
                        var totalSteps = profileTotalSteps[profileId] ?: 0L
                        if (stepSimActive) {
                            var acc = profileStepAccum[profileId] ?: totalSteps.toDouble()
                            val delta = if (cadenceCursor != null) {
                                val phaseSteps = cadenceCursor.stepPhaseRad / (2.0 * Math.PI)
                                val prevPhase = profileLastRealPhaseSteps[profileId]
                                profileLastRealPhaseSteps[profileId] = phaseSteps
                                if (prevPhase != null && phaseSteps >= prevPhase) {
                                    (phaseSteps - prevPhase).coerceIn(0.0, 5.0)
                                } else {
                                    (cadenceNow / 60.0) * dtSec.coerceIn(0.005f, 0.5f)
                                }
                            } else {
                                profileLastRealPhaseSteps.remove(profileId)
                                (cadenceNow / 60.0) * dtSec.coerceIn(0.005f, 0.5f)
                            }
                            acc += delta
                            profileStepAccum[profileId] = acc
                            val floored = floor(acc).toLong()
                            if (floored > totalSteps) {
                                totalSteps = floored
                                profileTotalSteps[profileId] = totalSteps
                            }
                        } else {
                            profileLastRealPhaseSteps.remove(profileId)
                        }
                        stepCounts[idx] = totalSteps

                        prevHeadings[profileId] = heading
                        prevHeadingTimes[profileId] = nowMs
                    }

                    prevHeadings.keys.retainAll(orderedIds)
                    prevHeadingTimes.keys.retainAll(orderedIds)
                    profileStepAccum.keys.retainAll(orderedIds)
                    profileLastRealPhaseSteps.keys.retainAll(orderedIds)
                    profileTotalSteps.keys.retainAll(orderedIds)

                    val allowEntries = plan.packageProfileIds.entries
                        .mapNotNull { (pkg, pId) -> idToIndex[pId]?.let { idx -> pkg to idx } }
                    val allowPackages = allowEntries.map { it.first }.toTypedArray()
                    val allowIndices = allowEntries.map { it.second }.toIntArray()
                    val denyPackages = plan.denyPackages.toTypedArray()
                    val defaultIdx = plan.defaultProfileId?.let { idToIndex[it] } ?: -1
                    val applyToAll = state.applyToAllScopedApps && state.globalSpoofLocation && defaultIdx >= 0

                    updateStepWakeupKeepAlive(stepActiveArr.any { it })
                    nativeUpdateState(
                        active = true,
                        applyToAll = applyToAll,
                        defaultProfileIndex = defaultIdx,
                        profileCount = idList.size,
                        packedProfiles = packed,
                        profileStepCounts = stepCounts,
                        profileStepActive = stepActiveArr,
                        allowPackages = allowPackages,
                        allowProfileIndices = allowIndices,
                        denyPackages = denyPackages,
                        strictIsolation = state.strictIsolationEnabled,
                        strictAll = plan.strictFallbackAll,
                        strictAllowPackages = plan.strictFallbackPackages.toTypedArray(),
                    )
                    if (loggedFirstActive.compareAndSet(false, true)) {
                        HookBridge.log(
                            "NativeSensorHook active: profiles=${idList.size} applyToAll=$applyToAll allow=${allowPackages.joinToString()} firstBearing=${firstHeading.toInt()}",
                        )
                    }
                    wasActive.set(true)
                }.onFailure { err ->
                    if (stepHandleProbeTick <= 2 || stepHandleProbeTick % 250 == 0) {
                        HookBridge.log("NativeSensorHook feedLoop error: $err")
                    }
                }
            },
            0L,
            FEED_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun collectCandidateSoPaths(): List<String> {
        val paths = linkedSetOf<String>()
        val soFileName = System.mapLibraryName(LIB_NAME)

        runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val thread = HookBridge.callStaticMethod(at, "currentActivityThread")
            val sysCtx = thread?.let { HookBridge.callMethod(it, "getSystemContext") as? Context }
            if (sysCtx != null) {
                @Suppress("DEPRECATION")
                val appInfo = sysCtx.packageManager.getApplicationInfo(MODULE_PACKAGE, 0)
                appInfo.sourceDir?.takeIf { it.isNotBlank() }?.let { apk ->
                    paths += "$apk!/lib/arm64-v8a/$soFileName"
                }
                appInfo.nativeLibraryDir?.takeIf { it.isNotBlank() }?.let { libDir ->
                    paths += "$libDir/$soFileName"
                }
            }
        }

        runCatching {
            val root = File("/data/app")
            root.listFiles()?.forEach { child ->
                if (!child.isDirectory) return@forEach
                val pkgDirs = if (child.name.startsWith("~~")) {
                    child.listFiles()?.filter { it.isDirectory && it.name.startsWith("$MODULE_PACKAGE-") }
                        .orEmpty()
                } else if (child.name.startsWith("$MODULE_PACKAGE-")) {
                    listOf(child)
                } else {
                    emptyList()
                }
                for (dir in pkgDirs) {
                    val apk = File(dir, "base.apk")
                    if (apk.exists()) {
                        paths += "${apk.absolutePath}!/lib/arm64-v8a/$soFileName"
                    }
                    val libSo = File(dir, "lib/arm64/$soFileName")
                    if (libSo.exists()) {
                        paths += libSo.absolutePath
                    }
                }
            }
        }

        return paths.toList()
    }
}
