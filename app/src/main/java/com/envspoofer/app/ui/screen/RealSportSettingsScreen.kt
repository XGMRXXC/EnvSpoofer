package com.envspoofer.app.ui.screen

import com.envspoofer.app.ui.util.AppToast

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.RealSportPresets
import com.envspoofer.app.ui.util.LocalSimplifiedUi
import com.envspoofer.app.ui.util.Os4Card
import com.envspoofer.app.ui.util.Os4CheckboxPreference
import com.envspoofer.app.ui.util.Os4PageScaffold
import com.envspoofer.app.ui.util.Os4SmallTitle
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun RealSportSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val config by ConfigRepository.state.collectAsState()
    val simplified = LocalSimplifiedUi.current
    val selected = config.selectedRealSportPresetIds

    Os4PageScaffold(
        title = "真实运动设置",
        onBack = onBack,
    ) {
        item(key = "real_sport_intro_title") {
            Os4SmallTitle(text = "跑步节奏预设（可多选）")
        }
        item(key = "real_sport_intro") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "已选择 ${selected.size} / ${RealSportPresets.all.size} 种",
                        fontSize = 15.sp,
                    )
                    if (!simplified) {
                        Text(
                            text = "在路线预设中开启『真实运动』后，每次开始模拟会从下列已勾选项目中随机抽取一种，并在整个设定里程内按该节奏变速。全段平均速度仍以路线预设中的平均速度为准。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
        item(key = "real_sport_presets_card") {
            Os4Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                    RealSportPresets.all.forEach { preset ->
                        Os4CheckboxPreference(
                            title = preset.name,
                            summary = preset.summary,
                            checked = preset.id in selected,
                            onCheckedChange = { checked ->
                                val next = if (checked) {
                                    (selected + preset.id).distinct()
                                } else {
                                    selected.filterNot { it == preset.id }
                                }
                                if (next.isEmpty()) {
                                    AppToast.makeText(
                                        context,
                                        "至少保留一个真实运动预设",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    ConfigRepository.setSelectedRealSportPresetIds(next)
                                }
                            },
                        )
                    }
                }
            }
        }
        item(key = "real_sport_footer") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "预设说明",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Text(
                    text = "真实运动不会改变设置中的平均速度值，只改变全程内的速度分布；关闭后路线会按速度上下限平滑变化。",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
