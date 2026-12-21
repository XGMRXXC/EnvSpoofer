package com.envspoofer.app.xposed

import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiSsid
import android.os.Build
import android.os.SystemClock
import com.envspoofer.app.model.EffectiveSpoofConfig
import com.envspoofer.app.model.WifiApSnapshot
import com.envspoofer.app.model.WifiSnapshot
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

object WifiHook {

    private val loggedSuppress = AtomicBoolean(false)
    private val OUTDOOR_FREQUENCIES = intArrayOf(2412, 2437, 2462, 5180, 5220, 5745, 5785)
    private val OUTDOOR_SSID_PREFIXES = arrayOf(
        "CMCC-",
        "ChinaNet-",
        "ChinaUnicom-",
        "Xiaomi_",
        "HUAWEI_",
        "TP-LINK_",
        "OPPO_",
        "iPhone",
    )

    internal fun shouldSuppressWifiForLocation(cfg: EffectiveSpoofConfig): Boolean =
        cfg.spoofLocation &&
            cfg.profile.location.isOverriddenFromCapture() &&
            !cfg.keepWifiOnOverriddenLocation

    internal fun shouldBlockWifiStrict(cfg: EffectiveSpoofConfig): Boolean =
        cfg.spoofWifi && cfg.isFallbackBlocked

    internal fun disconnectedWifiSnapshot(macAddress: String = "02:00:00:00:00:00"): WifiSnapshot =
        WifiSnapshot(
            connectedSsid = "",
            connectedBssid = "",
            macAddress = macAddress,
            ipAddress = 0,
            linkSpeed = -1,
            frequency = -1,
            rssi = -127,
            networkId = -1,
            isWifiConnected = false,
            scanResults = emptyList(),
        )

    internal fun effectiveWifiForConfig(
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): WifiSnapshot {
        val w = RouteNetworkTimeline.wifiFor(cfg.profile, nowMs)
        return if (shouldSuppressWifiForLocation(cfg)) {
            disconnectedWifiSnapshot(w.macAddress)
        } else {
            w
        }
    }

