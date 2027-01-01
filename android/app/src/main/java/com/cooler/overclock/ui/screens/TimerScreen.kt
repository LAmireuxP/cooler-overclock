package com.cooler.overclock.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.ui.components.GlassActionButton
import com.cooler.overclock.ui.components.GlassSegmentedControl
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.components.pressFeedback
import com.cooler.overclock.ui.components.rememberHaptic
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text as MiuixText

@Composable
fun TimerScreen(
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
            screenTitle = "定时关机",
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

    var enabled by remember(snapshot.modelCode) {
        mutableStateOf(snapshot.timedRunning || snapshot.timedShutdown?.enabled == true)
    }
    var repeat by remember(snapshot.modelCode) {
        mutableStateOf(snapshot.timedShutdown?.repeat ?: snapshot.timedRepeat)
    }
    var hour by remember(snapshot.modelCode) { mutableIntStateOf(snapshot.timedShutdown?.hours ?: 0) }
    var minute by remember(snapshot.modelCode) { mutableIntStateOf(snapshot.timedShutdown?.minute ?: 30) }
    // True from the first local edit until apply / cancel / refresh: device
    // read-backs must not stomp unfinished edits.
    var timerTouched by remember(snapshot.modelCode) { mutableStateOf(false) }

    LaunchedEffect(
        snapshot.modelCode,
        snapshot.timedShutdown,
        snapshot.timedRunning,
        snapshot.timedRepeat,
    ) {
        if (timerTouched) return@LaunchedEffect
        val t = snapshot.timedShutdown
        if (t != null) {
            enabled = t.enabled || snapshot.timedRunning
            repeat = t.repeat
            hour = t.hours.coerceIn(0, 23)
            minute = t.minute.coerceIn(0, 59)
        } else {
            enabled = snapshot.timedRunning
            repeat = snapshot.timedRepeat
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!caps.supportsTimedShutdown) {
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                MiuixText("此型号不支持定时关机。", color = palette.onGlassSecondary, fontSize = 13.sp)
            }
            return@Column
        }

        // Running countdown card.
        if (snapshot.timedRunning) {
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        MiuixText("定时运行中", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        MiuixText(
                            if (snapshot.timedRepeat) "重复模式 · 到点后再次开始" else "仅本次 · 到点自动关机",
                            color = palette.onGlassSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    TagChip("倒计时", palette.accent, filled = true)
                }
                Spacer(Modifier.height(8.dp))
                MiuixText(
                    text = formatRemaining(snapshot),
                    color = palette.onGlass,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
                Spacer(Modifier.height(10.dp))
                GlassActionButton(
                    text = "取消定时",
                    onClick = {
                        val keepMinutes = (snapshot.timedShutdown?.minutes?.takeIf { it > 0 } ?: (hour * 60 + minute))
                            .coerceIn(0, 1439)
                        vm.action("setTimedShutdown") {
                            put("enabled", false)
                            put("repeat", repeat)
                            put("minutes", keepMinutes)
                        }
                        enabled = false
                        timerTouched = false
                    },
                    backdrop = backdrop,
                    refresh = refresh,
                    modifier = Modifier.fillMaxWidth(),
                    accent = palette.danger,
                )
            }
        }

        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("启用定时关机", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText("设备按剩余分钟倒计时，到点自动断电", color = palette.onGlassSecondary, fontSize = 12.sp)
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        timerTouched = true
                    },
                )
            }
            Spacer(Modifier.height(16.dp))

            // Time picker HH : MM
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimeColumn(
                    value = hour,
                    label = "时",
                    palette = palette,
                    onMinus = {
                        hour = (hour + 23) % 24
                        timerTouched = true
                    },
                    onPlus = {
                        hour = (hour + 1) % 24
                        timerTouched = true
                    },
                )
                MiuixText(
                    text = ":",
                    color = palette.onGlass,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 22.dp),
                )
                TimeColumn(
                    value = minute,
                    label = "分",
                    palette = palette,
                    onMinus = {
                        minute = stepTimerMinute(minute, -1)
                        timerTouched = true
                    },
                    onPlus = {
                        minute = stepTimerMinute(minute, +1)
                        timerTouched = true
                    },
                )
            }
            Spacer(Modifier.height(12.dp))

            // quick presets
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(30 to "30 分", 60 to "1 小时", 120 to "2 小时", 180 to "3 小时").forEach { (mins, label) ->
                    val interaction = remember { MutableInteractionSource() }
                    val haptic = rememberHaptic()
                    val active = (hour * 60 + minute) == mins
                    MiuixText(
                        text = label,
                        color = if (active) Color.White else palette.onGlass,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .weight(1f)
                            .pressFeedback(interaction, pressedScale = 0.94f)
                            .smoothSurface(
                                shape = remember { SmoothCornerShape(999.dp) },
                                fill = if (active) palette.accent else palette.subtleFill,
                                borderWidth = if (active) 0.dp else 1.dp,
                                borderColor = palette.subtleBorder,
                            )
                            .clickable(interactionSource = interaction, indication = null) {
                                haptic()
                                hour = mins / 60
                                minute = mins % 60
                                enabled = true
                                timerTouched = true
                            }
                            .padding(vertical = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            val repeatIdx = if (repeat) 1 else 0
            GlassSegmentedControl(
                options = listOf("仅本次", "重复"),
                selectedIndex = repeatIdx,
                onSelect = {
                    repeat = it == 1
                    timerTouched = true
                },
                backdrop = backdrop,
                refresh = refresh,
                accent = palette.accentSecondary,
            )

            Spacer(Modifier.height(14.dp))
            val totalMinutes = hour * 60 + minute
            val canApply = (!enabled || totalMinutes in 1..1439) && snapshot.connected
            GlassActionButton(
                text = when {
                    !enabled -> "关闭定时关机"
                    totalMinutes == 0 -> "请选择时间（最少 1 分钟）"
                    else -> "应用：${"%02d:%02d".format(hour, minute)} · $totalMinutes 分钟 · ${if (repeat) "重复" else "仅本次"}"
                },
                onClick = {
                    val minutesToSend = if (enabled) {
                        totalMinutes
                    } else {
                        (snapshot.timedShutdown?.minutes?.takeIf { it > 0 } ?: totalMinutes)
                            .coerceIn(0, 1439)
                    }
                    vm.action("setTimedShutdown") {
                        put("enabled", enabled)
                        put("repeat", repeat)
                        put("minutes", minutesToSend)
                    }
                    timerTouched = false
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.fillMaxWidth(),
                enabled = canApply,
            )
            Spacer(Modifier.height(8.dp))
            MiuixText(
                "提示：开启定时后设备会自动切到「定时灯效」；最多支持 1439 分钟。",
                color = palette.onGlassSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }

        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("设备定时设置", color = palette.onGlass, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    val t = snapshot.timedShutdown
                    MiuixText(
                        text = if (t == null) "尚未读取" else if (t.enabled) {
                            "已启用 · ${"%02d:%02d".format(t.hours, t.minute)} · ${if (t.repeat) "重复" else "仅本次"}"
                        } else "未启用 · ${"%02d:%02d".format(t.hours, t.minute)}",
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                GlassActionButton(
                    text = "刷新",
                    onClick = {
                        timerTouched = false
                        vm.action("requestRefresh")
                    },
                    backdrop = backdrop,
                    refresh = refresh,
                    compact = true,
                    accent = palette.accentSecondary,
                )
            }
        }
    }
}

@Composable
private fun TimeColumn(
    value: Int,
    label: String,
    palette: GlassPalette,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StepButton("+", palette, onPlus)
        Spacer(Modifier.height(6.dp))
        MiuixText(
            text = "%02d".format(value),
            color = palette.onGlass,
            fontSize = 42.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(2.dp))
        StepButton("−", palette, onMinus)
        Spacer(Modifier.height(2.dp))
        MiuixText(label, color = palette.onGlassSecondary, fontSize = 11.sp)
    }
}

@Composable
private fun StepButton(text: String, palette: GlassPalette, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    MiuixText(
        text = text,
        color = palette.onGlass,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .pressFeedback(interaction, pressedScale = 0.9f)
            .smoothSurface(
                shape = remember { SmoothCornerShape(999.dp) },
                fill = palette.subtleFill,
                borderWidth = 1.dp,
                borderColor = palette.subtleBorder,
            )
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 4.dp),
    )
}

/**
 * 5-minute wheel step for the timer picker. A value that is not already a
 * multiple of 5 first snaps to the adjacent multiple in the travel direction
 * (`+`: 13 -> 15, 58 -> 0; `-`: 13 -> 10, 2 -> 0); aligned values wrap by ±5
 * across the 0..55 range.
 */
internal fun stepTimerMinute(current: Int, delta: Int): Int {
    val cur = ((current % 60) + 60) % 60
    if (cur % 5 != 0) {
        return if (delta < 0) (cur / 5) * 5 else (((cur / 5) + 1) * 5) % 60
    }
    return ((cur + delta * 5) % 60 + 60) % 60
}

private fun formatRemaining(s: Snapshot): String {
    val raw = s.countdownRaw.coerceAtLeast(0)
    return if (s.countdownInSeconds) {
        "%02d:%02d".format(raw / 60, raw % 60)
    } else {
        val h = raw / 60
        val m = raw % 60
        if (h > 0) "%dh %02dm".format(h, m) else "%02d 分钟".format(m)
    }
}
