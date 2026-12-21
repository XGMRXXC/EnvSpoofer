package com.envspoofer.app.capture

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.CancellationSignal
import android.telephony.CellIdentityCdma
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.gsm.GsmCellLocation
import android.util.Log
import com.envspoofer.app.model.BluetoothSnapshot
import com.envspoofer.app.model.BtDeviceSnapshot
import com.envspoofer.app.model.CellRadioType
import com.envspoofer.app.model.CellSnapshot
import com.envspoofer.app.model.CellTowerSnapshot
import com.envspoofer.app.model.EnvProfile
import com.envspoofer.app.model.LocationSnapshot
import com.envspoofer.app.model.PublicNetworkSnapshot
import com.envspoofer.app.model.WifiApSnapshot
import com.envspoofer.app.model.WifiSnapshot
import com.envspoofer.app.root.MockLocationController
import com.envspoofer.app.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume

object EnvCaptureManager {
    private const val TAG = "EnvCapture"
    private val cellExecutor = Executors.newSingleThreadExecutor()

    suspend fun captureAll(context: Context, useRootFallback: Boolean = true): EnvProfile =
        withContext(Dispatchers.IO) {
            val location = MockLocationController.withMockSuspended(context) {
                captureLocation(context, useRootFallback)
            }
            val wifi = captureWifi(context, useRootFallback)
            val bluetooth = captureBluetooth(context, useRootFallback)
            val cell = captureCell(context, useRootFallback)

            val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            val ssidLabel = wifi.connectedSsid.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            val defaultName = if (ssidLabel != null) {
                "环境 $ssidLabel ($stamp)"
            } else {
                "环境快照 $stamp"
            }

            EnvProfile(
                name = defaultName,
                note = "采集于 $stamp",
                location = location.copy(
                    capturedLatitude = location.latitude,
                    capturedLongitude = location.longitude,
                    capturedAltitude = location.altitude,
                ),
                wifi = wifi,
                bluetooth = bluetooth,
                cell = cell,
            )
        }

    private data class RemotePublicInfo(
        val ip: String = "",
        val city: String = "",
        val region: String = "",
        val country: String = "",
        val org: String = "",
        val latitude: Double? = null,
        val longitude: Double? = null,
        val error: String = "",
    )

    private val publicNetworkLock = Any()
    @Volatile
    private var publicNetworkCache: PublicNetworkSnapshot? = null
    @Volatile
    private var publicNetworkCacheAt: Long = 0L

