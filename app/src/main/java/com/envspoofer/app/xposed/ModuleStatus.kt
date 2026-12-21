package com.envspoofer.app.xposed

object ModuleStatus {
    @Volatile
    private var activeFlag: Boolean = false

    @Volatile
    private var backendNameValue: String = ""

    @JvmStatic
    fun isModuleActive(): Boolean = activeFlag

    @JvmStatic
    fun activeBackendName(): String = backendNameValue

    @JvmStatic
    fun markZygiskActive(backendName: String) {
        backendNameValue = backendName
        activeFlag = true
    }
}
