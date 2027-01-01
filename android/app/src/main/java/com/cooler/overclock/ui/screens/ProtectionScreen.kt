package com.cooler.overclock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.ui.components.GIcon
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Security1

@Composable
fun ProtectionScreen(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    contentTop: Dp,
    contentBottom: Dp,
    onOpenScan: () -> Unit,
    onStartDemo: () -> Unit,
) {
    val palette = glassPalette()
    if (snapshot == null) {
        com.cooler.overclock.ui.components.EmptyDeviceState(
            screenTitle = "保护机制",
            backdrop = backdrop,
            refresh = refresh,
            contentTop = contentTop,
            contentBottom = contentBottom,
            onOpenScan = onOpenScan,
            onStartDemo = onStartDemo,
        )
        return
    }
    val caps = snapshot.capabilities
    val s = snapshot

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- alarm status banner ----
        LiquidGlassCard(
            backdrop = backdrop,
            refresh = refresh,
            cornerRadius = 28.dp,
            tintTop = when {
                s.hotAlarm -> Color(0x55FF5A3C)
                s.coldAlarm -> Color(0x552F7BFF)
                else -> null
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GIcon(MiuixIcons.Symbol.Security1, palette.accent, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    MiuixText("当前保护状态", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText(
                        text = when {
                            s.hotAlarm -> "过热保护已触发，设备已停机"
                            s.coldAlarm -> "过冷保护已触发，设备已自动断电"
                            else -> "运行正常，无保护告警"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                when {
                    s.hotAlarm -> TagChip("过热告警", palette.danger, filled = true)
                    s.coldAlarm -> TagChip("过冷告警", palette.accent, filled = true)
                    else -> TagChip("正常", palette.success, filled = true)
                }
            }
        }

        // ---- cold protection toggle ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("过冷保护", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText(
                        text = when {
                            !caps.supportsProtectionSwitch -> "此型号不支持过冷保护开关"
                            s.freezeOn -> "超频结冰期间协议会临时关闭过冷保护"
                            s.coldProtectionOn -> "已开启 · 防止空载冷凝"
                            else -> "已关闭 · 注意冷面凝露风险"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                if (caps.supportsProtectionSwitch) {
                    Switch(
                        checked = s.coldProtectionOn,
                        onCheckedChange = { on -> vm.action("setColdProtection") { put("enabled", on) } },
                        enabled = s.connected && !s.freezeOn,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            MiuixText(
                "过冷保护默认开启，当冷面温度过低（或空载）时自动断电，避免冷凝水损坏电路；超频结冰体验期间会临时关闭，退出后恢复。",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        // ---- hot protection (hardware enforced) ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("过热保护（硬件强制）", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText("设备硬件级守护，始终开启且不可取消", color = palette.onGlassSecondary, fontSize = 12.sp)
                }
                TagChip("强制开启", palette.warning, filled = true)
            }
            Spacer(Modifier.height(10.dp))
            Bullet(palette, "进/出风口（正面金属网孔）被堵塞时设备会自动停机，并以红色/蓝色灯闪烁示警。")
            Bullet(palette, "触发过热保护后，冷却一段时间并清理风道，轻按电源键即可恢复运行。")
            Bullet(palette, "过冷触发时同样会进入保护状态并自动断电，轻按电源键即可恢复。")
        }

        // ---- alarm behavior note ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.Top) {
                GIcon(MiuixIcons.Symbol.Info, palette.accent, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    MiuixText("告警弹窗不可取消", color = palette.onGlass, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    MiuixText(
                        "设备上报过热或过冷告警时，App 会弹出全局不可取消的告警对话框，直到设备恢复正常或轻按电源键解除保护。",
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun Bullet(palette: GlassPalette, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        MiuixText("•", color = palette.accent, fontSize = 13.sp)
        Spacer(Modifier.width(7.dp))
        MiuixText(text, color = palette.onGlassSecondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}
