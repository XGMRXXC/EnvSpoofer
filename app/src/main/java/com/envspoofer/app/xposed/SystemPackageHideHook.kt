package com.envspoofer.app.xposed

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Process
import com.envspoofer.app.model.SpoofConfigState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object SystemPackageHideHook {

    private const val SELF_PACKAGE = SpoofConfigState.SELF_PACKAGE
    private const val PER_USER_RANGE = 100000

    private val installed = AtomicBoolean(false)
    private val loggedFirstHide = AtomicBoolean(false)
    private val inSelfHideLookup = ThreadLocal.withInitial { false }
    private val hiddenAppIdToPkg = ConcurrentHashMap<Int, String>()

    fun install(cl: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return

        var hookedTargets = 0

        val computerEngineClass = HookBridge.findClassIfExists(
            "com.android.server.pm.ComputerEngine",
            cl,
        )
        if (computerEngineClass != null) {
            installComputerHooks(computerEngineClass)
            hookedTargets++
        }

        val appsFilterBaseClass = HookBridge.findClassIfExists(
            "com.android.server.pm.AppsFilterBase",
            cl,
        )
        if (appsFilterBaseClass != null) {
            installAppsFilterHooks(appsFilterBaseClass, hasSnapshotArg = true)
            hookedTargets++
        } else {
            val appsFilterClass = HookBridge.findClassIfExists(
                "com.android.server.pm.AppsFilter",
                cl,
            )
            if (appsFilterClass != null) {
                installAppsFilterHooks(appsFilterClass, hasSnapshotArg = false)
                hookedTargets++
            }
        }

        val pmsClass = HookBridge.findClassIfExists(
            "com.android.server.pm.PackageManagerService",
            cl,
        )
        if (pmsClass != null && computerEngineClass == null) {
            installUidQueryHooks(pmsClass)
            hookedTargets++
        }

        HookBridge.log("Installed SystemPackageHideHook (targets=$hookedTargets)")
    }

    private fun installComputerHooks(computerClass: Class<*>) {
        val filterBefore: (MethodCallContext) -> Unit = { ctx ->
            if (inSelfHideLookup.get() != true && ctx.args.size >= 2) {
                val targetArg = ctx.args[0]
                val targetPkg = extractPackageName(targetArg)
                if (targetPkg != null) {
                    val state = HookConfigReader.getState()
                    val hidden = state?.hiddenTargetPackages()
                    if (state != null && hidden != null && targetPkg in hidden) {
                        cacheHiddenAppIdFromSetting(targetArg, targetPkg)
                        val callingUid = ctx.args[1] as? Int
                        if (callingUid != null &&
                            shouldHideTargetFromUid(ctx.thisObject, targetPkg, callingUid, null, state)
                        ) {
                            logFirstHide(targetPkg, callingUid, "ComputerEngine.shouldFilter")
                            ctx.result = true
                            ctx.returnEarly = true
                        }
                    }
                }
            }
        }
        HookBridge.hookAllMethods(computerClass, "shouldFilterApplication", before = filterBefore)
        HookBridge.hookAllMethods(
            computerClass,
            "shouldFilterApplicationIncludingUninstalled",
            before = filterBefore,
        )

        HookBridge.hookAllMethods(computerClass, "filterAppAccess", before = { ctx ->
            if (inSelfHideLookup.get() == true || ctx.args.size < 2) return@hookAllMethods
            val callingUid = ctx.args[1] as? Int ?: return@hookAllMethods
            if ((callingUid % PER_USER_RANGE) < Process.FIRST_APPLICATION_UID) return@hookAllMethods
            val state = HookConfigReader.getState() ?: return@hookAllMethods
            val hidden = state.hiddenTargetPackages()
            if (hidden.isEmpty()) return@hookAllMethods

            val first = ctx.args[0]
            val targetPkg: String? = when (first) {
                is String -> first.takeIf { it in hidden }
                is Int -> resolveHiddenPkgFromUid(first, ctx.thisObject, hidden)
                else -> {
                    val pkgName = extractPackageName(first)
                    if (pkgName != null && pkgName in hidden) {
                        cacheHiddenAppIdFromSetting(first, pkgName)
                        pkgName
                    } else {
                        null
                    }
                }
            }
            if (targetPkg != null && shouldHideTargetFromUid(ctx.thisObject, targetPkg, callingUid, null, state)) {
                logFirstHide(targetPkg, callingUid, "ComputerEngine.filterAppAccess")
                ctx.result = true
                ctx.returnEarly = true
            }
        })

        installUidQueryHooks(computerClass)
    }

    private fun installUidQueryHooks(targetClass: Class<*>) {
        HookBridge.hookAllMethods(targetClass, "getPackagesForUid", after = { ctx ->
            if (inSelfHideLookup.get() == true) return@hookAllMethods
            val pkgs = ctx.result as? Array<*> ?: return@hookAllMethods
            val state = HookConfigReader.getState() ?: return@hookAllMethods
            val hidden = state.hiddenTargetPackages()
            if (hidden.isEmpty()) return@hookAllMethods
            if (!pkgs.any { it is String && it in hidden }) return@hookAllMethods

            val callingUid = Binder.getCallingUid()
            if ((callingUid % PER_USER_RANGE) < Process.FIRST_APPLICATION_UID) return@hookAllMethods

            val callerPkgs = resolvePackagesForUid(ctx.thisObject, callingUid, null)
            if (callerPkgs.isEmpty()) return@hookAllMethods

            val filtered = pkgs.mapNotNull { item ->
                val targetPkg = item as? String ?: return@mapNotNull null
                val shouldHide = targetPkg in hidden &&
                    callerPkgs.any { caller -> state.shouldHideTargetFromCaller(targetPkg, caller) }
                if (shouldHide) null else targetPkg
            }.toTypedArray()

            if (filtered.size != pkgs.size) {
                ctx.result = if (filtered.isEmpty()) null else filtered
            }
        })

        HookBridge.hookAllMethods(targetClass, "getNameForUid", after = { ctx ->
            if (inSelfHideLookup.get() == true) return@hookAllMethods
            val res = ctx.result as? String ?: return@hookAllMethods
            val state = HookConfigReader.getState() ?: return@hookAllMethods
            if (res !in state.hiddenTargetPackages()) return@hookAllMethods
            val callingUid = Binder.getCallingUid()
            if (shouldHideTargetFromUid(ctx.thisObject, res, callingUid, null, state)) {
                ctx.result = null
            }
        })

        HookBridge.hookAllMethods(targetClass, "getNamesForUids", after = { ctx ->
            if (inSelfHideLookup.get() == true) return@hookAllMethods
            val names = ctx.result as? Array<*> ?: return@hookAllMethods
            val state = HookConfigReader.getState() ?: return@hookAllMethods
            val hidden = state.hiddenTargetPackages()
            if (hidden.isEmpty()) return@hookAllMethods
            if (!names.any { it is String && it in hidden }) return@hookAllMethods

            val callingUid = Binder.getCallingUid()
            if ((callingUid % PER_USER_RANGE) < Process.FIRST_APPLICATION_UID) return@hookAllMethods

            val callerPkgs = resolvePackagesForUid(ctx.thisObject, callingUid, null)
            if (callerPkgs.isEmpty()) return@hookAllMethods

            var modified = false
            val copy = Array<String?>(names.size) { i ->
                val v = names[i] as? String
                val shouldHide = v != null && v in hidden &&
                    callerPkgs.any { caller -> state.shouldHideTargetFromCaller(v, caller) }
                if (shouldHide) {
                    modified = true
                    null
                } else {
                    v
                }
            }
            if (modified) {
                ctx.result = copy
            }
        })
    }

    private fun installAppsFilterHooks(filterClass: Class<*>, hasSnapshotArg: Boolean) {
        val beforeHook: (MethodCallContext) -> Unit = { ctx ->
            if (inSelfHideLookup.get() != true && ctx.args.size >= 4) {
                val offset = if (ctx.args[0] is Int) 0 else if (hasSnapshotArg || ctx.args.size >= 5) 1 else 0
                if (ctx.args.size > offset + 2) {
                    val callingUid = ctx.args[offset] as? Int
                    val callingSetting = ctx.args[offset + 1]
                    val targetSetting = ctx.args[offset + 2]
                    val targetPkg = extractPackageName(targetSetting)
                    if (callingUid != null && targetPkg != null) {
                        val state = HookConfigReader.getState()
                        val hidden = state?.hiddenTargetPackages()
                        if (state != null && hidden != null && targetPkg in hidden) {
                            cacheHiddenAppIdFromSetting(targetSetting, targetPkg)
                            val snapshot = if (offset == 1) ctx.args[0] else null
                            if (shouldHideTargetFromUid(snapshot, targetPkg, callingUid, callingSetting, state)) {
                                logFirstHide(targetPkg, callingUid, "AppsFilter.shouldFilter")
                                ctx.result = true
                                ctx.returnEarly = true
                            }
                        }
                    }
                }
            }
        }
        HookBridge.hookAllMethods(filterClass, "shouldFilterApplication", before = beforeHook)
        HookBridge.hookAllMethods(filterClass, "shouldFilterApplicationInternal", before = beforeHook)
    }

    private fun extractPackageName(obj: Any?): String? {
        val target = obj ?: return null
        if (target is String) return target
        return runCatching {
            HookBridge.callMethod(target, "getPackageName") as? String
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(target, "packageName") as? String
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(target, "mName") as? String
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(target, "name") as? String
        }.getOrNull()
    }

    private fun cacheHiddenAppIdFromSetting(setting: Any?, pkgName: String) {
        if (setting == null) return
        val appId = runCatching {
            HookBridge.callMethod(setting, "getAppId") as? Int
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(setting, "mAppId") as? Int
        }.getOrNull() ?: runCatching {
            HookBridge.getObjectField(setting, "appId") as? Int
        }.getOrNull()
        if (appId != null && appId > 0) {
            hiddenAppIdToPkg[appId] = pkgName
        }
    }

    private fun resolveHiddenPkgFromUid(
        uid: Int,
        computerOrSnapshot: Any?,
        hiddenTargets: Set<String>,
    ): String? {
        val appId = uid % PER_USER_RANGE
        if (appId < Process.FIRST_APPLICATION_UID) return null
        hiddenAppIdToPkg[appId]?.takeIf { it in hiddenTargets }?.let { return it }

        if (inSelfHideLookup.get() == true) return null
        inSelfHideLookup.set(true)
        try {
            val fromComputer = computerOrSnapshot?.let {
                runCatching { HookBridge.callMethod(it, "getPackagesForUid", uid) as? Array<*> }.getOrNull()
            }
            val match = fromComputer?.firstOrNull { it is String && it in hiddenTargets } as? String
            if (match != null) {
                hiddenAppIdToPkg[appId] = match
                return match
            }
            val pm = resolvePackageManager()
            val fromPm = pm?.let { runCatching { it.getPackagesForUid(uid) }.getOrNull() }
            val pmMatch = fromPm?.firstOrNull { it in hiddenTargets }
            if (pmMatch != null) {
                hiddenAppIdToPkg[appId] = pmMatch
                return pmMatch
            }
        } finally {
            inSelfHideLookup.set(false)
        }
        return null
    }

    private fun shouldHideTargetFromUid(
        computerOrSnapshot: Any?,
        targetPackage: String,
        callingUid: Int,
        callingSetting: Any?,
        state: SpoofConfigState,
    ): Boolean {
        val callingAppId = callingUid % PER_USER_RANGE
        if (callingUid < 0 || callingAppId < Process.FIRST_APPLICATION_UID) return false
        val targetAppId = hiddenAppIdToPkg.entries.firstOrNull { it.value == targetPackage }?.key
        if (targetAppId != null && callingAppId == targetAppId) return false
        if (!state.isStealthEnabled || !state.isHideSelfFromAppsEnabled) return false

        val callerPackages = resolvePackagesForUid(computerOrSnapshot, callingUid, callingSetting)
        if (callerPackages.isEmpty()) return false
        return callerPackages.any { state.shouldHideTargetFromCaller(targetPackage, it) }
    }

    private fun resolvePackagesForUid(
        computerOrSnapshot: Any?,
        uid: Int,
        callingSetting: Any?,
    ): List<String> {
        if (inSelfHideLookup.get() == true) return emptyList()
        inSelfHideLookup.set(true)
        try {
            extractPackageName(callingSetting)?.let { pkg ->
                if (pkg.contains(".")) return listOf(pkg)
            }

            if (callingSetting != null) {
                val sharedPkgs = runCatching {
                    HookBridge.getObjectField(callingSetting, "packages")
                        ?: HookBridge.callMethod(callingSetting, "getPackages")
                }.getOrNull()
                if (sharedPkgs is Iterable<*>) {
                    val names = sharedPkgs.mapNotNull { extractPackageName(it) }
                    if (names.isNotEmpty()) return names
                } else if (sharedPkgs is Map<*, *>) {
                    val names = sharedPkgs.keys.mapNotNull { it as? String }
                    if (names.isNotEmpty()) return names
                }
            }

            val fromComputer = computerOrSnapshot?.let {
                runCatching { HookBridge.callMethod(it, "getPackagesForUid", uid) as? Array<*> }.getOrNull()
            }
            if (fromComputer != null && fromComputer.isNotEmpty()) {
                return fromComputer.mapNotNull { it as? String }
            }

            val pm = resolvePackageManager() ?: return emptyList()
            val fromPm = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
            return fromPm?.toList().orEmpty()
        } finally {
            inSelfHideLookup.set(false)
        }
    }

    private fun resolvePackageManager(): PackageManager? {
        val currentApp = runCatching {
            val at = Class.forName("android.app.ActivityThread")
            HookBridge.callStaticMethod(at, "currentApplication") as? Application
        }.getOrNull()
        currentApp?.packageManager?.let { return it }

        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val thread = HookBridge.callStaticMethod(at, "currentActivityThread") ?: return@runCatching null
            val sysCtx = HookBridge.callMethod(thread, "getSystemContext") as? Context
            sysCtx?.packageManager
        }.getOrNull()
    }

    private fun logFirstHide(targetPkg: String, callingUid: Int, source: String) {
        if (targetPkg == SELF_PACKAGE && loggedFirstHide.compareAndSet(false, true)) {
            HookBridge.log("SystemPackageHideHook hid $targetPkg from uid=$callingUid via $source")
        }
    }
}