    internal fun effectiveScanResultsForConfig(
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WifiApSnapshot> {
        if (shouldBlockWifiStrict(cfg)) return emptyList()
        if (shouldSuppressWifiForLocation(cfg)) {
            return if (cfg.outdoorSyntheticWifi) {
                buildOutdoorSyntheticScanAps(cfg, nowMs)
            } else {
                emptyList()
            }
        }
        return effectiveWifiForConfig(cfg, nowMs).scanResults
    }

    private fun mix64(input: Long): Long {
        var z = input + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun makeOutdoorLaaMac(hash: Long): String {
        val b0 = ((hash and 0xFFL).toInt() or 0x02) and 0xFE // unicast + locally administered (LAA)
        val b1 = ((hash ushr 8) and 0xFFL).toInt()
        val b2 = ((hash ushr 16) and 0xFFL).toInt()
        val b3 = ((hash ushr 24) and 0xFFL).toInt()
        val b4 = ((hash ushr 32) and 0xFFL).toInt()
        val b5 = ((hash ushr 40) and 0xFFL).toInt()
        return String.format(Locale.US, "%02x:%02x:%02x:%02x:%02x:%02x", b0, b1, b2, b3, b4, b5)
    }

    private fun makeOutdoorSsid(hash: Long): String {
        val prefix = OUTDOOR_SSID_PREFIXES[(abs((hash ushr 48).toInt()) % OUTDOOR_SSID_PREFIXES.size)]
        if (prefix == "iPhone") return "iPhone"
        val suffix = String.format(Locale.US, "%04X", ((hash ushr 12) and 0xFFFFL).toInt())
        return prefix + suffix
    }

    /**
     * Generates 3–6 weak-signal (-78..-92 dBm) outdoor virtual APs using locally-administered
     * unicast MACs (absent from Baidu/AMap Wi-Fi geolocation databases) that smoothly fluctuate
     * and rotate as the route or wall clock advances.
     */
    internal fun buildOutdoorSyntheticScanAps(
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WifiApSnapshot> {
        val loc = cfg.profile.location
        val sessionSeed = loc.routeStartTimeMs.takeIf { it > 0L }
            ?: (cfg.profile.id.hashCode().toLong() and 0xFFFFFFFFL)
        val travelUnits = if (loc.isRoute && loc.routePoints.size >= 2) {
            val motion = RouteNavigator.evaluate(loc, nowMs, humanize = cfg.humanizeEnabled)
            val startMs = loc.routeStartTimeMs.takeIf { it > 0L } ?: nowMs
            val elapsedSec = ((nowMs - startMs).coerceAtLeast(0L)) / 1000.0
            val speedFactor = (motion.speedMps.coerceAtLeast(0.5f) / 2.8f).toDouble().coerceIn(0.4, 2.5)
            elapsedSec / 40.0 * speedFactor
        } else {
            nowMs / 45_000.0
        }

        val windowBase = floor(travelUnits).toLong()
        val frac = travelUnits - windowBase
        val countHash = mix64(sessionSeed xor (windowBase * 0x9E3779B97F4A7C15UL.toLong()))
        val targetCount = 3 + (abs(countHash.toInt()) % 4) // 3..6 APs

        val result = ArrayList<WifiApSnapshot>(targetCount)
        for (slot in 0 until targetCount) {
            val apIndex = windowBase + slot
            val h = mix64(sessionSeed xor (apIndex * 0xD2B74407B1CE6E93UL.toLong()))
            val h2 = mix64(h xor 0xBF58476D1CE4E5B9UL.toLong())
            // AP fades in as it enters the window and fades out as it drops behind, strictly -92..-78 dBm.
            val relPos = (slot - frac) / targetCount.toDouble().coerceAtLeast(1.0)
            val proximity = 1.0 - abs(relPos - 0.5) * 2.0
            val breath = sin((nowMs / 6500.0) + (slot * 1.7) + (h and 0xFFL) * 0.05) * 1.8
            val baseOffset = (abs((h2 ushr 8).toInt()) % 5) * 1.1
            val rawLevel = (-92.0 + proximity.coerceIn(0.0, 1.0) * 10.0 + baseOffset + breath)
                .roundToInt()
                .coerceIn(-92, -78)
            val freq = OUTDOOR_FREQUENCIES[abs((h2 ushr 24).toInt()) % OUTDOOR_FREQUENCIES.size]
            result += WifiApSnapshot(
                ssid = makeOutdoorSsid(h),
                bssid = makeOutdoorLaaMac(h),
                capabilities = "[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]",
                level = rawLevel,
                frequency = freq,
                channelWidth = if (freq >= 5000) 1 else 0,
            )
        }
        return result
    }

    internal fun sanitizeRealWifiInfo(info: WifiInfo?) {
        blockRealWifiInfo(info)
    }

    internal fun blockRealWifiInfo(info: WifiInfo?) {
        if (info == null) return
        runCatching { HookBridge.setObjectField(info, "mBSSID", null) }
        runCatching { HookBridge.setObjectField(info, "mWifiSsid", null) }
        runCatching { HookBridge.setObjectField(info, "mIpAddress", null) }
        runCatching { HookBridge.setIntField(info, "mRssi", -127) }
        runCatching { HookBridge.setIntField(info, "mLinkSpeed", -1) }
        runCatching { HookBridge.setIntField(info, "mFrequency", -1) }
        runCatching { HookBridge.setIntField(info, "mNetworkId", -1) }
        runCatching { HookBridge.setObjectField(info, "mSupplicantState", SupplicantState.DISCONNECTED) }
    }

    fun install(pkg: String, cl: ClassLoader) {
        val wmClass = HookBridge.findClassIfExists(WifiManager::class.java.name, cl)
        if (wmClass != null) {
            HookBridge.hookAllMethods(wmClass, "getConnectionInfo", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                val suppress = shouldSuppressWifiForLocation(cfg)
                val blockStrict = shouldBlockWifiStrict(cfg)
                if (!cfg.spoofWifi && !suppress) return@hookAllMethods
                if (blockStrict) {
                    val neutral = buildSpoofedWifiInfo(WifiSnapshot(isWifiConnected = false), cfg.stealthEnabled)
                    if (neutral != null) {
                        ctx.result = neutral
                    } else {
                        blockRealWifiInfo(ctx.result as? WifiInfo)
                        if (ctx.result !is WifiInfo) ctx.result = null
                    }
                    return@hookAllMethods
                }
                if (cfg.spoofWifi) {
                    val spoofed = buildSpoofedWifiInfo(effectiveWifiForConfig(cfg), cfg.stealthEnabled)
                    if (spoofed != null) {
                        ctx.result = spoofed
                    } else if (cfg.strictIsolation) {
                        blockRealWifiInfo(ctx.result as? WifiInfo)
                        if (ctx.result !is WifiInfo) ctx.result = null
                    }
                } else if (suppress) {
                    sanitizeRealWifiInfo(ctx.result as? WifiInfo)
                }
            })

            HookBridge.hookAllMethods(
                wmClass,
                "getScanResults",
                before = { ctx ->
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                    if (shouldBlockWifiStrict(cfg) || (shouldSuppressWifiForLocation(cfg) && !cfg.outdoorSyntheticWifi)) {
                        if (loggedSuppress.compareAndSet(false, true)) {
                            HookBridge.log("WifiHook suppressed scan results for $pkg")
                        }
                        ctx.result = emptyList<ScanResult>()
                        ctx.returnEarly = true
                    }
                },
                after = { ctx ->
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                    val suppress = shouldSuppressWifiForLocation(cfg)
                    val blockStrict = shouldBlockWifiStrict(cfg)
                    if (!suppress && !blockStrict && !cfg.spoofWifi) return@hookAllMethods
                    val list = effectiveScanResultsForConfig(cfg).mapIndexedNotNull { index, ap ->
                        buildSpoofedScanResult(ap, index, cfg.stealthEnabled)
                    }
                    ctx.result = list
                },
            )

            HookBridge.hookAllMethods(wmClass, "isWifiEnabled", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                if (shouldBlockWifiStrict(cfg)) {
                    ctx.result = false
                    return@hookAllMethods
                }
                if (effectiveWifiForConfig(cfg).isWifiConnected || effectiveWifiForConfig(cfg).scanResults.isNotEmpty()) {
                    ctx.result = true
                }
            })

            HookBridge.hookAllMethods(wmClass, "getWifiState", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                if (shouldBlockWifiStrict(cfg)) {
                    ctx.result = WifiManager.WIFI_STATE_DISABLED
                    return@hookAllMethods
                }
                if (effectiveWifiForConfig(cfg).isWifiConnected || effectiveWifiForConfig(cfg).scanResults.isNotEmpty()) {
                    ctx.result = WifiManager.WIFI_STATE_ENABLED
                }
            })
        }

        val wiClass = HookBridge.findClassIfExists(WifiInfo::class.java.name, cl)
        if (wiClass != null) {
            HookBridge.hookAllMethods(wiClass, "getSSID", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                if (shouldBlockWifiStrict(cfg)) {
                    ctx.result = "<unknown ssid>"
                    return@hookAllMethods
                }
                val ssid = effectiveWifiForConfig(cfg).connectedSsid
                ctx.result = if (ssid.isBlank()) "<unknown ssid>" else "\"$ssid\""
            })
            HookBridge.hookAllMethods(wiClass, "getBSSID", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldSuppressWifiForLocation(cfg) || shouldBlockWifiStrict(cfg)) {
                    ctx.result = null
                    return@hookAllMethods
                }
                if (!cfg.spoofWifi) return@hookAllMethods
                val wifi = effectiveWifiForConfig(cfg)
                ctx.result = if (!wifi.isWifiConnected) {
                    null
                } else {
                    wifi.connectedBssid.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
                }
            })
            HookBridge.hookAllMethods(wiClass, "getMacAddress", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                ctx.result = if (shouldBlockWifiStrict(cfg)) "02:00:00:00:00:00" else effectiveWifiForConfig(cfg).macAddress
            })
            HookBridge.hookAllMethods(wiClass, "getRssi", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                if (shouldBlockWifiStrict(cfg)) {
                    ctx.result = -127
                    return@hookAllMethods
                }
                ctx.result = if (cfg.stealthEnabled) {
                    RealismEngine.jitterRssi(effectiveWifiForConfig(cfg).rssi, salt = 17)
                } else {
                    effectiveWifiForConfig(cfg).rssi
                }
            })
            HookBridge.hookAllMethods(wiClass, "getLinkSpeed", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                ctx.result = if (shouldBlockWifiStrict(cfg)) -1 else effectiveWifiForConfig(cfg).linkSpeed
            })
            HookBridge.hookAllMethods(wiClass, "getFrequency", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                ctx.result = if (shouldBlockWifiStrict(cfg)) -1 else effectiveWifiForConfig(cfg).frequency
            })
            HookBridge.hookAllMethods(wiClass, "getIpAddress", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                ctx.result = if (shouldBlockWifiStrict(cfg)) 0 else effectiveWifiForConfig(cfg).ipAddress
            })
            HookBridge.hookAllMethods(wiClass, "getNetworkId", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                ctx.result = if (shouldBlockWifiStrict(cfg)) -1 else effectiveWifiForConfig(cfg).networkId
            })
            HookBridge.hookAllMethods(wiClass, "getSupplicantState", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofWifi) return@hookAllMethods
                if (shouldBlockWifiStrict(cfg)) {
                    ctx.result = SupplicantState.DISCONNECTED
                } else if (effectiveWifiForConfig(cfg).isWifiConnected) {
                    ctx.result = SupplicantState.COMPLETED
                }
            })
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ncClass = HookBridge.findClassIfExists(NetworkCapabilities::class.java.name, cl)
            if (ncClass != null) {
                HookBridge.hookAllMethods(ncClass, "getTransportInfo", after = { ctx ->
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                    val suppress = shouldSuppressWifiForLocation(cfg)
                    val blockStrict = shouldBlockWifiStrict(cfg)
                    if (!cfg.spoofWifi && !suppress) return@hookAllMethods
                    val nc = ctx.thisObject as? NetworkCapabilities ?: return@hookAllMethods
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || ctx.result is WifiInfo) {
                        if (blockStrict) {
                            val neutral = buildSpoofedWifiInfo(WifiSnapshot(isWifiConnected = false), cfg.stealthEnabled)
                            if (neutral != null) {
                                ctx.result = neutral
                            } else {
                                blockRealWifiInfo(ctx.result as? WifiInfo)
                            }
                        } else if (cfg.spoofWifi) {
                            val spoofed = buildSpoofedWifiInfo(effectiveWifiForConfig(cfg), cfg.stealthEnabled)
                            if (spoofed != null) {
                                ctx.result = spoofed
                            } else if (cfg.strictIsolation) {
                                blockRealWifiInfo(ctx.result as? WifiInfo)
                            }
                        } else if (suppress) {
                            sanitizeRealWifiInfo(ctx.result as? WifiInfo)
                        }
                    }
                })
            }
        }
    }

    internal fun buildSpoofedWifiInfo(
        snapshot: WifiSnapshot,
        stealth: Boolean = true,
    ): WifiInfo? {
        val info = runCatching {
            HiddenApiBypass.newInstance(WifiInfo::class.java) as WifiInfo
        }.getOrElse {
            runCatching {
                val ctor = WifiInfo::class.java.getDeclaredConstructor().apply { isAccessible = true }
                ctor.newInstance()
            }.getOrNull()
        } ?: return null

        if (!snapshot.isWifiConnected) {
            runCatching { HookBridge.setObjectField(info, "mBSSID", null) }
            runCatching { HookBridge.setObjectField(info, "mMacAddress", snapshot.macAddress) }
            runCatching { HookBridge.setObjectField(info, "mWifiSsid", null) }
            runCatching { HookBridge.setObjectField(info, "mIpAddress", null) }
            runCatching { HookBridge.setIntField(info, "mRssi", -127) }
            runCatching { HookBridge.setIntField(info, "mLinkSpeed", -1) }
            runCatching { HookBridge.setIntField(info, "mFrequency", -1) }
            runCatching { HookBridge.setIntField(info, "mNetworkId", -1) }
            runCatching { HookBridge.setObjectField(info, "mSupplicantState", SupplicantState.DISCONNECTED) }
            return info
        }

        val rssi = if (stealth) RealismEngine.jitterRssi(snapshot.rssi, salt = 17) else snapshot.rssi
        val bssid = snapshot.connectedBssid.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
        runCatching { HookBridge.setObjectField(info, "mBSSID", bssid) }
        runCatching { HookBridge.setObjectField(info, "mMacAddress", snapshot.macAddress) }
        runCatching { HookBridge.setIntField(info, "mRssi", rssi) }
        runCatching { HookBridge.setIntField(info, "mLinkSpeed", snapshot.linkSpeed) }
        runCatching { HookBridge.setIntField(info, "mFrequency", snapshot.frequency) }
        runCatching { HookBridge.setIntField(info, "mNetworkId", snapshot.networkId) }
        if (snapshot.ipAddress != 0) {
            runCatching {
                val ip = snapshot.ipAddress
                val bytes = byteArrayOf(
                    (ip and 0xff).toByte(),
                    ((ip ushr 8) and 0xff).toByte(),
                    ((ip ushr 16) and 0xff).toByte(),
                    ((ip ushr 24) and 0xff).toByte(),
                )
                HookBridge.setObjectField(info, "mIpAddress", InetAddress.getByAddress(bytes))
            }
        }
        runCatching {
            HookBridge.setObjectField(info, "mSupplicantState", SupplicantState.COMPLETED)
        }
        runCatching {
            if (snapshot.connectedSsid.isNotBlank()) {
                val wifiSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    WifiSsid.fromBytes(snapshot.connectedSsid.toByteArray(Charsets.UTF_8))
                } else {
                    val ssidCls = Class.forName("android.net.wifi.WifiSsid", false, WifiInfo::class.java.classLoader)
                    HookBridge.callStaticMethod(ssidCls, "createFromAsciiEncoded", snapshot.connectedSsid)
                }
                HookBridge.setObjectField(info, "mWifiSsid", wifiSsid)
            }
        }
        return info
    }

    @Suppress("DEPRECATION")
    internal fun buildSpoofedScanResult(
        ap: WifiApSnapshot,
        index: Int = 0,
        stealth: Boolean = true,
    ): ScanResult? {
        val sr = runCatching {
            HiddenApiBypass.newInstance(ScanResult::class.java) as ScanResult
        }.getOrElse {
            runCatching {
                val ctor = ScanResult::class.java.getDeclaredConstructor().apply { isAccessible = true }
                ctor.newInstance()
            }.getOrNull()
        } ?: return null

        val level = if (stealth) {
            RealismEngine.jitterRssi(ap.level, salt = index * 31 + ap.bssid.hashCode())
        } else {
            ap.level
        }
        val tsUs = (SystemClock.elapsedRealtime() * 1000L) - if (stealth) (index * 45_000L) else 0L

        runCatching { sr.SSID = ap.ssid }
        runCatching { sr.BSSID = ap.bssid }
        runCatching { sr.capabilities = ap.capabilities }
        runCatching { sr.level = level }
        runCatching { sr.frequency = ap.frequency }
        runCatching { sr.channelWidth = ap.channelWidth }
        runCatching { sr.timestamp = tsUs }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ap.ssid.isNotBlank()) {
                val wifiSsid = WifiSsid.fromBytes(ap.ssid.toByteArray(Charsets.UTF_8))
                HookBridge.callMethod(sr, "setWifiSsid", wifiSsid)
            }
        }
        return sr
    }
}
