package com.envspoofer.app.ui.screen

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.root.RootShell
import com.envspoofer.app.root.ZygiskModuleInfo
import com.envspoofer.app.ui.util.AppToast
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4ArrowPreference
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Os4SwitchPreference
import com.envspoofer.app.ui.util.Text
import com.envspoofer.app.xposed.ModuleStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ZygiskSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val simplified = LocalSimplifiedUi.current

    val moduleActive = remember { ModuleStatus.isModuleActive() }
    val activeBackend = remember { ModuleStatus.activeBackendName() }
    var info by remember { mutableStateOf(ZygiskModuleInfo()) }
    var loading by remember { mutableStateOf(true) }
    var showSoftRebootDialog by remember { mutableStateOf(false) }

    fun showToast(msg: String) {
        scope.launch(Dispatchers.Main) {
            AppToast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun refreshInfo() {
        scope.launch {
            loading = true
            info = withContext(Dispatchers.IO) { RootShell.readZygiskModuleInfo() }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refreshInfo()
    }

    Os4PageScaffold(
        title = "Zygisk 模块",
        onBack = onBack,
        dialogs = {
            Os4Dialog(
                show = showSoftRebootDialog,
                title = "KernelSU 软重启",
                summary = "将执行 `ksud soft-reboot` 重启 Zygote 与系统服务（不经过内核冷启，约 10 秒），用于在 KernelSU Hot-Load 刷入或更新模块后立即让 system_server / phone / bluetooth 生效。\n\n当前所有前台应用会被关闭，确认继续吗？",
                onDismissRequest = { showSoftRebootDialog = false },
            ) {
                val dismiss = LocalDismissState.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "取消",
                        onClick = { dismiss?.invoke() ?: run { showSoftRebootDialog = false } },
                    )
                    Os4DialogButton(
                        modifier = Modifier.weight(1f),
                        text = "立即软重启",
                        role = Os4DialogButtonRole.Destructive,
                        onClick = {
                            dismiss?.invoke() ?: run { showSoftRebootDialog = false }
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { RootShell.triggerKsuSoftReboot() }
                                if (!res.isSuccess) {
                                    showToast("软重启失败：${res.stderr.ifBlank { "exit=${res.exitCode}" }}")
                                }
                            }
                        },
                    )
                }
            }
        },
    ) {
        item(key = "zygisk_status_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (moduleActive) "Zygisk Next + LSPlant 已激活" else "Zygisk 模块未激活",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val backendLabel = activeBackend.ifBlank {
                        if (moduleActive) "Zygisk Next + LSPlant" else "未检测到运行时注入"
                    }
                    val modStatus = when {
                        loading -> "检测中..."
                        !info.moduleInstalled -> "未安装（请在 KernelSU 刷入 EnvSpoofer-Zygisk ZIP）"
                        info.moduleDisabled -> "已安装 ${info.moduleVersion}（在 KernelSU 中已禁用）"
                        info.pendingUpdate -> "已安装 ${info.moduleVersion}（有待生效更新）"
                        else -> "已安装 ${info.moduleVersion}"
                    }
                    val znLabel = info.zygiskNextVersion.ifBlank { "未检测到 zygisksu" }
                    val ksuLabel = if (info.ksudAvailable) "支持 KernelSU Hot-Load 与软重启" else "未检测到 ksud"
                    Text(
                        text = "运行时：$backendLabel\n模块状态：$modStatus\nZygisk Next：$znLabel\nKernelSU：$ksuLabel",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "zygisk_actions_title") {
            Os4SmallTitle(text = "模块控制与 KernelSU Hot-Load")
        }

        item(key = "zygisk_actions_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Os4ArrowPreference(
                        title = "立即同步配置到 Zygisk",
                        summary = if (simplified) null else "将当前伪装方案原子写入 /data/misc/envspoofer/state.json（供 system_server / phone / bluetooth 读取）",
                        onClick = {
                            ConfigRepository.syncToRootNow { ok ->
                                showToast(if (ok) "配置已同步至 Zygisk" else "同步失败：请检查 Root 权限")
                            }
                        },
                    )
                    Os4ArrowPreference(
                        title = "刷新模块与 KernelSU 状态",
                        summary = if (simplified) null else "重新检测已刷入的 Zygisk 模块版本、Zygisk Next 与 ksud 状态",
                        onClick = {
                            refreshInfo()
                            showToast("已刷新状态")
                        },
                    )
                    Os4ArrowPreference(
                        title = "KernelSU 软重启生效 (ksud soft-reboot)",
                        summary = if (simplified) null else "通过 KernelSU Hot-Load 刷入或更新 Zygisk 模块后，快速软重启使系统框架 Hook 立即生效",
                        onClick = {
                            if (!info.ksudAvailable) {
                                showToast("未检测到 ksud，请确认已使用 KernelSU")
                            } else {
                                showSoftRebootDialog = true
                            }
                        },
                    )
                    Os4SwitchPreference(
                        title = "紧急熔断（跳过 Zygisk 加载）",
                        summary = if (simplified) null else "开启后写入 /data/misc/envspoofer/disable_zygisk，下次启动或软重启时跳过 LSPlant 注入",
                        checked = info.killSwitchEnabled,
                        onCheckedChange = { checked ->
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    RootShell.setZygiskKillSwitch(checked)
                                }
                                if (ok) {
                                    info = info.copy(killSwitchEnabled = checked)
                                    showToast(if (checked) "已开启熔断标记" else "已关闭熔断标记")
                                } else {
                                    showToast("操作失败：请检查 Root 权限")
                                }
                            }
                        },
                    )
                }
            }
        }

        if (!simplified) {
            item(key = "zygisk_tip_card") {
                Os4Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Zygisk Next + KernelSU Hot-Load 说明",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "• 本应用已全面迁移至 Zygisk Next + LSPlant 系统框架架构，无需安装或启用 LSPosed。\n" +
                                "• 仅向 system_server、com.android.phone、com.android.bluetooth 与本管理器注入；对所有第三方目标应用直接 dlclose 卸载，零进程注入。\n" +
                                "• 模块包内置 KernelSU Hot-Load（MODULE_HOT_INSTALL_REQUEST + hotinstall.sh + emulated-soft-reboot.sh），在 KernelSU 管理器刷入后无需整机冷启，执行一次软重启即可生效。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}
