package com.envspoofer.app.root

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.xposed.RealismEngine
import com.envspoofer.app.xposed.RouteNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

object MockLocationController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opMutex = Mutex()

    private val MANAGED_PROVIDERS = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var pushJob: Job? = null

    @Volatile
    private var providersInstalled = false

    @Volatile
    private var suspendedForCapture = false

    @Volatile
    private var latestShouldRun = false

    @Volatile
    private var latestSnapshot: LocationSnapshot? = null

    @Volatile
    private var latestStrongGps = false

    @Volatile
    private var latestQualityOpt = false

    @Volatile
    private var latestHumanize = false

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext

        scope.launch {
            ConfigRepository.state.collectLatest { state ->
                val activeProfile = state.activeProfile()
                val shouldRun = state.masterEnabled &&
                    state.systemMockLocationEnabled &&
                    state.globalSpoofLocation &&
                    activeProfile != null
                latestShouldRun = shouldRun
                latestSnapshot = activeProfile?.location
                latestStrongGps = state.strongGpsSignalEnabled
                latestQualityOpt = state.trajectoryQualityOptEnabled
                latestHumanize = state.isHumanizeEnabled
                if (shouldRun && activeProfile != null && !suspendedForCapture) {
                    startLoop(activeProfile.location)
                } else {
                    stopLoop()
                }
            }
        }
    }

    suspend fun <T> withMockSuspended(context: Context, block: suspend () -> T): T {
        val ctx = appContext ?: context.applicationContext
        suspendedForCapture = true
        val oldJob = pushJob
        pushJob = null
        oldJob?.cancelAndJoin()
        opMutex.withLock {
            removeTestProviders(ctx)
            RootShell.setMockLocationApp(ctx.packageName, false)
        }
        delay(150L)
        return try {
            block()
        } finally {
            suspendedForCapture = false
            val snap = latestSnapshot
            if (latestShouldRun && snap != null) {
                scope.launch {
                    startLoop(snap)
                }
            }
        }
    }

    private suspend fun startLoop(snapshot: LocationSnapshot) {
        val oldJob = pushJob
        pushJob = null
        oldJob?.cancelAndJoin()
        val ctx = appContext ?: return
        if (suspendedForCapture || !latestShouldRun) return

        pushJob = scope.launch {
            opMutex.withLock {
                if (suspendedForCapture || !latestShouldRun) return@withLock
                RootShell.setMockLocationApp(ctx.packageName, true)
                ensureTestProviders(ctx)
            }
            while (isActive) {
                opMutex.withLock {
                    if (isActive && !suspendedForCapture && latestShouldRun) {
                        pushLocation(ctx, snapshot)
                    }
                }
                delay(1000L)
            }
        }
    }

    private suspend fun stopLoop() {
        val oldJob = pushJob
        pushJob = null
        oldJob?.cancelAndJoin()
        val ctx = appContext ?: return
        opMutex.withLock {
            removeTestProviders(ctx)
            RootShell.setMockLocationApp(ctx.packageName, false)
        }
    }

    private fun ensureTestProviders(context: Context) {
        if (providersInstalled) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        for (provider in MANAGED_PROVIDERS) {
            runCatching {
                lm.removeTestProvider(provider)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    lm.addTestProvider(
                        provider,
                        false,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        ProviderProperties.POWER_USAGE_LOW,
                        ProviderProperties.ACCURACY_FINE,
                    )
                } else {
                    @Suppress("DEPRECATION")
                    lm.addTestProvider(
                        provider,
                        false,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        1,
                        1,
                    )
                }
                lm.setTestProviderEnabled(provider, true)
            }
        }
        providersInstalled = true
    }

    private fun removeTestProviders(context: Context) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm != null) {
            MANAGED_PROVIDERS.forEach { provider ->
                runCatching { lm.setTestProviderEnabled(provider, false) }
                runCatching { lm.removeTestProvider(provider) }
            }
        }
        providersInstalled = false
    }

    private fun pushLocation(context: Context, snapshot: LocationSnapshot) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val motion = RouteNavigator.evaluate(snapshot, humanize = latestHumanize)
        val strongGps = latestStrongGps
        val qualityOpt = latestQualityOpt
        val humanize = latestHumanize
        val highQuality = strongGps || qualityOpt

        MANAGED_PROVIDERS.forEach { provider ->
            runCatching {
                val baseLoc = RealismEngine.buildRealisticLocation(
                    provider = provider,
                    snapshot = snapshot,
                    stealth = true,
                    strongGps = strongGps,
                    qualityOpt = qualityOpt,
                    humanize = humanize,
                )
                if (!qualityOpt) {
                    val latJitter = if (snapshot.enableJitter) (Random.nextDouble() - 0.5) * 0.000018 else 0.0
                    val lngJitter = if (snapshot.enableJitter) (Random.nextDouble() - 0.5) * 0.000018 else 0.0
                    baseLoc.latitude = motion.latitude + latJitter
                    baseLoc.longitude = motion.longitude + lngJitter
                }
                if (!highQuality && provider != LocationManager.GPS_PROVIDER && provider != "fused") {
                    baseLoc.extras = null
                }
                lm.setTestProviderLocation(provider, baseLoc)
            }
        }
    }
}
