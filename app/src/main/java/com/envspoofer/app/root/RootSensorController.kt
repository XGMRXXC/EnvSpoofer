package com.envspoofer.app.root

import android.content.Context
import com.envspoofer.app.data.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

object RootSensorController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _statusText = MutableStateFlow("IDLE")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext

        scope.launch {
            ConfigRepository.state.collectLatest { state ->
                val ctx = appContext ?: return@collectLatest
                val shouldRun = RootSensorDaemon.shouldInjectFromState(state)
                if (RootShell.isRootAvailable()) {
                    RootShell.syncWorldReadableState(ctx, ConfigRepository.exportRawStateJson())
                }
                _statusText.value = if (shouldRun) "SYSTEM_HOOK_READY" else "IDLE"
            }
        }
    }
}
