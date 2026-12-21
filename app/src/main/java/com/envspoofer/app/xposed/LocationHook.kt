package com.envspoofer.app.xposed

import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.envspoofer.app.map.CoordTransform
import com.envspoofer.app.model.EffectiveSpoofConfig
import com.envspoofer.app.model.LocationSnapshot
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer

object LocationHook {

    private val hookedListenerClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val hookedGnssCallbackClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val locationFeeds = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val locationFeedProviders = ConcurrentHashMap<Int, String>()
    private val gnssFeeds = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val nmeaFeeds = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val feedScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "EnvSpoofer-LocFeed").apply { isDaemon = true }
    }

    private fun jitteredInterval(baseMs: Long, spreadMs: Long): Long {
        return baseMs + ThreadLocalRandom.current().nextLong(-spreadMs, spreadMs + 1)
    }
    private val inSyntheticDispatch = ThreadLocal.withInitial { false }
    private val loggedTickCount = AtomicInteger(0)

    /**
     * Stop module-owned feeds before an API 102 hot reload hands the process to new code.
     * Existing application listeners are expected to re-request location after their process
     * is restarted; this method must not leave old-generation threads running.
     */
    fun shutdownForHotReload() {
        locationFeeds.values.forEach { runCatching { it.cancel(false) } }
        gnssFeeds.values.forEach { runCatching { it.cancel(false) } }
        nmeaFeeds.values.forEach { runCatching { it.cancel(false) } }
        locationFeeds.clear()
        locationFeedProviders.clear()
        gnssFeeds.clear()
        nmeaFeeds.clear()
        runCatching { feedScheduler.shutdownNow() }
    }

    private fun resolveProvider(preferred: String?, snapshot: LocationSnapshot): String {
        if (!preferred.isNullOrBlank()) return preferred
        if (snapshot.isOverriddenFromCapture()) return LocationManager.GPS_PROVIDER
        return snapshot.provider.ifBlank { LocationManager.GPS_PROVIDER }
    }

    fun install(pkg: String, cl: ClassLoader) {
        hookLocationGetters(pkg, cl)
        hookAmapLocationIfPresent(pkg, cl)
        hookBaiduLocationIfPresent(pkg, cl)

        val lmClass = HookBridge.findClassIfExists(LocationManager::class.java.name, cl)
        if (lmClass != null) {
            HookBridge.hookAllMethods(lmClass, "getLastKnownLocation", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    return@hookAllMethods
                }
                val provider = resolveProvider(ctx.args.firstOrNull() as? String, cfg.profile.location)
                ctx.result = buildSpoofedLocation(
                    provider,
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
            })

            HookBridge.hookAllMethods(lmClass, "isProviderEnabled", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation || cfg.isFallbackBlocked) return@hookAllMethods
                val provider = ctx.args.firstOrNull() as? String ?: return@hookAllMethods
                if (provider == LocationManager.GPS_PROVIDER ||
                    provider == LocationManager.NETWORK_PROVIDER ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider == LocationManager.FUSED_PROVIDER)
                ) {
                    ctx.result = true
                }
            })

            HookBridge.hookAllMethods(lmClass, "getCurrentLocation", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                val reqProvider = ctx.args.firstOrNull { it is String } as? String
                val idx = ctx.args.indexOfFirst { it is Consumer<*> }
                if (idx >= 0) {
                    @Suppress("UNCHECKED_CAST")
                    val original = ctx.args[idx] as Consumer<Location?>
                    if (cfg.isFallbackBlocked) {
                        val executor = ctx.args.firstOrNull { it is Executor } as? Executor
                        if (executor != null) {
                            executor.execute { runCatching { original.accept(null) } }
                        } else {
                            runCatching { original.accept(null) }
                        }
                        ctx.result = null
                        ctx.returnEarly = true
                        return@hookAllMethods
                    }
                    ctx.setArg(
                        idx,
                        Consumer<Location?> { loc ->
                            val latest = HookConfigReader.getEffectiveConfigForApp(pkg)
                            val out = when {
                                latest != null && latest.spoofLocation && latest.isFallbackBlocked -> null
                                latest != null && latest.spoofLocation -> buildSpoofedLocation(
                                    resolveProvider(reqProvider ?: loc?.provider, latest.profile.location),
                                    latest.profile.location,
                                    latest.stealthEnabled,
                                    latest.strongGpsSignal,
                                    latest.trajectoryQualityOpt,
                                    latest.humanizeEnabled,
                                )
                                else -> loc
                            }
                            original.accept(out)
                        },
                    )
                }
            })

            HookBridge.hookAllMethods(lmClass, "requestLocationUpdates", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg)
                if (cfg != null && cfg.spoofLocation && cfg.isFallbackBlocked) {
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val listener = ctx.args.firstOrNull { it is LocationListener } as? LocationListener ?: return@hookAllMethods
                hookListenerClassOnce(pkg, listener.javaClass)
                val reqProvider = ctx.args.firstOrNull { it is String } as? String
                val executor = ctx.args.firstOrNull { it is Executor } as? Executor
                val looper = ctx.args.firstOrNull { it is Looper } as? Looper
                startSyntheticLocationFeed(pkg, listener, reqProvider, executor, looper)
            })

            HookBridge.hookAllMethods(lmClass, "requestSingleUpdate", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg)
                if (cfg != null && cfg.spoofLocation && cfg.isFallbackBlocked) {
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val listener = ctx.args.firstOrNull { it is LocationListener } as? LocationListener
                if (listener != null) {
                    hookListenerClassOnce(pkg, listener.javaClass)
                }
            })

            HookBridge.hookAllMethods(lmClass, "removeUpdates", before = { ctx ->
                val listener = ctx.args.firstOrNull { it is LocationListener } ?: return@hookAllMethods
                val key = System.identityHashCode(listener)
                locationFeeds.remove(key)?.cancel(false)
                locationFeedProviders.remove(key)
            })

            HookBridge.hookAllMethods(lmClass, "addNmeaListener", before = { ctx ->
                val idx = ctx.args.indexOfFirst { it is OnNmeaMessageListener }
                if (idx >= 0) {
                    val original = ctx.args[idx] as OnNmeaMessageListener
                    val executor = ctx.args.firstOrNull { it is Executor } as? Executor
                    val handler = ctx.args.firstOrNull { it is Handler } as? Handler
                    startSyntheticNmeaFeed(pkg, original, executor, handler)
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg)
                    val highQuality = cfg?.let { it.strongGpsSignal || it.trajectoryQualityOpt } ?: false
                    if (cfg != null && cfg.spoofLocation && (cfg.stealthEnabled || highQuality || cfg.strictIsolation)) {
                        ctx.setArg(
                            idx,
                            OnNmeaMessageListener { message, timestamp ->
                                val latest = HookConfigReader.getEffectiveConfigForApp(pkg)
                                if (latest != null && latest.spoofLocation && latest.isFallbackBlocked) {
                                    return@OnNmeaMessageListener
                                }
                                val latestHigh = latest?.let { it.strongGpsSignal || it.trajectoryQualityOpt } ?: false
                                val out = if (latest != null && latest.spoofLocation && (latest.stealthEnabled || latestHigh)) {
                                    RealismEngine.rewriteNmea(
                                        message,
                                        latest.profile.location,
                                        timestamp,
                                        latestHigh,
                                        latest.humanizeEnabled,
                                    )
                                } else {
                                    message
                                }
                                original.onNmeaMessage(out, timestamp)
                            },
                        )
                    }
                }
            })

            HookBridge.hookAllMethods(lmClass, "removeNmeaListener", before = { ctx ->
                val listener = ctx.args.firstOrNull { it is OnNmeaMessageListener } ?: return@hookAllMethods
                nmeaFeeds.remove(System.identityHashCode(listener))?.cancel(false)
            })

            HookBridge.hookAllMethods(lmClass, "registerGnssStatusCallback", before = { ctx ->
                val cb = ctx.args.firstOrNull { it is GnssStatus.Callback } as? GnssStatus.Callback ?: return@hookAllMethods
                hookGnssCallbackClassOnce(pkg, cb.javaClass)
                val executor = ctx.args.firstOrNull { it is Executor } as? Executor
                val handler = ctx.args.firstOrNull { it is Handler } as? Handler
                startSyntheticGnssFeed(pkg, cb, executor, handler)
            })

            HookBridge.hookAllMethods(lmClass, "unregisterGnssStatusCallback", before = { ctx ->
                val cb = ctx.args.firstOrNull { it is GnssStatus.Callback } ?: return@hookAllMethods
                gnssFeeds.remove(System.identityHashCode(cb))?.cancel(false)
            })

            val suppressGnssRaw: (MethodCallContext) -> Unit = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg)
                if (cfg != null && cfg.spoofLocation && (cfg.stealthEnabled || cfg.strictIsolation)) {
                    ctx.result = true
                    ctx.returnEarly = true
                }
            }
            HookBridge.hookAllMethods(lmClass, "registerGnssMeasurementsCallback", before = suppressGnssRaw)
            HookBridge.hookAllMethods(lmClass, "registerGnssNavigationMessageCallback", before = suppressGnssRaw)
        }

        val gmsResult = HookBridge.findClassIfExists("com.google.android.gms.location.LocationResult", cl)
        if (gmsResult != null) {
            HookBridge.hookAllMethods(gmsResult, "getLastLocation", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    return@hookAllMethods
                }
                ctx.result = buildSpoofedLocation(
                    resolveProvider(null, cfg.profile.location),
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
            })
            HookBridge.hookAllMethods(gmsResult, "getLocations", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = emptyList<Location>()
                    return@hookAllMethods
                }
                val loc = buildSpoofedLocation(
                    resolveProvider(null, cfg.profile.location),
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
                ctx.result = listOf(loc)
            })
        }

        val gmsAvail = HookBridge.findClassIfExists("com.google.android.gms.location.LocationAvailability", cl)
        if (gmsAvail != null) {
            HookBridge.hookAllMethods(gmsAvail, "isLocationAvailable", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                ctx.result = !cfg.isFallbackBlocked
            })
        }

        HookBridge.log("Installed app location hooks for $pkg")
    }

    private fun startSyntheticLocationFeed(
        pkg: String,
        listener: LocationListener,
        reqProvider: String?,
        executor: java.util.concurrent.Executor?,
        looper: Looper?,
    ) {
        val key = System.identityHashCode(listener)
        if (locationFeeds.containsKey(key) &&
            locationFeedProviders[key] == LocationManager.GPS_PROVIDER &&
            reqProvider != LocationManager.GPS_PROVIDER
        ) {
            return
        }
        locationFeeds.remove(key)?.cancel(false)
        locationFeedProviders[key] = reqProvider ?: LocationManager.GPS_PROVIDER

        val listenerRef = WeakReference(listener)
        val fallbackHandler = if (executor == null) {
            Handler(looper ?: Looper.getMainLooper())
        } else {
            null
        }

        val task = feedScheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val target = listenerRef.get()
                    if (target == null) {
                        locationFeeds.remove(key)?.cancel(false)
                        locationFeedProviders.remove(key)
                        return@runCatching
                    }
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@runCatching
                    if (!cfg.spoofLocation || cfg.isFallbackBlocked) return@runCatching

                    val provider = resolveProvider(reqProvider, cfg.profile.location)
                    val spoofed = buildSpoofedLocation(
                        provider,
                        cfg.profile.location,
                        cfg.stealthEnabled,
                        cfg.strongGpsSignal,
                        cfg.trajectoryQualityOpt,
                        cfg.humanizeEnabled,
                    )
                    val tick = loggedTickCount.incrementAndGet()
                    if (tick == 1 || tick == 5) {
                        HookBridge.log("LocationHook delivered synthetic $provider fix #$tick for $pkg -> ${spoofed.latitude},${spoofed.longitude}")
                    }
                    val deliver = Runnable {
                        val prev = inSyntheticDispatch.get()
                        inSyntheticDispatch.set(true)
                        try {
                            runCatching { target.onLocationChanged(spoofed) }
                        } finally {
                            inSyntheticDispatch.set(prev)
                        }
                    }
                    if (executor != null) {
                        executor.execute(deliver)
                    } else {
                        fallbackHandler?.post(deliver)
                    }
                }.onFailure {
                    HookBridge.log("LocationHook feed error ($pkg): $it")
                }
            },
            jitteredInterval(150L, 80L),
            jitteredInterval(1000L, 180L),
            TimeUnit.MILLISECONDS,
        )
        locationFeeds[key] = task
    }

    private fun startSyntheticGnssFeed(
        pkg: String,
        callback: GnssStatus.Callback,
        executor: java.util.concurrent.Executor?,
        handler: Handler?,
    ) {
        val key = System.identityHashCode(callback)
        gnssFeeds.remove(key)?.cancel(false)

        val cbRef = WeakReference(callback)
        val fallbackHandler = if (executor == null) {
            handler ?: Handler(Looper.getMainLooper())
        } else {
            null
        }
        val sentStart = AtomicBoolean(false)

        val task = feedScheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val target = cbRef.get()
                    if (target == null) {
                        gnssFeeds.remove(key)?.cancel(false)
                        return@runCatching
                    }
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@runCatching
                    val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                    if (!cfg.spoofLocation || cfg.isFallbackBlocked || (!cfg.stealthEnabled && !highQuality)) return@runCatching

                    val status = RealismEngine.buildRealisticGnssStatus(highQuality) ?: return@runCatching
                    val deliver = Runnable {
                        if (sentStart.compareAndSet(false, true)) {
                            runCatching { target.onStarted() }
                            runCatching { target.onFirstFix(if (highQuality) 320 else 850) }
                        }
                        runCatching { target.onSatelliteStatusChanged(status) }
                    }
                    if (executor != null) {
                        executor.execute(deliver)
                    } else {
                        fallbackHandler?.post(deliver)
                    }
                }.onFailure {
                    HookBridge.log("LocationHook gnss feed error ($pkg): $it")
                }
            },
            jitteredInterval(200L, 100L),
            jitteredInterval(1000L, 200L),
            TimeUnit.MILLISECONDS,
        )
        gnssFeeds[key] = task
    }

    private fun startSyntheticNmeaFeed(
        pkg: String,
        listener: OnNmeaMessageListener,
        executor: java.util.concurrent.Executor?,
        handler: Handler?,
    ) {
        val key = System.identityHashCode(listener)
        nmeaFeeds.remove(key)?.cancel(false)

        val listenerRef = WeakReference(listener)
        val fallbackHandler = if (executor == null) {
            handler ?: Handler(Looper.getMainLooper())
        } else {
            null
        }

        val task = feedScheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val target = listenerRef.get()
                    if (target == null) {
                        nmeaFeeds.remove(key)?.cancel(false)
                        return@runCatching
                    }
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@runCatching
                    val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                    if (!cfg.spoofLocation || cfg.isFallbackBlocked || (!cfg.stealthEnabled && !highQuality)) {
                        return@runCatching
                    }

                    val now = System.currentTimeMillis()
                    val sentences = RealismEngine.buildSyntheticNmeaSentences(
                        cfg.profile.location,
                        now,
                        strongGps = highQuality,
                        humanize = cfg.humanizeEnabled,
                    )
                    val deliver = Runnable {
                        sentences.forEach { sentence ->
                            runCatching { target.onNmeaMessage(sentence, now) }
                        }
                    }
                    if (executor != null) {
                        executor.execute(deliver)
                    } else {
                        fallbackHandler?.post(deliver)
                    }
                }.onFailure {
                    HookBridge.log("LocationHook nmea feed error ($pkg): $it")
                }
            },
            0L,
            jitteredInterval(1000L, 150L),
            TimeUnit.MILLISECONDS,
        )
        nmeaFeeds[key] = task
    }

    private fun convertForBaiduCoorType(
        bdLocation: Any?,
        wgsLat: Double,
        wgsLng: Double,
    ): Pair<Double, Double> {
        val coorType = runCatching {
            HookBridge.callMethod(bdLocation ?: return@runCatching null, "getCoorType") as? String
        }.getOrNull()?.lowercase().orEmpty()
        return when {
            coorType.contains("bd09") -> com.envspoofer.app.map.CoordTransform.wgs84ToBd09(wgsLat, wgsLng)
            coorType.contains("wgs84") -> wgsLat to wgsLng
            else -> com.envspoofer.app.map.CoordTransform.wgs84ToGcj02(wgsLat, wgsLng)
        }
    }

    private fun hookBaiduLocationIfPresent(pkg: String, cl: ClassLoader) {
        val baiduClass = HookBridge.findClassIfExists("com.baidu.location.BDLocation", cl) ?: return

        fun activeCfg(): EffectiveSpoofConfig? {
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return null
            return if (cfg.spoofLocation && !cfg.isFallbackBlocked) cfg else null
        }

        HookBridge.hookAllMethods(baiduClass, "getMockGnssStrategy", after = { ctx ->
            if (activeCfg() != null) ctx.result = 0
        })
        HookBridge.hookAllMethods(baiduClass, "getMockGnssProbability", after = { ctx ->
            if (activeCfg() != null) ctx.result = 0
        })
        HookBridge.hookAllMethods(baiduClass, "getMockGpsStrategy", after = { ctx ->
            if (activeCfg() != null) ctx.result = 0
        })
        HookBridge.hookAllMethods(baiduClass, "getMockGpsProbability", after = { ctx ->
            if (activeCfg() != null) ctx.result = 0
        })
        HookBridge.hookAllMethods(baiduClass, "isMock", after = { ctx ->
            if (activeCfg() != null) ctx.result = false
        })
        HookBridge.hookAllMethods(baiduClass, "getLocType", after = { ctx ->
            if (activeCfg() != null) {
                val orig = ctx.result as? Int ?: 0
                if (orig != 505) {
                    ctx.result = 61 // BDLocation.TypeGpsLocation (gpsStatus = 1)
                }
            }
        })
        HookBridge.hookAllMethods(baiduClass, "getGpsAccuracyStatus", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            if (cfg.strongGpsSignal || cfg.trajectoryQualityOpt) ctx.result = 1
        })
        HookBridge.hookAllMethods(baiduClass, "getGnssAccuracyStatus", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            if (cfg.strongGpsSignal || cfg.trajectoryQualityOpt) ctx.result = 1
        })
        HookBridge.hookAllMethods(baiduClass, "getLatitude", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val sample = RealismEngine.sampleCoords(
                cfg.profile.location,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            )
            ctx.result = convertForBaiduCoorType(ctx.thisObject, sample.lat, sample.lng).first
        })
        HookBridge.hookAllMethods(baiduClass, "getLongitude", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val sample = RealismEngine.sampleCoords(
                cfg.profile.location,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            )
            ctx.result = convertForBaiduCoorType(ctx.thisObject, sample.lat, sample.lng).second
        })
        HookBridge.hookAllMethods(baiduClass, "getAltitude", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val sample = RealismEngine.sampleCoords(
                cfg.profile.location,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            )
            ctx.result = RealismEngine.effectiveAltitude(sample.alt, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(baiduClass, "getRadius", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val sample = RealismEngine.sampleCoords(
                cfg.profile.location,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            )
            ctx.result = sample.accuracy
        })
        HookBridge.hookAllMethods(baiduClass, "getSpeed", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            // BDLocation.getSpeed() is in km/h (unlike Location.getSpeed() in m/s).
            ctx.result = RealismEngine.effectiveSpeed(motion, cfg.trajectoryQualityOpt) * 3.6f
        })
        HookBridge.hookAllMethods(baiduClass, "getDirection", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            ctx.result = RealismEngine.effectiveBearing(motion.bearingDeg, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(baiduClass, "getSatelliteNumber", after = { ctx ->
            val cfg = activeCfg() ?: return@hookAllMethods
            ctx.result = if (cfg.strongGpsSignal || cfg.trajectoryQualityOpt) 18 else 11
        })
        HookBridge.log("Installed full Baidu BDLocation hooks for $pkg")
    }

    private fun hookLocationGetters(pkg: String, cl: ClassLoader) {
        val locClass = HookBridge.findClassIfExists(Location::class.java.name, cl) ?: return

        HookBridge.hookAllMethods(locClass, "getLatitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.sampleCoords(cfg.profile.location, strongGps = cfg.strongGpsSignal, qualityOpt = cfg.trajectoryQualityOpt, humanize = cfg.humanizeEnabled).lat
        })
        HookBridge.hookAllMethods(locClass, "getLongitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.sampleCoords(cfg.profile.location, strongGps = cfg.strongGpsSignal, qualityOpt = cfg.trajectoryQualityOpt, humanize = cfg.humanizeEnabled).lng
        })
        HookBridge.hookAllMethods(locClass, "getAltitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val alt = RealismEngine.sampleCoords(cfg.profile.location, strongGps = cfg.strongGpsSignal, qualityOpt = cfg.trajectoryQualityOpt, humanize = cfg.humanizeEnabled).alt
            ctx.result = RealismEngine.effectiveAltitude(alt, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(locClass, "getAccuracy", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val provider = (ctx.thisObject as? Location)?.provider ?: LocationManager.GPS_PROVIDER
            ctx.result = RealismEngine.sampleCoords(
                cfg.profile.location,
                provider = provider,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            ).accuracy
        })
        HookBridge.hookAllMethods(locClass, "hasAccuracy", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = true
        })
        HookBridge.hookAllMethods(locClass, "hasAltitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = true
        })
        HookBridge.hookAllMethods(locClass, "getExtras", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation || (!cfg.stealthEnabled && !cfg.strongGpsSignal && !cfg.trajectoryQualityOpt)) return@hookAllMethods
            val loc = ctx.thisObject as? Location
            ctx.result = RealismEngine.sanitizeExtras(ctx.result as? Bundle, loc?.provider, cfg.strongGpsSignal, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(locClass, "getBearing", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            ctx.result = RealismEngine.effectiveBearing(motion.bearingDeg, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(locClass, "hasBearing", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            ctx.result = cfg.trajectoryQualityOpt || motion.isMoving || cfg.profile.location.isRoute || cfg.profile.location.bearing != 0f
        })
        HookBridge.hookAllMethods(locClass, "getSpeed", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            ctx.result = RealismEngine.effectiveSpeed(motion, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(locClass, "hasSpeed", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val motion = RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled)
            ctx.result = cfg.trajectoryQualityOpt || motion.isMoving || cfg.profile.location.isRoute || cfg.profile.location.speed > 0f
        })
        HookBridge.hookAllMethods(locClass, "isFromMockProvider", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = false
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            HookBridge.hookAllMethods(locClass, "isMock", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                ctx.result = false
            })
        }
    }

    private fun hookAmapLocationIfPresent(pkg: String, cl: ClassLoader) {
        val amapClass = HookBridge.findClassIfExists("com.amap.api.location.AMapLocation", cl) ?: return

        HookBridge.hookAllMethods(amapClass, "getLatitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val coords = RealismEngine.sampleCoords(cfg.profile.location, strongGps = cfg.strongGpsSignal, qualityOpt = cfg.trajectoryQualityOpt, humanize = cfg.humanizeEnabled)
            val coordType = ctx.thisObject?.let {
                runCatching { HookBridge.callMethod(it, "getCoordType") as? String }.getOrNull()
            }
            ctx.result = if (coordType == "WGS84") {
                coords.lat
            } else {
                CoordTransform.wgs84ToGcj02(coords.lat, coords.lng).first
            }
        })
        HookBridge.hookAllMethods(amapClass, "getLongitude", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            val coords = RealismEngine.sampleCoords(cfg.profile.location, strongGps = cfg.strongGpsSignal, qualityOpt = cfg.trajectoryQualityOpt, humanize = cfg.humanizeEnabled)
            val coordType = ctx.thisObject?.let {
                runCatching { HookBridge.callMethod(it, "getCoordType") as? String }.getOrNull()
            }
            ctx.result = if (coordType == "WGS84") {
                coords.lng
            } else {
                CoordTransform.wgs84ToGcj02(coords.lat, coords.lng).second
            }
        })
        HookBridge.hookAllMethods(amapClass, "getAccuracy", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.effectiveAccuracy(
                cfg.profile.location,
                LocationManager.GPS_PROVIDER,
                cfg.strongGpsSignal,
                cfg.trajectoryQualityOpt,
            )
        })
        HookBridge.hookAllMethods(amapClass, "getBearing", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.effectiveBearing(
                RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled).bearingDeg,
                cfg.trajectoryQualityOpt,
            )
        })
        HookBridge.hookAllMethods(amapClass, "getSpeed", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.effectiveSpeed(
                RouteNavigator.evaluate(cfg.profile.location, humanize = cfg.humanizeEnabled),
                cfg.trajectoryQualityOpt,
            )
        })
        HookBridge.hookAllMethods(amapClass, "getSatellites", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = RealismEngine.currentSatelliteCount(cfg.strongGpsSignal, cfg.trajectoryQualityOpt)
        })
        HookBridge.hookAllMethods(amapClass, "getGpsAccuracyStatus", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation || (!cfg.strongGpsSignal && !cfg.trajectoryQualityOpt)) return@hookAllMethods
            ctx.result = 1 // AMapLocation.GPS_ACCURACY_GOOD
        })
        HookBridge.hookAllMethods(amapClass, "getLocationType", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            if (cfg.strongGpsSignal || cfg.trajectoryQualityOpt || cfg.profile.location.isOverriddenFromCapture()) {
                ctx.result = 1 // GPS location type
            }
        })
        HookBridge.hookAllMethods(amapClass, "getTrustedLevel", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation || !cfg.trajectoryQualityOpt) return@hookAllMethods
            ctx.result = 1 // Trusted level 1 -> mockGpsProbability = 0
        })
        HookBridge.hookAllMethods(amapClass, "getErrorCode", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation || !cfg.trajectoryQualityOpt) return@hookAllMethods
            if ((ctx.result as? Int) == 15) {
                ctx.result = 0
            }
        })
        HookBridge.hookAllMethods(amapClass, "isMock", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            ctx.result = false
        })
    }

    private fun hookListenerClassOnce(pkg: String, listenerClass: Class<*>) {
        if (Proxy.isProxyClass(listenerClass)) return
        if (!hookedListenerClasses.add(listenerClass)) return

        runCatching {
            HookBridge.hookAllMethods(listenerClass, "onLocationChanged", before = { ctx ->
                if (inSyntheticDispatch.get() == true) return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val first = ctx.args.firstOrNull() ?: return@hookAllMethods
                val origProvider = when (first) {
                    is Location -> first.provider
                    is List<*> -> (first.firstOrNull() as? Location)?.provider
                    else -> null
                }
                val spoofed = buildSpoofedLocation(
                    resolveProvider(origProvider, cfg.profile.location),
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
                when (first) {
                    is Location -> ctx.setArg(0, spoofed)
                    is List<*> -> ctx.setArg(0, listOf(spoofed))
                }
            })
        }
    }

    private fun hookGnssCallbackClassOnce(pkg: String, callbackClass: Class<*>) {
        if (Proxy.isProxyClass(callbackClass)) return
        if (!hookedGnssCallbackClasses.add(callbackClass)) return

        runCatching {
            HookBridge.hookAllMethods(callbackClass, "onSatelliteStatusChanged", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                if (!cfg.stealthEnabled && !highQuality) return@hookAllMethods
                val status = RealismEngine.buildRealisticGnssStatus(highQuality)
                if (status != null) {
                    ctx.setArg(0, status)
                } else if (cfg.strictIsolation) {
                    ctx.returnEarly = true
                }
            })
        }
    }

    fun buildSpoofedLocation(
        provider: String,
        snapshot: LocationSnapshot,
        stealth: Boolean = true,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): Location = RealismEngine.buildRealisticLocation(
        provider,
        snapshot,
        stealth,
        strongGps,
        qualityOpt,
        humanize,
    )
}
