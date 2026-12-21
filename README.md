# EnvSpoofer

<p align="center">
  <b>基于 Zygisk Next + LSPlant 的 Android 系统框架级环境伪装与运动模拟工具</b><br/>
  <b>Zygisk Next + LSPlant System-Framework Environment Spoofer &amp; Motion Simulator for Android</b>
</p>

<p align="center">
  <a href="#简体中文"><b>简体中文</b></a> &nbsp;|&nbsp; <a href="#english"><b>English</b></a>
</p>

---

<a id="简体中文"></a>
# 简体中文

**EnvSpoofer** 是一套面向 **Android 12 – 17（`arm64-v8a`）**、基于 **Zygisk Next + LSPlant（ART Hook）+ 内嵌 C++ SensorService GOT Hook** 的纯系统框架级环境模拟方案。  
它彻底脱离 LSPosed / Xposed 依赖，所有定位、GNSS/NMEA、Wi-Fi、基站、蓝牙与传感器伪装均在系统服务进程完成，**对目标业务 App 进程做到零注入、零类加载器痕迹、零 `/proc/self/maps` 暴露**；同时支持 **KernelSU Hot-Load（热刷入）** 与 **免软重启实时 DEX 热重载（Live DEX Hot-Reload）**。

## 目录
- [核心架构与隐蔽原理](#核心架构与隐蔽原理)
- [功能特性详解](#功能特性详解)
  - [1. 定位与路线模拟](#1-定位与路线模拟)
  - [2. GNSS / NMEA 与百度 SDK 深度适配](#2-gnss--nmea-与百度-sdk-深度适配)
  - [3. Wi-Fi / 基站 / 蓝牙环境模拟](#3-wi-fi--基站--蓝牙环境模拟)
  - [4. 原生传感器与真实运动 / 硬件计步器模拟](#4-原生传感器与真实运动--硬件计步器模拟)
  - [5. 反检测与隐蔽增强（Anti-Detection）](#5-反检测与隐蔽增强anti-detection)
  - [6. KernelSU Hot-Load 与免重启 DEX 热重载](#6-kernelsu-hot-load-与免重启-dex-热重载)
  - [7. 管理端 UI 与配置管理](#7-管理端-ui-与配置管理)
- [环境要求](#环境要求)
- [安装与使用](#安装与使用)
- [源码编译](#源码编译)
- [目录结构](#目录结构)

---

## 核心架构与隐蔽原理

```mermaid
flowchart LR
    UI["EnvSpoofer 管理端<br/>(com.envspoofer.app)"] -->|"原子同步 state.json"| CFG["/data/misc/envspoofer/state.json"]
    KSU["KernelSU Hot-Load<br/>(hotinstall.sh / action.sh)"] -->|"原子镜像 classes.dex + token"| DEX["/data/misc/envspoofer/classes.dex"]

    subgraph SYS["仅注入以下 3 个系统进程（其他 App 立即 dlclose 卸载）"]
        SS["system_server<br/>Location / GNSS / NMEA / Wi-Fi / Connectivity<br/>AppsFilter 包隐藏 / C++ SensorService GOT Hook"]
        PH["com.android.phone<br/>PhoneInterfaceManager 基站信息"]
        BT["com.android.bluetooth<br/>经典蓝牙与 BLE 扫描结果"]
    end

    CFG --> SS
    CFG --> PH
    CFG --> BT
    DEX -. "1.5s 免重启 DEX 热重载" .-> SS
    DEX -. "1.5s 免重启 DEX 热重载" .-> PH
    DEX -. "1.5s 免重启 DEX 热重载" .-> BT

    SS -->|"原生 Binder / Sensor 通道"| APP["目标 App 进程<br/>零注入 / 零 Hook / 零 maps 痕迹"]
    PH --> APP
    BT --> APP
```

- **精准进程白名单**：`preAppSpecialize` 中除 `system_server`、`com.android.phone`、`com.android.bluetooth` 以及管理端自身（管理端仅走轻量 JNI 状态标记，不初始化 LSPlant）外，其余所有 App 进程均立刻调用 `api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY)` 彻底卸载模块。
- **多模块安全共存（ARM64 链式跳转桩 + 延迟初始化）**：
  - 推迟 `lsplant::Init()` 至主线程 `SystemServer` / `Application` ClassLoader 就绪之后执行，避开早期 `post*Specialize` 冲突窗口。
  - 自动识别并链式复用已有 ARM64 跳转桩（`LDR X16/X17 + BR`、`BTI/PACIASP` 前缀、`B` 近跳中继岛、`ADRP+LDR+BR`），并将 Dobby 写入的 PC 相对桩改写为 16 字节纯指令位置无关序列 `MOVZ/MOVK/MOVK + BR X17`，稳定与 `zygisk_lsposed`、`libmitsuha_hooks.so` 等模块共存。

---

## 功能特性详解

### 1. 定位与路线模拟
- **环境采集与录制**：支持一键采集当前真实环境快照（GPS 坐标、Wi-Fi 列表、连接态、基站小区、蓝牙设备）以及动态路线采集；当录制环境切换使用位置预设后再切回时，自动恢复原始录制坐标。
- **单点与多点路线预设**：
  - 内置交互式地图选点器（支持高德、百度、Google 地图 SDK，右上角卫星图切换、撤销、带确认弹窗的清空，修复低缩放级别路径点视觉偏移）。
  - 支持自定义行进速度与**首尾相接循环**路线推进。
  - 自动处理 WGS-84 与 GCJ-02 坐标系转换、地形海拔与气压联动。
- **多应用独立配置（多套预设并发）**：支持仅开启总开关后在应用列表为不同 App 单独指定不同环境/路线预设，位置与传感器均按调用方包名独立隔离生效。

### 2. GNSS / NMEA 与百度 SDK 深度适配
- **NMEA 强同步**：主动合成标准 `$GPGGA` / `$GPRMC`（兼容百度定位 SDK 9.x 仅解析 `$GPGGA`/`$GPRMC` 的特性）与 `$GNGGA` / `$GNRMC` 句组；定位派发前 200ms 预同步 NMEA 坐标与 `System.currentTimeMillis()` 时间戳，消除 `mockGnssProb` 波动。
- **模拟 GPS 信号优良**：可选强化卫星数、信噪比（CN0）、精度（HDOP/accuracy）与 `GnssStatus` / `GnssMeasurements` 伪装，避免弱信号拦截。
- **轨迹点位质量优化**：针对校园跑等轨迹质量打分机制专项优化定位状态、fix 连续性、速度/航向平滑度与高度一致性。

### 3. Wi-Fi / 基站 / 蓝牙环境模拟
- **Wi-Fi 完整伪装**：Hook `WifiServiceImpl` 与 `ConnectivityService`，伪装扫描列表与当前连接信息；未连接 Wi-Fi 时保持真实未连接态（不再强写可疑的 `02:00:00:00:00:00`）。
- **室外虚拟 AP 合成（防“置空”检测）**：位置被覆写且未保留原 Wi-Fi 时，可开启虚拟 AP 合成——动态生成 3–6 个室外弱信号（`-78 ~ -92 dBm`）、局部管理随机 MAC（LAA，不在百度/高德定位库内）的虚拟 AP，随路线推进自然起伏，既避免暴露扫描结果被人为置空，也不会把网络定位拉回真实地址。
- **基站与蓝牙模拟**：分别在 `com.android.phone` 与 `com.android.bluetooth` 进程拦截基站列表（`getAllCellInfo` 等）与蓝牙/BLE 扫描结果；编辑环境选择位置预设时，可单独勾选是否保留原始基站或 Wi-Fi（附风险提示弹窗）。

### 4. 原生传感器与真实运动 / 硬件计步器模拟
- **C++ 原生 `SensorService` GOT Hook**：直接内嵌 `sensor_hook.cpp` 到 Zygisk `.so` 并通过 `RegisterNatives` 绑定，在 `system_server` 拦截 `SensorService::SensorEventConnection::sendEvents`，支持多套预设按包名同时分发。
- **全套姿态与运动传感器覆写**：支持加速度计、线性加速度、陀螺仪、磁力计（指南针朝向跟随路线航向）、旋转矢量、方向传感器与气压计。
- **跑步步频与真实运动配速模型**：
  - 位置预设支持独立配置步频区间（`50 – 200 步/min`），可多套预设并发运行。
  - 内置真实运动配速策略（如 `fast_finish` 后程加速、`run_walk` 跑走结合、`positive_split`、`progression` 渐进加速、`fartlek` 法特莱克变速跑），同步驱动步频、加速度三轴波形与陀螺仪摆臂相位。
- **Android 原生硬件计步器 Hook**：自动探测系统 `TYPE_STEP_COUNTER` 与 `TYPE_STEP_DETECTOR` 传感器句柄，在原生层连续注入增量步数与单步事件，并在息屏/静止场景维持低频唤醒保活。

### 5. 反检测与隐蔽增强（Anti-Detection）
- **`FuckMI`（小米 / HyperOS 专用反拉回，默认关闭）**：3 层拦截小米 `=MI GLP=` / `metoknlp` 将真实网络定位伪装成高置信度 GPS 注入系统服务的行为（保留紧急呼叫豁免），彻底消除百度 SDK 等偶发拉回真实位置的问题。
- **拟人化浮动（Humanize，默认开启）**：为航向角、步频、速度、气压、定位精度加入自然连续的微幅拟人化抖动，避免死锁常量特征。
- **严格隔离（Strict Isolation）**：开启后若模拟配置异常或失效，禁止目标 App 回退获取任何真实设备定位、Wi-Fi、基站或传感器数据。
- **系统级包隐藏（`SystemPackageHideHook`）**：在 `system_server` 的 `AppsFilter` 层向已勾选的目标 App 隐藏 `EnvSpoofer` 自身，并可选一键隐藏设备上所有申请了模拟位置权限的可疑应用（开启前弹窗列出完整待隐藏清单）。
- **系统级 MockLocation 开关**：默认关闭，开启时提供 5 秒防误触高危提醒弹窗；纯 Zygisk 模式下完全无需开启系统 MockLocation。

### 6. KernelSU Hot-Load 与免重启 DEX 热重载
- **KernelSU Hot-Load（热刷入）**：模块内置 `MODULE_HOT_INSTALL_REQUEST=true`、`hotinstall.sh`、`emulated-soft-reboot.sh` 与 `action.sh`，刷入时直接热部署至 `/data/adb/modules/envspoofer_zygisk` 并热应用 `sepolicy.rule`，无需冷重启。
- **免软重启实时 DEX 热重载（Live DEX Hot-Reload）**：
  - C++ 底座维护持久化扁平根代理表（`g_root_hooks`），热重载时**不调用 `lsplant::UnHook`**，消除多线程竞态风险。
  - 后台监听线程每 `1.5s` 轻量检测 `/data/misc/envspoofer/dex_reload_token`，热刷入或点击 KernelSU 模块 Action 按钮后，`system_server`、`com.android.phone`、`com.android.bluetooth` 均在 ~1.5 秒内自动加载新版 `classes.dex` 并原子切换全部 Hook 回调（仅修改 C++ `.so` 时需执行一次软重启）。
- **应急熔断与启动提醒**：
  - 在 `/data/misc/envspoofer/disable_zygisk` 创建标记文件（或在设置页一键开启应急熔断）可即时热暂停所有 Hook，防止异常开机卡死。
  - 管理端启动时自动通过 JNI 状态位检测 Zygisk 模块连接状态，未连接时弹窗提醒并支持直达状态诊断页。

### 7. 管理端 UI 与配置管理
- **双设计语言主题**：完整支持 **Miuix OS4** 与 **Glasmio**（毛玻璃态）主题切换、全屏动态 OS3 背景关于页、中英文双语界面切换。
- **高效交互**：可折叠的环境列表与位置预设列表、大卡片一键启停（带震动反馈）、独立二级编辑页面、输入法自适应应用列表。
- **无损备份迁移**：支持选择性导出与**合并式导入 JSON**（保留既有环境，不覆盖清空）。

---

## 环境要求
- **系统版本**：Android 12 – 17（API 31 – 37），`arm64-v8a`
- **Root 与注入框架**：KernelSU（推荐支持 Hot-Load 的版本）+ Zygisk Next

## 安装与使用
1. 下载并安装 Release 中的 `EnvSpoofer-v1.0.4-release.apk`。
2. 在 KernelSU 管理器中刷入 `EnvSpoofer-Zygisk-v1.0.4.zip`（支持热刷入）。
3. **首次安装**（或更新 C++ `.so` 后）在 KernelSU 管理器或管理端“Zygisk 模块状态”页执行一次**软重启**（`ksud soft-reboot`）即可生效；后续仅更新 Kotlin/DEX 逻辑时刷入即 1.5 秒自动热重载，无需重启。
4. 打开 `EnvSpoofer`：
   - （可选）在「设置 → 地图 SDK」填入高德 / 百度 / Google 地图 API Key 以解锁地图选点与路线规划。
   - 采集或创建环境/路线预设，在「应用」页勾选需要伪装的目标 App，回到主页点击卡片开启总开关即可。

## 源码编译

> 需要 JDK 21/25、Android SDK（`compileSdk 37`）、CMake `3.31.6`（及 `:app` 用 `3.22.1`）与 NDK `30.0.16248370`。

```bash
# 克隆仓库（含 LSPlant 及其嵌套子模块）
git clone --recursive https://github.com/XGMRXXC/EnvSpoofer.git
cd EnvSpoofer

# 编译管理端 Release APK
./gradlew :app:assembleRelease

# 编译 Zygisk Next + KernelSU Hot-Load 模块包
./gradlew :zygisk:packageZygiskModule

# 运行单元测试
./gradlew :app:testDebugUnitTest
```

产物位置：
- 管理端 APK：`app/build/outputs/apk/release/app-release.apk`
- Zygisk 模块包：`zygisk/build/outputs/EnvSpoofer-Zygisk-v1.0.4.zip`

## 目录结构
```text
EnvSpoofer/
├── app/
│   └── src/main/
│       ├── cpp/sensor_hook.cpp            # SensorService GOT Hook 与硬件计步器注入（C++）
│       └── java/com/envspoofer/app/
│           ├── capture/                   # 真实环境与动态路线采集
│           ├── data/                      # ConfigRepository 配置持久化与原子同步
│           ├── map/                       # WGS-84/GCJ-02 转换与多地图 SDK 封装
│           ├── model/                     # 数据模型、真实运动配速预设、步频自适应
│           ├── root/                      # KernelSU/Root Shell 与传感器计划构建
│           ├── ui/                        # Miuix OS4 & Glasmio Compose 页面与组件
│           └── xposed/                    # LSPlant 桥接、系统框架 Hook、反检测与拟人化引擎
└── zygisk/
    ├── build.gradle.kts                   # C++ 原生编译、DEX 裁剪与 KernelSU 模块打包
    └── src/main/cpp/
        ├── zygisk_entry.cpp               # Zygisk 入口、ARM64 链式/PIC 桩、实时 DEX 热重载
        ├── zygisk.hpp                     # Zygisk API 头文件
        ├── exports.map                    # 严格最小符号导出表
        └── external/lsplant/              # LSPlant 子模块（含 dex_builder / parallel_hashmap / xDL）
```

---

<a id="english"></a>
# English

**EnvSpoofer** is a system-framework-level Android environment spoofer and realistic motion simulator for **Android 12 – 17 (`arm64-v8a`)**, built on **Zygisk Next + LSPlant (ART Hook) + an embedded C++ `SensorService` GOT Hook**.  
Completely independent of LSPosed / Xposed, it performs all location, GNSS/NMEA, Wi-Fi, cellular, Bluetooth, and sensor spoofing inside system services—leaving **zero injection, zero ClassLoader artifacts, and zero `/proc/self/maps` footprint inside target app processes**—while supporting **KernelSU Hot-Load** and **zero-reboot Live DEX Hot-Reload**.

## Table of Contents
- [Architecture & Stealth Design](#architecture--stealth-design)
- [Key Features](#key-features)
  - [1. Location & Route Simulation](#1-location--route-simulation)
  - [2. GNSS / NMEA & Baidu SDK Deep Adaptation](#2-gnss--nmea--baidu-sdk-deep-adaptation)
  - [3. Wi-Fi, Cellular & Bluetooth Environment Spoofing](#3-wi-fi-cellular--bluetooth-environment-spoofing)
  - [4. Native Sensors, Running Physics & Hardware Step Counter Hook](#4-native-sensors-running-physics--hardware-step-counter-hook)
  - [5. Anti-Detection & Stealth Hardening](#5-anti-detection--stealth-hardening)
  - [6. KernelSU Hot-Load & Zero-Reboot Live DEX Hot-Reload](#6-kernelsu-hot-load--zero-reboot-live-dex-hot-reload)
  - [7. Manager UI & Profile Management](#7-manager-ui--profile-management)
- [Requirements](#requirements)
- [Installation & Usage](#installation--usage)
- [Building from Source](#building-from-source)

---

## Architecture & Stealth Design

- **Strict Target-Process Isolation**: In `preAppSpecialize`, the module attaches **only** to `system_server`, `com.android.phone`, `com.android.bluetooth`, and a lightweight JNI-only status marker for the manager app (`com.envspoofer.app`, without initializing LSPlant). Every other app immediately invokes `api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY)` and unloads completely before application code runs.
- **Minimal Native Surface**: `arm64-v8a.so` statically links `libcxx` and `Dobby`, depends solely on system libraries (`libc`, `libdl`, `libm`, `libz`, `liblog`), and exports only `zygisk_module_entry` and `zygisk_companion_entry`.
- **Safe Coexistence on Android 16/17 ARM64**:
  - Defers `lsplant::Init()` onto a background worker until the `SystemServer` / `Application` `ClassLoader` is ready, avoiding early `post*Specialize` races.
  - Chains cleanly onto existing ARM64 trampolines (`LDR X16/X17 + BR`, `BTI`/`PACIASP` prologues, `B` islands, `ADRP+LDR+BR`) and rewrites Dobby's PC-relative jump stub into a pure-instruction 16-byte PIC `MOVZ/MOVK/MOVK + BR X17` sequence so downstream modules (such as `zygisk_lsposed` or `libmitsuha_hooks.so`) can coexist without crashes.

---

## Key Features

### 1. Location & Route Simulation
- **Environment Recording & Restoration**: Captures live snapshots (GPS, Wi-Fi, cell towers, Bluetooth) and dynamic routes; switching a recorded profile to a custom location preset and back restores the original recorded coordinates cleanly.
- **Single-Point & Closed-Loop Route Presets**: Interactive map picker supporting AMap, Baidu Maps, and Google Maps SDKs (satellite toggle, undo, confirmation-guarded clear, zoom-accurate path rendering), configurable speed, and closed-loop ("head-to-tail") circulation.
- **Multi-Profile Per-App Scoping**: Assign different environments, routes, and sensor/cadence profiles to different apps simultaneously without enabling global override.

### 2. GNSS / NMEA & Baidu SDK Deep Adaptation
- **Synchronized Synthetic NMEA**: Generates `$GPGGA` / `$GPRMC` (required by Baidu Location SDK 9.x) alongside `$GNGGA` / `$GNRMC`, with 200ms pre-fix NMEA priming and `System.currentTimeMillis()` timestamp normalization to eliminate `mockGnssProb` spikes.
- **Strong GPS Signal Simulation**: Synthesizes healthy satellite counts, CN0 distributions, accuracy/HDOP, `GnssStatus`, and `GnssMeasurements` to avoid weak-signal rejections.
- **Trajectory Quality Optimization**: Tunes fix continuity, speed/bearing smoothness, and altitude/barometric coherence for strict run-tracking quality scorers.

### 3. Wi-Fi, Cellular & Bluetooth Environment Spoofing
- **Authentic Wi-Fi Handling**: Hooks `WifiServiceImpl` and `ConnectivityService`; preserves genuine disconnected state when Wi-Fi is off (no artificial `02:00:00:00:00:00` BSSID).
- **Synthetic Outdoor Virtual APs**: When location is overridden without preserving recorded Wi-Fi, optionally synthesizes 3–6 weak outdoor APs (`-78` to `-92 dBm`) with locally administered random MAC addresses (LAA, unindexed in Wi-Fi positioning databases) whose RSSI fluctuates naturally along the route—avoiding both empty-scan detection and real-location pull-back.
- **Cellular & Bluetooth**: Spoofs cell tower lists in `com.android.phone` and classic/BLE scan results in `com.android.bluetooth`, with optional per-profile toggles to preserve recorded cell/Wi-Fi data when using nearby location presets.

### 4. Native Sensors, Running Physics & Hardware Step Counter Hook
- **Embedded C++ `SensorService` GOT Hook**: Compiled directly into the Zygisk library and registered via JNI `RegisterNatives`, intercepting `SensorService::SensorEventConnection::sendEvents` in `system_server` with per-package multi-profile routing.
- **Full Motion & Orientation Coverage**: Spoofs accelerometer, linear acceleration, gyroscope, magnetometer (compass aligned to route bearing), rotation vector, orientation, and barometric pressure.
- **Running Cadence & Real Sport Pacing Models**: Per-preset cadence range (`50 – 200 SPM`) with realistic pacing strategies (`fast_finish`, `run_walk`, `positive_split`, `progression`, `fartlek`) driving synchronized 3-axis gait waveforms and arm-swing gyro phases.
- **Android Hardware Step Counter & Detector**: Automatically resolves `TYPE_STEP_COUNTER` and `TYPE_STEP_DETECTOR` handles and injects realistic step increments and step detector pulses natively, with a low-frequency wakeup keep-alive for stationary phones.

### 5. Anti-Detection & Stealth Hardening
- **`FuckMI` (Xiaomi / HyperOS Anti-Pullback, Off by Default)**: 3-layer interception blocking Xiaomi `=MI GLP=` / `metoknlp` real-network-as-GPS leaks while keeping emergency location requests untouched.
- **Humanization (On by Default)**: Adds continuous micro-jitter to heading, cadence, speed, accuracy, and barometric pressure.
- **Strict Isolation**: Prevents target apps from falling back to real hardware location, Wi-Fi, cell, or sensor data if spoofing is unavailable.
- **System-Level Package Hiding (`SystemPackageHideHook`)**: Hides `EnvSpoofer` (and optionally all installed mock-location-capable apps, previewed in a confirmation dialog) from scoped apps via `AppsFilter`.

### 6. KernelSU Hot-Load & Zero-Reboot Live DEX Hot-Reload
- **KernelSU Hot-Load**: Ships `MODULE_HOT_INSTALL_REQUEST=true`, `hotinstall.sh`, `emulated-soft-reboot.sh`, and `action.sh` to install directly into `/data/adb/modules/envspoofer_zygisk` and live-patch SELinux rules without cold rebooting.
- **Zero-Reboot Live DEX Hot-Reload**:
  - Uses a persistent native flat root-hooker delegation table (`g_root_hooks`) without calling `lsplant::UnHook`, eliminating multi-threaded unhook races.
  - A lightweight background watcher checks `/data/misc/envspoofer/dex_reload_token` every `1.5s`; hot-flashing a new ZIP or tapping the KernelSU module Action button hot-swaps `classes.dex` live across `system_server`, `com.android.phone`, and `com.android.bluetooth` in ~1.5 seconds (soft-reboot is only required when the native `.so` changes).
- **Emergency Kill-Switch & Inactive Alert**: Creating `/data/misc/envspoofer/disable_zygisk` (or toggling the kill-switch in settings) immediately pauses all hooks live; the manager alerts on startup if the Zygisk module is disconnected.

### 7. Manager UI & Profile Management
- **Dual Theme Engine**: Native **Miuix OS4** and **Glasmio** (frosted glass) themes, full-screen animated OS3 About screen, and full Chinese / English UI localization.
- **Safe Backup & Merge Import**: Selective JSON export and non-destructive merge import.

---

## Requirements
- **OS**: Android 12 – 17 (API 31 – 37), `arm64-v8a`
- **Root / Zygisk**: KernelSU (with Hot-Load support recommended) + Zygisk Next

## Installation & Usage
1. Install `EnvSpoofer-v1.0.4-release.apk` from Releases.
2. Flash `EnvSpoofer-Zygisk-v1.0.4.zip` in KernelSU Manager.
3. Run one **soft-reboot** (`ksud soft-reboot`) on first install or after native `.so` changes. Future Kotlin/DEX updates apply automatically in ~1.5s on hot-install without rebooting.
4. Open **EnvSpoofer**, optionally configure a map SDK key in **Settings → Map SDK**, create/record a profile or route preset, select target apps in **Apps**, and toggle the master switch on the home screen.

## Building from Source

> Requires JDK 21/25, Android SDK (`compileSdk 37`), CMake `3.31.6` (and `3.22.1` for `:app`), and NDK `30.0.16248370`.

```bash
git clone --recursive https://github.com/XGMRXXC/EnvSpoofer.git
cd EnvSpoofer

# Build Manager Release APK
./gradlew :app:assembleRelease

# Build Zygisk Next + KernelSU Hot-Load Module ZIP
./gradlew :zygisk:packageZygiskModule

# Run unit tests
./gradlew :app:testDebugUnitTest
```

Build outputs:
- Manager APK: `app/build/outputs/apk/release/app-release.apk`
- Zygisk Module ZIP: `zygisk/build/outputs/EnvSpoofer-Zygisk-v1.0.4.zip`

---

*For personal testing, security research, and educational use only.*
