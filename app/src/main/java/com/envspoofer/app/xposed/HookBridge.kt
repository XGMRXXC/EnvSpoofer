package com.envspoofer.app.xposed

import android.util.Log
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

class MethodCallContext(
    val thisObject: Any?,
    val args: Array<Any?>,
    var result: Any? = null,
    var returnEarly: Boolean = false,
    var throwable: Throwable? = null,
) {
    var argsModified: Boolean = false
        private set

    fun setArg(index: Int, value: Any?) {
        if (index in args.indices) {
            args[index] = value
            argsModified = true
        }
    }
}

object HookBridge {
    private const val TAG = "EnvSpooferHook"

    @Volatile
    var backend: HookBackend? = null

    fun log(msg: String) {
        val activeBackend = backend
        if (activeBackend != null) {
            runCatching { activeBackend.log(msg) }
        } else {
            runCatching { Log.i(TAG, msg) }
        }
    }

    fun findClassIfExists(name: String, classLoader: ClassLoader?): Class<*>? {
        return try {
            Class.forName(name, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun hookAllMethods(
        clazz: Class<*>,
        methodName: String,
        before: ((MethodCallContext) -> Unit)? = null,
        after: ((MethodCallContext) -> Unit)? = null,
    ) {
        val activeBackend = backend ?: return
        val methods = runCatching {
            clazz.declaredMethods.filter {
                it.name == methodName && !Modifier.isAbstract(it.modifiers)
            }
        }.getOrDefault(emptyList())
        for (method in methods) {
            runCatching {
                activeBackend.hookMethod(method, before, after)
            }.onFailure { err ->
                log("Failed hook ${clazz.name}.$methodName (${activeBackend.name}): ${err.message}")
            }
        }
    }

    private fun findField(clazz: Class<*>, name: String): Field? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            try {
                return cur.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    fun getObjectField(target: Any, name: String): Any? {
        val f = findField(target.javaClass, name) ?: return null
        return f.get(target)
    }

    fun setObjectField(target: Any, name: String, value: Any?) {
        findField(target.javaClass, name)?.set(target, value)
    }

    fun setIntField(target: Any, name: String, value: Int) {
        findField(target.javaClass, name)?.setInt(target, value)
    }

    fun setLongField(target: Any, name: String, value: Long) {
        findField(target.javaClass, name)?.setLong(target, value)
    }

    fun callMethod(target: Any, methodName: String, vararg args: Any?): Any? {
        val m = findCompatibleMethod(target.javaClass, methodName, args) ?: return null
        return m.invoke(target, *args)
    }

    fun callStaticMethod(clazz: Class<*>, methodName: String, vararg args: Any?): Any? {
        val m = findCompatibleMethod(clazz, methodName, args) ?: return null
        return m.invoke(null, *args)
    }

    private fun findCompatibleMethod(clazz: Class<*>, name: String, args: Array<out Any?>): Method? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            val candidates = cur.declaredMethods.filter { it.name == name && it.parameterCount == args.size }
            for (m in candidates) {
                if (parametersMatch(m.parameterTypes, args)) {
                    m.isAccessible = true
                    return m
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun parametersMatch(paramTypes: Array<Class<*>>, args: Array<out Any?>): Boolean {
        for (i in paramTypes.indices) {
            val p = paramTypes[i]
            val a = args[i]
            if (a == null) {
                if (p.isPrimitive) return false
                continue
            }
            val boxed = when (p) {
                java.lang.Boolean.TYPE -> java.lang.Boolean::class.java
                java.lang.Integer.TYPE -> java.lang.Integer::class.java
                java.lang.Long.TYPE -> java.lang.Long::class.java
                java.lang.Float.TYPE -> java.lang.Float::class.java
                java.lang.Double.TYPE -> java.lang.Double::class.java
                java.lang.Byte.TYPE -> java.lang.Byte::class.java
                java.lang.Short.TYPE -> java.lang.Short::class.java
                java.lang.Character.TYPE -> java.lang.Character::class.java
                else -> p
            }
            if (!boxed.isInstance(a)) return false
        }
        return true
    }
}
