package com.cooler.overclock.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.formatB5Voltage
import com.cooler.overclock.core.isSmartPresetSelected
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
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text as MiuixText

@Composable
fun ModesScreen(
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
            screenTitle = "散热模式",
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
    val tabs = caps.modeTabs.ifEmpty { listOf("智能") }
    var tab by remember(snapshot.modelCode) {
        mutableIntStateOf(caps.tabIndexForRunMode(snapshot.runMode))
    }
    var lastRunMode by remember(snapshot.modelCode) { mutableStateOf(snapshot.runMode) }
    LaunchedEffect(snapshot.runMode, snapshot.modelCode) {
        if (snapshot.runMode != lastRunMode) {
            lastRunMode = snapshot.runMode
            tab = caps.tabIndexForRunMode(snapshot.runMode)
        }
    }
    val runMode = caps.modeTabRunModes.getOrNull(tab) ?: 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GlassSegmentedControl(
            options = tabs,
            selectedIndex = tab.coerceIn(0, tabs.lastIndex),
            onSelect = { tab = it },
            backdrop = backdrop,
            refresh = refresh,
        )

        when {
            caps.modelCode == "b3" -> B3FanPanel(vm, snapshot, palette, backdrop, refresh)
            runMode == 0 -> SmartPanel(vm, snapshot, palette, backdrop, refresh)
            runMode == 1 -> FixedPanel(vm, snapshot, palette, backdrop, refresh)
            runMode == 2 -> B5OverclockPanel(vm, snapshot, palette, backdrop, refresh)
            runMode == 4 -> CustomCurvePanel(vm, snapshot, palette, backdrop, refresh)
            runMode == 3 -> ExpertPanel(vm, snapshot, palette, backdrop, refresh)
            else -> SmartPanel(vm, snapshot, palette, backdrop, refresh)
        }

        if (caps.supportsQuickSwitch) {
            QuickSwitchCard(vm, snapshot, palette, backdrop, refresh)
        }
    }
}

