package com.envspoofer.app.xposed

import android.app.AppOpsManager
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo

object StealthHook {

    private const val SELF_PACKAGE = "com.envspoofer.app"
    private const val OP_MOCK_LOCATION = 58

    fun install(pkg: String, cl: ClassLoader) {
        if (pkg == SELF_PACKAGE) return
        installSettingsHook(pkg, cl)
        installAppOpsHook(pkg, cl)
        installPackageManagerHook(pkg, cl)
    }

    private fun isStealthLocationActive(pkg: String): Boolean {
        val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return false
        return cfg.spoofLocation && cfg.stealthEnabled
    }

    private fun isPackageHideEnabledForApp(pkg: String): Boolean {
        val state = HookConfigReader.getState() ?: return false
        if (!state.singleAppMode) return false
        return state.shouldHideSelfFromPackage(pkg)
    }

    private fun shouldHideTarget(callerPkg: String, targetPkg: String?): Boolean {
        if (targetPkg.isNullOrBlank()) return false
        val state = HookConfigReader.getState() ?: return false
        if (!state.singleAppMode) return false
        return state.shouldHideTargetFromCaller(targetPkg, callerPkg)
    }

    private fun installSettingsHook(pkg: String, cl: ClassLoader) {
        val secureClass = HookBridge.findClassIfExists("android.provider.Settings\$Secure", cl) ?: return

        val stringAfter: (MethodCallContext) -> Unit = { ctx ->
            if (isStealthLocationActive(pkg)) {
                if (ctx.args.any { (it as? String) == "mock_location" }) {
                    ctx.result = "0"
                }
            }
        }
        val intAfter: (MethodCallContext) -> Unit = { ctx ->
            if (isStealthLocationActive(pkg)) {
                if (ctx.args.any { (it as? String) == "mock_location" }) {
                    ctx.result = 0
                }
            }
        }

        HookBridge.hookAllMethods(secureClass, "getString", after = stringAfter)
        HookBridge.hookAllMethods(secureClass, "getStringForUser", after = stringAfter)
        HookBridge.hookAllMethods(secureClass, "getInt", after = intAfter)
        HookBridge.hookAllMethods(secureClass, "getIntForUser", after = intAfter)
    }

    private fun installAppOpsHook(pkg: String, cl: ClassLoader) {
        val appOpsClass = HookBridge.findClassIfExists(AppOpsManager::class.java.name, cl) ?: return

        val opAfter: (MethodCallContext) -> Unit = { ctx ->
            if (isStealthLocationActive(pkg)) {
                val first = ctx.args.firstOrNull()
                val isMockOp = when (first) {
                    is String -> first == AppOpsManager.OPSTR_MOCK_LOCATION
                    is Int -> first == OP_MOCK_LOCATION
                    else -> false
                }
                if (isMockOp) {
                    ctx.result = AppOpsManager.MODE_IGNORED
                }
            }
        }

        HookBridge.hookAllMethods(appOpsClass, "checkOp", after = opAfter)
        HookBridge.hookAllMethods(appOpsClass, "checkOpNoThrow", after = opAfter)
        HookBridge.hookAllMethods(appOpsClass, "unsafeCheckOp", after = opAfter)
        HookBridge.hookAllMethods(appOpsClass, "unsafeCheckOpNoThrow", after = opAfter)
        HookBridge.hookAllMethods(appOpsClass, "noteOp", after = opAfter)
        HookBridge.hookAllMethods(appOpsClass, "noteOpNoThrow", after = opAfter)
    }

