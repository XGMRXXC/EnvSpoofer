package com.envspoofer.app.xposed

import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

object ZygiskHookBridge : HookBackend {

    private const val TAG = "EnvSpooferZygisk"

    data class HookCallbackPair(
        val before: ((MethodCallContext) -> Unit)?,
        val after: ((MethodCallContext) -> Unit)?,
    )

    class LsplantHooker(
        private val isStatic: Boolean,
        private val returnType: Class<*>,
        val callbacks: CopyOnWriteArrayList<HookCallbackPair> = CopyOnWriteArrayList(),
    ) {
        @Volatile
        var backup: Method? = null
            set(value) {
                value?.let { runCatching { it.isAccessible = true } }
                field = value
            }

        @Volatile
        var delegateHooker: Any? = null

        @Volatile
        var delegateCallback: Method? = null

        @Suppress("unused")
        fun setDelegate(nextHooker: Any?, nextCallback: Method?) {
            nextCallback?.let { runCatching { it.isAccessible = true } }
            delegateCallback = nextCallback
            delegateHooker = nextHooker
        }

        @Suppress("unused")
        fun clearForHotReload() {
            delegateHooker = null
            delegateCallback = null
            callbacks.clear()
        }

        @Suppress("unused")
        fun callback(rawArgs: Array<Any?>?): Any? {
            val delObj = delegateHooker
            val delMid = delegateCallback
            if (delObj != null && delMid != null) {
                return try {
                    delMid.invoke(delObj, rawArgs as Any?)
                } catch (ite: InvocationTargetException) {
                    throw (ite.targetException ?: ite)
                }
            }
            val thisObj = if (isStatic) null else rawArgs?.firstOrNull()
            val methodArgs = when {
                isStatic -> rawArgs ?: emptyArray()
                rawArgs != null && rawArgs.size > 1 -> rawArgs.copyOfRange(1, rawArgs.size)
                else -> emptyArray()
            }
            val ctx = MethodCallContext(thisObj, methodArgs)
            for (cb in callbacks) {
                cb.before?.invoke(ctx)
                ctx.throwable?.let { throw it }
                if (ctx.returnEarly) {
                    return coerceReturn(ctx.result, returnType)
                }
            }
            val original = backup
                ?: return coerceReturn(null, returnType)
            val out = try {
                if (isStatic) {
                    original.invoke(null, *ctx.args)
                } else {
                    original.invoke(thisObj, *ctx.args)
                }
            } catch (ite: InvocationTargetException) {
                throw (ite.targetException ?: ite)
            }
            ctx.result = out
            for (cb in callbacks) {
                cb.after?.invoke(ctx)
                ctx.throwable?.let { throw it }
            }
            return coerceReturn(ctx.result, returnType)
        }
    }

    private val callbackMethod: Method = LsplantHooker::class.java.getDeclaredMethod(
        "callback",
        Array<Any?>::class.java,
    ).apply { isAccessible = true }

    private val hookers = ConcurrentHashMap<Method, LsplantHooker>()

    @Volatile
    var isActive: Boolean = false
        private set

    override val name: String = "Zygisk-LSPlant"

    @JvmStatic
    external fun nativeHookMethod(target: Method, hooker: Any, callback: Method): Method?

    @JvmStatic
    external fun nativeDeoptimize(target: Method): Boolean

    @JvmStatic
    external fun nativeIsLsplantReady(): Boolean

    @JvmStatic
    fun activate() {
        isActive = true
        HookBridge.backend = this
    }

    override fun log(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    override fun hookMethod(
        method: Method,
        before: ((MethodCallContext) -> Unit)?,
        after: ((MethodCallContext) -> Unit)?,
    ): Boolean {
        if (Modifier.isAbstract(method.modifiers)) return false
        val pair = HookCallbackPair(before, after)
        val existing = hookers[method]
        if (existing != null) {
            existing.callbacks.add(pair)
            return true
        }
        val isStatic = Modifier.isStatic(method.modifiers)
        val hooker = LsplantHooker(isStatic = isStatic, returnType = method.returnType)
        hooker.callbacks.add(pair)
        val prev = hookers.putIfAbsent(method, hooker)
        if (prev != null) {
            prev.callbacks.add(pair)
            return true
        }
        val backup = runCatching {
            nativeHookMethod(method, hooker, callbackMethod)
        }.onFailure { err ->
            log("LSPlant hook threw for ${method.declaringClass.name}.${method.name}: ${err.message}")
        }.getOrNull()
        if (backup == null) {
            hookers.remove(method, hooker)
            log("LSPlant hook returned null for ${method.declaringClass.name}.${method.name}")
            return false
        }
        backup.isAccessible = true
        hooker.backup = backup
        return true
    }

    internal fun coerceReturn(value: Any?, returnType: Class<*>): Any? {
        if (value != null) return value
        if (!returnType.isPrimitive || returnType == Void.TYPE) return null
        return when (returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Character.TYPE -> '\u0000'
            else -> null
        }
    }
}