@Composable
private fun SmartPanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot.capabilities
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("智能变频", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (snapshot.runMode == 0) TagChip("运行中", palette.accent, filled = true)
        }
        Spacer(Modifier.height(4.dp))
        MiuixText(
            "设备根据冷面温度自动调节制冷与风速；切到极寒档需要更高供电功率。",
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(12.dp))
        if (caps.smartPresets.isEmpty()) {
            MiuixText("此型号没有可选的智能预设。", color = palette.onGlassSecondary, fontSize = 13.sp)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                caps.smartPresets.forEach { p ->
                    val selected = isSmartPresetSelected(snapshot, p)
                    OptionRow(
                        title = p.name,
                        subtitle = if (caps.voltageSemantics) {
                            "目标 ${p.targetTemp}°C · 风速 ${formatB5Voltage(p.wind)} · 冷量 ${formatB5Voltage(p.cold)}"
                        } else {
                            "目标 ${p.targetTemp}°C · 风速 ${p.wind} RPM · 冷量 ${p.cold}"
                        },
                        selected = selected,
                        palette = palette,
                        onClick = { vm.action("setSmartPreset") { put("index", p.index) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun B5OverclockPanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot.capabilities
    val oc = snapshot.runMode == 2
    val defaultCold = caps.overclockCold ?: 173
    val wind = snapshot.windLevelOverclock.takeIf { it > 0 } ?: caps.overclockWind ?: 134
    var selectedCold by remember(snapshot.modelCode) {
        mutableIntStateOf(
            snapshot.coldLevelOverclock.takeIf { it in caps.overclockColdValues }
                ?: snapshot.coldLevel.takeIf { it in caps.overclockColdValues }
                ?: defaultCold
        )
    }
    // Echo the device's current overclock-slot cold level whenever a status
    // frame reports it (e.g. after applying 5.0V and navigating away and back).
    LaunchedEffect(snapshot.modelCode, snapshot.coldLevelOverclock) {
        val reported = snapshot.coldLevelOverclock
        if (reported in caps.overclockColdValues) selectedCold = reported
    }
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("超频模式", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (oc) TagChip("运行中", palette.accentSecondary, filled = true)
            else if (snapshot.overclockUsable) TagChip("可超频", palette.success)
            else TagChip("需高功率", palette.warning)
        }
        Spacer(Modifier.height(4.dp))
        MiuixText(
            "一键将制冷与风速拉至超频档：冷量 ${formatB5Voltage(selectedCold)} / 风速 ${formatB5Voltage(wind)}。需要更高供电功率（20W / 30W 适配器）。",
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        if (caps.overclockColdValues.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                caps.overclockColdValues.forEach { v ->
                    ChipButton(
                        text = "冷量档 ${formatB5Voltage(v)}",
                        selected = selectedCold == v,
                        palette = palette,
                        onClick = {
                            selectedCold = v
                            vm.action("setB5Overclock") { put("cold", v) }
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassActionButton(
                text = if (oc) "再次应用 · 冷 ${formatB5Voltage(selectedCold)}"
                else "开启超频（冷 ${formatB5Voltage(selectedCold)}）",
                onClick = { vm.action("setB5Overclock") { put("cold", selectedCold) } },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.weight(1.3f),
                accent = Color(0xFF4B6BFF),
            )
            GlassActionButton(
                text = "返回智能",
                onClick = { vm.action("setSmartPreset") { put("index", 0) } },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.weight(1f),
                accent = palette.accentSecondary,
            )
        }
    }
}

@Composable
private fun FixedPanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot.capabilities
    val initialCold = if (snapshot.coldLevel > 0) snapshot.coldLevel else caps.coldPresets.firstOrNull() ?: 155
    var cold by remember(snapshot.modelCode) { mutableIntStateOf(initialCold) }
    var coldTouched by remember(snapshot.modelCode) { mutableStateOf(false) }
    var wind by remember(snapshot.modelCode) {
        mutableFloatStateOf(
            snapshot.windSetpoint.toFloat().takeIf { it >= caps.fanMin && it <= caps.fanMax }
                ?: ((caps.fanMin + caps.fanMax) / 2f)
        )
    }
    var windTouched by remember(snapshot.modelCode) { mutableStateOf(false) }

    // Device pushes a 1 Hz status frame: never overwrite a control the user is editing.
    LaunchedEffect(snapshot.modelCode, snapshot.coldLevel, caps.coldPresets) {
        if (!coldTouched && snapshot.coldLevel > 0) cold = snapshot.coldLevel
    }
    LaunchedEffect(snapshot.modelCode, snapshot.windSetpoint, caps.fanMin, caps.fanMax) {
        if (!windTouched) {
            val w = snapshot.windSetpoint.toFloat()
            if (w >= caps.fanMin && w <= caps.fanMax) wind = w
        }
    }

    if (!caps.fixedSupported) {
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            MiuixText("此型号不支持固定功率模式。", color = palette.onGlassSecondary, fontSize = 13.sp)
        }
        return
    }

    // ---- B5 family: manual voltage / level semantics ----
    if (caps.voltageSemantics) {
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText("手动调节", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (snapshot.runMode == 1) TagChip("运行中", palette.accent, filled = true)
            }
            Spacer(Modifier.height(4.dp))
            MiuixText(
                "风速档位 ${formatB5Voltage(caps.fanMin)}–${formatB5Voltage(caps.fanMax)}（当前 ${formatB5Voltage(snapshot.windSetpoint)}）· 制冷固定 ${formatB5Voltage(caps.regularCold ?: 115)}",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            Slider(
                value = wind.coerceIn(caps.fanMin.toFloat(), caps.fanMax.toFloat()),
                onValueChange = { wind = it; windTouched = true },
                valueRange = caps.fanMin.toFloat()..caps.fanMax.toFloat(),
                steps = (caps.fanMax - caps.fanMin - 1).coerceAtLeast(0),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiuixText(formatB5Voltage(caps.fanMin), color = palette.onGlassSecondary, fontSize = 11.sp)
                MiuixText("风速 ${formatB5Voltage(wind.roundToInt())}", color = palette.onGlass, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                MiuixText(formatB5Voltage(caps.fanMax), color = palette.onGlassSecondary, fontSize = 11.sp)
            }
            Spacer(Modifier.height(12.dp))
            GlassActionButton(
                text = "应用手动风速 ${formatB5Voltage(wind.roundToInt())}",
                onClick = {
                    vm.action("setB5Manual") { put("wind", wind.roundToInt()) }
                    windTouched = false
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        return
    }

    // ---- B6 family: fixed + overclock manual ----
    if (caps.fixedIsOverclock) {
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText("手动固定", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (snapshot.runMode == 1) TagChip("运行中", palette.accent, filled = true)
            }
            Spacer(Modifier.height(4.dp))
            MiuixText(
                "风速 ${caps.fanMin}–${caps.fanMax} RPM · 手动冷量 ${caps.coldPresets.firstOrNull() ?: 125}",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            Slider(
                value = wind.coerceIn(caps.fanMin.toFloat(), caps.fanMax.toFloat()),
                onValueChange = { wind = it; windTouched = true },
                valueRange = caps.fanMin.toFloat()..caps.fanMax.toFloat(),
                steps = ((caps.fanMax - caps.fanMin) / caps.fanStep - 1).coerceAtLeast(0),
                modifier = Modifier.fillMaxWidth(),
            )
            MiuixText(
                "${wind.roundToInt()} RPM",
                color = palette.onGlass,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(12.dp))
            GlassActionButton(
                text = "应用手动 ${wind.roundToInt()} RPM",
                onClick = {
                    vm.action("setFixedManual") {
                        put("cold", caps.coldPresets.firstOrNull() ?: 125)
                        put("wind", wind.roundToInt())
                    }
                    windTouched = false
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        return
    }

    // ---- B7/B7X/B8X/B9X ----
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("固定功率", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (snapshot.runMode == 1) TagChip("运行中", palette.accent, filled = true)
        }
        if (caps.fixedPresets.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                caps.fixedPresets.forEach { p ->
                    val selected = snapshot.runMode == 1 && snapshot.coldLevel == p.cold
                    OptionRow(
                        title = p.name,
                        subtitle = buildString {
                            append("冷量 ${p.cold}")
                            if (p.wind != null) append(" · ${p.wind} RPM")
                        },
                        selected = selected,
                        palette = palette,
                        onClick = { vm.action("setFixedPreset") { put("index", p.index) } },
                    )
                }
            }
        }
        if (caps.fanSlider) {
            Spacer(Modifier.height(14.dp))
            MiuixText(
                "手动调节" + if (caps.regularCold != null) "（常规冷量 ${caps.regularCold} → 以下自定义）" else "",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            if (caps.coldPresets.isNotEmpty() && caps.regularCold != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    caps.coldPresets.forEach { c ->
                        val isSel = cold == c
                        ChipButton(
                            text = "冷量 $c",
                            selected = isSel,
                            palette = palette,
                            onClick = { cold = c; coldTouched = true },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Slider(
                value = wind.coerceIn(caps.fanMin.toFloat(), caps.fanMax.toFloat()),
                onValueChange = { wind = it; windTouched = true },
                valueRange = caps.fanMin.toFloat()..caps.fanMax.toFloat(),
                steps = ((caps.fanMax - caps.fanMin) / caps.fanStep - 1).coerceAtLeast(0),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiuixText("${caps.fanMin}", color = palette.onGlassSecondary, fontSize = 11.sp)
                MiuixText("风速 ${wind.roundToInt()} RPM", color = palette.onGlass, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                MiuixText("${caps.fanMax}", color = palette.onGlassSecondary, fontSize = 11.sp)
            }
            Spacer(Modifier.height(12.dp))
            GlassActionButton(
                text = "应用手动：冷量 $cold · 风速 ${wind.roundToInt()}",
                onClick = {
                    vm.action("setFixedManual") {
                        put("cold", cold)
                        put("wind", wind.roundToInt())
                    }
                    coldTouched = false
                    windTouched = false
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (caps.fixedDescription.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            MiuixText(caps.fixedDescription, color = palette.onGlassSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun B3FanPanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot.capabilities
    var level by remember(snapshot.modelCode) {
        mutableFloatStateOf(
            snapshot.windSetpoint.toFloat().takeIf { it >= caps.fanMin && it <= caps.fanMax } ?: caps.fanMin.toFloat()
        )
    }
    var levelTouched by remember(snapshot.modelCode) { mutableStateOf(false) }
    LaunchedEffect(snapshot.modelCode, snapshot.windSetpoint, caps.fanMin, caps.fanMax) {
        if (!levelTouched) {
            val v = snapshot.windSetpoint.toFloat()
            if (v >= caps.fanMin && v <= caps.fanMax) level = v
        }
    }
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        MiuixText("风扇档位", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        MiuixText(
            "蜂翼 2 Pro 支持 ${caps.fanMin}–${caps.fanMax} 档无级调节（当前 ${snapshot.windSetpoint}）。",
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(10.dp))
        Slider(
            value = level.coerceIn(caps.fanMin.toFloat(), caps.fanMax.toFloat()),
            onValueChange = { level = it; levelTouched = true },
            valueRange = caps.fanMin.toFloat()..caps.fanMax.toFloat(),
            steps = (caps.fanMax - caps.fanMin - 1).coerceAtLeast(0),
            modifier = Modifier.fillMaxWidth(),
        )
        MiuixText(
            "档位 ${level.roundToInt()}",
            color = palette.onGlass,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(12.dp))
        GlassActionButton(
            text = "应用档位 ${level.roundToInt()}",
            onClick = {
                vm.action("setB3Fan") { put("level", level.roundToInt()) }
                levelTouched = false
            },
            backdrop = backdrop,
            refresh = refresh,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CustomCurvePanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val defaultLevels = remember { listOf(5, 5, 5, 6, 7, 8, 8, 8, 8) }
    var levels by remember(snapshot.modelCode) {
        mutableStateOf(
            snapshot.customCurve.takeIf { it.size == 9 } ?: defaultLevels
        )
    }
    // Unsaved local edits must survive 0x51/curve read-backs until applied.
    var curveTouched by remember(snapshot.modelCode) { mutableStateOf(false) }
    var lastServer by remember(snapshot.modelCode) { mutableStateOf(snapshot.customCurve) }
    LaunchedEffect(snapshot.customCurve, curveTouched) {
        if (!curveTouched && snapshot.customCurve.size == 9 && snapshot.customCurve != lastServer) {
            lastServer = snapshot.customCurve
            levels = snapshot.customCurve
        }
    }
    val haptic = rememberHaptic()
    val temps = remember { listOf(-12, -9, -6, -3, 0, 3, 6, 9, 12) }

    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("自由变频曲线", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (snapshot.runMode == 4) TagChip("运行中", palette.accent, filled = true)
            Spacer(Modifier.weight(1f))
            GlassActionButton(
                text = "读取设备曲线",
                onClick = {
                    curveTouched = false
                    vm.action("requestCurve")
                },
                backdrop = backdrop,
                refresh = refresh,
                compact = true,
                accent = palette.accentSecondary,
            )
        }
        Spacer(Modifier.height(4.dp))
        MiuixText(
            "拖动 9 个温度点的档位（1–8），保存后设备进入自由变频模式；输入功率越高支持的档位越多。",
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(12.dp))

        // Draggable curve editor.
        CurveEditor(
            levels = levels,
            palette = palette,
            onChange = { idx, lv ->
                if (levels[idx] != lv) {
                    val copy = levels.toMutableList()
                    copy[idx] = lv
                    levels = copy
                    curveTouched = true
                }
            },
            onReleaseHaptic = haptic,
            modifier = Modifier.fillMaxWidth().height(230.dp),
        )
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            temps.forEach {
                MiuixText(
                    text = "$it°",
                    color = palette.onGlassSecondary,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        MiuixText(
            "当前曲线：" + levels.joinToString(" · "),
            color = palette.onGlass,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassActionButton(
                text = "恢复默认",
                onClick = {
                    levels = defaultLevels
                    curveTouched = true
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.weight(1f),
                accent = palette.accentSecondary,
            )
            GlassActionButton(
                text = "应用到设备",
                onClick = {
                    vm.action("setCustomCurve") {
                        put("levels", org.json.JSONArray(levels))
                    }
                    curveTouched = false
                },
                backdrop = backdrop,
                refresh = refresh,
                modifier = Modifier.weight(1.4f),
            )
        }
    }
}

/** Maps a canvas touch onto the 9-point curve editor's (index, level). */
private fun curvePointAt(
    pos: Offset,
    width: Float,
    height: Float,
    padL: Float,
    padR: Float,
    padT: Float,
    padB: Float,
): Pair<Int, Int> {
    val plotW = (width - padL - padR).coerceAtLeast(1f)
    val plotH = (height - padT - padB).coerceAtLeast(1f)
    val idx = (((pos.x - padL) / plotW) * 8f).roundToInt().coerceIn(0, 8)
    val norm = 1f - ((pos.y - padT) / plotH).coerceIn(0f, 1f)
    val lv = (1f + norm * 7f).roundToInt().coerceIn(1, 8)
    return idx to lv
}

@Composable
private fun CurveEditor(
    levels: List<Int>,
    palette: GlassPalette,
    onChange: (Int, Int) -> Unit,
    onReleaseHaptic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = palette.accent
    val accent2 = palette.accentSecondary
    val currentOnChange by rememberUpdatedState(onChange)
    val currentHaptic by rememberUpdatedState(onReleaseHaptic)
    // Drawing helpers are hoisted out of the draw callback so curves never
    // allocate Paint/Path/Brush objects per frame.
    val tickPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.LEFT
        }
    }
    val labelPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val curvePath = remember { Path() }
    val fillPath = remember { Path() }
    val points = remember { Array(9) { Offset.Zero } }
    val fillBrush = remember(accent, accent2) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.38f), accent2.copy(alpha = 0.06f)))
    }
    val lineBrush = remember(accent, accent2) {
        Brush.horizontalGradient(listOf(accent2, accent))
    }
    val density = LocalDensity.current
    val padLPx = with(density) { 22.dp.toPx() }
    val padRPx = with(density) { 12.dp.toPx() }
    val padTPx = with(density) { 16.dp.toPx() }
    val padBPx = with(density) { 14.dp.toPx() }
    Canvas(
        modifier = modifier
            .pointerInput(padLPx, padRPx, padTPx, padBPx) {
                detectTapGestures { pos ->
                    val (idx, lv) = curvePointAt(
                        pos, size.width.toFloat(), size.height.toFloat(),
                        padLPx, padRPx, padTPx, padBPx,
                    )
                    currentOnChange(idx, lv)
                }
            }
            .pointerInput(padLPx, padRPx, padTPx, padBPx) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val (idx, lv) = curvePointAt(
                            pos, size.width.toFloat(), size.height.toFloat(),
                            padLPx, padRPx, padTPx, padBPx,
                        )
                        currentOnChange(idx, lv)
                    },
                    onDragEnd = { currentHaptic() },
                    onDragCancel = { currentHaptic() },
                    onDrag = { change, _ ->
                        change.consume()
                        val (idx, lv) = curvePointAt(
                            change.position,
                            size.width.toFloat(),
                            size.height.toFloat(),
                            padLPx, padRPx, padTPx, padBPx,
                        )
                        currentOnChange(idx, lv)
                    },
                )
            },
    ) {
        val padL = 22.dp.toPx()
        val padR = 12.dp.toPx()
        val padT = 16.dp.toPx()
        val padB = 14.dp.toPx()
        val plotW = size.width - padL - padR
        val plotH = size.height - padT - padB
        fun xOf(i: Int) = padL + plotW * i / 8f
        fun yOf(level: Int) = padT + plotH * (1f - (level - 1) / 7f)

        // Grid lines 1..8.
        for (lv in 1..8) {
            val y = yOf(lv)
            drawLine(
                color = palette.onGlass.copy(alpha = if (lv % 2 == 0) 0.12f else 0.06f),
                start = Offset(padL, y),
                end = Offset(padL + plotW, y),
                strokeWidth = 1.dp.toPx(),
            )
            // small y-axis tick for even levels
            if (lv == 1 || lv == 4 || lv == 8) {
                tickPaint.color = palette.onGlassSecondary.copy(alpha = 0.8f).toArgb()
                tickPaint.textSize = 9.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(
                    "$lv",
                    4.dp.toPx(),
                    y + 3.dp.toPx(),
                    tickPaint,
                )
            }
        }
        for (i in 0..8) {
            drawLine(
                color = palette.onGlass.copy(alpha = 0.05f),
                start = Offset(xOf(i), padT),
                end = Offset(xOf(i), padT + plotH),
                strokeWidth = 1.dp.toPx(),
            )
        }

        // Smooth curve path.
        fun levelAt(i: Int): Int = levels.getOrElse(i) { 5 }.coerceIn(1, 8)
        curvePath.reset()
        fillPath.reset()
        for (i in 0..8) {
            points[i] = Offset(xOf(i), yOf(levelAt(i)))
        }
        curvePath.moveTo(points[0].x, points[0].y)
        fillPath.moveTo(points[0].x, padT + plotH)
        fillPath.lineTo(points[0].x, points[0].y)
        for (i in 1..8) {
            val prev = points[i - 1]
            val cur = points[i]
            val midX = (prev.x + cur.x) / 2f
            curvePath.cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            fillPath.cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
        }
        fillPath.lineTo(points[8].x, padT + plotH)
        fillPath.close()
        drawPath(path = fillPath, brush = fillBrush)
        drawPath(
            path = curvePath,
            brush = lineBrush,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
        )
        // Points + value labels.
        labelPaint.color = palette.onGlass.toArgb()
        labelPaint.textSize = 10.dp.toPx()
        for (i in 0..8) {
            val p = points[i]
            drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = p)
            drawCircle(color = accent, radius = 4.dp.toPx(), center = p)
            drawCircle(color = accent2.copy(alpha = 0.45f), radius = 9.dp.toPx(), center = p, style = Stroke(1.4.dp.toPx()))
            val lv = levelAt(i)
            drawContext.canvas.nativeCanvas.drawText(
                "$lv",
                p.x,
                (p.y - 11.dp.toPx()).coerceAtLeast(10.dp.toPx()),
                labelPaint,
            )
        }
    }
}

@Composable
private fun ExpertPanel(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val caps = snapshot.capabilities
    val tMin = caps.expertTargetMin ?: 0
    val tMax = caps.expertTargetMax ?: 20
    val wMin = caps.expertWindMin ?: caps.fanMin
    val wMax = caps.expertWindMax ?: caps.fanMax
    val cMax = caps.expertColdMax
    val isB9x = caps.modelCode == "b9x"

    var target by remember(snapshot.modelCode) {
        mutableFloatStateOf(
            snapshot.targetTemp.toFloat().takeIf { it >= tMin && it <= tMax } ?: ((tMin + tMax) / 2f)
        )
    }
    var wind by remember(snapshot.modelCode) {
        mutableFloatStateOf(
            snapshot.windSetpoint.toFloat().takeIf { it >= wMin && it <= wMax } ?: wMax.toFloat()
        )
    }
    var coldMax by remember(snapshot.modelCode) { mutableFloatStateOf((cMax ?: 184).toFloat()) }
    var targetTouched by remember(snapshot.modelCode) { mutableStateOf(false) }
    var windTouched by remember(snapshot.modelCode) { mutableStateOf(false) }
    var coldTouched by remember(snapshot.modelCode) { mutableStateOf(false) }

    // Never let the 1 Hz status frame overwrite values the user is adjusting.
    LaunchedEffect(snapshot.modelCode, snapshot.targetTemp, tMin, tMax) {
        if (!targetTouched) {
            val t = snapshot.targetTemp.toFloat()
            if (t >= tMin && t <= tMax) target = t
        }
    }
    LaunchedEffect(snapshot.modelCode, snapshot.windSetpoint, wMin, wMax) {
        if (!windTouched) {
            val w = snapshot.windSetpoint.toFloat()
            if (w >= wMin && w <= wMax) wind = w
        }
    }
    // Echo the device's real cold ceiling once an expert-mode status frame lands.
    LaunchedEffect(snapshot.coldLevel, snapshot.runMode, cMax) {
        if (!coldTouched && snapshot.runMode == 3 && snapshot.coldLevel in 1..(cMax ?: 184)) {
            coldMax = snapshot.coldLevel.toFloat()
        }
    }

    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixText("专家模式", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (snapshot.runMode == 3) TagChip("运行中", palette.accent, filled = true)
        }
        Spacer(Modifier.height(4.dp))
        MiuixText(
            if (isB9x) {
                "自定义目标温度、风扇上限与制冷上限，参数由设备闭环执行。"
            } else {
                "自定义目标温度与风扇上限，参数由设备闭环执行。"
            },
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(14.dp))

        LabeledSlider(
            label = "目标温度",
            valueText = "${target.roundToInt()}°C",
            value = target,
            onChange = { target = it; targetTouched = true },
            range = tMin.toFloat()..tMax.coerceAtLeast(tMin + 1).toFloat(),
            steps = (tMax - tMin - 1).coerceAtLeast(0),
            palette = palette,
        )

        LabeledSlider(
            label = "风扇上限",
            valueText = "${wind.roundToInt()} RPM",
            value = wind,
            onChange = { wind = it; windTouched = true },
            range = wMin.toFloat()..wMax.coerceAtLeast(wMin + 1).toFloat(),
            steps = ((wMax - wMin) / 100 - 1).coerceAtLeast(0),
            palette = palette,
        )

        if (isB9x && cMax != null) {
            LabeledSlider(
                label = "制冷上限",
                valueText = "${coldMax.roundToInt()}",
                value = coldMax,
                onChange = { coldMax = it; coldTouched = true },
                range = 1f..cMax.toFloat(),
                steps = 0,
                palette = palette,
            )
        }

        Spacer(Modifier.height(6.dp))
        GlassActionButton(
            text = "应用专家参数",
            onClick = {
                vm.action("setExpert") {
                    put("target", target.roundToInt())
                    put("wind", wind.roundToInt())
                    if (isB9x && cMax != null) put("cold", coldMax.roundToInt())
                }
                targetTouched = false
                windTouched = false
                coldTouched = false
            },
            backdrop = backdrop,
            refresh = refresh,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    onChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    palette: GlassPalette,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MiuixText(label, color = palette.onGlassSecondary, fontSize = 12.sp)
            MiuixText(valueText, color = palette.onGlass, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun QuickSwitchCard(
    vm: B9xViewModel,
    snapshot: Snapshot,
    palette: GlassPalette,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
) {
    val modes = buildList {
        add(0 to "智能")
        add(1 to "固定")
        if (snapshot.capabilities.supportsCustomCurve) add(4 to "自由")
    }
    val current = snapshot.quickSwitchMode
    LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
        MiuixText("快捷切换", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        MiuixText(
            "长按散热器电源键，在「当前模式」与「快捷切换模式」之间一键切换。",
            color = palette.onGlassSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modes.forEach { (mode, label) ->
                val isActiveRunMode = mode == snapshot.runMode
                ChipButton(
                    text = if (isActiveRunMode) "$label（当前）" else label,
                    selected = current == mode && !isActiveRunMode,
                    enabled = !isActiveRunMode && snapshot.connected,
                    palette = palette,
                    onClick = { vm.action("setQuickSwitch") { put("mode", mode) } },
                )
            }
        }
    }
}

@Composable
private fun OptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    palette: GlassPalette,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val shape = remember { SmoothCornerShape(18.dp) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(interaction, pressedScale = 0.97f)
            .smoothSurface(
                shape = shape,
                fill = if (selected) palette.accent.copy(alpha = 0.92f) else palette.subtleFill,
                borderWidth = if (selected) 0.dp else 1.dp,
                borderColor = palette.subtleBorder,
            )
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            MiuixText(
                text = title,
                color = if (selected) Color.White else palette.onGlass,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            MiuixText(
                text = subtitle,
                color = if (selected) Color.White.copy(alpha = 0.82f) else palette.onGlassSecondary,
                fontSize = 11.sp,
            )
        }
        if (selected) TagChip("已选择", Color.White.copy(alpha = 0.24f), filled = true)
    }
}

@Composable
private fun ChipButton(
    text: String,
    selected: Boolean,
    palette: GlassPalette,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val shape = remember { SmoothCornerShape(999.dp) }
    val chipBg = when {
        !enabled -> palette.subtleFill.copy(alpha = 0.45f)
        selected -> palette.accent
        else -> palette.subtleFill
    }
    MiuixText(
        text = text,
        color = when {
            !enabled -> palette.onGlassSecondary.copy(alpha = 0.55f)
            selected -> Color.White
            else -> palette.onGlass
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .then(if (enabled) Modifier.pressFeedback(interaction, pressedScale = 0.94f) else Modifier)
            .smoothSurface(
                shape = shape,
                fill = chipBg,
                borderWidth = if (selected) 0.dp else 1.dp,
                borderColor = palette.subtleBorder.copy(alpha = 0.75f),
            )
            .then(
                if (enabled) {
                    Modifier.clickable(interactionSource = interaction, indication = null) {
                        haptic()
                        onClick()
                    }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
