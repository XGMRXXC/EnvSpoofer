package com.envspoofer.app.xposed

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.envspoofer.app.model.BtDeviceSnapshot

object BluetoothHook {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun shutdownForHotReload() {
        runCatching { mainHandler.removeCallbacksAndMessages(null) }
    }

    fun install(pkg: String, cl: ClassLoader) {
        val adapterClass = HookBridge.findClassIfExists(BluetoothAdapter::class.java.name, cl)
        if (adapterClass != null) {
            HookBridge.hookAllMethods(adapterClass, "getName", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = "Android"
                    return@hookAllMethods
                }
                val name = cfg.profile.bluetooth.adapterName
                if (name.isNotBlank()) {
                    ctx.result = name
                } else if (cfg.strictIsolation) {
                    ctx.result = "Android"
                }
            })

            HookBridge.hookAllMethods(adapterClass, "getAddress", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = "02:00:00:00:00:00"
                    return@hookAllMethods
                }
                val addr = cfg.profile.bluetooth.adapterAddress
                if (addr.isNotBlank()) {
                    ctx.result = addr
                } else if (cfg.strictIsolation) {
                    ctx.result = "02:00:00:00:00:00"
                }
            })

            HookBridge.hookAllMethods(adapterClass, "isEnabled", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                ctx.result = if (cfg.isFallbackBlocked) false else cfg.profile.bluetooth.isEnabled
            })

            HookBridge.hookAllMethods(adapterClass, "getState", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                ctx.result = if (!cfg.isFallbackBlocked && cfg.profile.bluetooth.isEnabled) {
                    BluetoothAdapter.STATE_ON
                } else {
                    BluetoothAdapter.STATE_OFF
                }
            })

            HookBridge.hookAllMethods(adapterClass, "getBondedDevices", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = emptySet<BluetoothDevice>()
                    return@hookAllMethods
                }
                val adapter = ctx.thisObject as? BluetoothAdapter
                if (adapter == null) {
                    if (cfg.strictIsolation) ctx.result = emptySet<BluetoothDevice>()
                    return@hookAllMethods
                }
                val devices = cfg.profile.bluetooth.bondedDevices.mapNotNull { snap ->
                    runCatching { adapter.getRemoteDevice(snap.address.uppercase()) }.getOrNull()
                }.toSet()
                ctx.result = devices
            })
        }

        val devClass = HookBridge.findClassIfExists(BluetoothDevice::class.java.name, cl)
        if (devClass != null) {
            HookBridge.hookAllMethods(devClass, "getName", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                val dev = ctx.thisObject as? BluetoothDevice ?: return@hookAllMethods
                val match = findDeviceSnapshot(dev.address, cfg.profile.bluetooth.bondedDevices, cfg.profile.bluetooth.nearbyDevices)
                if (match != null && match.name.isNotBlank()) {
                    ctx.result = match.name
                }
            })

            HookBridge.hookAllMethods(devClass, "getBondState", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                val dev = ctx.thisObject as? BluetoothDevice ?: return@hookAllMethods
                val match = findDeviceSnapshot(dev.address, cfg.profile.bluetooth.bondedDevices, cfg.profile.bluetooth.nearbyDevices)
                if (match != null) {
                    ctx.result = match.bondState
                }
            })

            HookBridge.hookAllMethods(devClass, "getType", after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (!cfg.spoofBluetooth) return@hookAllMethods
                val dev = ctx.thisObject as? BluetoothDevice ?: return@hookAllMethods
                val match = findDeviceSnapshot(dev.address, cfg.profile.bluetooth.bondedDevices, cfg.profile.bluetooth.nearbyDevices)
                if (match != null) {
                    ctx.result = match.type
                }
            })
        }

        val leScannerClass = HookBridge.findClassIfExists(BluetoothLeScanner::class.java.name, cl)
        if (leScannerClass != null) {
            HookBridge.hookAllMethods(
                leScannerClass,
                "startScan",
                before = { ctx ->
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                    if (!cfg.spoofBluetooth) return@hookAllMethods
                    if (cfg.isFallbackBlocked || cfg.strictIsolation) {
                        ctx.result = null
                        ctx.returnEarly = true
                        if (!cfg.isFallbackBlocked) {
                            val callback = ctx.args.firstOrNull { it is ScanCallback } as? ScanCallback
                            if (callback != null) {
                                dispatchSyntheticBleScan(callback, cfg.profile.bluetooth.nearbyDevices, cfg.stealthEnabled)
                            }
                        }
                    }
                },
                after = { ctx ->
                    val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                    if (!cfg.spoofBluetooth || cfg.isFallbackBlocked || cfg.strictIsolation) return@hookAllMethods
                    val callback = ctx.args.firstOrNull { it is ScanCallback } as? ScanCallback ?: return@hookAllMethods
                    dispatchSyntheticBleScan(callback, cfg.profile.bluetooth.nearbyDevices, cfg.stealthEnabled)
                },
            )
        }
    }

    private fun dispatchSyntheticBleScan(
        callback: ScanCallback,
        nearby: List<BtDeviceSnapshot>,
        stealth: Boolean,
    ) {
        if (nearby.isEmpty()) return
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull() ?: return
        nearby.forEachIndexed { idx, snap ->
            val delayMs = if (stealth) 65L + idx * 35L else 120L
            mainHandler.postDelayed({
                runCatching {
                    val dev = adapter.getRemoteDevice(snap.address.uppercase())
                    val sr = buildBleScanResult(dev, snap, idx, stealth)
                    callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, sr)
                }
            }, delayMs)
        }
    }

    private fun findDeviceSnapshot(
        address: String?,
        bonded: List<BtDeviceSnapshot>,
        nearby: List<BtDeviceSnapshot>,
    ): BtDeviceSnapshot? {
        if (address.isNullOrBlank()) return null
        return bonded.firstOrNull { it.address.equals(address, ignoreCase = true) }
            ?: nearby.firstOrNull { it.address.equals(address, ignoreCase = true) }
    }

    private fun buildBleScanResult(
        device: BluetoothDevice,
        snap: BtDeviceSnapshot,
        index: Int,
        stealth: Boolean,
    ): ScanResult {
        val record: ScanRecord? = runCatching {
            val nameBytes = snap.name.toByteArray(Charsets.UTF_8)
            if (nameBytes.isNotEmpty() && nameBytes.size <= 29) {
                val payload = ByteArray(2 + nameBytes.size)
                payload[0] = (nameBytes.size + 1).toByte()
                payload[1] = 0x09.toByte()
                System.arraycopy(nameBytes, 0, payload, 2, nameBytes.size)
                HookBridge.callStaticMethod(ScanRecord::class.java, "parseFromBytes", payload) as? ScanRecord
            } else {
                null
            }
        }.getOrNull()

        val rssi = if (stealth) RealismEngine.jitterRssi(snap.rssi, salt = index * 19) else snap.rssi
        return ScanResult(
            device,
            record,
            rssi,
            SystemClock.elapsedRealtimeNanos(),
        )
    }
}
