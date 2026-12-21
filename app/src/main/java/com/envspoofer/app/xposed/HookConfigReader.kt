package com.envspoofer.app.xposed

import android.os.SystemClock
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.EffectiveSpoofConfig
import com.envspoofer.app.model.EnvJson
import com.envspoofer.app.model.SpoofConfigState
import java.io.File

object HookConfigReader {
    private const val MODULE_PACKAGE = "com.envspoofer.app"
    private const val CACHE_TTL_MS = 1000L
    const val ZYGISK_STATE_PATH = "/data/misc/envspoofer/state.json"

    @Volatile
    private var cachedState: SpoofConfigState? = null

    @Volatile
    private var lastLoadAt: Long = 0L

    @Volatile
    private var lastFileMtime: Long = -1L

    @Volatile
    private var lastFileLength: Long = -1L

    private fun readFileIfChanged(path: String): Pair<Boolean, String?> {
        val f = File(path)
        if (!f.canRead()) return false to null
        val mtime = f.lastModified()
        val len = f.length()
        if (cachedState != null && mtime > 0L && mtime == lastFileMtime && len == lastFileLength) {
            return true to null
        }
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
        if (!text.isNullOrBlank()) {
            lastFileMtime = mtime
            lastFileLength = len
            return true to text
        }
        return false to null
    }

    fun getState(): SpoofConfigState? {
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
        val existing = cachedState
        if (existing != null && now - lastLoadAt < CACHE_TTL_MS) {
            return existing
        }

        val raw = run {
            val (zygiskReadable, zygiskRaw) = readFileIfChanged(ZYGISK_STATE_PATH)
            if (zygiskReadable) {
                if (zygiskRaw == null) {
                    lastLoadAt = now
                    return existing
                }
                zygiskRaw
            } else {
                val (fallbackReadable, fallbackRaw) = readFileIfChanged(ConfigRepository.ROOT_FALLBACK_PATH)
                if (fallbackReadable && fallbackRaw == null) {
                    lastLoadAt = now
                    return existing
                }
                fallbackRaw
            }
        }

        val parsed = if (!raw.isNullOrBlank()) {
            runCatching { EnvJson.gson.fromJson(raw, SpoofConfigState::class.java) }.getOrNull()
        } else {
            null
        }

        if (parsed != null) {
            cachedState = parsed
        }
        lastLoadAt = now
        return parsed ?: existing
    }

    fun getEffectiveConfigForApp(packageName: String): EffectiveSpoofConfig? {
        if (packageName == MODULE_PACKAGE) return null
        val state = getState() ?: return null
        if (!state.singleAppMode) return null
        return state.resolveForPackage(packageName)
    }

    fun getEffectiveConfigForSystem(callingPackage: String): EffectiveSpoofConfig? {
        if (callingPackage == MODULE_PACKAGE) return null
        val state = getState() ?: return null
        return state.resolveForSystemCaller(callingPackage)
    }
}
