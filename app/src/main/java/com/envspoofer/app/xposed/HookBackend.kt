package com.envspoofer.app.xposed

import java.lang.reflect.Method

interface HookBackend {
    val name: String
    fun log(msg: String)
    fun hookMethod(
        method: Method,
        before: ((MethodCallContext) -> Unit)? = null,
        after: ((MethodCallContext) -> Unit)? = null,
    ): Boolean
}
