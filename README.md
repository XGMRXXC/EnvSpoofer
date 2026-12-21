# EnvSpoofer

Zygisk Next + LSPlant system-framework environment spoofer for Android 12–17 (`arm64-v8a`), with KernelSU Hot-Load and zero-reboot live DEX Hot-Reload.

## Architecture

- **`:app`**: Jetpack Compose Manager UI (Miuix OS4 + Glasmio themes), profile/route/preset editor, anti-detection settings (`FuckMI`, strong GPS signal, trajectory quality optimization, strict isolation, synthetic Wi-Fi APs, package hiding), and Kotlin hook implementation.
- **`:zygisk`**: Native Zygisk Next module (`libenvspoofer_zygisk.so`) embedding LSPlant ART hooker, ARM64 chained/PIC trampoline compatibility, embedded `SensorService` GOT + hardware step counter/detector hook (`sensor_hook.cpp`), and zero-reboot live DEX Hot-Reload watcher.
- **Zero-injection into target apps**: Only attaches to `system_server`, `com.android.phone`, `com.android.bluetooth`, and lightweight JNI status marking in `com.envspoofer.app`; all other apps unload immediately via `DLCLOSE_MODULE_LIBRARY`.

## Build

```bash
git clone --recursive <repo-url>
cd EnvSpoofer

# Build Manager Release APK
./gradlew :app:assembleRelease

# Build Zygisk Next + KernelSU Hot-Load Module ZIP
./gradlew :zygisk:packageZygiskModule

# Run unit tests
./gradlew :app:testDebugUnitTest
```

Outputs:
- Manager APK: `app/build/outputs/apk/release/app-release.apk`
- Zygisk Module ZIP: `zygisk/build/outputs/EnvSpoofer-Zygisk-v1.0.4.zip`

## Install & Hot-Reload

1. Install `app-release.apk`.
2. Flash `EnvSpoofer-Zygisk-v1.0.4.zip` in KernelSU Manager (supports KernelSU Hot-Load) and run one soft-reboot (`ksud soft-reboot`) on first install or native `.so` updates.
3. Subsequent Kotlin/DEX hook updates apply automatically in ~1.5s on hot-install without rebooting.
