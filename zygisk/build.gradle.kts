import org.gradle.api.tasks.bundling.Zip
import java.io.File
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
}

val hookPayloadLibs: Configuration by configurations.creating

android {
    namespace = "com.envspoofer.zygisk"
    compileSdk = 37
    compileSdkMinor = 2
    ndkVersion = "30.0.16248370"
    val envNdk = System.getenv("ANDROID_NDK_HOME")?.let(::File)?.takeIf { it.isDirectory }
        ?: System.getenv("LOCALAPPDATA")
            ?.let { File(it, "Android/Sdk/ndk/30.0.16248370") }
            ?.takeIf { it.isDirectory }
    if (envNdk != null) {
        ndkPath = envNdk.absolutePath
    }

    defaultConfig {
        minSdk = 31
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=none",
                    "-DLSPLANT_STANDALONE=ON",
                    "-DLSPLANT_BUILD_SHARED=OFF",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                )
                cppFlags += listOf(
                    "-std=c++23",
                    "-fno-exceptions",
                    "-fno-rtti",
                    "-Wno-gnu-string-literal-operator-template",
                )
            }
        }
    }

    buildFeatures {
        prefab = true
        buildConfig = false
        androidResources = false
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation("org.lsposed.libcxx:libcxx:30.0.16248370")
    implementation("io.github.vvb2060.ndk:dobby:1.2")

    hookPayloadLibs(libs.gson)
    hookPayloadLibs(libs.hiddenapibypass)
    hookPayloadLibs("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
}

val moduleVersion = "v1.0.4"
val moduleVersionCode = 5

val buildHookDex = tasks.register("buildHookDex") {
    dependsOn(":app:bundleReleaseClassesToRuntimeJar")
    val appClassesJar = project(":app").layout.buildDirectory.file(
        "intermediates/runtime_app_classes_jar/release/bundleReleaseClassesToRuntimeJar/classes.jar",
    )
    val stagingDir = layout.buildDirectory.dir("intermediates/zygisk_dex_stage")
    val dexOutDir = layout.buildDirectory.dir("intermediates/zygisk_dex_out")
    inputs.file(appClassesJar)
    inputs.files(hookPayloadLibs)
    outputs.dir(dexOutDir)

    doLast {
        val stage = stagingDir.get().asFile
        val outDir = dexOutDir.get().asFile
        stage.deleteRecursively()
        outDir.deleteRecursively()
        stage.mkdirs()
        outDir.mkdirs()

        val filteredJar = File(stage, "hook-classes.jar")
        val srcJar = appClassesJar.get().asFile
        require(srcJar.isFile) { "Missing app runtime classes jar: ${srcJar.absolutePath}" }

        var keptCount = 0
        ZipFile(srcJar).use { zin ->
            ZipOutputStream(filteredJar.outputStream()).use { zout ->
                val entries = zin.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory || !e.name.endsWith(".class")) continue
                    val n = e.name
                    val keep = n.startsWith("com/envspoofer/app/xposed/") ||
                        n.startsWith("com/envspoofer/app/model/") ||
                        n.startsWith("com/envspoofer/app/map/CoordTransform") ||
                        n.startsWith("com/envspoofer/app/map/ViewportTransform") ||
                        n.startsWith("com/envspoofer/app/map/CommittedViewport") ||
                        n.startsWith("com/envspoofer/app/root/RootSensorDaemon") ||
                        n.startsWith("com/envspoofer/app/root/SensorTargetPlan")
                    if (!keep) continue
                    zout.putNextEntry(ZipEntry(n))
                    zin.getInputStream(e).use { it.copyTo(zout) }
                    zout.closeEntry()
                    keptCount++
                }
            }
        }
        require(keptCount > 0) { "No hook classes matched filter from ${srcJar.absolutePath}" }

        val d8Inputs = mutableListOf(filteredJar.absolutePath)
        var extractedIdx = 0
        for (dep in hookPayloadLibs.resolve()) {
            when {
                dep.name.endsWith(".jar") -> d8Inputs += dep.absolutePath
                dep.name.endsWith(".aar") -> {
                    ZipFile(dep).use { az ->
                        val classesEntry = az.getEntry("classes.jar")
                        if (classesEntry != null) {
                            val extracted = File(stage, "dep_${extractedIdx++}_${dep.nameWithoutExtension}.jar")
                            az.getInputStream(classesEntry).use { input ->
                                extracted.outputStream().use { input.copyTo(it) }
                            }
                            d8Inputs += extracted.absolutePath
                        }
                    }
                }
            }
        }

        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.isFile) f.inputStream().use { load(it) }
        }
        val sdkDirPath = localProps.getProperty("sdk.dir")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: System.getenv("ANDROID_HOME")
            ?: error("Could not resolve Android SDK directory")
        val sdkDir = File(sdkDirPath)
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val d8Name = if (isWin) "d8.bat" else "d8"
        val buildToolsCandidates: List<File> = listOf("37.0.0", "36.0.0", "35.0.0")
            .map { File(sdkDir, "build-tools/$it/$d8Name") }
        val d8Exe: File = buildToolsCandidates.firstOrNull { it.isFile }
            ?: error("Could not find $d8Name under ${sdkDir.absolutePath}/build-tools")

        val androidJarCandidates: List<File> = listOf("android-37.2", "android-37.0", "android-36")
            .map { File(sdkDir, "platforms/$it/android.jar") }
        val androidJar: File = androidJarCandidates.firstOrNull { it.isFile }
            ?: error("Could not find android.jar under ${sdkDir.absolutePath}/platforms")

        val cmd = mutableListOf<String>()
        if (isWin) {
            cmd += listOf("cmd", "/c", d8Exe.absolutePath)
        } else {
            cmd += d8Exe.absolutePath
        }
        cmd += listOf(
            "--release",
            "--min-api", "31",
            "--lib", androidJar.absolutePath,
            "--output", outDir.absolutePath,
        )
        cmd += d8Inputs

        val proc = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            error("d8 failed (exit=$exitCode):\n$output")
        }
        val dexFile = File(outDir, "classes.dex")
        require(dexFile.isFile) { "d8 did not produce classes.dex in ${outDir.absolutePath}" }
        logger.lifecycle("Built Zygisk hook payload classes.dex (${dexFile.length() / 1024} KB, $keptCount app classes)")
    }
}

