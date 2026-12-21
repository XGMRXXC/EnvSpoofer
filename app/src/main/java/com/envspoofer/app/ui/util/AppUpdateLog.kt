package com.envspoofer.app.ui.util

import com.envspoofer.app.BuildConfig

data class AppUpdateEntry(
    val versionCode: Int,
    val versionName: String,
    val notes: List<String>,
    val notesEn: List<String> = emptyList(),
)

/**
 * UI update history. Entries are filtered against the installed versionCode, so a build that
 * inherits an older version does not show future release notes. When the version is bumped
 * without adding an entry, a current-version placeholder is inserted automatically.
 */
object AppUpdateLog {
    private val entries = listOf(
        AppUpdateEntry(
            versionCode = 5,
            versionName = "1.0.4",
            notes = listOf(
                "新增路线级 WiFi / 基站时间线，网络环境随路线进度切换",
                "动态录制记录公网 IP、DNS、网关与出口环境",
                "新增正在模拟项置顶、进度展示与重新开始",
                "保存正在模拟路径时增加确认提示，起跑加速更平缓",
                "冷启动默认关闭模拟并完善隐藏选项门控",
                "新增关于页面与最近版本更新记录",
            ),
            notesEn = listOf(
                "Added route-level Wi-Fi / cell timeline with network environments following route progress",
                "Dynamic recording now captures public IP, DNS, gateway, and egress environment",
                "Added pinning, progress, and restart actions for active simulations",
                "Added save confirmation for active routes and a gentler start ramp",
                "Simulation is off on cold start with refined hiding-option gating",
                "Added About page and recent release notes",
            ),
        ),
        AppUpdateEntry(
            versionCode = 4,
            versionName = "1.0.3",
            notes = listOf(
                "新增真实运动速度、步频、地形与路线细节",
                "支持闭环、往返、直线回起和单程路线",
                "新增动态录制与位置 / 路径预设",
                "改进 GNSS、NMEA 与 Location 细节",
            ),
            notesEn = listOf(
                "Added realistic sport speed, cadence, terrain, and route details",
                "Added closed-loop, retrace, linear-return, and one-way routes",
                "Added dynamic recording with location / route presets",
                "Improved GNSS, NMEA, and Location details",
            ),
        ),
        AppUpdateEntry(
            versionCode = 3,
            versionName = "1.0.2",
            notes = listOf(
                "新增动态录制和单独导入 / 导出",
                "新增真实运动节奏预设与步频自动调整",
                "支持配速显示与范围滑块",
            ),
            notesEn = listOf(
                "Added dynamic recording and selective import / export",
                "Added real-sport cadence presets and automatic cadence tuning",
                "Added pace display and range sliders",
            ),
        ),
        AppUpdateEntry(
            versionCode = 2,
            versionName = "1.0.1",
            notes = listOf(
                "新增环境快照的 WiFi、蓝牙和基站模拟",
                "支持单应用模式与系统框架模式",
                "增加严格隔离与隐藏选项",
            ),
            notesEn = listOf(
                "Added environment snapshots for Wi-Fi, Bluetooth, and cell simulation",
                "Added single-app and system-framework modes",
                "Added strict isolation and hiding options",
            ),
        ),
        AppUpdateEntry(
            versionCode = 1,
            versionName = "1.0.0",
            notes = listOf(
                "首个版本：LSPosed 环境伪装模块",
                "支持位置、WiFi、蓝牙和基站基础伪装",
            ),
            notesEn = listOf(
                "Initial release: LSPosed environment spoofing module",
                "Basic location, Wi-Fi, Bluetooth, and cell spoofing",
            ),
        ),
    )

    fun recent(
        limit: Int = 5,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): List<AppUpdateEntry> {
        val eligible = entries
            .filter { it.versionCode <= currentVersionCode }
            .sortedByDescending { it.versionCode }
            .map { entry ->
                if (entry.versionCode == currentVersionCode) {
                    entry.copy(versionName = currentVersionName)
                } else {
                    entry
                }
            }
        if (eligible.any { it.versionCode == currentVersionCode }) {
            return eligible.take(limit)
        }
        val current = AppUpdateEntry(
            versionCode = currentVersionCode,
            versionName = currentVersionName,
            notes = listOf("当前版本暂无额外更新说明"),
            notesEn = listOf("No additional release notes for this version"),
        )
        return (listOf(current) + eligible).take(limit)
    }
}
