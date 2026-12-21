package com.envspoofer.app

import com.envspoofer.app.xposed.HookBackend
import com.envspoofer.app.xposed.HookBridge
import com.envspoofer.app.xposed.MethodCallContext
import com.envspoofer.app.xposed.ZygiskHookBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Method

class ZygiskBridgeTest {

    @Suppress("unused")
    class SampleTarget {
        fun add(a: Int, b: Int): Int = a + b
        fun isAllowed(flag: Boolean): Boolean = flag
        fun greet(name: String): String = "Hello $name"
        fun boom(): String {
            throw IllegalStateException("expected failure")
        }

        companion object {
            @JvmStatic
            fun staticMultiply(x: Int, y: Int): Int = x * y
        }
    }

    @Test
    fun hookBridge_delegatesToCustomBackend_withoutXposedClasses() {
        val hookedNames = mutableListOf<String>()
        val logged = mutableListOf<String>()
        val prev = HookBridge.backend
        try {
            HookBridge.backend = object : HookBackend {
                override val name: String = "TestBackend"
                override fun log(msg: String) {
                    logged += msg
                }

                override fun hookMethod(
                    method: Method,
                    before: ((MethodCallContext) -> Unit)?,
                    after: ((MethodCallContext) -> Unit)?,
                ): Boolean {
                    hookedNames += method.name
                    return true
                }
            }

            HookBridge.log("hello-backend")
            HookBridge.hookAllMethods(SampleTarget::class.java, "add", before = {})

            assertEquals(listOf("hello-backend"), logged)
            assertEquals(listOf("add"), hookedNames)
        } finally {
            HookBridge.backend = prev
        }
    }

    @Test
    fun lsplantHooker_nonStatic_modifiesArgs_overridesResult_andChainsCallbacks() {
        val target = SampleTarget()
        val addMethod = SampleTarget::class.java.getDeclaredMethod("add", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val hooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = addMethod.returnType,
        ).apply {
            backup = addMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = { ctx ->
                        val a = ctx.args[0] as Int
                        ctx.setArg(0, a + 10)
                    },
                    after = { ctx ->
                        ctx.result = (ctx.result as Int) * 2
                    },
                ),
            )
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = null,
                    after = { ctx ->
                        ctx.result = (ctx.result as Int) + 1
                    },
                ),
            )
        }

        // Original add(2, 3) -> before sets arg0=12 -> backup returns 15 -> after1 returns 30 -> after2 returns 31
        val out = hooker.callback(arrayOf(target, 2, 3))
        assertEquals(31, out)
    }

    @Test
    fun lsplantHooker_staticMethod_hasNoThisPlaceholder() {
        val mulMethod = SampleTarget::class.java.getDeclaredMethod(
            "staticMultiply",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        val hooker = ZygiskHookBridge.LsplantHooker(
            isStatic = true,
            returnType = mulMethod.returnType,
        ).apply {
            backup = mulMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = { ctx ->
                        assertNull(ctx.thisObject)
                        ctx.setArg(1, 5)
                    },
                    after = null,
                ),
            )
        }

        val out = hooker.callback(arrayOf(4, 2))
        assertEquals(20, out)
    }

    @Test
    fun lsplantHooker_returnEarly_coercesNullPrimitivesSafely() {
        val target = SampleTarget()
        val boolMethod = SampleTarget::class.java.getDeclaredMethod("isAllowed", Boolean::class.javaPrimitiveType)
        val boolHooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = boolMethod.returnType,
        ).apply {
            backup = boolMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = { ctx ->
                        ctx.result = null
                        ctx.returnEarly = true
                    },
                    after = null,
                ),
            )
        }
        assertEquals(false, boolHooker.callback(arrayOf(target, true)))

        assertEquals(0, ZygiskHookBridge.coerceReturn(null, Int::class.javaPrimitiveType!!))
        assertEquals(0L, ZygiskHookBridge.coerceReturn(null, Long::class.javaPrimitiveType!!))
        assertEquals(0f, ZygiskHookBridge.coerceReturn(null, Float::class.javaPrimitiveType!!))
        assertEquals(0.0, ZygiskHookBridge.coerceReturn(null, Double::class.javaPrimitiveType!!))
        assertNull(ZygiskHookBridge.coerceReturn(null, String::class.java))
        assertNull(ZygiskHookBridge.coerceReturn(null, Void.TYPE))
    }

    @Test
    fun lsplantHooker_unwrapsInvocationTargetException() {
        val target = SampleTarget()
        val boomMethod = SampleTarget::class.java.getDeclaredMethod("boom")
        val hooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = boomMethod.returnType,
        ).apply {
            backup = boomMethod
        }
        try {
            hooker.callback(arrayOf(target))
            fail("Expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("expected failure", e.message)
        }
        assertFalse(ZygiskHookBridge.isActive)
        assertTrue(ZygiskHookBridge.name.contains("LSPlant"))
    }

    @Test
    fun lsplantHooker_hotReload_delegatesFlatly_andClearsToPassthrough() {
        val target = SampleTarget()
        val addMethod = SampleTarget::class.java.getDeclaredMethod(
            "add",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        val callbackMethod = ZygiskHookBridge.LsplantHooker::class.java.getDeclaredMethod(
            "callback",
            Array<Any?>::class.java,
        )

        val rootHooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = addMethod.returnType,
        ).apply {
            backup = addMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = null,
                    after = { ctx -> ctx.result = (ctx.result as Int) + 100 },
                ),
            )
        }
        assertEquals(105, rootHooker.callback(arrayOf(target, 2, 3)))

        // Hot-reload step 1: clear root hooker -> transparent passthrough to original method
        rootHooker.clearForHotReload()
        assertEquals(5, rootHooker.callback(arrayOf(target, 2, 3)))

        // Hot-reload step 2: attach v2 delegate with new callback logic
        val v2Hooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = addMethod.returnType,
        ).apply {
            backup = addMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = null,
                    after = { ctx -> ctx.result = (ctx.result as Int) + 200 },
                ),
            )
        }
        rootHooker.setDelegate(v2Hooker, callbackMethod)
        assertEquals(205, rootHooker.callback(arrayOf(target, 2, 3)))

        // Hot-reload step 3: replace with v3 directly on root (flat depth)
        val v3Hooker = ZygiskHookBridge.LsplantHooker(
            isStatic = false,
            returnType = addMethod.returnType,
        ).apply {
            backup = addMethod
            callbacks.add(
                ZygiskHookBridge.HookCallbackPair(
                    before = null,
                    after = { ctx -> ctx.result = (ctx.result as Int) + 300 },
                ),
            )
        }
        rootHooker.setDelegate(v3Hooker, callbackMethod)
        assertEquals(305, rootHooker.callback(arrayOf(target, 2, 3)))
    }
}
