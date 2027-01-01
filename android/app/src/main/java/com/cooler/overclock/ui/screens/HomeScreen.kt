package com.cooler.overclock.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.LinkState
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.formatB5Voltage
import com.cooler.overclock.core.isSmartPresetSelected
import com.cooler.overclock.core.modeLabel
import com.cooler.overclock.ui.components.CoolerHero
import com.cooler.overclock.ui.components.CoolerIcons
import com.cooler.overclock.ui.components.CoolerTurbine
import com.cooler.overclock.ui.components.GIcon
import com.cooler.overclock.ui.components.GlassActionButton
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.ScanDeviceRow
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.components.pressFeedback
import com.cooler.overclock.ui.components.rememberHaptic
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan
import top.yukonga.miuix.kmp.icon.symbol.DigitalStatistics
import top.yukonga.miuix.kmp.icon.symbol.Flashlight
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.icon.symbol.Schedule
import top.yukonga.miuix.kmp.icon.symbol.Security1
import top.yukonga.miuix.kmp.icon.symbol.Settings

@Composable
fun HomeScreen(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    linkState: LinkState,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    phase: () -> Float,
    connectedListState: LazyListState,
    disconnectedListState: LazyListState,
    contentTop: Dp,
    contentBottom: Dp,
    onOpenScan: () -> Unit,
    onInlineScan: () -> Unit,
    onNavigate: (String) -> Unit,
    onRequestFreeze: () -> Unit,
) {
    val palette = glassPalette()
    if (snapshot == null) {
        ConnectLandingPage(
            vm = vm,
            linkState = linkState,
            palette = palette,
            backdrop = backdrop,
            refresh = refresh,
            phase = phase,
            listState = disconnectedListState,
            contentTop = contentTop,
            contentBottom = contentBottom,
            onInlineScan = onInlineScan,
        )
        return
    }
    val caps = snapshot.capabilities
    LazyColumn(
        state = connectedListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- hero ----
        item(key = "hero") {
            LiquidGlassCard(
                backdrop = backdrop,
                refresh = refresh,
                cornerRadius = 32.dp,
                contentPadding = PaddingValues(18.dp),
                shadowAlpha = 0.22f,
            ) {
                CoolerHero(
                    snapshot = snapshot,
                    phase = phase,
                    linkState = linkState,
                )
            }
        }

        // ---- primary overclock card ----
        item(key = "overclock") {
            OverclockCard(
                vm = vm,
                snapshot = snapshot,
                palette = palette,
                backdrop = backdrop,
                refresh = refresh,
                onRequestFreeze = onRequestFreeze,
                onOpenScan = onOpenScan,
            )
        }

        // ---- quick presets ----
        item(key = "presets") {
            QuickPresetCard(
                vm = vm,
                snapshot = snapshot,
                palette = palette,
                backdrop = backdrop,
                refresh = refresh,
            )
        }

        // ---- feature entries ----
        item(key = "entries") {
            LiquidGlassCard(
                backdrop = backdrop,
                refresh = refresh,
                cornerRadius = 28.dp,
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
            ) {
                EntryRow(
                    title = "散热模式",
                    subtitle = caps.modeTabs.joinToString(" / ").ifEmpty { "智能 / 固定 / 专家" },
                    icon = MiuixIcons.Symbol.CoolingFan,
                    value = snapshot.modeLabel(),
                    palette = palette,
                    onClick = { onNavigate("modes") },
                )
                EntryRow(
                    title = "灯光效果",
                    subtitle = when (caps.ledCapability) {
                        "none" -> "此型号不支持灯光"
                        "switchOnly" -> "灯光总开关"
                        else -> "效果 · 速度 · 亮度 · RGB"
                    },
                    icon = MiuixIcons.Symbol.Flashlight,
                    value = if (snapshot.lightOn) snapshot.ledEffectName.ifEmpty { "已开启" } else "已关闭",
                    palette = palette,
                    onClick = { onNavigate("led") },
                )
                EntryRow(
                    title = "定时关机",
                    subtitle = if (caps.supportsTimedShutdown) "倒计时 · 仅本次 / 重复" else "此型号不支持定时",
                    icon = MiuixIcons.Symbol.Schedule,
                    value = timerValue(snapshot),
                    palette = palette,
                    onClick = { onNavigate("timer") },
                )
                EntryRow(
                    title = "保护机制",
                    subtitle = "过冷保护 · 过热硬件守护",
                    icon = MiuixIcons.Symbol.Security1,
                    value = when {
                        snapshot.hotAlarm -> "过热告警"
                        snapshot.coldAlarm -> "过冷告警"
                        else -> if (snapshot.coldProtectionOn) "过冷保护开" else "过冷保护关"
                    },
                    palette = palette,
                    onClick = { onNavigate("protection") },
                )
                EntryRow(
                    title = "降温统计",
                    subtitle = "实时指标 · 温度历史曲线",
                    icon = MiuixIcons.Symbol.DigitalStatistics,
                    value = if (snapshot.hasStatus) "${snapshot.coldTempText}°C" else "—",
                    palette = palette,
                    onClick = { onNavigate("stats") },
                )
                EntryRow(
                    title = "设备与设置",
                    subtitle = "型号 · 固件 · 主题 · 演示模式",
                    icon = MiuixIcons.Symbol.Settings,
                    value = snapshot.shortName.ifEmpty { "—" },
                    palette = palette,
                    onClick = { onNavigate("settings") },
                    showDivider = false,
                )
            }
        }
    }
}