val prepareModuleFiles = tasks.register("prepareZygiskModuleFiles") {
    val outDir = layout.buildDirectory.dir("intermediates/zygisk_module_files")
    outputs.dir(outDir)
    doLast {
        val dir = outDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()

        fun writeLf(name: String, text: String) {
            File(dir, name).writeText(text.replace("\r\n", "\n"), Charsets.UTF_8)
        }

        writeLf(
            "module.prop",
            """
            id=envspoofer_zygisk
            name=EnvSpoofer Zygisk (LSPlant)
            version=$moduleVersion
            versionCode=$moduleVersionCode
            author=EnvSpoofer
            description=Zygisk Next + LSPlant system-framework environment spoofer with KernelSU Hot-Load support.
            """.trimIndent() + "\n",
        )

        writeLf(
            "customize.sh",
            """
            #!/system/bin/sh
            SKIPUNZIP=0
            if [ "${'$'}ARCH" != "arm64" ]; then
              abort "! EnvSpoofer Zygisk only supports arm64-v8a devices."
            fi
            ui_print "- Installing EnvSpoofer Zygisk (LSPlant) $moduleVersion"
            mkdir -p /data/misc/envspoofer
            chmod 755 /data/misc/envspoofer
            chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null || true
            if [ -f /data/local/tmp/env_spoofer_state.json ] && [ ! -f /data/misc/envspoofer/state.json ]; then
              cp /data/local/tmp/env_spoofer_state.json /data/misc/envspoofer/state.json
              chmod 644 /data/misc/envspoofer/state.json
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/state.json 2>/dev/null || true
            fi
            if [ "${'$'}KSU_HAS_HOT_INSTALL" = "true" ]; then
              ui_print "- KernelSU Hot-Load detected: requesting hot install"
              MODULE_HOT_INSTALL_REQUEST=true
              MODULE_HOT_RUN_SCRIPT="hotinstall.sh"
            fi
            """.trimIndent() + "\n",
        )

        writeLf(
            "hotinstall.sh",
            """
            #!/system/bin/sh
            MODDIR="${'$'}{0%/*}"
            ui_print() { echo "${'$'}1"; }
            mkdir -p /data/misc/envspoofer
            chmod 755 /data/misc/envspoofer
            chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null || true
            if [ -f /data/local/tmp/env_spoofer_state.json ] && [ ! -f /data/misc/envspoofer/state.json ]; then
              cp /data/local/tmp/env_spoofer_state.json /data/misc/envspoofer/state.json
            fi
            if [ -f /data/misc/envspoofer/state.json ]; then
              chmod 644 /data/misc/envspoofer/state.json
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/state.json 2>/dev/null || true
            fi
            if [ -f "${'$'}MODDIR/classes.dex" ]; then
              cp "${'$'}MODDIR/classes.dex" /data/misc/envspoofer/classes.dex.tmp
              chmod 644 /data/misc/envspoofer/classes.dex.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/classes.dex.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/classes.dex.tmp /data/misc/envspoofer/classes.dex
              TOKEN="${'$'}(date +%s)-${'$'}${'$'}"
              printf '%s\n' "${'$'}TOKEN" > /data/misc/envspoofer/dex_reload_token.tmp
              chmod 644 /data/misc/envspoofer/dex_reload_token.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/dex_reload_token.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/dex_reload_token.tmp /data/misc/envspoofer/dex_reload_token
              ui_print "- Triggered live DEX Hot-Reload (token=${'$'}TOKEN)"
            fi
            KSUD=""
            if [ -x /data/adb/ksu/bin/ksud ]; then
              KSUD=/data/adb/ksu/bin/ksud
            elif [ -x /data/adb/ksud ]; then
              KSUD=/data/adb/ksud
            fi
            if [ -n "${'$'}KSUD" ] && [ -f "${'$'}MODDIR/sepolicy.rule" ]; then
              "${'$'}KSUD" sepolicy patch --file "${'$'}MODDIR/sepolicy.rule" >/dev/null 2>&1 || true
            fi
            ui_print "- EnvSpoofer Zygisk hot-loaded into ${'$'}MODDIR"
            ui_print "- Kotlin hook updates apply live in ~1.5s without reboot (soft-reboot only needed if native .so changed)."
            """.trimIndent() + "\n",
        )

        writeLf(
            "emulated-soft-reboot.sh",
            """
            #!/system/bin/sh
            MODDIR="${'$'}{0%/*}"
            mkdir -p /data/misc/envspoofer
            chmod 755 /data/misc/envspoofer
            chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null || true
            if [ -f /data/misc/envspoofer/state.json ]; then
              chmod 644 /data/misc/envspoofer/state.json
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/state.json 2>/dev/null || true
            fi
            if [ -f "${'$'}MODDIR/classes.dex" ]; then
              cp "${'$'}MODDIR/classes.dex" /data/misc/envspoofer/classes.dex.tmp
              chmod 644 /data/misc/envspoofer/classes.dex.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/classes.dex.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/classes.dex.tmp /data/misc/envspoofer/classes.dex
            fi
            """.trimIndent() + "\n",
        )

        writeLf(
            "action.sh",
            """
            #!/system/bin/sh
            MODDIR="${'$'}{0%/*}"
            mkdir -p /data/misc/envspoofer
            chmod 755 /data/misc/envspoofer
            chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null || true
            if [ -f /data/misc/envspoofer/state.json ]; then
              chmod 644 /data/misc/envspoofer/state.json
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/state.json 2>/dev/null || true
            fi
            if [ -f "${'$'}MODDIR/classes.dex" ]; then
              cp "${'$'}MODDIR/classes.dex" /data/misc/envspoofer/classes.dex.tmp
              chmod 644 /data/misc/envspoofer/classes.dex.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/classes.dex.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/classes.dex.tmp /data/misc/envspoofer/classes.dex
              TOKEN="${'$'}(date +%s)-action-${'$'}${'$'}"
              printf '%s\n' "${'$'}TOKEN" > /data/misc/envspoofer/dex_reload_token.tmp
              chmod 644 /data/misc/envspoofer/dex_reload_token.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/dex_reload_token.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/dex_reload_token.tmp /data/misc/envspoofer/dex_reload_token
              echo "- Triggered live DEX Hot-Reload (token=${'$'}TOKEN)"
            fi
            echo "- Launching EnvSpoofer Manager"
            am start -n com.envspoofer.app/.MainActivity --user 0 >/dev/null 2>&1 || true
            """.trimIndent() + "\n",
        )

        writeLf(
            "post-fs-data.sh",
            """
            #!/system/bin/sh
            MODDIR="${'$'}{0%/*}"
            mkdir -p /data/misc/envspoofer
            chmod 755 /data/misc/envspoofer
            chcon u:object_r:system_file:s0 /data/misc/envspoofer 2>/dev/null || true
            if [ -f /data/misc/envspoofer/state.json ]; then
              chmod 644 /data/misc/envspoofer/state.json
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/state.json 2>/dev/null || true
            fi
            if [ -f "${'$'}MODDIR/classes.dex" ]; then
              cp "${'$'}MODDIR/classes.dex" /data/misc/envspoofer/classes.dex.tmp
              chmod 644 /data/misc/envspoofer/classes.dex.tmp
              chcon u:object_r:system_file:s0 /data/misc/envspoofer/classes.dex.tmp 2>/dev/null || true
              mv -f /data/misc/envspoofer/classes.dex.tmp /data/misc/envspoofer/classes.dex
            fi
            """.trimIndent() + "\n",
        )

        writeLf(
            "uninstall.sh",
            """
            #!/system/bin/sh
            rm -rf /data/misc/envspoofer
            """.trimIndent() + "\n",
        )

        writeLf(
            "sepolicy.rule",
            """
            allow system_server shell_data_file file { read open getattr }
            allow radio shell_data_file file { read open getattr }
            allow bluetooth shell_data_file file { read open getattr }
            """.trimIndent() + "\n",
        )
    }
}

tasks.register<Zip>("packageZygiskModule") {
    dependsOn("stripReleaseDebugSymbols", buildHookDex, prepareModuleFiles)
    archiveFileName.set("EnvSpoofer-Zygisk-$moduleVersion.zip")
    destinationDirectory.set(layout.buildDirectory.dir("outputs"))

    from(prepareModuleFiles) {
        exclude("*.sh")
    }
    from(prepareModuleFiles) {
        include("*.sh")
        filePermissions {
            unix("0755")
        }
    }
    from(buildHookDex) {
        include("classes.dex")
    }
    from(layout.buildDirectory.dir("intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib/arm64-v8a")) {
        include("libenvspoofer_zygisk.so")
        rename("libenvspoofer_zygisk.so", "arm64-v8a.so")
        into("zygisk")
    }
}