    private fun installPackageManagerHook(pkg: String, cl: ClassLoader) {
        val pmClass = HookBridge.findClassIfExists("android.app.ApplicationPackageManager", cl) ?: return

        val throwIfHidden: (MethodCallContext) -> Unit = { ctx ->
            val targetPkg = ctx.args.firstOrNull() as? String
            if (shouldHideTarget(pkg, targetPkg)) {
                ctx.throwable = PackageManager.NameNotFoundException(targetPkg!!)
                ctx.returnEarly = true
            }
        }
        HookBridge.hookAllMethods(pmClass, "getPackageInfo", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getPackageInfoAsUser", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getApplicationInfo", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getApplicationInfoAsUser", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getPackageUid", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getPackageUidAsUser", before = throwIfHidden)
        HookBridge.hookAllMethods(pmClass, "getInstallSourceInfo", before = throwIfHidden)

        val nullIfTargetHidden: (MethodCallContext) -> Unit = { ctx ->
            val targetPkg = ctx.args.firstOrNull() as? String
            if (shouldHideTarget(pkg, targetPkg)) {
                ctx.result = null
                ctx.returnEarly = true
            }
        }
        HookBridge.hookAllMethods(pmClass, "getInstallerPackageName", before = nullIfTargetHidden)
        HookBridge.hookAllMethods(pmClass, "getLaunchIntentForPackage", before = nullIfTargetHidden)
        HookBridge.hookAllMethods(pmClass, "getLeanbackLaunchIntentForPackage", before = nullIfTargetHidden)

        val filterPkgList: (MethodCallContext) -> Unit = { ctx ->
            if (isPackageHideEnabledForApp(pkg)) {
                val list = ctx.result as? List<*>
                if (list != null) {
                    ctx.result = list.filterNot { item ->
                        shouldHideTarget(pkg, (item as? PackageInfo)?.packageName)
                    }
                }
            }
        }
        HookBridge.hookAllMethods(pmClass, "getInstalledPackages", after = filterPkgList)
        HookBridge.hookAllMethods(pmClass, "getInstalledPackagesAsUser", after = filterPkgList)

        val filterAppList: (MethodCallContext) -> Unit = { ctx ->
            if (isPackageHideEnabledForApp(pkg)) {
                val list = ctx.result as? List<*>
                if (list != null) {
                    ctx.result = list.filterNot { item ->
                        shouldHideTarget(pkg, (item as? ApplicationInfo)?.packageName)
                    }
                }
            }
        }
        HookBridge.hookAllMethods(pmClass, "getInstalledApplications", after = filterAppList)
        HookBridge.hookAllMethods(pmClass, "getInstalledApplicationsAsUser", after = filterAppList)

        val filterResolveList: (MethodCallContext) -> Unit = { ctx ->
            if (isPackageHideEnabledForApp(pkg)) {
                val list = ctx.result as? List<*>
                if (list != null) {
                    ctx.result = list.filterNot { item ->
                        val ri = item as? ResolveInfo ?: return@filterNot false
                        shouldHideTarget(pkg, ri.activityInfo?.packageName) ||
                            shouldHideTarget(pkg, ri.serviceInfo?.packageName) ||
                            shouldHideTarget(pkg, ri.providerInfo?.packageName)
                    }
                }
            }
        }
        HookBridge.hookAllMethods(pmClass, "queryIntentActivities", after = filterResolveList)
        HookBridge.hookAllMethods(pmClass, "queryIntentServices", after = filterResolveList)
        HookBridge.hookAllMethods(pmClass, "queryBroadcastReceivers", after = filterResolveList)
        HookBridge.hookAllMethods(pmClass, "queryIntentContentProviders", after = filterResolveList)

        val nullIfResolveHidden: (MethodCallContext) -> Unit = { ctx ->
            if (isPackageHideEnabledForApp(pkg)) {
                val ri = ctx.result as? ResolveInfo
                val isHidden = ri != null && (
                    shouldHideTarget(pkg, ri.activityInfo?.packageName) ||
                        shouldHideTarget(pkg, ri.serviceInfo?.packageName) ||
                        shouldHideTarget(pkg, ri.providerInfo?.packageName)
                    )
                if (isHidden) {
                    ctx.result = null
                }
            }
        }
        HookBridge.hookAllMethods(pmClass, "resolveActivity", after = nullIfResolveHidden)
        HookBridge.hookAllMethods(pmClass, "resolveService", after = nullIfResolveHidden)
        HookBridge.hookAllMethods(pmClass, "resolveContentProvider", after = { ctx ->
            if (!isPackageHideEnabledForApp(pkg)) return@hookAllMethods
            val pi = ctx.result as? android.content.pm.ProviderInfo ?: return@hookAllMethods
            if (shouldHideTarget(pkg, pi.packageName)) {
                ctx.result = null
            }
        })

        HookBridge.hookAllMethods(pmClass, "getPackagesForUid", after = { ctx ->
            if (!isPackageHideEnabledForApp(pkg)) return@hookAllMethods
            @Suppress("UNCHECKED_CAST")
            val pkgs = ctx.result as? Array<String> ?: return@hookAllMethods
            if (pkgs.any { shouldHideTarget(pkg, it) }) {
                val filtered = pkgs.filterNot { shouldHideTarget(pkg, it) }.toTypedArray()
                ctx.result = if (filtered.isEmpty()) null else filtered
            }
        })

        HookBridge.hookAllMethods(pmClass, "getNameForUid", after = { ctx ->
            if (!isPackageHideEnabledForApp(pkg)) return@hookAllMethods
            if (shouldHideTarget(pkg, ctx.result as? String)) {
                ctx.result = null
            }
        })
    }
}