private fun timerValue(s: Snapshot?): String {
    if (s == null || !s.timedRunning) return "未开启"
    if (s.countdownInSeconds) {
        val sec = s.countdownRaw.coerceAtLeast(0)
        return if (sec >= 60) "${sec / 60}分${sec % 60}秒" else "${sec}秒"
    }
    val m = s.countdownMinutes
    return if (m >= 60) "${m / 60}小时${m % 60}分" else "${m}分钟"
}

@Composable
private fun OverclockCard(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    onRequestFreeze: () -> Unit,
    onOpenScan: () -> Unit,
) {
    val caps = snapshot?.capabilities ?: return
    val code = snapshot.modelCode
    val connected = snapshot.connected

    when {
        // ---------------- B8X / B9X: 30W 超频结冰 (Freeze) ----------------
        caps.supportsFreeze -> {
            val freeze = snapshot.freezeOn
            val tierOk = snapshot.powerTier == 2
            LiquidGlassCard(
                backdrop = backdrop,
                refresh = refresh,
                cornerRadius = 28.dp,
                tintTop = if (freeze) Color(0x559A6BFF) else null,
                tintBottom = if (freeze) Color(0x225CE1FF) else null,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(CoolerIcons.Bolt, palette.accent, size = 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        MiuixText(
                            text = "超频控制 · 超频结冰",
                            color = palette.onGlass,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        MiuixText(
                            text = "30W PD 满功率运行",
                            color = palette.onGlassSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (freeze) TagChip(text = "结冰中", color = palette.accentSecondary, filled = true)
                }
                Spacer(Modifier.height(10.dp))
                MiuixText(
                    text = if (freeze) {
                        "冷面正在急速结冰：过冷保护已临时关闭，请勿长时间使用；干燥时可在冷面滴少量水便于结冰。"
                    } else {
                        "开启后持续最高功率运行并临时关闭过冷保护，冷面温度可低至约 -9°C。需要 30W PD 供电（当前 ${snapshot.powerTierLabel.ifEmpty { "未知" }}）。"
                    },
                    color = palette.onGlassSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (freeze) {
                        GlassActionButton(
                            text = "退出结冰",
                            onClick = { vm.action("setFreeze") { put("enabled", false) } },
                            backdrop = backdrop,
                            refresh = refresh,
                            modifier = Modifier.weight(1f),
                            accent = Color(0xFF5B7CFF),
                        )
                    } else {
                        GlassActionButton(
                            text = if (connected) "开启超频结冰" else "先连接散热器",
                            onClick = {
                                if (!connected) onOpenScan() else onRequestFreeze()
                            },
                            backdrop = backdrop,
                            refresh = refresh,
                            modifier = Modifier.weight(1f),
                            enabled = !connected || (tierOk && caps.supportsFreeze),
                            accent = Color(0xFF6B5BFF),
                        )
                    }
                    if (!tierOk) {
                        TagChip(
                            text = "需 30W PD",
                            color = palette.warning,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
            }
        }

        // ---------------- B5 / B5 Pro / B5X: one-key overclock ----------------
        code.startsWith("b5") -> {
            val oc = snapshot.runMode == 2
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(CoolerIcons.Bolt, palette.accent, size = 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        MiuixText("超频控制 · 极寒超频", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        MiuixText(
                            "冷量 ${formatB5Voltage(caps.overclockCold ?: 173)} / 风速 ${formatB5Voltage(caps.overclockWind ?: 134)}",
                            color = palette.onGlassSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (oc) TagChip("超频中", palette.accentSecondary, filled = true)
                    else if (snapshot.overclockUsable) TagChip("可超频", palette.success)
                    else TagChip("需高功率", palette.warning)
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassActionButton(
                        text = if (oc) "超频中 · 点击刷新" else "一键超频",
                        onClick = { vm.action("setB5Overclock") },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = Color(0xFF4B6BFF),
                    )
                    GlassActionButton(
                        text = "恢复智能",
                        onClick = { vm.action("setSmartPreset") { put("index", 0) } },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.accentSecondary,
                    )
                }
            }
        }

        // ---------------- B6 / B6X: overclock boolean ----------------
        caps.fixedIsOverclock -> {
            val oc = snapshot.runMode == 2
            val wind = caps.fanMax
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(CoolerIcons.Bolt, palette.accent, size = 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        MiuixText("超频控制 · 超频模式", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        MiuixText(
                            "风速上限 $wind RPM · 冷量 ${if (wind >= 5500) 200 else (caps.overclockCold ?: 178)}",
                            color = palette.onGlassSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (oc) TagChip("超频中", palette.accentSecondary, filled = true)
                    else if (snapshot.overclockUsable) TagChip("可超频", palette.success)
                    else TagChip("需 20W+", palette.warning)
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassActionButton(
                        text = "开启超频",
                        onClick = {
                            vm.action("setB6Overclock") {
                                put("wind", wind)
                                put("overclock", true)
                            }
                        },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = Color(0xFF4B6BFF),
                    )
                    GlassActionButton(
                        text = "恢复手动",
                        onClick = {
                            vm.action("setB6Overclock") {
                                put("wind", wind)
                                put("overclock", false)
                            }
                        },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.accentSecondary,
                    )
                }
            }
        }

        // ---------------- B7 / B7X: 极强 preset ----------------
        code.startsWith("b7") -> {
            val last = caps.fixedPresets.lastOrNull()
            val active = snapshot.runMode == 1 && last != null && snapshot.coldLevel >= last.cold
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(CoolerIcons.Bolt, palette.accent, size = 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        MiuixText("超频控制 · 满功率", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        MiuixText(
                            if (last != null) "一键切换到最高冷量预设「${last.name}」${last.cold}" else "切换到最高冷量预设",
                            color = palette.onGlassSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (active) TagChip("满功率", palette.accentSecondary, filled = true)
                    else if (snapshot.overclockUsable) TagChip("可超频", palette.success)
                    else TagChip("需 20W+", palette.warning)
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassActionButton(
                        text = if (last != null) "一键${last.name}" else "不支持",
                        onClick = { if (last != null) vm.action("setFixedPreset") { put("index", last.index) } },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        enabled = last != null,
                        accent = Color(0xFF4B6BFF),
                    )
                    GlassActionButton(
                        text = "恢复智能",
                        onClick = { vm.action("setSmartPreset") { put("index", 0) } },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.accentSecondary,
                    )
                }
            }
        }

        // ---------------- B3: max fan level ----------------
        code == "b3" -> {
            val level = snapshot.windSetpoint
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(CoolerIcons.Bolt, palette.accent, size = 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        MiuixText("超频控制 · 火力全开", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        MiuixText("风扇档位 ${caps.fanMin}–${caps.fanMax} · 当前 $level", color = palette.onGlassSecondary, fontSize = 12.sp)
                    }
                    if (level >= caps.fanMax - 2) TagChip("满档", palette.accentSecondary, filled = true)
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassActionButton(
                        text = "火力全开（${caps.fanMax}）",
                        onClick = { vm.action("setB3Fan") { put("level", caps.fanMax) } },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = Color(0xFF4B6BFF),
                    )
                    GlassActionButton(
                        text = "恢复低速",
                        onClick = { vm.action("setB3Fan") { put("level", caps.fanMin) } },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.accentSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickPresetCard(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot?.capabilities ?: return
    val smart = caps.smartPresets
    val fixed = caps.fixedPresets
    if (smart.isEmpty() && fixed.isEmpty()) return
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("快捷预设", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            MiuixText(
                text = "一键切换散热档位",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (smart.isNotEmpty()) {
            MiuixText("智能变频", color = palette.onGlassSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            PresetLayout(smart.size) { i, pillModifier ->
                val p = smart[i]
                val selected = isSmartPresetSelected(snapshot, p)
                PresetPill(
                    title = p.name,
                    subtitle = if (caps.voltageSemantics) {
                        "冷量 ${formatB5Voltage(p.cold)}"
                    } else {
                        "冷量 ${p.cold}"
                    },
                    subtitle2 = if (caps.voltageSemantics) {
                        "风速 ${formatB5Voltage(p.wind)}"
                    } else {
                        "${p.wind} RPM"
                    },
                    selected = selected,
                    palette = palette,
                    onClick = { vm.action("setSmartPreset") { put("index", p.index) } },
                    modifier = pillModifier,
                )
            }
            if (fixed.isNotEmpty()) Spacer(Modifier.height(10.dp))
        }
        if (fixed.isNotEmpty()) {
            MiuixText("固定功率", color = palette.onGlassSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            PresetLayout(fixed.size) { i, pillModifier ->
                val p = fixed[i]
                val selected = snapshot.runMode == 1 && snapshot.coldLevel == p.cold
                PresetPill(
                    title = p.name,
                    subtitle = "冷量 ${p.cold}",
                    subtitle2 = p.wind?.let { "$it RPM" },
                    selected = selected,
                    palette = palette,
                    onClick = { vm.action("setFixedPreset") { put("index", p.index) } },
                    modifier = pillModifier,
                )
            }
        }
    }
}

/**
 * Equal-width preset grid:
 * - up to 3 items: a single row, every pill `weight(1f)` (3 columns fill the width
 *   without ever wrapping into 2+1);
 * - more than 3 items: at most 2 per row so a 4th item never ends up alone as 3+1.
 * Rows use intrinsic minimum height so all pills in a row share the exact same height.
 */
@Composable
private fun PresetLayout(
    count: Int,
    content: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    if (count <= 3) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            repeat(count) { i ->
                content(i, Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var start = 0
            while (start < count) {
                val end = minOf(start + 2, count)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (i in start until end) {
                        content(i, Modifier.weight(1f).fillMaxHeight())
                    }
                    // Keep a lone last item at half width, aligned with the columns above.
                    if (end - start == 1) Spacer(Modifier.weight(1f))
                }
                start = end
            }
        }
    }
}

@Composable
private fun PresetPill(
    title: String,
    subtitle: String,
    selected: Boolean,
    palette: GlassPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle2: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val bg = if (selected) palette.accent else palette.subtleFill
    val fg = if (selected) Color.White else palette.onGlass
    val sub = if (selected) Color.White.copy(alpha = 0.82f) else palette.onGlassSecondary
    val shape = remember { SmoothCornerShape(16.dp) }
    val numericStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    Column(
        modifier = modifier
            .pressFeedback(interaction)
            .smoothSurface(
                shape = shape,
                fill = bg,
                borderWidth = if (selected) 0.dp else 1.dp,
                borderColor = palette.subtleBorder,
            )
            .then(
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                ) {
                    haptic()
                    onClick()
                }
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        // Line 1: tier name on the left, cooling capacity right-aligned.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiuixText(
                title,
                color = fg,
                fontSize = 13.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.weight(1f))
            MiuixText(
                subtitle,
                color = sub,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                style = numericStyle,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (subtitle2 != null) {
            // Line 2: fan speed, tight 2dp below.
            Spacer(Modifier.height(2.dp))
            MiuixText(
                subtitle2,
                color = sub,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                style = numericStyle,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun EntryRow(
    title: String,
    subtitle: String,
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    value: String,
    palette: GlassPalette,
    onClick: () -> Unit,
    showDivider: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressFeedback(interaction, pressedScale = 0.975f)
                .clickable(interactionSource = interaction, indication = null) {
                    haptic()
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GIcon(icon, palette.accent, size = 22.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                MiuixText(title, color = palette.onGlass, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                MiuixText(subtitle, color = palette.onGlassSecondary, fontSize = 11.sp, maxLines = 1)
            }
            if (value.isNotEmpty()) {
                MiuixText(value, color = palette.onGlassSecondary, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.width(4.dp))
            }
            GIcon(MiuixIcons.Symbol.Next, palette.onGlassSecondary.copy(alpha = 0.6f), size = 16.dp)
        }
        if (showDivider) {
            Spacer(
                Modifier
                    .padding(horizontal = 14.dp)
                    .height(1.dp)
                    .fillMaxWidth()
                    .background(palette.onGlass.copy(alpha = 0.06f))
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Cold-start dedicated "connect device" landing page (snapshot == null)
// ---------------------------------------------------------------------------

@Composable
private fun ConnectLandingPage(
    vm: B9xViewModel,
    linkState: LinkState,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    phase: () -> Float,
    listState: LazyListState,
    contentTop: Dp,
    contentBottom: Dp,
    onInlineScan: () -> Unit,
) {
    val scanning by vm.scanning.collectAsState()
    val scanned by vm.scanned.collectAsState()
    val scanError by vm.scanError.collectAsState()
    val connectingMac by vm.connectingMac.collectAsState()
    val connecting = linkState == LinkState.CONNECTING
    val scanningActive = scanning && linkState == LinkState.DISCONNECTED

    // Leaving the unconnected page (navigation / connection / demo) stops any scan.
    DisposableEffect(Unit) {
        onDispose { vm.stopScan() }
    }
    LaunchedEffect(linkState) {
        if (linkState != LinkState.DISCONNECTED) vm.stopScan()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "connect-card") {
            LiquidGlassCard(
                backdrop = backdrop,
                refresh = refresh,
                cornerRadius = 32.dp,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                shadowAlpha = 0.22f,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CoolerTurbine(
                        phase = phase,
                        modifier = Modifier.size(124.dp),
                        size = 124.dp,
                        scanning = scanningActive,
                        idleSpin = true,
                        accentA = palette.accent,
                        accentB = palette.accentSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiuixText(
                            text = when {
                                connecting -> "正在连接散热器…"
                                scanningActive -> "正在扫描附近散热器…"
                                scanned.isNotEmpty() -> "发现 ${scanned.size} 台散热器"
                                else -> "扫描附近散热器"
                            },
                            color = palette.onGlass,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (scanningActive) {
                            TagChip("扫描中", palette.accent, filled = true)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    MiuixText(
                        text = if (scanningActive && scanned.isEmpty()) {
                            "请确认散热器已开机，并靠近手机"
                        } else {
                            "支持全系 10 款飞智散热器（B3 / B5 系 / B6 系 / B7 系 / B8X / B9X）"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    when {
                        connecting -> {
                            GlassActionButton(
                                text = "取消连接",
                                onClick = { vm.disconnect() },
                                backdrop = backdrop,
                                refresh = refresh,
                                modifier = Modifier.fillMaxWidth(),
                                accent = palette.danger,
                            )
                        }
                        scanningActive -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassActionButton(
                                    text = "重新扫描",
                                    onClick = onInlineScan,
                                    backdrop = backdrop,
                                    refresh = refresh,
                                    modifier = Modifier.weight(1f),
                                )
                                GlassActionButton(
                                    text = "停止",
                                    onClick = { vm.stopScan() },
                                    backdrop = backdrop,
                                    refresh = refresh,
                                    modifier = Modifier.width(92.dp),
                                    accent = palette.accentSecondary,
                                    compact = true,
                                )
                            }
                        }
                        else -> {
                            GlassActionButton(
                                text = "扫描附近散热器",
                                onClick = onInlineScan,
                                backdrop = backdrop,
                                refresh = refresh,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    scanError?.let { message ->
                        Spacer(Modifier.height(10.dp))
                        MiuixText(
                            text = message,
                            color = palette.danger,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (scanned.isNotEmpty()) {
            item(key = "connect-device-list") {
                LiquidGlassCard(
                    backdrop = backdrop,
                    refresh = refresh,
                    cornerRadius = 28.dp,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MiuixText(
                            text = "附近的散热器",
                            color = palette.onGlass,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TagChip("${scanned.size} 台", palette.accent)
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        scanned.forEach { device ->
                            ScanDeviceRow(
                                device = device,
                                connecting = connectingMac == device.mac,
                                palette = palette,
                                onClick = { vm.connectTo(device) },
                            )
                        }
                    }
                }
            }
        }

        item(key = "demo-entry") {
            val interaction = remember { MutableInteractionSource() }
            val haptic = rememberHaptic()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp)
                    .pressFeedback(interaction, pressedScale = 0.97f)
                    .clickable(interactionSource = interaction, indication = null) {
                        haptic()
                        vm.startDemo(vm.demoModel.value, vm.demoTier.value)
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixText(
                    text = "暂无设备？体验离线演示模式",
                    color = palette.onGlassSecondary.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }
    }
}
