package com.envspoofer.app.xposed

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.AttributionSource
import android.location.Location
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.telephony.ServiceState
import android.telephony.gsm.GsmCellLocation
import com.envspoofer.app.model.EffectiveSpoofConfig
import com.envspoofer.app.model.LocationSnapshot
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object SystemFrameworkHook {

    private data class ActiveSystemLocationReg(
        val regRef: WeakReference<Any>,
        val providerName: String,
        val callerPkg: String,
        val callerPid: Int,
        val cl: ClassLoader,
    )

    private data class ActiveSystemGnss(
        val listenerRef: WeakReference<Any>,
        val binder: IBinder,
        val callerPkg: String,
        val sentStart: AtomicBoolean = AtomicBoolean(false),
    )

    private data class ActiveSystemNmea(
        val listenerRef: WeakReference<Any>,
        val binder: IBinder,
        val callerPkg: String,
        val callerPid: Int,
    )

    private data class ActiveSystemGnssMeas(
        val listenerRef: WeakReference<Any>,
        val binder: IBinder,
        val callerPkg: String,
    )

    private data class ActiveLocationListenerMeta(
        val callerPkg: String,
        val callerPid: Int,
        val providerName: String,
    )

    private const val SELF_PACKAGE = "com.envspoofer.app"
    private val systemServerInstalled = AtomicBoolean(false)
    private val phoneServiceInstalled = AtomicBoolean(false)
    private val bluetoothServiceInstalled = AtomicBoolean(false)
    private val wifiHooked = AtomicBoolean(false)
    private val connectivityHooked = AtomicBoolean(false)
    private val feedStarted = AtomicBoolean(false)
    private val telephonyListenerToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val hookedPhoneStateProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val nmeaListenerToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val hookedNmeaProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val gnssStatusListenerToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val hookedGnssStatusProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val gnssMeasListenerToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val hookedGnssMeasProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val locationListenerMeta = Collections.synchronizedMap(WeakHashMap<IBinder, ActiveLocationListenerMeta>())
    private val hookedLocationListenerProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val currentLocCallbackToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val bleScannerToPkg = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val hookedBleScannerProxyClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val activeLocationRegs = ConcurrentHashMap<Int, ActiveSystemLocationReg>()
    private val activeGnssListeners = ConcurrentHashMap<IBinder, ActiveSystemGnss>()
    private val activeNmeaListeners = ConcurrentHashMap<IBinder, ActiveSystemNmea>()
    private val activeGnssMeasListeners = ConcurrentHashMap<IBinder, ActiveSystemGnssMeas>()
    private val nmeaPrimedAtByPid = ConcurrentHashMap<Int, Long>()
    private val firstGpsRegAtByPid = ConcurrentHashMap<Int, Long>()
    private val sysFeedScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "EnvSpoofer-SysLocFeed").apply { isDaemon = true }
    }
    private val inSyntheticSysDispatch = ThreadLocal.withInitial { false }
    private val inFuckMiSanitizedDeliver = ThreadLocal.withInitial { false }
    private val sysLocTickCount = AtomicInteger(0)
    private val sysFeedCycle = AtomicInteger(0)
    private val loggedWifiSuppress = AtomicBoolean(false)
    private val loggedCellSuppress = AtomicBoolean(false)
    private val loggedFuckMiHalBlock = AtomicBoolean(false)
    private val loggedFuckMiEgress = AtomicBoolean(false)

    fun isSystemServerInstalled(): Boolean = systemServerInstalled.get()

    fun shutdownForHotReload() {
        systemServerInstalled.set(false)
        phoneServiceInstalled.set(false)
        bluetoothServiceInstalled.set(false)
        wifiHooked.set(false)
        connectivityHooked.set(false)
        runCatching { sysFeedScheduler.shutdownNow() }
        activeLocationRegs.clear()
        activeGnssListeners.clear()
        activeNmeaListeners.clear()
        activeGnssMeasListeners.clear()
        locationListenerMeta.clear()
        currentLocCallbackToPkg.clear()
        nmeaPrimedAtByPid.clear()
        firstGpsRegAtByPid.clear()
    }

    fun installSystemServer(cl: ClassLoader) {
        if (!systemServerInstalled.compareAndSet(false, true)) return
        installSystemLocation(cl)
        installSystemWifi(cl)
        installSystemConnectivity(cl)
        // On Android 12–17 APEX modules, WifiServiceImpl and ConnectivityService live in their own
        // APEX ClassLoaders and have already started before an LSPosed hot-reload. Probe live
        // binder services from ServiceManager so hooks install immediately without requiring reboot.
        probeRunningSystemServices()
        installSystemTelephonyRegistry(cl)
        SystemPackageHideHook.install(cl)
        NativeSensorHook.installInSystemServer()
        val ssmClass = HookBridge.findClassIfExists("com.android.server.SystemServiceManager", cl)
        if (ssmClass != null) {
            HookBridge.hookAllMethods(ssmClass, "startServiceFromJar", after = { ctx ->
                val path = ctx.args.getOrNull(0) as? String ?: ""
                val cls = ctx.args.getOrNull(1) as? String ?: ""
                val serviceCl = ctx.result?.javaClass?.classLoader ?: return@hookAllMethods
                if (!wifiHooked.get() && (path.contains("wifi", ignoreCase = true) || cls.contains("wifi", ignoreCase = true))) {
                    installSystemWifi(serviceCl)
                }
                if (!connectivityHooked.get() && (path.contains("connectivity", ignoreCase = true) || cls.contains("Connectivity", ignoreCase = true))) {
                    installSystemConnectivity(serviceCl)
                }
            })
        }
    }

    private fun probeRunningSystemServices() {
        runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            if (!wifiHooked.get()) {
                val wifiSvc = HookBridge.callStaticMethod(smClass, "getService", "wifi")
                val wifiCl = wifiSvc?.javaClass?.classLoader
                if (wifiCl != null) {
                    installSystemWifi(wifiCl)
                }
            }
            if (!connectivityHooked.get()) {
                val connSvc = HookBridge.callStaticMethod(smClass, "getService", "connectivity")
                val connCl = connSvc?.javaClass?.classLoader
                if (connCl != null) {
                    installSystemConnectivity(connCl)
                }
            }
        }
    }

    fun installPhoneService(cl: ClassLoader) {
        if (!phoneServiceInstalled.compareAndSet(false, true)) return
        val pimClass = HookBridge.findClassIfExists("com.android.phone.PhoneInterfaceManager", cl) ?: return

        HookBridge.hookAllMethods(pimClass, "getAllCellInfo", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                if (loggedCellSuppress.compareAndSet(false, true)) {
                    HookBridge.log("SystemFrameworkHook suppressed cell info for $caller (overridden/strict)")
                }
                ctx.result = emptyList<Any>()
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val list = CellHook.effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                CellHook.buildCellInfo(tower, CellHook.effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
            }
            if (list.isNotEmpty() || cfg.strictIsolation) {
                ctx.result = list
            }
        })

        HookBridge.hookAllMethods(pimClass, "getAllCellInfoUsingSubId", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                if (loggedCellSuppress.compareAndSet(false, true)) {
                    HookBridge.log("SystemFrameworkHook suppressed cell info for $caller (overridden/strict)")
                }
                ctx.result = emptyList<Any>()
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val list = CellHook.effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                CellHook.buildCellInfo(tower, CellHook.effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
            }
            if (list.isNotEmpty() || cfg.strictIsolation) {
                ctx.result = list
            }
        })

        HookBridge.hookAllMethods(pimClass, "getCachedCellInfo", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                if (loggedCellSuppress.compareAndSet(false, true)) {
                    HookBridge.log("SystemFrameworkHook suppressed cell info for $caller (overridden/strict)")
                }
                ctx.result = emptyList<Any>()
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val list = CellHook.effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                CellHook.buildCellInfo(tower, CellHook.effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
            }
            if (list.isNotEmpty() || cfg.strictIsolation) {
                ctx.result = list
            }
        })

        HookBridge.hookAllMethods(pimClass, "getCellLocation", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                ctx.result = null
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
            if (primary == null) {
                if (cfg.strictIsolation) ctx.result = null
                return@hookAllMethods
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ctx.result !is GsmCellLocation) {
                val identity = CellHook.buildCellInfo(primary, CellHook.effectiveCellForConfig(cfg).networkOperatorName, 0, cfg.stealthEnabled)
                    ?.cellIdentity
                if (identity != null) {
                    ctx.result = identity
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                }
            } else {
                val gsm = GsmCellLocation().apply {
                    setLacAndCid(primary.lacOrTac, primary.cidOrNci.toInt())
                    if (primary.pciOrPsc > 0) {
                        runCatching { HookBridge.callMethod(this, "setPsc", primary.pciOrPsc) }
                    }
                }
                ctx.result = gsm
            }
        })

        HookBridge.hookAllMethods(pimClass, "getLastKnownCellIdentity", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                ctx.result = null
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
            val identity = primary?.let {
                CellHook.buildCellInfo(it, CellHook.effectiveCellForConfig(cfg).networkOperatorName, 0, cfg.stealthEnabled)?.cellIdentity
            }
            if (identity != null) {
                ctx.result = identity
            } else if (cfg.strictIsolation) {
                ctx.result = null
            }
        })

        HookBridge.hookAllMethods(pimClass, "getServiceStateForSlot", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                val stripped = CellHook.stripCellIdentityFromServiceState(ctx.result as? ServiceState)
                if (stripped != null) {
                    ctx.result = stripped
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                }
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val spoofed = CellHook.buildSpoofedServiceState(ctx.result as? ServiceState, CellHook.effectiveCellForConfig(cfg), cfg.stealthEnabled)
            if (spoofed != null) {
                ctx.result = spoofed
            } else if (cfg.strictIsolation) {
                ctx.result = CellHook.stripCellIdentityFromServiceState(ctx.result as? ServiceState)
            }
        })

        val cellUpdateBefore: (MethodCallContext) -> Unit = { ctx ->
            val caller = resolveCallingPackage(ctx.args)
            val cfg = if (caller != null) HookConfigReader.getEffectiveConfigForSystem(caller) else null
            if (cfg != null) {
                val suppress = CellHook.shouldHideCell(cfg)
                if (suppress || cfg.spoofCell) {
                    val cb = ctx.args.getOrNull(1)
                    val list: List<Any> = if (suppress) {
                        emptyList()
                    } else {
                        CellHook.effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                            CellHook.buildCellInfo(tower, CellHook.effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
                        }
                    }
                    if (cb != null && (suppress || list.isNotEmpty() || cfg.strictIsolation)) {
                        val method = cb.javaClass.methods.firstOrNull {
                            it.name == "onCellInfo" && it.parameterCount == 1
                        }
                        if (method != null) {
                            val invoked = runCatching {
                                method.isAccessible = true
                                method.invoke(cb, list)
                                true
                            }.getOrDefault(false)
                            if (invoked) {
                                ctx.returnEarly = true
                            }
                        }
                    }
                }
            }
        }
        HookBridge.hookAllMethods(pimClass, "requestCellInfoUpdate", before = cellUpdateBefore)
        HookBridge.hookAllMethods(pimClass, "requestCellInfoUpdateWithWorkSource", before = cellUpdateBefore)

        HookBridge.hookAllMethods(pimClass, "getNetworkOperatorForPhone", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else CellHook.effectiveCellForConfig(cfg).networkOperator
        })

        val networkTypeAfter: (MethodCallContext) -> Unit = { ctx ->
            val caller = resolveCallingPackage(ctx.args)
            val cfg = if (caller != null) HookConfigReader.getEffectiveConfigForSystem(caller) else null
            if (cfg != null && cfg.spoofCell) {
                ctx.result = if (cfg.isFallbackBlocked) {
                    android.telephony.TelephonyManager.NETWORK_TYPE_UNKNOWN
                } else {
                    CellHook.effectiveCellForConfig(cfg).networkType
                }
            }
        }
        HookBridge.hookAllMethods(pimClass, "getDataNetworkType", after = networkTypeAfter)
        HookBridge.hookAllMethods(pimClass, "getDataNetworkTypeForSubscriber", after = networkTypeAfter)
        HookBridge.hookAllMethods(pimClass, "getNetworkTypeForSubscriber", after = networkTypeAfter)
        HookBridge.hookAllMethods(pimClass, "getVoiceNetworkTypeForSubscriber", after = networkTypeAfter)

        val miuiPimClass = HookBridge.findClassIfExists("com.android.phone.MiuiPhoneInterfaceManager", cl)
        if (miuiPimClass != null) {
            HookBridge.hookAllMethods(miuiPimClass, "getCellId", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (CellHook.shouldHideCell(cfg)) {
                    ctx.result = ""
                    return@hookAllMethods
                }
                if (!cfg.spoofCell) return@hookAllMethods
                val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
                if (primary != null) {
                    ctx.result = primary.cidOrNci.toString()
                } else if (cfg.strictIsolation) {
                    ctx.result = ""
                }
            })
            HookBridge.hookAllMethods(miuiPimClass, "getLteCellId", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (CellHook.shouldHideCell(cfg)) {
                    ctx.result = -1L
                    return@hookAllMethods
                }
                if (!cfg.spoofCell) return@hookAllMethods
                val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
                if (primary != null) {
                    ctx.result = primary.cidOrNci
                } else if (cfg.strictIsolation) {
                    ctx.result = -1L
                }
            })
            HookBridge.hookAllMethods(miuiPimClass, "getCellLocationForSlot", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                val suppress = CellHook.shouldHideCell(cfg)
                if (!suppress && !cfg.spoofCell) return@hookAllMethods
                val bundle = ctx.result as? Bundle ?: return@hookAllMethods
                if (suppress) {
                    bundle.remove("cid")
                    bundle.remove("lac")
                    bundle.remove("tac")
                    return@hookAllMethods
                }
                val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
                if (primary == null) {
                    if (cfg.strictIsolation) {
                        bundle.remove("cid")
                        bundle.remove("lac")
                        bundle.remove("tac")
                    }
                    return@hookAllMethods
                }
                if (bundle.containsKey("cid")) bundle.putLong("cid", primary.cidOrNci)
                if (bundle.containsKey("lac")) bundle.putInt("lac", primary.lacOrTac)
                if (bundle.containsKey("tac")) bundle.putInt("tac", primary.lacOrTac)
            })
        }

        HookBridge.log("Installed PhoneService system hooks")
    }

    fun installBluetoothService(cl: ClassLoader) {
        if (!bluetoothServiceInstalled.compareAndSet(false, true)) return
        val adapterService = HookBridge.findClassIfExists(
            "com.android.bluetooth.btservice.AdapterService",
            cl,
        ) ?: return

        HookBridge.hookAllMethods(adapterService, "getName", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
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

        HookBridge.hookAllMethods(adapterService, "getAddress", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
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

        HookBridge.hookAllMethods(adapterService, "getBondedDevices", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (!cfg.spoofBluetooth) return@hookAllMethods
            if (cfg.isFallbackBlocked) {
                ctx.result = emptyArray<android.bluetooth.BluetoothDevice>()
                return@hookAllMethods
            }
            val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
            if (adapter == null) {
                if (cfg.strictIsolation) ctx.result = emptyArray<android.bluetooth.BluetoothDevice>()
                return@hookAllMethods
            }
            val list = cfg.profile.bluetooth.bondedDevices.mapNotNull { snap ->
                runCatching { adapter.getRemoteDevice(snap.address.uppercase()) }.getOrNull()
            }.toTypedArray()
            ctx.result = list
        })

        installBluetoothScanHooks(cl)
        HookBridge.log("Installed BluetoothService system hooks")
    }

    private fun installBluetoothScanHooks(cl: ClassLoader) {
        val candidateClasses = listOf(
            "com.android.bluetooth.gatt.GattService",
            "com.android.bluetooth.le_scan.ScanController",
            "com.android.bluetooth.le_scan.TransitionalScanHelper",
        )
        var hookedScanServices = 0
        val registerBefore: (MethodCallContext) -> Unit = { ctx ->
            val caller = resolveCallingPackage(ctx.args)
            val callback = findBinderCallbackArg(ctx.args, "android.bluetooth.le.IScannerCallback")
            val binder = callback?.let {
                runCatching { HookBridge.callMethod(it, "asBinder") as? IBinder }.getOrNull()
            }
            if (caller != null && callback != null && binder != null) {
                bleScannerToPkg[binder] = caller
                hookBleScannerProxyOnce(callback.javaClass)
            }
        }
        val unregisterBefore: (MethodCallContext) -> Unit = { ctx ->
            val callback = findBinderCallbackArg(ctx.args, "android.bluetooth.le.IScannerCallback")
            val binder = callback?.let {
                runCatching { HookBridge.callMethod(it, "asBinder") as? IBinder }.getOrNull()
            }
            if (binder != null) {
                bleScannerToPkg.remove(binder)
            }
        }
        for (className in candidateClasses) {
            val cls = HookBridge.findClassIfExists(className, cl) ?: continue
            HookBridge.hookAllMethods(cls, "registerScanner", before = registerBefore)
            HookBridge.hookAllMethods(cls, "startScan", before = registerBefore)
            HookBridge.hookAllMethods(cls, "unregisterScanner", before = unregisterBefore)
            hookedScanServices++
        }
        if (hookedScanServices > 0) {
            HookBridge.log("Installed Bluetooth BLE scan hooks (targets=$hookedScanServices)")
        }
    }

    private fun hookBleScannerProxyOnce(proxyClass: Class<*>) {
        if (!hookedBleScannerProxyClasses.add(proxyClass)) return

        HookBridge.hookAllMethods(proxyClass, "onScanResult", before = { ctx ->
            val binder = runCatching {
                HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder
            }.getOrNull() ?: return@hookAllMethods
            val caller = bleScannerToPkg[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            val suppressBle = cfg.spoofBluetooth ||
                cfg.isFallbackBlocked ||
                (cfg.spoofLocation && (cfg.strictIsolation || cfg.profile.location.isOverriddenFromCapture()))
            if (suppressBle) {
                ctx.returnEarly = true
            }
        })

        HookBridge.hookAllMethods(proxyClass, "onBatchScanResults", before = { ctx ->
            val binder = runCatching {
                HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder
            }.getOrNull() ?: return@hookAllMethods
            val caller = bleScannerToPkg[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            val suppressBle = cfg.spoofBluetooth ||
                cfg.isFallbackBlocked ||
                (cfg.spoofLocation && (cfg.strictIsolation || cfg.profile.location.isOverriddenFromCapture()))
            if (suppressBle) {
                ctx.setArg(0, emptyList<Any>())
            }
        })
    }

    private fun installSystemLocation(cl: ClassLoader) {
        val lmsClass = HookBridge.findClassIfExists(
            "com.android.server.location.LocationManagerService",
            cl,
        )
        if (lmsClass != null) {
            HookBridge.hookAllMethods(lmsClass, "getLastLocation", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    return@hookAllMethods
                }
                val existing = ctx.result as? Location
                val provider = existing?.provider
                    ?: if (cfg.profile.location.isOverriddenFromCapture()) {
                        LocationManager.GPS_PROVIDER
                    } else {
                        cfg.profile.location.provider.ifBlank { LocationManager.GPS_PROVIDER }
                    }
                ctx.result = LocationHook.buildSpoofedLocation(
                    provider,
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
            })

            HookBridge.hookAllMethods(lmsClass, "registerGnssNmeaCallback", before = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssNmeaListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                val pid = Binder.getCallingPid()
                nmeaListenerToPkg[binder] = caller
                activeNmeaListeners[binder] = ActiveSystemNmea(
                    listenerRef = WeakReference(listener),
                    binder = binder,
                    callerPkg = caller,
                    callerPid = pid,
                )
                hookNmeaProxyOnce(listener.javaClass)
                ensureSystemFeedRunning()
                // Baidu SDK (com.baidu.location.c.d) in :remote registers requestLocationUpdates("gps")
                // BEFORE addNmeaListener(). Prime NMEA per-PID at +15ms (after registration returns),
                // mark nmeaPrimedAtByPid[pid], then push NMEA+GPS beats at +50ms and +180ms so the
                // very first GPS fix in THIS PID evaluates directly to mockGnssStrategy=400, prob=0.
                val cfgNow = HookConfigReader.getEffectiveConfigForSystem(caller)
                if (cfgNow != null && cfgNow.spoofLocation && !cfgNow.isFallbackBlocked &&
                    (cfgNow.stealthEnabled || cfgNow.strongGpsSignal || cfgNow.trajectoryQualityOpt)
                ) {
                    val highQuality = cfgNow.strongGpsSignal || cfgNow.trajectoryQualityOpt
                    sysFeedScheduler.schedule(
                        {
                            runCatching {
                                val ts = System.currentTimeMillis()
                                RealismEngine.buildSyntheticNmeaSentences(
                                    cfgNow.profile.location,
                                    ts,
                                    strongGps = highQuality,
                                    humanize = cfgNow.humanizeEnabled,
                                ).forEach { sentence ->
                                    runCatching { HookBridge.callMethod(listener, "onNmeaReceived", ts, sentence) }
                                }
                                if (pid > 0) nmeaPrimedAtByPid[pid] = ts
                            }
                        },
                        15L,
                        TimeUnit.MILLISECONDS,
                    )
                    sysFeedScheduler.schedule(
                        { primeCallerPidLocationRegistrations(caller, pid) },
                        50L,
                        TimeUnit.MILLISECONDS,
                    )
                    sysFeedScheduler.schedule(
                        { primeCallerPidLocationRegistrations(caller, pid) },
                        180L,
                        TimeUnit.MILLISECONDS,
                    )
                }
            })

            HookBridge.hookAllMethods(lmsClass, "unregisterGnssNmeaCallback", before = { ctx ->
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssNmeaListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                nmeaListenerToPkg.remove(binder)
                val removed = activeNmeaListeners.remove(binder)
                if (removed != null && removed.callerPid > 0 &&
                    activeNmeaListeners.values.none { it.callerPid == removed.callerPid }
                ) {
                    nmeaPrimedAtByPid.remove(removed.callerPid)
                }
            })

            HookBridge.hookAllMethods(lmsClass, "registerGnssStatusCallback", before = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssStatusListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                gnssStatusListenerToPkg[binder] = caller
                val entry = ActiveSystemGnss(
                    listenerRef = WeakReference(listener),
                    binder = binder,
                    callerPkg = caller,
                )
                activeGnssListeners[binder] = entry
                hookGnssStatusProxyOnce(listener.javaClass)
                ensureSystemFeedRunning()
                val cfgNow = HookConfigReader.getEffectiveConfigForSystem(caller)
                if (cfgNow != null && cfgNow.spoofLocation && !cfgNow.isFallbackBlocked &&
                    (cfgNow.stealthEnabled || cfgNow.strongGpsSignal || cfgNow.trajectoryQualityOpt)
                ) {
                    val highQuality = cfgNow.strongGpsSignal || cfgNow.trajectoryQualityOpt
                    sysFeedScheduler.execute {
                        runCatching {
                            if (entry.sentStart.compareAndSet(false, true)) {
                                runCatching { HookBridge.callMethod(listener, "onGnssStarted") }
                                runCatching { HookBridge.callMethod(listener, "onFirstFix", if (highQuality) 250 else 600) }
                            }
                            RealismEngine.buildRealisticGnssStatus(highQuality)?.let { status ->
                                runCatching { HookBridge.callMethod(listener, "onSvStatusChanged", status) }
                            }
                        }
                    }
                }
            })

            HookBridge.hookAllMethods(lmsClass, "unregisterGnssStatusCallback", before = { ctx ->
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssStatusListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                gnssStatusListenerToPkg.remove(binder)
                activeGnssListeners.remove(binder)
            })

            val registerGnssMeasBefore: (MethodCallContext) -> Unit = { ctx ->
                val caller = resolveCallingPackage(ctx.args)
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssMeasurementsListener")
                val binder = listener?.let {
                    runCatching { HookBridge.callMethod(it, "asBinder") as? IBinder }.getOrNull()
                }
                if (caller != null && listener != null && binder != null) {
                    gnssMeasListenerToPkg[binder] = caller
                    activeGnssMeasListeners[binder] = ActiveSystemGnssMeas(
                        listenerRef = WeakReference(listener),
                        binder = binder,
                        callerPkg = caller,
                    )
                    hookGnssMeasProxyOnce(listener.javaClass)
                    ensureSystemFeedRunning()
                }
            }
            val unregisterGnssMeasBefore: (MethodCallContext) -> Unit = { ctx ->
                val listener = findBinderCallbackArg(ctx.args, "android.location.IGnssMeasurementsListener")
                val binder = listener?.let {
                    runCatching { HookBridge.callMethod(it, "asBinder") as? IBinder }.getOrNull()
                }
                if (binder != null) {
                    gnssMeasListenerToPkg.remove(binder)
                    activeGnssMeasListeners.remove(binder)
                }
            }
            HookBridge.hookAllMethods(lmsClass, "addGnssMeasurementsListener", before = registerGnssMeasBefore)
            HookBridge.hookAllMethods(lmsClass, "registerGnssMeasurementsCallback", before = registerGnssMeasBefore)
            HookBridge.hookAllMethods(lmsClass, "removeGnssMeasurementsListener", before = unregisterGnssMeasBefore)
            HookBridge.hookAllMethods(lmsClass, "unregisterGnssMeasurementsCallback", before = unregisterGnssMeasBefore)

            val suppressGnssNav: (MethodCallContext) -> Unit = { ctx ->
                val caller = resolveCallingPackage(ctx.args)
                val cfg = if (caller != null) HookConfigReader.getEffectiveConfigForSystem(caller) else null
                if (cfg != null && cfg.spoofLocation && (cfg.stealthEnabled || cfg.strictIsolation)) {
                    ctx.returnEarly = true
                }
            }
            HookBridge.hookAllMethods(lmsClass, "addGnssNavigationMessageListener", before = suppressGnssNav)
            HookBridge.hookAllMethods(lmsClass, "registerGnssNavigationMessageCallback", before = suppressGnssNav)

            HookBridge.hookAllMethods(lmsClass, "registerLocationListener", before = { ctx ->
                val provider = (ctx.args.getOrNull(0) as? String)?.takeIf { it.isNotBlank() }
                    ?: LocationManager.GPS_PROVIDER
                val listener = findBinderCallbackArg(ctx.args, "android.location.ILocationListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val pid = Binder.getCallingPid()
                locationListenerMeta[binder] = ActiveLocationListenerMeta(caller, pid, provider)
                if ((provider == LocationManager.GPS_PROVIDER || provider == LocationManager.PASSIVE_PROVIDER) && pid > 0) {
                    firstGpsRegAtByPid.putIfAbsent(pid, System.currentTimeMillis())
                }
                hookLocationListenerProxyOnce(listener.javaClass)
            })

            HookBridge.hookAllMethods(lmsClass, "unregisterLocationListener", before = { ctx ->
                val listener = findBinderCallbackArg(ctx.args, "android.location.ILocationListener")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                locationListenerMeta.remove(binder)
            })

            HookBridge.hookAllMethods(lmsClass, "getCurrentLocation", before = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val callback = findBinderCallbackArg(ctx.args, "android.location.ILocationCallback")
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(callback, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                currentLocCallbackToPkg[binder] = caller
            })

            HookBridge.hookAllMethods(lmsClass, "isProviderEnabledForUser", after = { ctx ->
                val provider = ctx.args.firstOrNull { it is String } as? String ?: return@hookAllMethods
                if (provider != LocationManager.GPS_PROVIDER &&
                    provider != LocationManager.NETWORK_PROVIDER &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || provider != LocationManager.FUSED_PROVIDER)
                ) {
                    return@hookAllMethods
                }
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (cfg.spoofLocation) {
                    ctx.result = true
                }
            })
        }

        val lpmClass = HookBridge.findClassIfExists(
            "com.android.server.location.provider.LocationProviderManager",
            cl,
        )
        if (lpmClass != null) {
            HookBridge.hookAllMethods(lpmClass, "getLastLocation", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    return@hookAllMethods
                }
                val existing = ctx.result as? Location
                val provider = existing?.provider
                    ?: if (cfg.profile.location.isOverriddenFromCapture()) {
                        LocationManager.GPS_PROVIDER
                    } else {
                        cfg.profile.location.provider.ifBlank { LocationManager.GPS_PROVIDER }
                    }
                ctx.result = LocationHook.buildSpoofedLocation(
                    provider,
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
            })

            HookBridge.hookAllMethods(lpmClass, "getCurrentLocation", before = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                val callback = ctx.args.firstOrNull { arg ->
                    arg != null && arg.javaClass.methods.any { it.name == "onLocation" && it.parameterCount == 1 }
                }
                if (cfg.isFallbackBlocked) {
                    if (callback != null) {
                        val method = callback.javaClass.methods.firstOrNull {
                            it.name == "onLocation" && it.parameterCount == 1
                        }
                        runCatching {
                            method?.isAccessible = true
                            method?.invoke(callback, null)
                        }
                    }
                    ctx.result = null
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                if (callback == null) {
                    if (cfg.strictIsolation) {
                        ctx.result = null
                        ctx.returnEarly = true
                    }
                    return@hookAllMethods
                }
                val provider = (ctx.thisObject?.let {
                    runCatching { HookBridge.getObjectField(it, "mName") as? String }.getOrNull()
                })?.takeIf { it.isNotBlank() }
                    ?: if (cfg.profile.location.isOverriddenFromCapture()) {
                        LocationManager.GPS_PROVIDER
                    } else {
                        cfg.profile.location.provider.ifBlank { LocationManager.GPS_PROVIDER }
                    }
                val spoofed = LocationHook.buildSpoofedLocation(
                    provider,
                    cfg.profile.location,
                    cfg.stealthEnabled,
                    cfg.strongGpsSignal,
                    cfg.trajectoryQualityOpt,
                    cfg.humanizeEnabled,
                )
                val method = callback.javaClass.methods.firstOrNull {
                    it.name == "onLocation" && it.parameterCount == 1
                } ?: return@hookAllMethods
                val invoked = runCatching {
                    method.isAccessible = true
                    method.invoke(callback, spoofed)
                    true
                }.getOrDefault(false)
                if (invoked || cfg.strictIsolation) {
                    ctx.result = null
                    ctx.returnEarly = true
                }
            })
        }

        val trackRegistration: (Any) -> Unit = { reg ->
            val caller = resolveIdentityPackage(reg)
            if (caller != null) {
                val pid = resolveIdentityPid(reg)
                val lpm = runCatching { HookBridge.getObjectField(reg, "this\$0") }.getOrNull()
                val prov = lpm?.let { runCatching { HookBridge.getObjectField(it, "mName") as? String }.getOrNull() }
                    ?.takeIf { it.isNotBlank() } ?: LocationManager.GPS_PROVIDER
                if ((prov == LocationManager.GPS_PROVIDER || prov == LocationManager.PASSIVE_PROVIDER) && pid > 0) {
                    firstGpsRegAtByPid.putIfAbsent(pid, System.currentTimeMillis())
                }
                activeLocationRegs[System.identityHashCode(reg)] = ActiveSystemLocationReg(
                    regRef = WeakReference(reg),
                    providerName = prov,
                    callerPkg = caller,
                    callerPid = pid,
                    cl = cl,
                )
                runCatching {
                    val transport = HookBridge.callMethod(reg, "getListener")
                    val mListener = transport?.let { HookBridge.getObjectField(it, "mListener") }
                    val binder = mListener?.let { HookBridge.callMethod(it, "asBinder") as? IBinder }
                    if (mListener != null && binder != null) {
                        locationListenerMeta.putIfAbsent(
                            binder,
                            ActiveLocationListenerMeta(caller, pid, prov),
                        )
                        hookLocationListenerProxyOnce(mListener.javaClass)
                    }
                }
                ensureSystemFeedRunning()
            }
        }

        val locRegClass = HookBridge.findClassIfExists(
            "com.android.server.location.provider.LocationProviderManager\$LocationRegistration",
            cl,
        )
        if (locRegClass != null) {
            HookBridge.hookAllMethods(locRegClass, "onRegister", after = { ctx ->
                val reg = ctx.thisObject ?: return@hookAllMethods
                trackRegistration(reg)
                // Fallback prime after the 650ms per-PID NMEA startup gate expires so plain apps
                // without an NMEA listener still get primed promptly, while Baidu/NMEA SDKs get
                // primed at +50ms/+180ms right after their own PID receives valid 'A' NMEA.
                val entry = activeLocationRegs[System.identityHashCode(reg)]
                if (entry != null && entry.providerName != LocationManager.PASSIVE_PROVIDER) {
                    sysFeedScheduler.schedule(
                        { primeSingleRegistration(entry) },
                        700L,
                        TimeUnit.MILLISECONDS,
                    )
                }
            })
            HookBridge.hookAllMethods(locRegClass, "onUnregister", before = { ctx ->
                val reg = ctx.thisObject ?: return@hookAllMethods
                val removed = activeLocationRegs.remove(System.identityHashCode(reg))
                if (removed != null && removed.callerPid > 0 &&
                    activeLocationRegs.values.none { it.callerPid == removed.callerPid }
                ) {
                    firstGpsRegAtByPid.remove(removed.callerPid)
                }
            })
            HookBridge.hookAllMethods(locRegClass, "acceptLocationChange", before = { ctx ->
                if (inSyntheticSysDispatch.get() == true) return@hookAllMethods
                val reg = ctx.thisObject ?: return@hookAllMethods
                trackRegistration(reg)
                val caller = resolveIdentityPackage(reg) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val pid = resolveIdentityPid(reg)
                val lpm = runCatching { HookBridge.getObjectField(reg, "this\$0") }.getOrNull()
                val prov = lpm?.let { runCatching { HookBridge.getObjectField(it, "mName") as? String }.getOrNull() }
                    ?.takeIf { it.isNotBlank() } ?: LocationManager.GPS_PROVIDER
                if (shouldDeferGpsForNmeaStartup(pid, prov, cfg)) {
                    ctx.result = null
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                ensureFreshNmeaForPid(pid, prov, cfg)
                val spoofedResult = buildSpoofedLocationResult(
                    originalResult = ctx.args.firstOrNull(),
                    cl = cl,
                    snapshot = cfg.profile.location,
                    stealth = cfg.stealthEnabled,
                    strongGps = cfg.strongGpsSignal,
                    qualityOpt = cfg.trajectoryQualityOpt,
                    humanize = cfg.humanizeEnabled,
                )
                if (spoofedResult != null) {
                    ctx.setArg(0, spoofedResult)
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                    ctx.returnEarly = true
                }
            })
        }

        val curLocRegClass = HookBridge.findClassIfExists(
            "com.android.server.location.provider.LocationProviderManager\$GetCurrentLocationListenerRegistration",
            cl,
        )
        if (curLocRegClass != null) {
            HookBridge.hookAllMethods(curLocRegClass, "acceptLocationChange", before = { ctx ->
                val caller = resolveIdentityPackage(ctx.thisObject) ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.spoofLocation) return@hookAllMethods
                if (cfg.isFallbackBlocked) {
                    ctx.result = null
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val spoofedResult = buildSpoofedLocationResult(
                    originalResult = ctx.args.firstOrNull(),
                    cl = cl,
                    snapshot = cfg.profile.location,
                    stealth = cfg.stealthEnabled,
                    strongGps = cfg.strongGpsSignal,
                    qualityOpt = cfg.trajectoryQualityOpt,
                    humanize = cfg.humanizeEnabled,
                )
                if (spoofedResult != null) {
                    ctx.setArg(0, spoofedResult)
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                    ctx.returnEarly = true
                }
            })
        }

        // FuckMI Layer 1: final LocationListenerTransport / GetCurrentLocationTransport egress.
        val locListenerTransportClass = HookBridge.findClassIfExists(
            "com.android.server.location.provider.LocationProviderManager\$LocationListenerTransport",
            cl,
        )
        if (locListenerTransportClass != null) {
            HookBridge.hookAllMethods(
                locListenerTransportClass,
                "deliverOnLocationChanged",
                before = { ctx ->
                    inFuckMiSanitizedDeliver.set(false)
                    if (inSyntheticSysDispatch.get() == true) return@hookAllMethods
                    val transport = ctx.thisObject ?: return@hookAllMethods
                    val mListener = runCatching { HookBridge.getObjectField(transport, "mListener") }.getOrNull()
                        ?: return@hookAllMethods
                    val binder = runCatching { HookBridge.callMethod(mListener, "asBinder") as? IBinder }.getOrNull()
                        ?: return@hookAllMethods
                    val meta = locationListenerMeta[binder] ?: return@hookAllMethods
                    val cfg = HookConfigReader.getEffectiveConfigForSystem(meta.callerPkg) ?: return@hookAllMethods
                    if (!cfg.fuckMi || !cfg.spoofLocation) return@hookAllMethods
                    val onComplete = ctx.args.getOrNull(1)
                    if (cfg.isFallbackBlocked) {
                        completeDeliveryCallback(onComplete)
                        ctx.returnEarly = true
                        return@hookAllMethods
                    }
                    val origResult = ctx.args.getOrNull(0)
                    val origLoc = origResult?.let {
                        runCatching { HookBridge.callMethod(it, "getLastLocation") as? Location }.getOrNull()
                    }
                    val provider = origLoc?.provider?.takeIf { it.isNotBlank() } ?: meta.providerName
                    if (shouldDeferGpsForNmeaStartup(meta.callerPid, provider, cfg)) {
                        completeDeliveryCallback(onComplete)
                        ctx.returnEarly = true
                        return@hookAllMethods
                    }
                    ensureFreshNmeaForPid(meta.callerPid, provider, cfg)
                    val spoofedResult = buildSpoofedLocationResult(
                        originalResult = origResult,
                        cl = cl,
                        snapshot = cfg.profile.location,
                        stealth = cfg.stealthEnabled,
                        strongGps = cfg.strongGpsSignal,
                        qualityOpt = cfg.trajectoryQualityOpt,
                        humanize = cfg.humanizeEnabled,
                    )
                    if (spoofedResult != null) {
                        ctx.setArg(0, spoofedResult)
                        inFuckMiSanitizedDeliver.set(true)
                        if (loggedFuckMiEgress.compareAndSet(false, true)) {
                            HookBridge.log("SystemFrameworkHook FuckMI intercepted LocationListenerTransport egress for ${meta.callerPkg}")
                        }
                    } else if (cfg.strictIsolation) {
                        completeDeliveryCallback(onComplete)
                        ctx.returnEarly = true
                    }
                },
                after = {
                    inFuckMiSanitizedDeliver.set(false)
                },
            )
        }

        val curLocTransportClass = HookBridge.findClassIfExists(
            "com.android.server.location.provider.LocationProviderManager\$GetCurrentLocationTransport",
            cl,
        )
        if (curLocTransportClass != null) {
            HookBridge.hookAllMethods(curLocTransportClass, "deliverOnLocationChanged", before = { ctx ->
                if (inSyntheticSysDispatch.get() == true) return@hookAllMethods
                val transport = ctx.thisObject ?: return@hookAllMethods
                val mCallback = runCatching { HookBridge.getObjectField(transport, "mCallback") }.getOrNull()
                    ?: return@hookAllMethods
                val binder = runCatching { HookBridge.callMethod(mCallback, "asBinder") as? IBinder }.getOrNull()
                    ?: return@hookAllMethods
                val caller = currentLocCallbackToPkg[binder] ?: return@hookAllMethods
                val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
                if (!cfg.fuckMi || !cfg.spoofLocation) return@hookAllMethods
                val onComplete = ctx.args.getOrNull(1)
                if (cfg.isFallbackBlocked) {
                    completeDeliveryCallback(onComplete)
                    ctx.returnEarly = true
                    return@hookAllMethods
                }
                val spoofedResult = buildSpoofedLocationResult(
                    originalResult = ctx.args.getOrNull(0),
                    cl = cl,
                    snapshot = cfg.profile.location,
                    stealth = cfg.stealthEnabled,
                    strongGps = cfg.strongGpsSignal,
                    qualityOpt = cfg.trajectoryQualityOpt,
                    humanize = cfg.humanizeEnabled,
                )
                if (spoofedResult != null) {
                    ctx.setArg(0, spoofedResult)
                } else if (cfg.strictIsolation) {
                    completeDeliveryCallback(onComplete)
                    ctx.returnEarly = true
                }
            })
        }

        // FuckMI Layer 3: block Xiaomi =MI GLP= real-network-to-GNSS-HAL injection (never emergency).
        val gnssProviderClass = HookBridge.findClassIfExists(
            "com.android.server.location.gnss.GnssLocationProvider",
            cl,
        )
        if (gnssProviderClass != null) {
            HookBridge.hookAllMethods(gnssProviderClass, "handleRequestLocation", before = { ctx ->
                val isUserEmergency = ctx.args.getOrNull(1) as? Boolean ?: false
                if (isUserEmergency) return@hookAllMethods
                if (isFuckMiHalBlockActive()) {
                    if (loggedFuckMiHalBlock.compareAndSet(false, true)) {
                        HookBridge.log("SystemFrameworkHook FuckMI blocked GnssLocationProvider HAL network-location injection")
                    }
                    ctx.returnEarly = true
                }
            })
            val blockInjectBefore: (MethodCallContext) -> Unit = { ctx ->
                if (isFuckMiHalBlockActive()) {
                    if (loggedFuckMiHalBlock.compareAndSet(false, true)) {
                        HookBridge.log("SystemFrameworkHook FuckMI blocked GnssLocationProvider HAL network-location injection")
                    }
                    ctx.returnEarly = true
                }
            }
            HookBridge.hookAllMethods(gnssProviderClass, "injectBestLocation", before = blockInjectBefore)
            HookBridge.hookAllMethods(gnssProviderClass, "injectLocation", before = blockInjectBefore)
        }

        HookBridge.log(
            "Installed LocationManagerService & LocationProviderManager system hooks " +
                "(fuckMiTransport=${locListenerTransportClass != null}, " +
                "fuckMiCurLoc=${curLocTransportClass != null}, " +
                "fuckMiGnssHal=${gnssProviderClass != null})",
        )
    }

    private fun ensureFreshNmeaForPid(
        pid: Int,
        prov: String,
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
        if ((prov != LocationManager.GPS_PROVIDER && prov != LocationManager.PASSIVE_PROVIDER) ||
            (!cfg.stealthEnabled && !highQuality)
        ) {
            return
        }
        val lastPrimed = if (pid > 0) nmeaPrimedAtByPid[pid] ?: 0L else 0L
        if (pid <= 0 || nowMs - lastPrimed <= 200L) return
        for ((binder, nmeaEntry) in activeNmeaListeners.entries) {
            if (nmeaEntry.callerPid != pid) continue
            val listener = nmeaEntry.listenerRef.get()
            if (listener == null || !binder.isBinderAlive) continue
            RealismEngine.buildSyntheticFixNmeaPair(
                cfg.profile.location,
                nowMs,
                strongGps = highQuality,
                humanize = cfg.humanizeEnabled,
            ).forEach { sentence ->
                runCatching { HookBridge.callMethod(listener, "onNmeaReceived", nowMs, sentence) }
            }
            nmeaPrimedAtByPid[pid] = nowMs
        }
    }

    private fun completeDeliveryCallback(callback: Any?) {
        if (callback != null) {
            runCatching { HookBridge.callMethod(callback, "sendResult", null as Bundle?) }
        }
    }

    private fun isFuckMiHalBlockActive(): Boolean {
        val state = HookConfigReader.getState() ?: return false
        if (!state.masterEnabled || state.singleAppMode || !state.fuckMiEnabled) return false
        if (!state.globalSpoofLocation && state.appRules.values.none { it.enabled && it.spoofLocation }) {
            return false
        }
        if (state.applyToAllScopedApps && (state.activeProfile() != null || state.strictIsolationEnabled)) {
            return true
        }
        for (entry in activeLocationRegs.values) {
            val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg)
            if (cfg != null && cfg.fuckMi && cfg.spoofLocation) return true
        }
        synchronized(locationListenerMeta) {
            for (meta in locationListenerMeta.values) {
                val cfg = HookConfigReader.getEffectiveConfigForSystem(meta.callerPkg)
                if (cfg != null && cfg.fuckMi && cfg.spoofLocation) return true
            }
        }
        return false
    }

    private fun hookLocationListenerProxyOnce(proxyClass: Class<*>) {
        if (!hookedLocationListenerProxyClasses.add(proxyClass)) return

        HookBridge.hookAllMethods(proxyClass, "onLocationChanged", before = { ctx ->
            if (inSyntheticSysDispatch.get() == true || inFuckMiSanitizedDeliver.get() == true) {
                return@hookAllMethods
            }
            val binder = runCatching {
                HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder
            }.getOrNull() ?: return@hookAllMethods
            val meta = locationListenerMeta[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(meta.callerPkg) ?: return@hookAllMethods
            if (!cfg.fuckMi || !cfg.spoofLocation) return@hookAllMethods
            val onComplete = ctx.args.getOrNull(1)
            if (cfg.isFallbackBlocked) {
                completeDeliveryCallback(onComplete)
                ctx.returnEarly = true
                return@hookAllMethods
            }
            val arg0 = ctx.args.getOrNull(0)
            val provider = when (arg0) {
                is List<*> -> (arg0.firstOrNull() as? Location)?.provider?.takeIf { it.isNotBlank() }
                is Location -> arg0.provider?.takeIf { it.isNotBlank() }
                else -> null
            } ?: meta.providerName
            if (shouldDeferGpsForNmeaStartup(meta.callerPid, provider, cfg)) {
                completeDeliveryCallback(onComplete)
                ctx.returnEarly = true
                return@hookAllMethods
            }
            ensureFreshNmeaForPid(meta.callerPid, provider, cfg)
            val spoofed = LocationHook.buildSpoofedLocation(
                provider,
                cfg.profile.location,
                cfg.stealthEnabled,
                cfg.strongGpsSignal,
                cfg.trajectoryQualityOpt,
                cfg.humanizeEnabled,
            )
            when (arg0) {
                is List<*> -> ctx.setArg(0, listOf(spoofed))
                is Location -> ctx.setArg(0, spoofed)
            }
            if (loggedFuckMiEgress.compareAndSet(false, true)) {
                HookBridge.log("SystemFrameworkHook FuckMI intercepted ILocationListener binder egress for ${meta.callerPkg}")
            }
        })
    }

    private fun shouldDeferGpsForNmeaStartup(
        pid: Int,
        providerName: String,
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (pid <= 0) return false
        if (providerName != LocationManager.GPS_PROVIDER && providerName != LocationManager.PASSIVE_PROVIDER) {
            return false
        }
        if (!cfg.stealthEnabled && !cfg.strongGpsSignal && !cfg.trajectoryQualityOpt) return false
        val primedAt = nmeaPrimedAtByPid[pid]
        if (primedAt != null && nowMs - primedAt < 10_000L) return false
        val firstAt = firstGpsRegAtByPid.computeIfAbsent(pid) { nowMs }
        return (nowMs - firstAt) < 650L
    }

    private fun primeCallerPidLocationRegistrations(callerPkg: String, pid: Int) {
        for (entry in activeLocationRegs.values) {
            if (entry.callerPkg == callerPkg && (pid <= 0 || entry.callerPid == pid)) {
                primeSingleRegistration(entry)
            }
        }
    }

    private fun primeSingleRegistration(entry: ActiveSystemLocationReg) {
        runCatching {
            // Never push synthetic GPS onto PASSIVE_PROVIDER registrations; active gps listeners
            // receive fixes directly, and passive forwarding before NMEA causes Baidu strategy=500.
            if (entry.providerName == LocationManager.PASSIVE_PROVIDER) return
            val reg = entry.regRef.get() ?: return
            val isRegistered = runCatching { HookBridge.callMethod(reg, "isRegistered") as? Boolean }.getOrNull() ?: false
            if (!isRegistered) return
            val isActive = runCatching { HookBridge.callMethod(reg, "isActive") as? Boolean }.getOrNull() ?: true
            if (!isActive) return
            val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg) ?: return
            if (!cfg.spoofLocation || cfg.isFallbackBlocked) return

            val tickNow = System.currentTimeMillis()
            if (shouldDeferGpsForNmeaStartup(entry.callerPid, entry.providerName, cfg, tickNow)) return
            val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
            if (cfg.stealthEnabled || highQuality) {
                for ((binder, nmeaEntry) in activeNmeaListeners.entries) {
                    val samePid = entry.callerPid > 0 && nmeaEntry.callerPid == entry.callerPid
                    val fallbackSamePkg = entry.callerPid <= 0 && nmeaEntry.callerPkg == entry.callerPkg
                    if (!samePid && !fallbackSamePkg) continue
                    val listener = nmeaEntry.listenerRef.get()
                    if (listener == null || !binder.isBinderAlive) continue
                    RealismEngine.buildSyntheticNmeaSentences(
                        cfg.profile.location,
                        tickNow,
                        strongGps = highQuality,
                        humanize = cfg.humanizeEnabled,
                    ).forEach { sentence ->
                        runCatching { HookBridge.callMethod(listener, "onNmeaReceived", tickNow, sentence) }
                    }
                    if (nmeaEntry.callerPid > 0) nmeaPrimedAtByPid[nmeaEntry.callerPid] = tickNow
                }
            }

            val spoofedResult = buildSpoofedLocationResultForProvider(
                provider = entry.providerName,
                cl = entry.cl,
                snapshot = cfg.profile.location,
                stealth = cfg.stealthEnabled,
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            ) ?: return

            val lpm = runCatching { HookBridge.getObjectField(reg, "this\$0") }.getOrNull()
            val lock = lpm?.let { runCatching { HookBridge.getObjectField(it, "mLock") }.getOrNull() }
            val prev = inSyntheticSysDispatch.get()
            inSyntheticSysDispatch.set(true)
            try {
                val op = if (lock != null) {
                    synchronized(lock) {
                        HookBridge.callMethod(reg, "acceptLocationChange", spoofedResult)
                    }
                } else {
                    HookBridge.callMethod(reg, "acceptLocationChange", spoofedResult)
                }
                if (op != null) {
                    HookBridge.callMethod(reg, "executeOperation", op)
                }
            } finally {
                inSyntheticSysDispatch.set(prev)
            }
        }
    }

    private fun ensureSystemFeedRunning() {
        if (!feedStarted.compareAndSet(false, true)) return
        scheduleNextSystemFeedTick(initial = true)
    }

    private fun scheduleNextSystemFeedTick(initial: Boolean = false) {
        val delayMs = if (initial) {
            350L
        } else {
            ThreadLocalRandom.current().nextLong(850L, 1251L)
        }
        sysFeedScheduler.schedule(
            {
                try {
                    runSystemFeedTick()
                } catch (_: Throwable) {
                    // Keep the feed alive; the next interval is scheduled in finally.
                } finally {
                    scheduleNextSystemFeedTick()
                }
            },
            delayMs,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun runSystemFeedTick() {
        val cycle = sysFeedCycle.incrementAndGet()
        val tickNow = System.currentTimeMillis()

        // Deliver synthetic NMEA BEFORE synthetic Location so Baidu SDK's NMEA-vs-GPS check
        // (com.baidu.location.c.d.f) always sees a fresh valid 'A' fix within <3s (prob=0).
        for ((binder, entry) in activeNmeaListeners.entries) {
            runCatching {
                val listener = entry.listenerRef.get()
                if (listener == null || !binder.isBinderAlive) {
                    activeNmeaListeners.remove(binder)
                    return@runCatching
                }
                val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg) ?: return@runCatching
                val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                if (!cfg.spoofLocation || cfg.isFallbackBlocked || (!cfg.stealthEnabled && !highQuality)) {
                    return@runCatching
                }

                RealismEngine.buildSyntheticNmeaSentences(
                    cfg.profile.location,
                    tickNow,
                    strongGps = highQuality,
                    humanize = cfg.humanizeEnabled,
                ).forEach { sentence ->
                    runCatching { HookBridge.callMethod(listener, "onNmeaReceived", tickNow, sentence) }
                }
                if (entry.callerPid > 0) nmeaPrimedAtByPid[entry.callerPid] = tickNow
            }.onFailure {
                HookBridge.log("SystemFrameworkHook nmea feed error (${entry.callerPkg}): $it")
            }
        }

        val activeGpsCallers = HashSet<String>()
        for (entry in activeLocationRegs.values) {
            if (entry.providerName == LocationManager.GPS_PROVIDER && entry.regRef.get() != null) {
                activeGpsCallers.add(entry.callerPkg)
            }
        }
        for ((key, entry) in activeLocationRegs.entries) {
            runCatching {
                if (entry.providerName == LocationManager.PASSIVE_PROVIDER) return@runCatching
                val reg = entry.regRef.get()
                if (reg == null) {
                    activeLocationRegs.remove(key)
                    return@runCatching
                }
                val isRegistered = runCatching { HookBridge.callMethod(reg, "isRegistered") as? Boolean }.getOrNull() ?: false
                if (!isRegistered) {
                    activeLocationRegs.remove(key)
                    return@runCatching
                }
                val isActive = runCatching { HookBridge.callMethod(reg, "isActive") as? Boolean }.getOrNull() ?: true
                if (!isActive) return@runCatching

                val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg) ?: return@runCatching
                if (!cfg.spoofLocation || cfg.isFallbackBlocked) return@runCatching
                if (shouldDeferGpsForNmeaStartup(entry.callerPid, entry.providerName, cfg, tickNow)) {
                    return@runCatching
                }

                val effectiveProvider = entry.providerName
                if (cfg.trajectoryQualityOpt &&
                    effectiveProvider != LocationManager.GPS_PROVIDER &&
                    entry.callerPkg in activeGpsCallers &&
                    cycle % 4 != 0
                ) {
                    return@runCatching
                }
                val spoofedResult = buildSpoofedLocationResultForProvider(
                    provider = effectiveProvider,
                    cl = entry.cl,
                    snapshot = cfg.profile.location,
                    stealth = cfg.stealthEnabled,
                    strongGps = cfg.strongGpsSignal,
                    qualityOpt = cfg.trajectoryQualityOpt,
                    humanize = cfg.humanizeEnabled,
                ) ?: return@runCatching

                val lpm = runCatching { HookBridge.getObjectField(reg, "this\$0") }.getOrNull()
                val lock = lpm?.let { runCatching { HookBridge.getObjectField(it, "mLock") }.getOrNull() }

                val prev = inSyntheticSysDispatch.get()
                inSyntheticSysDispatch.set(true)
                try {
                    val op = if (lock != null) {
                        synchronized(lock) {
                            HookBridge.callMethod(reg, "acceptLocationChange", spoofedResult)
                        }
                    } else {
                        HookBridge.callMethod(reg, "acceptLocationChange", spoofedResult)
                    }
                    if (op != null) {
                        HookBridge.callMethod(reg, "executeOperation", op)
                        val tick = sysLocTickCount.incrementAndGet()
                        if (tick == 1 || tick == 5) {
                            HookBridge.log("SystemFrameworkHook delivered synthetic ${entry.providerName} fix #$tick for ${entry.callerPkg}")
                        }
                    }
                } finally {
                    inSyntheticSysDispatch.set(prev)
                }
            }.onFailure {
                HookBridge.log("SystemFrameworkHook loc feed error (${entry.callerPkg}): $it")
            }
        }

        for ((binder, entry) in activeGnssListeners.entries) {
            runCatching {
                val listener = entry.listenerRef.get()
                if (listener == null || !binder.isBinderAlive) {
                    activeGnssListeners.remove(binder)
                    return@runCatching
                }
                val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg) ?: return@runCatching
                val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                if (!cfg.spoofLocation || cfg.isFallbackBlocked || (!cfg.stealthEnabled && !highQuality)) return@runCatching

                if (entry.sentStart.compareAndSet(false, true)) {
                    runCatching { HookBridge.callMethod(listener, "onGnssStarted") }
                    runCatching { HookBridge.callMethod(listener, "onFirstFix", if (highQuality) 320 else 850) }
                }
                RealismEngine.buildRealisticGnssStatus(highQuality)?.let { status ->
                    runCatching { HookBridge.callMethod(listener, "onSvStatusChanged", status) }
                }
            }.onFailure {
                HookBridge.log("SystemFrameworkHook gnss feed error (${entry.callerPkg}): $it")
            }
        }

        for ((binder, entry) in activeGnssMeasListeners.entries) {
            runCatching {
                val listener = entry.listenerRef.get()
                if (listener == null || !binder.isBinderAlive) {
                    activeGnssMeasListeners.remove(binder)
                    return@runCatching
                }
                val cfg = HookConfigReader.getEffectiveConfigForSystem(entry.callerPkg) ?: return@runCatching
                val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
                if (!cfg.spoofLocation || cfg.isFallbackBlocked || (!cfg.stealthEnabled && !highQuality)) {
                    return@runCatching
                }
                val event = RealismEngine.buildSyntheticGnssMeasurementsEvent(
                    snapshot = cfg.profile.location,
                    timestampMs = tickNow,
                    strongGps = cfg.strongGpsSignal,
                    qualityOpt = cfg.trajectoryQualityOpt,
                    humanize = cfg.humanizeEnabled,
                ) ?: return@runCatching
                val prev = inSyntheticSysDispatch.get()
                inSyntheticSysDispatch.set(true)
                try {
                    runCatching { HookBridge.callMethod(listener, "onGnssMeasurementsReceived", event) }
                } finally {
                    inSyntheticSysDispatch.set(prev)
                }
            }.onFailure {
                HookBridge.log("SystemFrameworkHook gnss meas feed error (${entry.callerPkg}): $it")
            }
        }
    }

    private fun findBinderCallbackArg(args: Array<Any?>, interfaceName: String): Any? {
        return args.firstOrNull { arg ->
            arg != null && arg.javaClass.interfaces.any { it.name == interfaceName }
        } ?: args.firstOrNull { arg ->
            arg != null &&
                arg !is String &&
                arg !is Number &&
                arg !is Boolean &&
                runCatching { HookBridge.callMethod(arg, "asBinder") is IBinder }.getOrDefault(false)
        }
    }

    private fun hookNmeaProxyOnce(proxyClass: Class<*>) {
        if (!hookedNmeaProxyClasses.add(proxyClass)) return

        HookBridge.hookAllMethods(proxyClass, "onNmeaReceived", before = { ctx ->
            val binder = runCatching { HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder }.getOrNull()
                ?: return@hookAllMethods
            val caller = nmeaListenerToPkg[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            if (cfg.isFallbackBlocked) {
                ctx.returnEarly = true
                return@hookAllMethods
            }
            val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
            if (!cfg.stealthEnabled && !highQuality) return@hookAllMethods
            val nowMs = System.currentTimeMillis()
            val raw = ctx.args.getOrNull(1) as? String ?: return@hookAllMethods
            val rewritten = RealismEngine.rewriteNmea(raw, cfg.profile.location, nowMs, highQuality, cfg.humanizeEnabled)
            ctx.setArg(0, nowMs)
            ctx.setArg(1, rewritten)
            if (rewritten.startsWith("\$GPGGA,") || rewritten.startsWith("\$GPRMC,")) {
                val pid = activeNmeaListeners[binder]?.callerPid ?: 0
                if (pid > 0) nmeaPrimedAtByPid[pid] = nowMs
            }
        })
    }

    private fun hookGnssStatusProxyOnce(proxyClass: Class<*>) {
        if (!hookedGnssStatusProxyClasses.add(proxyClass)) return

        HookBridge.hookAllMethods(proxyClass, "onSvStatusChanged", before = { ctx ->
            val binder = runCatching { HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder }.getOrNull()
                ?: return@hookAllMethods
            val caller = gnssStatusListenerToPkg[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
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

    private fun hookGnssMeasProxyOnce(proxyClass: Class<*>) {
        if (!hookedGnssMeasProxyClasses.add(proxyClass)) return

        HookBridge.hookAllMethods(proxyClass, "onGnssMeasurementsReceived", before = { ctx ->
            if (inSyntheticSysDispatch.get() == true) return@hookAllMethods
            val binder = runCatching {
                HookBridge.callMethod(ctx.thisObject ?: return@hookAllMethods, "asBinder") as? IBinder
            }.getOrNull() ?: return@hookAllMethods
            val caller = gnssMeasListenerToPkg[binder] ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (!cfg.spoofLocation) return@hookAllMethods
            if (cfg.isFallbackBlocked) {
                ctx.returnEarly = true
                return@hookAllMethods
            }
            val highQuality = cfg.strongGpsSignal || cfg.trajectoryQualityOpt
            if (!cfg.stealthEnabled && !highQuality) return@hookAllMethods
            val synthetic = RealismEngine.buildSyntheticGnssMeasurementsEvent(
                snapshot = cfg.profile.location,
                timestampMs = System.currentTimeMillis(),
                strongGps = cfg.strongGpsSignal,
                qualityOpt = cfg.trajectoryQualityOpt,
                humanize = cfg.humanizeEnabled,
            )
            if (synthetic != null) {
                ctx.setArg(0, synthetic)
            } else if (cfg.strictIsolation) {
                ctx.returnEarly = true
            }
        })
    }

    private fun resolveIdentityPid(registration: Any?): Int {
        val target = registration ?: return Binder.getCallingPid()
        val identity = runCatching { HookBridge.callMethod(target, "getIdentity") }.getOrNull()
            ?: return Binder.getCallingPid()
        return (runCatching { HookBridge.callMethod(identity, "getPid") as? Int }.getOrNull()
            ?: runCatching { HookBridge.getObjectField(identity, "mPid") as? Int }.getOrNull()
            ?: Binder.getCallingPid())
    }

    private fun resolveIdentityPackage(registration: Any?): String? {
        val target = registration ?: return null
        val identity = runCatching { HookBridge.callMethod(target, "getIdentity") }.getOrNull() ?: return null
        val pkg = runCatching {
            HookBridge.callMethod(identity, "getPackageName") as? String
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(identity, "mPackageName") as? String
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(identity, "packageName") as? String
        }.getOrNull()
        return if (pkg.isNullOrBlank() || pkg == SELF_PACKAGE) null else pkg
    }

    private fun buildSpoofedLocationResult(
        originalResult: Any?,
        cl: ClassLoader,
        snapshot: LocationSnapshot,
        stealth: Boolean = true,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): Any? {
        val origLoc = originalResult?.let {
            runCatching { HookBridge.callMethod(it, "getLastLocation") as? Location }.getOrNull()
        }
        val provider = origLoc?.provider?.takeIf { it.isNotBlank() }
            ?: if (snapshot.isOverriddenFromCapture()) {
                LocationManager.GPS_PROVIDER
            } else {
                snapshot.provider.ifBlank { LocationManager.GPS_PROVIDER }
            }
        val spoofed = LocationHook.buildSpoofedLocation(provider, snapshot, stealth, strongGps, qualityOpt, humanize)
        val lrClass = originalResult?.javaClass
            ?: HookBridge.findClassIfExists("android.location.LocationResult", cl)
            ?: return null
        val list = listOf(spoofed)
        return runCatching {
            HookBridge.callStaticMethod(lrClass, "create", list)
                ?: HookBridge.callStaticMethod(lrClass, "wrap", list)
        }.getOrNull()
    }

    private fun buildSpoofedLocationResultForProvider(
        provider: String,
        cl: ClassLoader,
        snapshot: LocationSnapshot,
        stealth: Boolean = true,
        strongGps: Boolean = false,
        qualityOpt: Boolean = false,
        humanize: Boolean = false,
    ): Any? {
        val resolvedProvider = provider.ifBlank { LocationManager.GPS_PROVIDER }
        val spoofed = LocationHook.buildSpoofedLocation(resolvedProvider, snapshot, stealth, strongGps, qualityOpt, humanize)
        val lrClass = HookBridge.findClassIfExists("android.location.LocationResult", cl)
            ?: return null
        val list = listOf(spoofed)
        return runCatching {
            HookBridge.callStaticMethod(lrClass, "create", list)
                ?: HookBridge.callStaticMethod(lrClass, "wrap", list)
        }.getOrNull()
    }

    private fun installSystemConnectivity(cl: ClassLoader) {
        val csClass = HookBridge.findClassIfExists(
            "android.net.connectivity.com.android.server.ConnectivityService",
            cl,
        ) ?: HookBridge.findClassIfExists(
            "com.android.server.ConnectivityService",
            cl,
        ) ?: return
        if (!connectivityHooked.compareAndSet(false, true)) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            HookBridge.hookAllMethods(csClass, "getNetworkCapabilities", after = { ctx ->
                val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
                val nc = ctx.result as? android.net.NetworkCapabilities ?: return@hookAllMethods
                sanitizeNetworkCapabilitiesForCaller(nc, caller)?.let { ctx.result = it }
            })

            // Covers async NetworkCallback.onCapabilitiesChanged delivery (Android 12–17) so
            // TransportInfo (WifiInfo) cannot leak real SSID/BSSID via registerNetworkCallback.
            val restrictAfter: (MethodCallContext) -> Unit = { ctx ->
                val nc = ctx.result as? android.net.NetworkCapabilities
                val caller = if (nc != null) resolveCallingPackageFromConnectivityArgs(ctx.args) else null
                if (nc != null && caller != null) {
                    sanitizeNetworkCapabilitiesForCaller(nc, caller)?.let { ctx.result = it }
                }
            }
            HookBridge.hookAllMethods(csClass, "networkCapabilitiesRestrictedForCallerPermissions", after = restrictAfter)
            HookBridge.hookAllMethods(csClass, "createWithLocationInfoSanitizedIfNecessaryWhenParceled", after = restrictAfter)
            HookBridge.hookAllMethods(csClass, "getRedactedNetworkCapabilitiesForPackage", after = restrictAfter)
        }

        HookBridge.log("Installed ConnectivityService system hooks (${csClass.name})")
    }

    private fun resolveCallingPackageFromConnectivityArgs(args: Array<Any?>): String? {
        for (arg in args) {
            val s = arg as? String ?: continue
            if (s.contains(".") && s != SELF_PACKAGE) return s
        }
        // networkCapabilitiesRestrictedForCallerPermissions(NetworkCapabilities nc, int callerPid, int callerUid, ...)
        val intArgs = args.filterIsInstance<Int>()
        val uidCandidate = intArgs.firstOrNull { it >= Process.FIRST_APPLICATION_UID } ?: return null
        val pm = resolvePackageManager() ?: return null
        val pkgs = runCatching { pm.getPackagesForUid(uidCandidate) }.getOrNull() ?: return null
        if (pkgs.contains(SELF_PACKAGE)) return null
        return pkgs.firstOrNull()
    }

    private fun sanitizeNetworkCapabilitiesForCaller(
        nc: android.net.NetworkCapabilities,
        caller: String,
    ): android.net.NetworkCapabilities? {
        val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return null
        val blockStrict = WifiHook.shouldBlockWifiStrict(cfg)
        val suppress = WifiHook.shouldSuppressWifiForLocation(cfg)
        if (!blockStrict && !suppress && !cfg.spoofWifi) return null
        val transportInfo = runCatching { nc.transportInfo }.getOrNull()
        if (transportInfo !is android.net.wifi.WifiInfo) return null

        // Clone NetworkCapabilities before mutating transportInfo so ConnectivityService's
        // shared internal NetworkAgentInfo capabilities are never polluted for other apps.
        val copy = runCatching { android.net.NetworkCapabilities(nc) }.getOrNull() ?: nc
        val replacement: android.net.wifi.WifiInfo? = when {
            blockStrict -> WifiHook.buildSpoofedWifiInfo(
                com.envspoofer.app.model.WifiSnapshot(isWifiConnected = false),
                cfg.stealthEnabled,
            )
            cfg.spoofWifi && !suppress -> WifiHook.buildSpoofedWifiInfo(
                WifiHook.effectiveWifiForConfig(cfg),
                cfg.stealthEnabled,
            )
            else -> null
        }
        if (replacement != null) {
            runCatching { HookBridge.callMethod(copy, "setTransportInfo", replacement) }
                .onFailure {
                    if (blockStrict) {
                        WifiHook.blockRealWifiInfo(copy.transportInfo as? android.net.wifi.WifiInfo)
                    } else {
                        WifiHook.sanitizeRealWifiInfo(copy.transportInfo as? android.net.wifi.WifiInfo)
                    }
                }
        } else if (blockStrict) {
            WifiHook.blockRealWifiInfo(copy.transportInfo as? android.net.wifi.WifiInfo)
        } else if (suppress) {
            WifiHook.sanitizeRealWifiInfo(copy.transportInfo as? android.net.wifi.WifiInfo)
        }
        return copy
    }

    private fun installSystemWifi(cl: ClassLoader) {
        val wifiImpl = HookBridge.findClassIfExists(
            "com.android.server.wifi.WifiServiceImpl",
            cl,
        ) ?: return
        if (!wifiHooked.compareAndSet(false, true)) return

        HookBridge.hookAllMethods(wifiImpl, "getConnectionInfo", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            val suppress = WifiHook.shouldSuppressWifiForLocation(cfg)
            val blockStrict = WifiHook.shouldBlockWifiStrict(cfg)
            if (!cfg.spoofWifi && !suppress) return@hookAllMethods
            if (blockStrict) {
                val neutral = WifiHook.buildSpoofedWifiInfo(com.envspoofer.app.model.WifiSnapshot(isWifiConnected = false), cfg.stealthEnabled)
                if (neutral != null) {
                    ctx.result = neutral
                } else {
                    WifiHook.blockRealWifiInfo(ctx.result as? android.net.wifi.WifiInfo)
                    if (ctx.result !is android.net.wifi.WifiInfo) ctx.result = null
                }
                return@hookAllMethods
            }
            if (cfg.spoofWifi) {
                val spoofed = WifiHook.buildSpoofedWifiInfo(WifiHook.effectiveWifiForConfig(cfg), cfg.stealthEnabled)
                if (spoofed != null) {
                    ctx.result = spoofed
                } else if (cfg.strictIsolation) {
                    WifiHook.blockRealWifiInfo(ctx.result as? android.net.wifi.WifiInfo)
                    if (ctx.result !is android.net.wifi.WifiInfo) ctx.result = null
                }
            } else if (suppress) {
                WifiHook.sanitizeRealWifiInfo(ctx.result as? android.net.wifi.WifiInfo)
            }
        })

        HookBridge.hookAllMethods(wifiImpl, "getScanResults", after = { ctx ->
            val caller = resolveCallingPackage(ctx.args) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            val suppress = WifiHook.shouldSuppressWifiForLocation(cfg)
            val blockStrict = WifiHook.shouldBlockWifiStrict(cfg)
            if (!cfg.spoofWifi && !suppress) return@hookAllMethods
            if ((suppress || blockStrict) && loggedWifiSuppress.compareAndSet(false, true)) {
                val msg = if (suppress && cfg.outdoorSyntheticWifi && !blockStrict) {
                    "SystemFrameworkHook synthesized outdoor Wi-Fi scans for $caller"
                } else {
                    "SystemFrameworkHook suppressed Wi-Fi scans for $caller (overridden/strict)"
                }
                HookBridge.log(msg)
            }
            val list: List<Any> = WifiHook.effectiveScanResultsForConfig(cfg).mapIndexedNotNull { index, ap ->
                WifiHook.buildSpoofedScanResult(ap, index, cfg.stealthEnabled)
            }
            val existing = ctx.result
            if (existing != null && existing !is List<*>) {
                val wrapped = runCatching {
                    existing.javaClass.getConstructor(List::class.java).newInstance(list)
                }.getOrNull()
                if (wrapped != null) {
                    ctx.result = wrapped
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                }
            } else {
                ctx.result = list
            }
        })

        HookBridge.log("Installed WifiServiceImpl system hooks")
    }

    private fun installSystemTelephonyRegistry(cl: ClassLoader) {
        val regClass = HookBridge.findClassIfExists("com.android.server.TelephonyRegistry", cl) ?: return

        val listenBefore: (MethodCallContext) -> Unit = { ctx ->
            val caller = resolveCallingPackage(ctx.args)
            val listener = ctx.args.firstOrNull { arg ->
                arg != null && arg.javaClass.interfaces.any {
                    it.name == "com.android.internal.telephony.IPhoneStateListener"
                }
            } ?: ctx.args.firstOrNull { arg ->
                arg != null &&
                    arg !is String &&
                    arg !is Number &&
                    arg !is Boolean &&
                    runCatching { HookBridge.callMethod(arg, "asBinder") is IBinder }.getOrDefault(false)
            }
            if (listener != null) {
                val binder = runCatching { HookBridge.callMethod(listener, "asBinder") as? IBinder }.getOrNull()
                if (binder != null && caller != null) {
                    telephonyListenerToPkg[binder] = caller
                }
                hookPhoneStateProxyOnce(listener.javaClass)
            }
        }
        HookBridge.hookAllMethods(regClass, "listen", before = listenBefore)
        HookBridge.hookAllMethods(regClass, "listenWithEventList", before = listenBefore)

        HookBridge.log("Installed TelephonyRegistry system hooks")
    }

    private fun hookPhoneStateProxyOnce(proxyClass: Class<*>) {
        if (!hookedPhoneStateProxyClasses.add(proxyClass)) return

        fun resolveProxyCaller(proxy: Any?): String? {
            val target = proxy ?: return null
            val binder = runCatching { HookBridge.callMethod(target, "asBinder") as? IBinder }.getOrNull()
                ?: return null
            return telephonyListenerToPkg[binder]
        }

        HookBridge.hookAllMethods(proxyClass, "onCellInfoChanged", before = { ctx ->
            val caller = resolveProxyCaller(ctx.thisObject) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                ctx.setArg(0, emptyList<Any>())
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val list = CellHook.effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                CellHook.buildCellInfo(tower, CellHook.effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
            }
            if (list.isNotEmpty() || cfg.strictIsolation) {
                ctx.setArg(0, list)
            }
        })

        HookBridge.hookAllMethods(proxyClass, "onCellLocationChanged", before = { ctx ->
            val caller = resolveProxyCaller(ctx.thisObject) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            if (CellHook.shouldHideCell(cfg)) {
                ctx.returnEarly = true
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val primary = CellHook.effectiveCellForConfig(cfg).cells.firstOrNull()
            if (primary == null) {
                if (cfg.strictIsolation) ctx.returnEarly = true
                return@hookAllMethods
            }
            val identity = CellHook.buildCellInfo(primary, CellHook.effectiveCellForConfig(cfg).networkOperatorName, 0, cfg.stealthEnabled)
                ?.cellIdentity
            if (identity != null) {
                ctx.setArg(0, identity)
            } else if (cfg.strictIsolation) {
                ctx.returnEarly = true
            }
        })

        HookBridge.hookAllMethods(proxyClass, "onServiceStateChanged", before = { ctx ->
            val caller = resolveProxyCaller(ctx.thisObject) ?: return@hookAllMethods
            val cfg = HookConfigReader.getEffectiveConfigForSystem(caller) ?: return@hookAllMethods
            val orig = ctx.args.firstOrNull() as? ServiceState
            if (CellHook.shouldHideCell(cfg)) {
                CellHook.stripCellIdentityFromServiceState(orig)?.let { ctx.setArg(0, it) }
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val spoofed = CellHook.buildSpoofedServiceState(orig, CellHook.effectiveCellForConfig(cfg), cfg.stealthEnabled)
            if (spoofed != null) {
                ctx.setArg(0, spoofed)
            } else if (cfg.strictIsolation) {
                CellHook.stripCellIdentityFromServiceState(orig)?.let { ctx.setArg(0, it) }
            }
        })
    }

    private fun resolveCallingPackage(args: Array<Any?>): String? {
        // 1. Check AttributionSource (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (arg in args) {
                if (arg is AttributionSource) {
                    val pkg = arg.packageName
                    if (!pkg.isNullOrBlank()) {
                        return if (pkg == SELF_PACKAGE) null else pkg
                    }
                }
            }
        }

        // 2. Check CallerIdentity / objects with getPackageName() or mPackageName/packageName field
        for (arg in args) {
            if (arg == null || arg is String) continue
            val pkg = runCatching {
                HookBridge.callMethod(arg, "getPackageName") as? String
            }.getOrNull() ?: runCatching {
                HookBridge.getObjectField(arg, "mPackageName") as? String
            }.getOrNull() ?: runCatching {
                HookBridge.getObjectField(arg, "packageName") as? String
            }.getOrNull()
            if (!pkg.isNullOrBlank() && pkg.contains(".")) {
                return if (pkg == SELF_PACKAGE) null else pkg
            }
        }

        // 3. Check explicit String package argument
        for (arg in args) {
            val s = arg as? String ?: continue
            if (s.contains(".") && !s.startsWith("android.location.")) {
                return if (s == SELF_PACKAGE) null else s
            }
        }

        // 4. Fallback to Binder calling UID
        val uid = Binder.getCallingUid()
        if (uid == Process.SYSTEM_UID || uid == Process.myUid()) return null
        val pm = resolvePackageManager() ?: return null
        val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull() ?: return null
        if (pkgs.contains(SELF_PACKAGE)) return null
        return pkgs.firstOrNull()
    }

    private fun resolvePackageManager(): android.content.pm.PackageManager? {
        currentApplication()?.packageManager?.let { return it }
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val thread = HookBridge.callStaticMethod(at, "currentActivityThread") ?: return@runCatching null
            val sysCtx = HookBridge.callMethod(thread, "getSystemContext") as? android.content.Context
            sysCtx?.packageManager
        }.getOrNull()
    }

    private fun currentApplication(): Application? {
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            HookBridge.callStaticMethod(at, "currentApplication") as? Application
        }.getOrNull()
    }
}