    /**
     * Captures the local transport (DNS/gateway/interface/operator) and the public egress IP.
     * The public IP is the address observed by the remote service, not the local WifiInfo IP.
     * HTTP is rate-limited by the cache; callers can force a refresh from a background coroutine.
     */
    @SuppressLint("MissingPermission")
    suspend fun capturePublicNetwork(
        context: Context,
        force: Boolean = false,
        ttlMs: Long = 10_000L,
    ): PublicNetworkSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force) {
            val cached = publicNetworkCache
            if (cached != null && now - publicNetworkCacheAt < ttlMs) return@withContext cached
        }

        val local = captureLocalNetworkEnvironment(context, now)
        val remote = fetchPublicNetworkInfo()
        val result = local.copy(
            publicIp = remote.ip,
            city = remote.city,
            region = remote.region,
            country = remote.country,
            org = remote.org,
            latitude = remote.latitude,
            longitude = remote.longitude,
            capturedAtMs = System.currentTimeMillis(),
            error = remote.error,
        )
        synchronized(publicNetworkLock) {
            publicNetworkCache = result
            publicNetworkCacheAt = System.currentTimeMillis()
        }
        result
    }

    @SuppressLint("MissingPermission")
    private fun captureLocalNetworkEnvironment(
        context: Context,
        now: Long,
    ): PublicNetworkSnapshot {
        var transport = "none"
        var operator = ""
        var dnsServers: List<String> = emptyList()
        var gateway = ""
        var interfaceName = ""
        var httpProxy = ""

        runCatching {
            val cm = context.applicationContext.getSystemService(
                Context.CONNECTIVITY_SERVICE,
            ) as? ConnectivityManager
            val active = cm?.activeNetwork
            val capabilities = active?.let { cm.getNetworkCapabilities(it) }
            val link = active?.let { cm.getLinkProperties(it) }
            transport = transportLabel(capabilities)
            dnsServers = link?.dnsServers
                ?.mapNotNull { it.hostAddress }
                ?.filter { it.isNotBlank() }
                ?: emptyList()
            gateway = link?.routes
                ?.firstOrNull { it.isDefaultRoute }
                ?.gateway
                ?.hostAddress
                .orEmpty()
            interfaceName = link?.interfaceName.orEmpty()
            httpProxy = link?.httpProxy?.toString().orEmpty()
        }

        runCatching {
            val tm = context.applicationContext.getSystemService(
                Context.TELEPHONY_SERVICE,
            ) as? TelephonyManager
            operator = listOf(
                tm?.networkOperatorName.orEmpty(),
                tm?.networkOperator.orEmpty(),
            ).filter { it.isNotBlank() }.distinct().joinToString(" / ")
        }

        return PublicNetworkSnapshot(
            transport = transport,
            operator = operator,
            dnsServers = dnsServers,
            gateway = gateway,
            interfaceName = interfaceName,
            httpProxy = httpProxy,
            capturedAtMs = now,
        )
    }

    private fun transportLabel(capabilities: NetworkCapabilities?): String {
        if (capabilities == null) return "none"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
            else -> "other"
        }
    }

    private fun fetchPublicNetworkInfo(): RemotePublicInfo {
        val attempts = listOf(
            "https://ipinfo.io/json",
            "https://api.ipify.org?format=json",
        )
        var lastError = ""
        for (url in attempts) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2_500
                    readTimeout = 2_500
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "EnvSpoofer/1.0")
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    lastError = "HTTP $code"
                    continue
                }
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(text)
                val loc = json.optString("loc").split(",")
                val lat = loc.getOrNull(0)?.trim()?.toDoubleOrNull()
                val lon = loc.getOrNull(1)?.trim()?.toDoubleOrNull()
                return RemotePublicInfo(
                    ip = json.optString("ip"),
                    city = json.optString("city"),
                    region = json.optString("region"),
                    country = json.optString("country"),
                    org = json.optString("org"),
                    latitude = lat,
                    longitude = lon,
                )
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            } finally {
                runCatching { connection?.disconnect() }
            }
        }
        return RemotePublicInfo(error = lastError)
    }

    private fun isMock(loc: Location): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            loc.isMock
        } else {
            @Suppress("DEPRECATION")
            loc.isFromMockProvider
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestCurrentLocation(
        lm: LocationManager,
        provider: String,
        timeoutMs: Long,
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    lm.getCurrentLocation(provider, signal, cellExecutor) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureLocation(context: Context, useRootFallback: Boolean): LocationSnapshot {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        var best: Location? = null

        // Stage 1: actively request a fresh non-mock fix on Android 11+
        if (lm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val allProviders = runCatching { lm.allProviders }.getOrDefault(emptyList())
            val candidates = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(LocationManager.FUSED_PROVIDER to 1800L)
                }
                add(LocationManager.NETWORK_PROVIDER to 1800L)
                add(LocationManager.GPS_PROVIDER to 2000L)
            }.filter { (provider, _) ->
                allProviders.contains(provider) && runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
            }

            for ((provider, timeoutMs) in candidates) {
                val fresh = requestCurrentLocation(lm, provider, timeoutMs)
                if (fresh != null && !isMock(fresh)) {
                    best = fresh
                    break
                }
            }
        }

        // Stage 2: filtered getLastKnownLocation fallback (ignoring mock locations)
        if (best == null && lm != null) {
            runCatching {
                val providers = lm.getProviders(true)
                for (provider in providers) {
                    val loc = lm.getLastKnownLocation(provider) ?: continue
                    if (isMock(loc)) continue
                    if (best == null || loc.time > best!!.time) {
                        best = loc
                    }
                }
            }
        }

        // Stage 3: filtered Root dumpsys location fallback
        if (best == null && useRootFallback && RootShell.isRootAvailable()) {
            parseLocationFromDumpsys()?.let { return it }
        }

        val loc = best ?: return LocationSnapshot()
        return LocationSnapshot(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitude = loc.altitude,
            accuracy = loc.accuracy.takeIf { it > 0f } ?: 8.0f,
            bearing = loc.bearing,
            speed = loc.speed,
            provider = loc.provider ?: LocationManager.GPS_PROVIDER,
            enableJitter = true,
        )
    }

    private fun parseLocationFromDumpsys(): LocationSnapshot? {
        val out = RootShell.exec("dumpsys location | grep -m 25 'Location\\['", timeoutSeconds = 4L)
        if (!out.isSuccess || out.stdout.isBlank()) return null
        val regex = Regex("""Location\[(\w+)\s+([-+]?\d+\.\d+),([-+]?\d+\.\d+).*?(?:hAcc|acc)=([0-9.]+)""")
        for (line in out.stdout.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.contains("last mock location", ignoreCase = true)) continue
            if (trimmed.contains("mock]") || trimmed.contains(" mock")) continue
            val match = regex.find(trimmed) ?: continue
            val provider = match.groupValues[1]
            val lat = match.groupValues[2].toDoubleOrNull() ?: continue
            val lng = match.groupValues[3].toDoubleOrNull() ?: continue
            val acc = match.groupValues[4].toFloatOrNull() ?: 10.0f
            return LocationSnapshot(
                latitude = lat,
                longitude = lng,
                accuracy = acc,
                provider = provider,
                enableJitter = true,
            )
        }
        return null
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    private fun captureWifi(context: Context, useRootFallback: Boolean): WifiSnapshot {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return WifiSnapshot()

        var ssid = ""
        var bssid = "02:00:00:00:00:00"
        var mac = "02:00:00:00:00:00"
        var ipAddress = 0
        var linkSpeed = 0
        var frequency = 0
        var rssi = -127
        var networkId = -1
        var connected = false

        runCatching {
            val info = wm.connectionInfo
            if (info != null) {
                ssid = cleanSsid(info.ssid)
                bssid = info.bssid ?: "02:00:00:00:00:00"
                mac = info.macAddress ?: "02:00:00:00:00:00"
                ipAddress = info.ipAddress
                linkSpeed = info.linkSpeed
                frequency = info.frequency
                rssi = info.rssi
                networkId = info.networkId
                connected = networkId != -1 && ssid.isNotBlank() && ssid != "<unknown ssid>"
            }
        }

        val aps = LinkedHashMap<String, WifiApSnapshot>()
        // Ask for a fresh scan when the platform allows it, then merge every result we can see.
        // Android may throttle this; the cached scan results are still used below.
        runCatching { wm.startScan() }
        runCatching {
            wm.scanResults
                ?.sortedByDescending { it.level }
                ?.forEach { sr ->
                    val srBssid = sr.BSSID ?: return@forEach
                    if (!aps.containsKey(srBssid) && aps.size < 64) {
                        val srSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            cleanSsid(sr.wifiSsid?.toString())
                        } else {
                            cleanSsid(sr.SSID)
                        }
                        aps[srBssid] = WifiApSnapshot(
                            ssid = srSsid,
                            bssid = srBssid,
                            capabilities = sr.capabilities ?: "[ESS]",
                            level = sr.level,
                            frequency = sr.frequency,
                            channelWidth = sr.channelWidth,
                        )
                    }
                }
        }

        if (useRootFallback && (!connected || bssid == "02:00:00:00:00:00") && RootShell.isRootAvailable()) {
            val rootWifi = parseWifiFromDumpsys()
            if (rootWifi != null) {
                if (ssid.isBlank() || ssid == "<unknown ssid>") ssid = rootWifi.connectedSsid
                if (bssid == "02:00:00:00:00:00") bssid = rootWifi.connectedBssid
                if (mac == "02:00:00:00:00:00" && rootWifi.macAddress != "02:00:00:00:00:00") {
                    mac = rootWifi.macAddress
                }
                if (rssi <= -120) rssi = rootWifi.rssi
                if (frequency <= 0) frequency = rootWifi.frequency
                if (linkSpeed <= 0) linkSpeed = rootWifi.linkSpeed
                connected = connected || rootWifi.isWifiConnected
            }
        }

        if (connected && bssid != "02:00:00:00:00:00" && !aps.containsKey(bssid)) {
            aps[bssid] = WifiApSnapshot(
                ssid = ssid,
                bssid = bssid,
                capabilities = "[WPA2-PSK-CCMP][ESS]",
                level = if (rssi > -120) rssi else -55,
                frequency = if (frequency > 0) frequency else 5180,
                channelWidth = 1,
            )
        }

        return WifiSnapshot(
            connectedSsid = ssid,
            connectedBssid = bssid,
            macAddress = mac,
            ipAddress = ipAddress,
            linkSpeed = if (linkSpeed > 0) linkSpeed else 433,
            frequency = if (frequency > 0) frequency else 5180,
            rssi = if (rssi > -120) rssi else -55,
            networkId = if (networkId >= 0) networkId else 1,
            isWifiConnected = connected,
            scanResults = aps.values.toList(),
        )
    }

    private fun parseWifiFromDumpsys(): WifiSnapshot? {
        val out = RootShell.exec("dumpsys wifi | grep -m 5 'mWifiInfo'", timeoutSeconds = 4L)
        if (!out.isSuccess || out.stdout.isBlank()) return null
        val line = out.stdout
        val ssid = cleanSsid(Regex("""SSID:\s*"?([^",]+)"?""").find(line)?.groupValues?.get(1))
        val bssid = Regex("""BSSID:\s*([0-9a-fA-F:]{17})""").find(line)?.groupValues?.get(1)
            ?: "02:00:00:00:00:00"
        val mac = Regex("""MAC:\s*([0-9a-fA-F:]{17})""").find(line)?.groupValues?.get(1)
            ?: "02:00:00:00:00:00"
        val rssi = Regex("""RSSI:\s*(-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -55
        val speed = Regex("""Link speed:\s*(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 433
        val freq = Regex("""Frequency:\s*(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 5180
        val validSsid = ssid.isNotBlank() && ssid != "<unknown ssid>" && ssid != "none"
        return WifiSnapshot(
            connectedSsid = if (validSsid) ssid else "",
            connectedBssid = bssid,
            macAddress = mac,
            rssi = rssi,
            linkSpeed = speed,
            frequency = freq,
            isWifiConnected = validSsid && bssid != "02:00:00:00:00:00",
        )
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private suspend fun captureBluetooth(
        context: Context,
        useRootFallback: Boolean,
    ): BluetoothSnapshot {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bm?.adapter ?: @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) return BluetoothSnapshot()

        val enabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        val adapterName = runCatching { adapter.name }.getOrNull().orEmpty().ifBlank { "Android" }
        var adapterAddress = runCatching { adapter.address }.getOrNull().orEmpty()
            .ifBlank { "02:00:00:00:00:00" }

        if (useRootFallback && adapterAddress == "02:00:00:00:00:00" && RootShell.isRootAvailable()) {
            val res = RootShell.exec("settings get secure bluetooth_address", timeoutSeconds = 3L)
            val mac = res.stdout.trim()
            if (mac.matches(Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}"))) {
                adapterAddress = mac
            }
        }

        val bonded = mutableListOf<BtDeviceSnapshot>()
        runCatching {
            adapter.bondedDevices?.forEach { dev ->
                bonded += BtDeviceSnapshot(
                    name = runCatching { dev.name }.getOrNull().orEmpty(),
                    address = dev.address ?: "00:00:00:00:00:00",
                    deviceClass = runCatching { dev.bluetoothClass?.deviceClass }.getOrNull() ?: 0x1F00,
                    bondState = runCatching { dev.bondState }.getOrDefault(BluetoothDevice.BOND_BONDED),
                    type = runCatching { dev.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_CLASSIC),
                    rssi = -55,
                )
            }
        }

        val nearbyMap = ConcurrentHashMap<String, BtDeviceSnapshot>()
        if (enabled) {
            val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
            if (scanner != null) {
                val callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult?) {
                        val dev = result?.device ?: return
                        val addr = dev.address ?: return
                        if (nearbyMap.size >= 25 && !nearbyMap.containsKey(addr)) return
                        val devName = runCatching {
                            result.scanRecord?.deviceName ?: dev.name
                        }.getOrNull().orEmpty()
                        nearbyMap[addr] = BtDeviceSnapshot(
                            name = devName,
                            address = addr,
                            deviceClass = runCatching { dev.bluetoothClass?.deviceClass }.getOrNull() ?: 0x1F00,
                            bondState = runCatching { dev.bondState }.getOrDefault(BluetoothDevice.BOND_NONE),
                            type = runCatching { dev.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_LE),
                            rssi = result.rssi,
                        )
                    }
                }
                val started = runCatching {
                    scanner.startScan(callback)
                    true
                }.getOrDefault(false)
                if (started) {
                    delay(1800L)
                    runCatching { scanner.stopScan(callback) }
                }
            }
        }

        return BluetoothSnapshot(
            adapterName = adapterName,
            adapterAddress = adapterAddress,
            isEnabled = enabled,
            bondedDevices = bonded,
            nearbyDevices = nearbyMap.values.sortedByDescending { it.rssi },
        )
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun captureCell(context: Context, useRootFallback: Boolean): CellSnapshot {
        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return CellSnapshot()

        // Collect TelephonyManager handles for all active SIM subscriptions (active data SIM first).
        val managers = collectSubscriptionManagers(context, baseTm)
        val primaryTm = managers.firstOrNull() ?: baseTm

        var netOp = ""
        var netOpName = ""
        var netCountry = ""
        var simOp = ""
        var simOpName = ""
        var simCountry = ""
        var netType = TelephonyManager.NETWORK_TYPE_LTE
        var phoneType = TelephonyManager.PHONE_TYPE_GSM

        for (tm in managers) {
            if (netOp.isBlank()) netOp = runCatching { tm.networkOperator }.getOrNull().orEmpty()
            if (netOpName.isBlank()) netOpName = runCatching { tm.networkOperatorName }.getOrNull().orEmpty()
            if (netCountry.isBlank()) netCountry = runCatching { tm.networkCountryIso }.getOrNull().orEmpty()
            if (simOp.isBlank()) simOp = runCatching { tm.simOperator }.getOrNull().orEmpty()
            if (simOpName.isBlank()) simOpName = runCatching { tm.simOperatorName }.getOrNull().orEmpty()
            if (simCountry.isBlank()) simCountry = runCatching { tm.simCountryIso }.getOrNull().orEmpty()
        }
        netType = runCatching { primaryTm.dataNetworkType }.getOrElse {
            runCatching { primaryTm.networkType }.getOrDefault(TelephonyManager.NETWORK_TYPE_LTE)
        }
        phoneType = runCatching { primaryTm.phoneType }.getOrDefault(TelephonyManager.PHONE_TYPE_GSM)

        val collected = LinkedHashMap<String, CellTowerSnapshot>()
        fun addTower(tower: CellTowerSnapshot) {
            val key = "${tower.type}-${tower.mcc}-${tower.mnc}-${tower.lacOrTac}-${tower.cidOrNci}-${tower.pciOrPsc}"
            if (!collected.containsKey(key) && collected.size < 64) {
                collected[key] = tower
            }
        }

        // Stage 1: Active modem scan via requestCellInfoUpdate (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            for ((idx, tm) in managers.withIndex()) {
                val activeList = requestCellInfoOnce(tm)
                Log.d(TAG, "Stage 1 requestCellInfoUpdate[tm#$idx]: count=${activeList.size}")
                activeList.forEach { info ->
                    convertCellInfo(info)?.let { addTower(it) }
                }
            }
        }

        // Stage 2: Cached allCellInfo across all active subscriptions. Merge it even when the
        // active scan returned serving cells, because cached neighbors are often more complete.
        for ((idx, tm) in managers.withIndex()) {
            val cached = runCatching { tm.allCellInfo }.onFailure {
                Log.w(TAG, "Stage 2 allCellInfo[tm#$idx] failed: ${it.message}")
            }.getOrNull().orEmpty()
            Log.d(TAG, "Stage 2 allCellInfo[tm#$idx]: count=${cached.size}")
            cached.forEach { info ->
                convertCellInfo(info)?.let { addTower(it) }
            }
        }

        // Stage 3: ServiceState NetworkRegistrationInfo + legacy GsmCellLocation
        if (collected.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for ((idx, tm) in managers.withIndex()) {
                runCatching {
                    val ss = tm.serviceState ?: return@runCatching
                    val sig = tm.signalStrength
                    val defaultDbm = sig?.cellSignalStrengths?.firstOrNull()?.dbm
                        ?.takeIf { it != CellInfo.UNAVAILABLE && it in -150..-30 } ?: -85
                    val defaultLevel = sig?.level ?: CellSignalStrength.SIGNAL_STRENGTH_GOOD
                    val channel = ss.channelNumber.takeIf { it > 0 && it != CellInfo.UNAVAILABLE } ?: 0

                    ss.networkRegistrationInfoList.forEach { nri ->
                        val id = nri.cellIdentity ?: return@forEach
                        convertCellIdentity(id, nri.isRegistered, defaultDbm, defaultLevel, channel)?.let {
                            addTower(it)
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "Stage 3 ServiceState[tm#$idx] failed: ${it.message}")
                }
            }
            Log.d(TAG, "Stage 3 ServiceState total=${collected.size}")
        }

        if (collected.isEmpty()) {
            for (tm in managers) {
                runCatching {
                    val loc = tm.cellLocation as? GsmCellLocation ?: return@runCatching
                    val lac = loc.lac.takeIf { it > 0 && it != CellInfo.UNAVAILABLE } ?: 0
                    val cid = loc.cid.takeIf { it > 0 && it != CellInfo.UNAVAILABLE } ?: 0
                    if (lac > 0 || cid > 0) {
                        val mcc = if (netOp.length >= 3) netOp.substring(0, 3) else "460"
                        val mnc = if (netOp.length > 3) netOp.substring(3) else "00"
                        addTower(
                            CellTowerSnapshot(
                                type = CellRadioType.LTE,
                                registered = true,
                                mcc = mcc,
                                mnc = mnc,
                                lacOrTac = lac,
                                cidOrNci = cid.toLong(),
                                pciOrPsc = loc.psc.takeIf { it > 0 && it != CellInfo.UNAVAILABLE } ?: 0,
                            )
                        )
                    }
                }
            }
        }

        // Stage 4: Enhanced Root dumpsys telephony.registry fallback (handles redacted Android 14-17 format)
        if (collected.isEmpty() && useRootFallback && RootShell.isRootAvailable()) {
            val fromDumpsys = parseCellsFromDumpsys(netOp.ifBlank { simOp })
            Log.d(TAG, "Stage 4 dumpsys fallback: count=${fromDumpsys.size}")
            fromDumpsys.forEach { addTower(it) }
        }

        return CellSnapshot(
            networkOperator = netOp.ifBlank { simOp.ifBlank { "46000" } },
            networkOperatorName = netOpName.ifBlank { simOpName.ifBlank { "China Mobile" } },
            networkCountryIso = netCountry.ifBlank { simCountry.ifBlank { "cn" } },
            simOperator = simOp.ifBlank { netOp.ifBlank { "46000" } },
            simOperatorName = simOpName.ifBlank { netOpName.ifBlank { "China Mobile" } },
            simCountryIso = simCountry.ifBlank { netCountry.ifBlank { "cn" } },
            networkType = netType,
            phoneType = phoneType,
            cells = collected.values.toList(),
        )
    }

    @SuppressLint("MissingPermission")
    private fun collectSubscriptionManagers(
        context: Context,
        baseTm: TelephonyManager,
    ): List<TelephonyManager> {
        val result = ArrayList<TelephonyManager>()
        val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
        val activeSubs = runCatching { sm?.activeSubscriptionInfoList }.getOrNull().orEmpty()
        val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        val orderedSubs = activeSubs.sortedByDescending { it.subscriptionId == dataSubId }

        for (sub in orderedSubs) {
            runCatching {
                result += baseTm.createForSubscriptionId(sub.subscriptionId)
            }
        }
        if (result.isEmpty()) {
            result += baseTm
        }
        return result
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestCellInfoOnce(tm: TelephonyManager): List<CellInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                try {
                    tm.requestCellInfoUpdate(
                        cellExecutor,
                        object : TelephonyManager.CellInfoCallback() {
                            override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                                if (cont.isActive) cont.resume(cellInfo.toList())
                            }

                            override fun onError(errorCode: Int, detail: Throwable?) {
                                Log.w(TAG, "requestCellInfoUpdate onError=$errorCode: ${detail?.message}")
                                if (cont.isActive) cont.resume(emptyList())
                            }
                        },
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "requestCellInfoUpdate threw: ${t.message}")
                    if (cont.isActive) cont.resume(emptyList())
                }
            }
        } ?: emptyList()
    }

    private fun sanitizeInt(value: Int, default: Int = 0): Int =
        if (value == CellInfo.UNAVAILABLE || value == Int.MAX_VALUE || value < 0) default else value

    private fun sanitizeLong(value: Long, default: Long = 0L): Long =
        if (value == CellInfo.UNAVAILABLE_LONG || value == Long.MAX_VALUE || value < 0L) default else value

    private fun sanitizeDbm(value: Int, default: Int = -85): Int =
        if (value == CellInfo.UNAVAILABLE || value !in -150..-30) default else value

    @Suppress("DEPRECATION")
    private fun convertCellInfo(info: CellInfo): CellTowerSnapshot? {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info is CellInfoNr -> {
                val id = info.cellIdentity as? CellIdentityNr ?: return null
                val ss = info.cellSignalStrength
                CellTowerSnapshot(
                    type = CellRadioType.NR,
                    registered = info.isRegistered,
                    mcc = id.mccString ?: "460",
                    mnc = id.mncString ?: "00",
                    lacOrTac = sanitizeInt(id.tac),
                    cidOrNci = sanitizeLong(id.nci),
                    pciOrPsc = sanitizeInt(id.pci),
                    earfcnOrNrarfcn = sanitizeInt(id.nrarfcn),
                    dbm = sanitizeDbm(ss.dbm),
                    asuLevel = sanitizeInt(ss.asuLevel, 20),
                    level = sanitizeInt(ss.level, 3),
                )
            }
            info is CellInfoLte -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()
                val mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()
                CellTowerSnapshot(
                    type = CellRadioType.LTE,
                    registered = info.isRegistered,
                    mcc = mcc ?: "460",
                    mnc = mnc ?: "00",
                    lacOrTac = sanitizeInt(id.tac),
                    cidOrNci = sanitizeLong(id.ci.toLong()),
                    pciOrPsc = sanitizeInt(id.pci),
                    earfcnOrNrarfcn = sanitizeInt(id.earfcn),
                    dbm = sanitizeDbm(ss.dbm),
                    asuLevel = sanitizeInt(ss.asuLevel, 20),
                    level = sanitizeInt(ss.level, 3),
                )
            }
            info is CellInfoGsm -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()
                val mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()
                CellTowerSnapshot(
                    type = CellRadioType.GSM,
                    registered = info.isRegistered,
                    mcc = mcc ?: "460",
                    mnc = mnc ?: "00",
                    lacOrTac = sanitizeInt(id.lac),
                    cidOrNci = sanitizeLong(id.cid.toLong()),
                    pciOrPsc = sanitizeInt(id.bsic),
                    earfcnOrNrarfcn = sanitizeInt(id.arfcn),
                    dbm = sanitizeDbm(ss.dbm),
                    asuLevel = sanitizeInt(ss.asuLevel, 16),
                    level = sanitizeInt(ss.level, 3),
                )
            }
            info is CellInfoWcdma -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()
                val mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()
                CellTowerSnapshot(
                    type = CellRadioType.WCDMA,
                    registered = info.isRegistered,
                    mcc = mcc ?: "460",
                    mnc = mnc ?: "00",
                    lacOrTac = sanitizeInt(id.lac),
                    cidOrNci = sanitizeLong(id.cid.toLong()),
                    pciOrPsc = sanitizeInt(id.psc),
                    earfcnOrNrarfcn = sanitizeInt(id.uarfcn),
                    dbm = sanitizeDbm(ss.dbm),
                    asuLevel = sanitizeInt(ss.asuLevel, 16),
                    level = sanitizeInt(ss.level, 3),
                )
            }
            info is CellInfoCdma -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                CellTowerSnapshot(
                    type = CellRadioType.CDMA,
                    registered = info.isRegistered,
                    mcc = "460",
                    mnc = sanitizeInt(id.systemId).toString(),
                    lacOrTac = sanitizeInt(id.networkId),
                    cidOrNci = sanitizeLong(id.basestationId.toLong()),
                    pciOrPsc = 0,
                    earfcnOrNrarfcn = 0,
                    dbm = sanitizeDbm(ss.dbm),
                    asuLevel = sanitizeInt(ss.asuLevel, 16),
                    level = sanitizeInt(ss.level, 3),
                )
            }
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun convertCellIdentity(
        id: android.telephony.CellIdentity,
        registered: Boolean,
        dbm: Int,
        level: Int,
        defaultChannel: Int,
    ): CellTowerSnapshot? {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && id is CellIdentityNr -> CellTowerSnapshot(
                type = CellRadioType.NR,
                registered = registered,
                mcc = id.mccString ?: "460",
                mnc = id.mncString ?: "00",
                lacOrTac = sanitizeInt(id.tac),
                cidOrNci = sanitizeLong(id.nci),
                pciOrPsc = sanitizeInt(id.pci),
                earfcnOrNrarfcn = sanitizeInt(id.nrarfcn, defaultChannel),
                dbm = dbm,
                level = level,
            )
            id is CellIdentityLte -> CellTowerSnapshot(
                type = CellRadioType.LTE,
                registered = registered,
                mcc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()) ?: "460",
                mnc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()) ?: "00",
                lacOrTac = sanitizeInt(id.tac),
                cidOrNci = sanitizeLong(id.ci.toLong()),
                pciOrPsc = sanitizeInt(id.pci),
                earfcnOrNrarfcn = sanitizeInt(id.earfcn, defaultChannel),
                dbm = dbm,
                level = level,
            )
            id is CellIdentityGsm -> CellTowerSnapshot(
                type = CellRadioType.GSM,
                registered = registered,
                mcc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()) ?: "460",
                mnc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()) ?: "00",
                lacOrTac = sanitizeInt(id.lac),
                cidOrNci = sanitizeLong(id.cid.toLong()),
                pciOrPsc = sanitizeInt(id.bsic),
                earfcnOrNrarfcn = sanitizeInt(id.arfcn, defaultChannel),
                dbm = dbm,
                level = level,
            )
            id is CellIdentityWcdma -> CellTowerSnapshot(
                type = CellRadioType.WCDMA,
                registered = registered,
                mcc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else id.mcc.toString()) ?: "460",
                mnc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else id.mnc.toString()) ?: "00",
                lacOrTac = sanitizeInt(id.lac),
                cidOrNci = sanitizeLong(id.cid.toLong()),
                pciOrPsc = sanitizeInt(id.psc),
                earfcnOrNrarfcn = sanitizeInt(id.uarfcn, defaultChannel),
                dbm = dbm,
                level = level,
            )
            id is CellIdentityCdma -> CellTowerSnapshot(
                type = CellRadioType.CDMA,
                registered = registered,
                mcc = "460",
                mnc = sanitizeInt(id.systemId).toString(),
                lacOrTac = sanitizeInt(id.networkId),
                cidOrNci = sanitizeLong(id.basestationId.toLong()),
                dbm = dbm,
                level = level,
            )
            else -> null
        }
    }

    private fun parseCellsFromDumpsys(operator: String): List<CellTowerSnapshot> {
        val out = RootShell.exec(
            "dumpsys telephony.registry | grep -E 'mCellInfo=|mChannelNumber=' | head -n 12",
            timeoutSeconds = 4L,
        )
        if (!out.isSuccess || out.stdout.isBlank()) return emptyList()
        val text = out.stdout
        val channelFallback = Regex("""mChannelNumber=(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val defaultMcc = if (operator.length >= 3) operator.substring(0, 3) else "460"
        val defaultMnc = if (operator.length > 3) operator.substring(3) else "00"

        val results = mutableListOf<CellTowerSnapshot>()
        val blocks = Regex("""CellInfo(Nr|Lte|Gsm|Wcdma):\{.*?\}\s*\}""").findAll(text).toList()
        for (block in blocks) {
            val radioStr = block.groupValues[1]
            val body = block.value
            val type = when (radioStr) {
                "Nr" -> CellRadioType.NR
                "Lte" -> CellRadioType.LTE
                "Gsm" -> CellRadioType.GSM
                "Wcdma" -> CellRadioType.WCDMA
                else -> CellRadioType.LTE
            }
            val mcc = Regex("""mMcc\s*=\s*(\d+)""").find(body)?.groupValues?.get(1) ?: defaultMcc
            val mnc = Regex("""mMnc\s*=\s*(\d+)""").find(body)?.groupValues?.get(1) ?: defaultMnc
            val tac = Regex("""(?:mTac|mLac)\s*=\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val cid = Regex("""(?:mNci|mCi|mCid)\s*=\s*(\d+)""").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val pci = Regex("""(?:mPci|mPsc|mBsic)\s*=\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val arfcn = Regex("""(?:mNrArfcn|mEarfcn|mArfcn|mUarfcn)\s*=\s*(\d+)""")
                .find(body)?.groupValues?.get(1)?.toIntOrNull() ?: channelFallback
            val dbm = Regex("""(?:ssRsrp|rsrp|rssi|rscp|dbm)\s*=\s*(-?\d+)""")
                .find(body)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -150..-30 } ?: -85
            val level = Regex("""level\s*=\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
                ?: CellSignalStrength.SIGNAL_STRENGTH_GOOD
            val registered = body.contains("mRegistered=YES") || body.contains("mRegistered=true")

            results += CellTowerSnapshot(
                type = type,
                registered = registered,
                mcc = mcc,
                mnc = mnc,
                lacOrTac = tac,
                cidOrNci = cid,
                pciOrPsc = pci,
                earfcnOrNrarfcn = arfcn,
                dbm = dbm,
                asuLevel = 20,
                level = level,
            )
        }
        return results
    }

    private fun cleanSsid(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length - 1)
        }
        return s
    }
}
