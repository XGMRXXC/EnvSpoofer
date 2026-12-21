package com.envspoofer.app.root

import android.content.Context
import com.envspoofer.app.data.ConfigRepository
import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class ZygiskModuleInfo(
    val moduleInstalled: Boolean = false,
    val moduleVersion: String = "",
    val moduleDisabled: Boolean = false,
    val pendingUpdate: Boolean = false,
    val killSwitchEnabled: Boolean = false,
    val zygiskNextVersion: String = "",
    val ksudAvailable: Boolean = false,
)

object RootShell {

    @Volatile
    private var cachedRoot: Boolean? = null

    fun exec(command: String, timeoutSeconds: Long = 8L): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command).start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellResult(-1, "", "Command timed out")
            }
            val stdout = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val stderr = process.errorStream.bufferedReader().use { it.readText() }.trim()
            ShellResult(process.exitValue(), stdout, stderr)
        } catch (t: Throwable) {
            ShellResult(-1, "", t.message ?: t.javaClass.simpleName)
        }
    }

    fun isRootAvailable(forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh) {
            cachedRoot?.let { return it }
        }
        val res = exec("id -u", timeoutSeconds = 4L)
        val ok = res.isSuccess && res.stdout.trim() == "0"
        cachedRoot = ok
        return ok
    }

    fun grantCapturePermissions(packageName: String): Boolean {
        val perms = listOf(
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.READ_PHONE_STATE",
        )
        val cmds = perms.joinToString("; ") { perm ->
            "pm grant $packageName $perm 2>/dev/null"
        }
        return exec(cmds).isSuccess
    }

    fun forceStopPackage(packageName: String): Boolean {
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9._]"), "")
        if (safePkg.isEmpty()) return false
        return exec("am force-stop $safePkg").isSuccess
    }

    fun setMockLocationApp(packageName: String, allow: Boolean): Boolean {
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9._]"), "")
        if (safePkg.isEmpty()) return false
        val mode = if (allow) "allow" else "default"
        return exec("appops set $safePkg android:mock_location $mode").isSuccess
    }

    fun syncWorldReadableState(context: Context, json: String): Boolean {
        return try {
            val tmpFile = File(context.cacheDir, "env_spoofer_state_stage.json")
            tmpFile.writeText(json, Charsets.UTF_8)
            val src = tmpFile.absolutePath
            val zygiskDir = "/data/misc/envspoofer"
            val zygiskDst = ConfigRepository.ZYGISK_STATE_PATH
            val zygiskTmp = "$zygiskDst.tmp"
            val legacyDst = ConfigRepository.ROOT_FALLBACK_PATH
            val cmd = buildString {
                append("mkdir -p '$zygiskDir' && chmod 755 '$zygiskDir' && ")
                append("chcon u:object_r:system_file:s0 '$zygiskDir' 2>/dev/null; ")
                append("cp '$src' '$zygiskTmp' && chmod 644 '$zygiskTmp' && ")
                append("chcon u:object_r:system_file:s0 '$zygiskTmp' 2>/dev/null; ")
                append("mv -f '$zygiskTmp' '$zygiskDst'; ")
                append("cp '$src' '$legacyDst' && chmod 644 '$legacyDst'")
            }
            val res = exec(cmd)
            res.isSuccess
        } catch (_: Throwable) {
            false
        }
    }

    fun ksudPath(): String? {
        val res = exec(
            "if [ -x /data/adb/ksu/bin/ksud ]; then echo /data/adb/ksu/bin/ksud; " +
                "elif [ -x /data/adb/ksud ]; then echo /data/adb/ksud; " +
                "else command -v ksud 2>/dev/null; fi",
            timeoutSeconds = 4L,
        )
        return res.stdout.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun readZygiskModuleInfo(): ZygiskModuleInfo {
        val script = """
            MOD=/data/adb/modules/envspoofer_zygisk
            ZN=/data/adb/modules/zygisksu
            [ -f "${'$'}MOD/module.prop" ] && echo "INSTALLED=1" || echo "INSTALLED=0"
            [ -f "${'$'}MOD/module.prop" ] && grep '^version=' "${'$'}MOD/module.prop" | head -n 1 | sed 's/^version=/MOD_VER=/'
            [ -f "${'$'}MOD/disable" ] && echo "MOD_DIS=1" || echo "MOD_DIS=0"
            [ -f "${'$'}MOD/update" ] && echo "MOD_UPD=1" || echo "MOD_UPD=0"
            [ -f /data/misc/envspoofer/disable_zygisk ] && echo "KILL_SW=1" || echo "KILL_SW=0"
            [ -f "${'$'}ZN/module.prop" ] && grep '^version=' "${'$'}ZN/module.prop" | head -n 1 | sed 's/^version=/ZN_VER=/'
            if [ -x /data/adb/ksu/bin/ksud ] || [ -x /data/adb/ksud ] || command -v ksud >/dev/null 2>&1; then echo "KSUD=1"; else echo "KSUD=0"; fi
        """.trimIndent()
        val res = exec(script, timeoutSeconds = 5L)
        if (!res.isSuccess) return ZygiskModuleInfo()
        val kv = HashMap<String, String>()
        res.stdout.lineSequence().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                kv[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return ZygiskModuleInfo(
            moduleInstalled = kv["INSTALLED"] == "1",
            moduleVersion = kv["MOD_VER"].orEmpty(),
            moduleDisabled = kv["MOD_DIS"] == "1",
            pendingUpdate = kv["MOD_UPD"] == "1",
            killSwitchEnabled = kv["KILL_SW"] == "1",
            zygiskNextVersion = kv["ZN_VER"].orEmpty(),
            ksudAvailable = kv["KSUD"] == "1",
        )
    }

    fun setZygiskKillSwitch(disabled: Boolean): Boolean {
        val cmd = if (disabled) {
            "mkdir -p /data/misc/envspoofer && chmod 755 /data/misc/envspoofer && " +
                "chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null; " +
                "touch /data/misc/envspoofer/disable_zygisk && chmod 644 /data/misc/envspoofer/disable_zygisk"
        } else {
            "rm -f /data/misc/envspoofer/disable_zygisk"
        }
        return exec(cmd, timeoutSeconds = 5L).isSuccess
    }

    fun triggerKsuSoftReboot(): ShellResult {
        val ksud = ksudPath() ?: return ShellResult(-1, "", "未找到 ksud（仅支持 KernelSU 环境）")
        return exec("'$ksud' soft-reboot", timeoutSeconds = 15L)
    }
}
