package com.envspoofer.app.xposed

import java.util.concurrent.atomic.AtomicBoolean

object ZygiskEntry {

    private const val SELF_PACKAGE = "com.envspoofer.app"
    private val systemServerHooked = AtomicBoolean(false)
    private val appHooksArmed = AtomicBoolean(false)
    private val selfStatusHooked = AtomicBoolean(false)

    @JvmStatic
    fun shutdownForHotReload() {
        HookBridge.log("ZygiskEntry.shutdownForHotReload invoked")
        runCatching { SystemFrameworkHook.shutdownForHotReload() }
        runCatching { NativeSensorHook.shutdownForHotReload(uninstallNative = false) }
        systemServerHooked.set(false)
        appHooksArmed.set(false)
        selfStatusHooked.set(false)
    }

    @JvmStatic
    fun onSystemServerReady(systemServerClassLoader: ClassLoader) {
        ZygiskHookBridge.activate()
        HookBridge.log(
            "ZygiskEntry.onSystemServerReady invoked (lsplantReady=${
                runCatching { ZygiskHookBridge.nativeIsLsplantReady() }.getOrDefault(false)
            }, cl=${systemServerClassLoader.javaClass.name})"
        )
        if (systemServerHooked.compareAndSet(false, true)) {
            runCatching { SystemFrameworkHook.installSystemServer(systemServerClassLoader) }
                .onFailure { HookBridge.log("ZygiskEntry installSystemServer error: ${it.message}") }
        }
    }

    @JvmStatic
    fun onAppReady(processName: String, appClassLoader: ClassLoader) {
        ZygiskHookBridge.activate()
        HookBridge.log("ZygiskEntry.onAppReady invoked for process=$processName cl=${appClassLoader.javaClass.name}")
        if (!appHooksArmed.compareAndSet(false, true)) return
        when (processName) {
            "com.android.phone" -> {
                runCatching { SystemFrameworkHook.installPhoneService(appClassLoader) }
                    .onFailure { HookBridge.log("ZygiskEntry installPhoneService error: ${it.message}") }
            }
            "com.android.bluetooth" -> {
                runCatching { SystemFrameworkHook.installBluetoothService(appClassLoader) }
                    .onFailure { HookBridge.log("ZygiskEntry installBluetoothService error: ${it.message}") }
            }
            SELF_PACKAGE -> {
                val statusCls = HookBridge.findClassIfExists("com.envspoofer.app.xposed.ModuleStatus", appClassLoader)
                if (statusCls != null) {
                    runCatching {
                        val m = statusCls.getDeclaredMethod("markZygiskActive", String::class.java)
                        m.isAccessible = true
                        m.invoke(null, "Zygisk Next + LSPlant")
                    }
                }
            }
        }
    }

    @JvmStatic
    fun onSystemServerStart() {
        ZygiskHookBridge.activate()
        HookBridge.log("ZygiskEntry.onSystemServerStart invoked (lsplantReady=${runCatching { ZygiskHookBridge.nativeIsLsplantReady() }.getOrDefault(false)})")

        val runtimeInitClass = HookBridge.findClassIfExists("com.android.internal.os.RuntimeInit", null)
        if (runtimeInitClass != null) {
            HookBridge.hookAllMethods(runtimeInitClass, "findStaticMain", before = { ctx ->
                val className = ctx.args.getOrNull(0) as? String ?: return@hookAllMethods
                if (className != "com.android.server.SystemServer") return@hookAllMethods
                val cl = ctx.args.getOrNull(2) as? ClassLoader ?: return@hookAllMethods
                if (systemServerHooked.compareAndSet(false, true)) {
                    HookBridge.log("ZygiskEntry intercepted SystemServer bootstrap classLoader=${cl.javaClass.name}")
                    runCatching { SystemFrameworkHook.installSystemServer(cl) }
                        .onFailure { HookBridge.log("ZygiskEntry installSystemServer error: ${it.message}") }
                }
            })
            HookBridge.log("ZygiskEntry armed RuntimeInit.findStaticMain hook for system_server")
        } else {
            HookBridge.log("ZygiskEntry failed to find RuntimeInit")
        }

        // Defensive fallback if SystemServer is already loadable on the current ClassLoader.
        val ssClass = HookBridge.findClassIfExists("com.android.server.SystemServer", ClassLoader.getSystemClassLoader())
        if (ssClass != null) {
            HookBridge.hookAllMethods(ssClass, "main", before = {
                val cl = ssClass.classLoader ?: return@hookAllMethods
                if (systemServerHooked.compareAndSet(false, true)) {
                    runCatching { SystemFrameworkHook.installSystemServer(cl) }
                        .onFailure { HookBridge.log("ZygiskEntry fallback installSystemServer error: ${it.message}") }
                }
            })
        }
    }

    @JvmStatic
    fun onAppStart(processName: String) {
        ZygiskHookBridge.activate()
        HookBridge.log("ZygiskEntry.onAppStart invoked for process=$processName")
        if (!appHooksArmed.compareAndSet(false, true)) return

        val loadedApkClass = HookBridge.findClassIfExists("android.app.LoadedApk", null)
        if (loadedApkClass == null) {
            HookBridge.log("ZygiskEntry failed to find android.app.LoadedApk for $processName")
            return
        }

        HookBridge.hookAllMethods(loadedApkClass, "getClassLoader", after = { ctx ->
            val cl = ctx.result as? ClassLoader ?: return@hookAllMethods
            val pkg = ctx.thisObject?.let {
                runCatching { HookBridge.getObjectField(it, "mPackageName") as? String }.getOrNull()
            } ?: return@hookAllMethods

            when (pkg) {
                "com.android.phone" -> {
                    if (processName == "com.android.phone") {
                        runCatching { SystemFrameworkHook.installPhoneService(cl) }
                            .onFailure { HookBridge.log("ZygiskEntry installPhoneService error: ${it.message}") }
                    }
                }
                "com.android.bluetooth" -> {
                    if (processName == "com.android.bluetooth") {
                        runCatching { SystemFrameworkHook.installBluetoothService(cl) }
                            .onFailure { HookBridge.log("ZygiskEntry installBluetoothService error: ${it.message}") }
                    }
                }
                SELF_PACKAGE -> {
                    if (processName == SELF_PACKAGE && selfStatusHooked.compareAndSet(false, true)) {
                        val statusCls = HookBridge.findClassIfExists("com.envspoofer.app.xposed.ModuleStatus", cl)
                        if (statusCls != null) {
                            HookBridge.hookAllMethods(statusCls, "isModuleActive", before = { mCtx ->
                                mCtx.result = true
                                mCtx.returnEarly = true
                            })
                            HookBridge.hookAllMethods(statusCls, "activeBackendName", before = { mCtx ->
                                mCtx.result = "Zygisk Next + LSPlant"
                                mCtx.returnEarly = true
                            })
                            HookBridge.log("ZygiskEntry hooked ModuleStatus in $SELF_PACKAGE")
                        }
                    }
                }
            }
        })
        HookBridge.log("ZygiskEntry armed LoadedApk.getClassLoader hook for $processName")
    }
}
