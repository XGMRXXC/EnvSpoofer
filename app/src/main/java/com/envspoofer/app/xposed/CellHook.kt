package com.envspoofer.app.xposed

import android.os.Build
import android.os.SystemClock
import android.telephony.CellIdentity
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthWcdma
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.telephony.gsm.GsmCellLocation
import com.envspoofer.app.model.CellRadioType
import com.envspoofer.app.model.CellSnapshot
import com.envspoofer.app.model.CellTowerSnapshot
import com.envspoofer.app.model.EffectiveSpoofConfig
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

object CellHook {

    private val loggedSuppress = AtomicBoolean(false)
    private val hookedPhoneStateListenerClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val hookedTelephonyCallbackClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())

    internal fun effectiveCellForConfig(
        cfg: EffectiveSpoofConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): CellSnapshot = RouteNetworkTimeline.cellFor(cfg.profile, nowMs)

    internal fun shouldSuppressCellForLocation(cfg: EffectiveSpoofConfig): Boolean =
        cfg.spoofLocation &&
            cfg.profile.location.isOverriddenFromCapture() &&
            !cfg.keepCellOnOverriddenLocation

    internal fun shouldBlockCellStrict(cfg: EffectiveSpoofConfig): Boolean =
        cfg.spoofCell && (cfg.isFallbackBlocked || (cfg.strictIsolation && effectiveCellForConfig(cfg).cells.isEmpty()))

    internal fun shouldHideCell(cfg: EffectiveSpoofConfig): Boolean =
        shouldSuppressCellForLocation(cfg) || shouldBlockCellStrict(cfg)

    private fun logSuppressOnce(pkg: String) {
        if (loggedSuppress.compareAndSet(false, true)) {
            HookBridge.log("CellHook suppressed cell info for $pkg (overridden/strict)")
        }
    }

    fun install(pkg: String, cl: ClassLoader) {
        val tmClass = HookBridge.findClassIfExists(TelephonyManager::class.java.name, cl) ?: return

        HookBridge.hookAllMethods(
            tmClass,
            "getAllCellInfo",
            before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.result = emptyList<CellInfo>()
                    ctx.returnEarly = true
                }
            },
            after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg) || !cfg.spoofCell) return@hookAllMethods
                val list = effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                    buildCellInfo(tower, effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
                }
                if (list.isNotEmpty() || cfg.strictIsolation) {
                    ctx.result = list
                }
            },
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            HookBridge.hookAllMethods(tmClass, "requestCellInfoUpdate", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                val suppress = shouldHideCell(cfg)
                if (!suppress && !cfg.spoofCell) return@hookAllMethods
                val executor = ctx.args.firstOrNull { it is Executor } as? Executor ?: return@hookAllMethods
                val callback = ctx.args.firstOrNull { it is TelephonyManager.CellInfoCallback }
                    as? TelephonyManager.CellInfoCallback ?: return@hookAllMethods
                if (suppress) {
                    logSuppressOnce(pkg)
                    ctx.result = null
                    ctx.returnEarly = true
                    executor.execute {
                        runCatching { callback.onCellInfo(emptyList()) }
                    }
                    return@hookAllMethods
                }
                val list = effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                    buildCellInfo(tower, effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
                }
                if (list.isEmpty() && !cfg.strictIsolation) return@hookAllMethods
                ctx.result = null
                ctx.returnEarly = true
                executor.execute {
                    runCatching { callback.onCellInfo(list) }
                }
            })
        }

        HookBridge.hookAllMethods(
            tmClass,
            "getCellLocation",
            before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.result = null
                    ctx.returnEarly = true
                }
            },
            after = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg) || !cfg.spoofCell) return@hookAllMethods
                val primary = effectiveCellForConfig(cfg).cells.firstOrNull()
                if (primary == null) {
                    if (cfg.strictIsolation) ctx.result = null
                    return@hookAllMethods
                }
                @Suppress("DEPRECATION")
                val gsm = GsmCellLocation().apply {
                    setLacAndCid(primary.lacOrTac, primary.cidOrNci.toInt())
                    if (primary.pciOrPsc > 0) {
                        runCatching { HookBridge.callMethod(this, "setPsc", primary.pciOrPsc) }
                    }
                }
                ctx.result = gsm
            },
        )

        HookBridge.hookAllMethods(tmClass, "getNeighboringCellInfo", before = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (shouldHideCell(cfg)) {
                ctx.result = emptyList<Any>()
                ctx.returnEarly = true
            }
        })

        HookBridge.hookAllMethods(tmClass, "getNetworkOperator", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).networkOperator
        })

        HookBridge.hookAllMethods(tmClass, "getNetworkOperatorName", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).networkOperatorName
        })

        HookBridge.hookAllMethods(tmClass, "getNetworkCountryIso", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).networkCountryIso
        })

        HookBridge.hookAllMethods(tmClass, "getSimOperator", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).simOperator
        })

        HookBridge.hookAllMethods(tmClass, "getSimOperatorName", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).simOperatorName
        })

        HookBridge.hookAllMethods(tmClass, "getSimCountryIso", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) "" else effectiveCellForConfig(cfg).simCountryIso
        })

        HookBridge.hookAllMethods(tmClass, "getNetworkType", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) TelephonyManager.NETWORK_TYPE_UNKNOWN else effectiveCellForConfig(cfg).networkType
        })

        HookBridge.hookAllMethods(tmClass, "getDataNetworkType", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) TelephonyManager.NETWORK_TYPE_UNKNOWN else effectiveCellForConfig(cfg).networkType
        })

        HookBridge.hookAllMethods(tmClass, "getPhoneType", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (!cfg.spoofCell) return@hookAllMethods
            ctx.result = if (cfg.isFallbackBlocked) TelephonyManager.PHONE_TYPE_NONE else effectiveCellForConfig(cfg).phoneType
        })

        HookBridge.hookAllMethods(tmClass, "getServiceState", after = { ctx ->
            val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
            if (shouldHideCell(cfg)) {
                val stripped = stripCellIdentityFromServiceState(ctx.result as? ServiceState)
                if (stripped != null) {
                    ctx.result = stripped
                } else if (cfg.strictIsolation) {
                    ctx.result = null
                }
                return@hookAllMethods
            }
            if (!cfg.spoofCell) return@hookAllMethods
            val spoofed = buildSpoofedServiceState(ctx.result as? ServiceState, effectiveCellForConfig(cfg), cfg.stealthEnabled)
            if (spoofed != null) {
                ctx.result = spoofed
            } else if (cfg.strictIsolation) {
                ctx.result = stripCellIdentityFromServiceState(ctx.result as? ServiceState)
            }
        })

        @Suppress("DEPRECATION")
        HookBridge.hookAllMethods(tmClass, "listen", before = { ctx ->
            val listener = ctx.args.firstOrNull { it is PhoneStateListener } ?: return@hookAllMethods
            hookPhoneStateListenerOnce(pkg, listener.javaClass)
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            HookBridge.hookAllMethods(tmClass, "registerTelephonyCallback", before = { ctx ->
                val cb = ctx.args.firstOrNull { it is TelephonyCallback } ?: return@hookAllMethods
                hookTelephonyCallbackOnce(pkg, cb.javaClass)
            })
        }
    }

    private fun hookPhoneStateListenerOnce(pkg: String, listenerClass: Class<*>) {
        if (Proxy.isProxyClass(listenerClass)) return
        if (!hookedPhoneStateListenerClasses.add(listenerClass)) return

        runCatching {
            HookBridge.hookAllMethods(listenerClass, "onCellInfoChanged", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.setArg(0, emptyList<CellInfo>())
                    return@hookAllMethods
                }
                if (!cfg.spoofCell) return@hookAllMethods
                val list = effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                    buildCellInfo(tower, effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
                }
                if (list.isNotEmpty() || cfg.strictIsolation) {
                    ctx.setArg(0, list)
                }
            })

            HookBridge.hookAllMethods(listenerClass, "onCellLocationChanged", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.returnEarly = true
                }
            })
        }
    }

    private fun hookTelephonyCallbackOnce(pkg: String, cbClass: Class<*>) {
        if (Proxy.isProxyClass(cbClass)) return
        if (!hookedTelephonyCallbackClasses.add(cbClass)) return

        runCatching {
            HookBridge.hookAllMethods(cbClass, "onCellInfoChanged", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.setArg(0, emptyList<CellInfo>())
                    return@hookAllMethods
                }
                if (!cfg.spoofCell) return@hookAllMethods
                val list = effectiveCellForConfig(cfg).cells.mapIndexedNotNull { index, tower ->
                    buildCellInfo(tower, effectiveCellForConfig(cfg).networkOperatorName, index, cfg.stealthEnabled)
                }
                if (list.isNotEmpty() || cfg.strictIsolation) {
                    ctx.setArg(0, list)
                }
            })

            HookBridge.hookAllMethods(cbClass, "onCellLocationChanged", before = { ctx ->
                val cfg = HookConfigReader.getEffectiveConfigForApp(pkg) ?: return@hookAllMethods
                if (shouldHideCell(cfg)) {
                    logSuppressOnce(pkg)
                    ctx.returnEarly = true
                }
            })
        }
    }

    internal fun stripCellIdentityFromServiceState(original: ServiceState?): ServiceState? {
        if (original == null) return null
        val copy = runCatching {
            val ctor = ServiceState::class.java.getDeclaredConstructor(ServiceState::class.java)
            ctor.isAccessible = true
            ctor.newInstance(original)
        }.getOrNull() ?: return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                for (nri in copy.networkRegistrationInfoList) {
                    if (nri.transportType == 1) {
                        HookBridge.setObjectField(nri, "mCellIdentity", null)
                    }
                }
            }
        }
        return copy
    }

    internal fun buildCellInfo(
        tower: CellTowerSnapshot,
        operatorName: String = "",
        index: Int = 0,
        stealth: Boolean = true,
    ): CellInfo? {
        return when (tower.type) {
            CellRadioType.NR -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                buildNr(tower, operatorName, index, stealth)
            } else {
                buildLte(tower, operatorName, index, stealth)
            }
            CellRadioType.LTE -> buildLte(tower, operatorName, index, stealth)
            CellRadioType.GSM -> buildGsm(tower, operatorName, index, stealth)
            CellRadioType.WCDMA -> buildWcdma(tower, operatorName, index, stealth)
            CellRadioType.CDMA -> buildGsm(tower, operatorName, index, stealth)
        }
    }

    internal fun buildSpoofedServiceState(
        original: ServiceState?,
        cell: CellSnapshot,
        stealth: Boolean = true,
    ): ServiceState? {
        if (original == null) return null
        val copy = runCatching {
            val ctor = ServiceState::class.java.getDeclaredConstructor(ServiceState::class.java)
            ctor.isAccessible = true
            ctor.newInstance(original)
        }.getOrNull() ?: return null

        runCatching {
            HookBridge.callMethod(
                copy,
                "setOperatorName",
                cell.networkOperatorName,
                cell.networkOperatorName,
                cell.networkOperator,
            )
        }

        val primaryIdentity: CellIdentity? = cell.cells.firstOrNull()?.let {
            buildCellInfo(it, cell.networkOperatorName, 0, stealth)?.cellIdentity
        }
        if (primaryIdentity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                for (nri in copy.networkRegistrationInfoList) {
                    if (nri.transportType == 1) {
                        HookBridge.setObjectField(nri, "mCellIdentity", primaryIdentity)
                    }
                }
            }
        }
        return copy
    }

    private fun applyOperatorNames(identity: Any, operatorName: String) {
        if (operatorName.isBlank()) return
        runCatching { HookBridge.setObjectField(identity, "mAlphaLong", operatorName) }
        runCatching { HookBridge.setObjectField(identity, "mAlphaShort", operatorName) }
    }

    private fun refreshSignalLevel(ss: Any) {
        runCatching { HookBridge.callMethod(ss, "updateLevel", null, null) }
    }

    private fun cellDbm(baseDbm: Int, index: Int, stealth: Boolean): Int {
        return if (stealth) {
            RealismEngine.jitterRssi(baseDbm, salt = index * 29, minDbm = -135, maxDbm = -45)
        } else {
            baseDbm
        }
    }

    private fun cellTimestampNs(index: Int, stealth: Boolean): Long {
        val offset = if (stealth) index * 18_000_000L else 0L
        return SystemClock.elapsedRealtimeNanos() - offset
    }

    private fun buildLte(
        tower: CellTowerSnapshot,
        operatorName: String,
        index: Int,
        stealth: Boolean,
    ): CellInfoLte? {
        val info = newHiddenInstance(CellInfoLte::class.java) ?: return null
        val id = newHiddenInstance(CellIdentityLte::class.java)
        if (id != null) {
            runCatching { HookBridge.setObjectField(id, "mMccStr", tower.mcc) }
            runCatching { HookBridge.setObjectField(id, "mMncStr", tower.mnc) }
            runCatching { HookBridge.setIntField(id, "mCi", tower.cidOrNci.toInt()) }
            runCatching { HookBridge.setIntField(id, "mPci", tower.pciOrPsc) }
            runCatching { HookBridge.setIntField(id, "mTac", tower.lacOrTac) }
            runCatching { HookBridge.setIntField(id, "mEarfcn", tower.earfcnOrNrarfcn) }
            applyOperatorNames(id, operatorName)
            runCatching { HookBridge.callMethod(info, "setCellIdentity", id) }
        }
        val ss = newHiddenInstance(CellSignalStrengthLte::class.java)
        val dbm = cellDbm(tower.dbm, index, stealth)
        if (ss != null) {
            runCatching { HookBridge.setIntField(ss, "mRssi", dbm) }
            runCatching { HookBridge.setIntField(ss, "mRsrp", dbm) }
            refreshSignalLevel(ss)
            runCatching { HookBridge.callMethod(info, "setCellSignalStrength", ss) }
        }
        stampCellBase(info, tower, index, stealth)
        return info
    }

    private fun buildNr(
        tower: CellTowerSnapshot,
        operatorName: String,
        index: Int,
        stealth: Boolean,
    ): CellInfoNr? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val pci = tower.pciOrPsc.takeIf { it >= 0 } ?: CellInfo.UNAVAILABLE
        val tac = tower.lacOrTac.takeIf { it >= 0 } ?: CellInfo.UNAVAILABLE
        val nrArfcn = tower.earfcnOrNrarfcn.takeIf { it >= 0 } ?: CellInfo.UNAVAILABLE
        val nci = tower.cidOrNci.takeIf { it >= 0L } ?: CellInfo.UNAVAILABLE_LONG
        val mcc = tower.mcc.ifBlank { null }
        val mnc = tower.mnc.ifBlank { null }
        val alpha = operatorName.ifBlank { null }

        val id: CellIdentityNr? = runCatching {
            val ctor = CellIdentityNr::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                IntArray::class.java,
                String::class.java,
                String::class.java,
                Long::class.javaPrimitiveType,
                String::class.java,
                String::class.java,
                Collection::class.java,
            ).apply { isAccessible = true }
            ctor.newInstance(
                pci,
                tac,
                nrArfcn,
                intArrayOf(),
                mcc,
                mnc,
                nci,
                alpha,
                alpha,
                emptyList<String>(),
            )
        }.getOrNull() ?: newHiddenInstance(CellIdentityNr::class.java)?.also { fallbackId ->
            runCatching { HookBridge.setObjectField(fallbackId, "mMccStr", mcc) }
            runCatching { HookBridge.setObjectField(fallbackId, "mMncStr", mnc) }
            runCatching { HookBridge.setLongField(fallbackId, "mNci", nci) }
            runCatching { HookBridge.setIntField(fallbackId, "mPci", pci) }
            runCatching { HookBridge.setIntField(fallbackId, "mTac", tac) }
            runCatching { HookBridge.setIntField(fallbackId, "mNrArfcn", nrArfcn) }
            if (alpha != null) applyOperatorNames(fallbackId, alpha)
        }

        val rawDbm = tower.dbm.takeIf { it in -140..-44 } ?: -85
        val dbm = cellDbm(rawDbm, index, stealth)
        val ss: CellSignalStrengthNr? = runCatching {
            val ctor = CellSignalStrengthNr::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            ctor.newInstance(
                dbm,
                CellInfo.UNAVAILABLE,
                CellInfo.UNAVAILABLE,
                dbm,
                CellInfo.UNAVAILABLE,
                CellInfo.UNAVAILABLE,
            )
        }.getOrNull() ?: newHiddenInstance(CellSignalStrengthNr::class.java)?.also { fallbackSs ->
            runCatching { HookBridge.setIntField(fallbackSs, "mSsRsrp", dbm) }
            runCatching { HookBridge.setIntField(fallbackSs, "mCsiRsrp", dbm) }
            refreshSignalLevel(fallbackSs)
        }

        val connStatus = if (tower.registered) CellInfo.CONNECTION_PRIMARY_SERVING else CellInfo.CONNECTION_NONE
        val tsNs = cellTimestampNs(index, stealth)
        val info: CellInfoNr? = if (id != null && ss != null) {
            runCatching {
                val ctor = CellInfoNr::class.java.getDeclaredConstructor(
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    CellIdentityNr::class.java,
                    CellSignalStrengthNr::class.java,
                ).apply { isAccessible = true }
                ctor.newInstance(
                    connStatus,
                    tower.registered,
                    tsNs,
                    id,
                    ss,
                )
            }.getOrNull()
        } else {
            null
        }

        if (info != null) {
            return info
        }

        val fallbackInfo = newHiddenInstance(CellInfoNr::class.java) ?: return null
        if (id != null) {
            runCatching { HookBridge.callMethod(fallbackInfo, "setCellIdentity", id) }
        }
        if (ss != null) {
            runCatching { HookBridge.callMethod(fallbackInfo, "setCellSignalStrength", ss) }
        }
        stampCellBase(fallbackInfo, tower, index, stealth)
        return fallbackInfo
    }

    private fun buildGsm(
        tower: CellTowerSnapshot,
        operatorName: String,
        index: Int,
        stealth: Boolean,
    ): CellInfoGsm? {
        val info = newHiddenInstance(CellInfoGsm::class.java) ?: return null
        val id = newHiddenInstance(CellIdentityGsm::class.java)
        if (id != null) {
            runCatching { HookBridge.setObjectField(id, "mMccStr", tower.mcc) }
            runCatching { HookBridge.setObjectField(id, "mMncStr", tower.mnc) }
            runCatching { HookBridge.setIntField(id, "mLac", tower.lacOrTac) }
            runCatching { HookBridge.setIntField(id, "mCid", tower.cidOrNci.toInt()) }
            runCatching { HookBridge.setIntField(id, "mArfcn", tower.earfcnOrNrarfcn) }
            runCatching { HookBridge.setIntField(id, "mBsic", tower.pciOrPsc) }
            applyOperatorNames(id, operatorName)
            runCatching { HookBridge.callMethod(info, "setCellIdentity", id) }
        }
        val ss = newHiddenInstance(CellSignalStrengthGsm::class.java)
        val dbm = cellDbm(tower.dbm, index, stealth)
        if (ss != null) {
            runCatching { HookBridge.setIntField(ss, "mRssi", dbm) }
            refreshSignalLevel(ss)
            runCatching { HookBridge.callMethod(info, "setCellSignalStrength", ss) }
        }
        stampCellBase(info, tower, index, stealth)
        return info
    }

    private fun buildWcdma(
        tower: CellTowerSnapshot,
        operatorName: String,
        index: Int,
        stealth: Boolean,
    ): CellInfoWcdma? {
        val info = newHiddenInstance(CellInfoWcdma::class.java) ?: return null
        val id = newHiddenInstance(CellIdentityWcdma::class.java)
        if (id != null) {
            runCatching { HookBridge.setObjectField(id, "mMccStr", tower.mcc) }
            runCatching { HookBridge.setObjectField(id, "mMncStr", tower.mnc) }
            runCatching { HookBridge.setIntField(id, "mLac", tower.lacOrTac) }
            runCatching { HookBridge.setIntField(id, "mCid", tower.cidOrNci.toInt()) }
            runCatching { HookBridge.setIntField(id, "mPsc", tower.pciOrPsc) }
            runCatching { HookBridge.setIntField(id, "mUarfcn", tower.earfcnOrNrarfcn) }
            applyOperatorNames(id, operatorName)
            runCatching { HookBridge.callMethod(info, "setCellIdentity", id) }
        }
        val ss = newHiddenInstance(CellSignalStrengthWcdma::class.java)
        val dbm = cellDbm(tower.dbm, index, stealth)
        if (ss != null) {
            runCatching { HookBridge.setIntField(ss, "mRscp", dbm) }
            refreshSignalLevel(ss)
            runCatching { HookBridge.callMethod(info, "setCellSignalStrength", ss) }
        }
        stampCellBase(info, tower, index, stealth)
        return info
    }

    private fun stampCellBase(
        info: CellInfo,
        tower: CellTowerSnapshot,
        index: Int,
        stealth: Boolean,
    ) {
        runCatching { HookBridge.callMethod(info, "setRegistered", tower.registered) }
        runCatching { HookBridge.callMethod(info, "setTimeStamp", cellTimestampNs(index, stealth)) }
        runCatching {
            HookBridge.callMethod(
                info,
                "setCellConnectionStatus",
                if (tower.registered) CellInfo.CONNECTION_PRIMARY_SERVING else CellInfo.CONNECTION_NONE,
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> newHiddenInstance(clazz: Class<T>): T? {
        return runCatching {
            HiddenApiBypass.newInstance(clazz) as T
        }.getOrElse {
            runCatching {
                val ctor = clazz.getDeclaredConstructor().apply { isAccessible = true }
                ctor.newInstance()
            }.getOrNull()
        }
    }
}
