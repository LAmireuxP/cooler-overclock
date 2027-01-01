package com.cooler.overclock.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.LedEffectCap
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.ui.components.ColorWheelPicker
import com.cooler.overclock.ui.components.GlassActionButton
import com.cooler.overclock.ui.components.GlassSegmentedControl
import com.cooler.overclock.ui.components.LiquidGlassCard
import com.cooler.overclock.ui.components.LocalOverlaySurface
import com.cooler.overclock.ui.components.TagChip
import com.cooler.overclock.ui.components.overlayScrimColor
import com.cooler.overclock.ui.components.rememberOverlayFillBrush
import com.cooler.overclock.ui.components.rememberOverlayRimBrush
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.components.normalizeHexColorOrNull
import com.cooler.overclock.ui.components.parseHexColor
import com.cooler.overclock.ui.components.pressFeedback
import com.cooler.overclock.ui.components.rememberHaptic
import com.cooler.overclock.ui.components.sanitizeHexInput
import com.cooler.overclock.ui.theme.GlassPalette
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import kotlin.math.roundToInt
import org.json.JSONArray
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Physical LED palette: the twelve pure, fully saturated hues an addressable
 * WS2812B emitter can actually produce (official `LedActivity.java:238`
 * 8-colour palette first, then the extra cyan/spring-green/magenta tones used
 * by the firmware animations). These are **wire values**, not UI pastels: on a
 * linear-PWM RGB die `#FF0000` is pure red, not pink.
 */
private val LedPalette = listOf(
    "#FF0000", "#FF6A00", "#FFFF00", "#00FF00",
    "#00FFFF", "#0000FF", "#9A00FF", "#FF0080",
    "#0080FF", "#00FF80", "#FF00FF", "#FFFFFF",
)

/**
 * Default wire colours per effect. Only used before a real `0x51` read-back
 * arrives (or for "restore defaults"); the device's own colours always win.
 * Kept identical to `TurbineLedEngine`'s official defaults so the editor and
 * the home ring preview the same saturated colours.
 */
private fun defaultColorsFor(effect: LedEffectCap): List<String> {
    val n = effect.minColors.coerceIn(0, 8)
    if (n <= 0) return emptyList()
    val preferred = when (effect.id) {
        3 -> listOf("#FF0000")                                   // 流光 (HSV rainbow)
        11 -> listOf("#FFFFFF")                                  // 常亮 official white
        17 -> listOf("#FF0000", "#FF6A00")                       // 跳动 official pair
        19 -> listOf("#FF0000")                                  // 律动 single red
        16 -> listOf("#FF0000", "#FF6A00", "#FFFF00")            // 多色旋转 official 3
        5, 6, 4, 21 -> LedPalette                                // 呼吸/渐变/切换/碰撞
        else -> LedPalette
    }
    val out = ArrayList<String>()
    for (i in 0 until n.coerceAtLeast(1)) out.add(preferred.getOrElse(i) { LedPalette[i % LedPalette.size] })
    return out
}

/**
 * Display-only ordering for the LED effect chooser. The top five slots are
 * pinned to 变频旋转 (`0x0C`) → 赛博朋克 (`0x14`) → 多色旋转 (`0x10`) →
 * 流光 (`0x03`) → 常亮 (`0x0B`), skipping any that are absent for the current
 * model/mode. Every other effect keeps its original relative order. Pure so it
 * can be unit-tested without Compose.
 */
private val PinnedLedEffectOrder = listOf(0x0C, 0x14, 0x10, 0x03, 0x0B)

internal fun orderLedEffectsForDisplay(effects: List<LedEffectCap>): List<LedEffectCap> {
    if (effects.size <= 1) return effects
    val pinned = PinnedLedEffectOrder.mapNotNull { id -> effects.firstOrNull { it.id == id } }
    if (pinned.isEmpty()) return effects
    val pinnedSet = PinnedLedEffectOrder.toSet()
    return pinned + effects.filter { it.id !in pinnedSet }
}

/**
 * 律动 (`0x13`) colour mode 2 ("炫彩") is a firmware-built-in rainbow spectrum:
 * the free colour wheel and editable-colour tags must be hidden, even though
 * the `0x50` wire payload still carries one compliant colour slot.
 */
internal fun isRhythmColorfulMode(effect: LedEffectCap, colorMode: Int): Boolean =
    effect.supportsColorMode && colorMode == 2

/**
 * Whether the free colour editor (wheel, quick swatches, restore-defaults) is
 * visible for [effect] in the given [colorMode].
 */
internal fun isColorEditorVisible(effect: LedEffectCap, colorMode: Int): Boolean =
    effect.editableColors && effect.maxColors >= 1 && !isRhythmColorfulMode(effect, colorMode)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedScreen(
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
            screenTitle = "灯光效果",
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
    val effects = remember(caps.ledEffectsForCurrentMode) { orderLedEffectsForDisplay(caps.ledEffectsForCurrentMode) }

    var selectedId by remember(snapshot.modelCode) {
        mutableIntStateOf(snapshot.ledConfig?.effect?.takeIf { it != 0 } ?: snapshot.ledEffect)
    }
    var userPickedEffect by remember(snapshot.modelCode) { mutableStateOf(false) }
    // True once the user touched any editor field: background 0x51 read-backs
    // must never overwrite unsaved edits.
    var dirty by remember(snapshot.modelCode, selectedId) { mutableStateOf(false) }
    val selected = effects.firstOrNull { it.id == selectedId } ?: effects.firstOrNull() ?: LedEffectCap(-1, "", 0, 0, false, false, false)
    LaunchedEffect(snapshot.ledConfig?.effect, snapshot.ledEffect, snapshot.modelCode, effects) {
        if (!userPickedEffect) {
            val reported = snapshot.ledConfig?.effect?.takeIf { it != 0 } ?: snapshot.ledEffect
            if (reported != 0 && effects.any { it.id == reported }) selectedId = reported
        }
        // The current mode can shrink the available effect list (e.g. B9X
        // smart-only effects): align to the resolved fallback and drop edits.
        if (effects.isNotEmpty() && effects.none { it.id == selectedId }) {
            selectedId = selected.id
            dirty = false
        }
    }
    val choiceOnly = selected.choiceOnly

    var speed by remember { mutableStateOf("medium") }
    var brightness by remember { mutableFloatStateOf(80f) }
    var colors by remember { mutableStateOf<List<String>>(emptyList()) }
    var colorMode by remember { mutableIntStateOf(1) }
    var editSlot by remember { mutableIntStateOf(0) }
    // Index of the colour slot whose manual hex editor dialog is open; -1 = closed.
    var hexDialogSlot by remember { mutableIntStateOf(-1) }

    // Sync the editor from the device-reported config (0x51 readback), or use defaults.
    LaunchedEffect(snapshot.ledConfig, selectedId, snapshot.modelCode, hexDialogSlot) {
        if (dirty) return@LaunchedEffect
        // Keep the open hex editor (and its colours) untouched while the user
        // is typing; a read-back must never force-close or overwrite it.
        if (hexDialogSlot >= 0) return@LaunchedEffect
        val cfg = snapshot.ledConfig
        val eff = effects.firstOrNull { it.id == selectedId }
        if (cfg != null && cfg.effect == selectedId && !choiceOnly) {
            speed = cfg.speedLevel.ifEmpty { "medium" }
            brightness = cfg.brightness.coerceIn(20, 100).toFloat()
            colors = if (cfg.colors.isNotEmpty()) {
                cfg.colors.map { it.uppercase() }
            } else if (eff != null) defaultColorsFor(eff) else emptyList()
            colorMode = cfg.colorMode.takeIf { it == 1 || it == 2 } ?: 1
        } else if (eff != null && !eff.choiceOnly) {
            speed = "medium"
            brightness = 80f
            colors = defaultColorsFor(eff)
            colorMode = 1
        }
        editSlot = 0
        hexDialogSlot = -1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- master switch ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("灯光总开关", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    MiuixText(
                        text = when {
                            caps.ledCapability == "none" -> "此型号不支持灯效控制"
                            snapshot.lightOn -> "已开启 · ${snapshot.ledEffectName.ifEmpty { selected.name.ifEmpty { "未知效果" } }}"
                            else -> "已关闭"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                if (caps.ledCapability != "none") {
                    Switch(
                        checked = snapshot.lightOn,
                        onCheckedChange = { on -> vm.action("setLightPower") { put("enabled", on) } },
                        enabled = caps.supportsLedSwitch && snapshot.connected,
                    )
                }
            }
            if (caps.ledCapability == "switchOnly") {
                Spacer(Modifier.height(8.dp))
                MiuixText(
                    "此型号仅支持灯光总开关，具体灯效由设备机身按键切换。",
                    color = palette.onGlassSecondary,
                    fontSize = 12.sp,
                )
            }
        }

        if (!caps.hasLedEffects) return@Column

        // ---- effect chooser ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText("灯效", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                MiuixText(
                    "${effects.size} 种可用（随当前模式变化）",
                    color = palette.onGlassSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                effects.forEach { eff ->
                    val isSel = eff.id == selected.id
                    val interaction = remember { MutableInteractionSource() }
                    val haptic = rememberHaptic()
                    val chipShape = remember { SmoothCornerShape(999.dp) }
                    Row(
                        modifier = Modifier
                            .pressFeedback(interaction, pressedScale = 0.94f)
                            .smoothSurface(
                                shape = chipShape,
                                fill = if (isSel) palette.accent else palette.subtleFill,
                                borderWidth = if (isSel) 0.dp else 1.dp,
                                borderColor = palette.subtleBorder,
                            )
                            .clickable(interactionSource = interaction, indication = null) {
                                haptic()
                                userPickedEffect = true
                                dirty = false
                                selectedId = eff.id
                                if (eff.choiceOnly) {
                                    if (!snapshot.lightOn) vm.action("setLightPower") { put("enabled", true) }
                                    vm.action("setLedEffectOnly") { put("effect", eff.id) }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiuixText(
                            text = eff.name,
                            color = if (isSel) Color.White else palette.onGlass,
                            fontSize = 12.5.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            if (choiceOnly) {
                Spacer(Modifier.height(8.dp))
                MiuixText(
                    text = if (selected.id == 20) {
                        "「赛博朋克」为散热器固件内置的赛博频闪灯效，不支持调节颜色、速度与亮度，点选即刻生效${if (!snapshot.lightOn) "（灯光关闭时会自动先开启）" else ""}。"
                    } else {
                        "「${selected.name}」为设备内置选择型灯效，点选即生效，无需额外参数${if (!snapshot.lightOn) "；灯光关闭时会自动先开启灯光" else ""}。"
                    },
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }

        // ---- effect detail editor ----
        if (!choiceOnly) {
            val isRhythmColorful = isRhythmColorfulMode(selected, colorMode)
            val colorEditorVisible = isColorEditorVisible(selected, colorMode)
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MiuixText(selected.name, color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    if (isRhythmColorful) {
                        TagChip(text = "内置炫彩", color = palette.accentSecondary)
                    } else {
                        TagChip(
                            text = "颜色 ${selected.minColors}–${selected.maxColors}",
                            color = palette.accent,
                        )
                        if (selected.editableColors) {
                            Spacer(Modifier.width(6.dp))
                            TagChip(text = "可调色", color = palette.success)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                if (selected.supportsSpeed) {
                    MiuixText("速度", color = palette.onGlassSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    val speedOptions = listOf("慢", "中", "快")
                    GlassSegmentedControl(
                        options = speedOptions,
                        selectedIndex = when (speed) { "slow" -> 0; "fast" -> 2; else -> 1 },
                        onSelect = { speed = listOf("slow", "medium", "fast")[it]; dirty = true },
                        backdrop = backdrop,
                        refresh = refresh,
                        accent = palette.accentSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                MiuixText("亮度 ${brightness.roundToInt()}%", color = palette.onGlassSecondary, fontSize = 12.sp)
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it; dirty = true },
                    valueRange = 20f..100f,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))

                if (selected.supportsColorMode) {
                    MiuixText("律动色彩", color = palette.onGlassSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    GlassSegmentedControl(
                        options = listOf("单色", "炫彩"),
                        selectedIndex = if (colorMode == 2) 1 else 0,
                        onSelect = {
                            colorMode = if (it == 1) 2 else 1
                            if (colorMode == 2) hexDialogSlot = -1
                            dirty = true
                        },
                        backdrop = backdrop,
                        refresh = refresh,
                        accent = palette.accentSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                if (colorEditorVisible) {
                    val multiColor = selected.maxColors > 1
                    if (multiColor) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MiuixText(
                                "颜色 ${colors.size}/${selected.maxColors}",
                                color = palette.onGlassSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (colors.size > selected.minColors) {
                                SmallChip("− 减少", palette, outlineOnly = true) {
                                    if (colors.isNotEmpty()) {
                                        colors = colors.dropLast(1)
                                        if (editSlot >= colors.size) editSlot = (colors.size - 1).coerceAtLeast(0)
                                        dirty = true
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            if (colors.size < selected.maxColors) {
                                SmallChip("＋ 增加", palette) {
                                    if (colors.size < selected.maxColors) {
                                        colors = colors + LedPalette[colors.size % LedPalette.size]
                                        editSlot = colors.lastIndex
                                        dirty = true
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        // Color slots (1..8).
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            colors.forEachIndexed { idx, hex ->
                                val c = parseHexColor(hex) ?: Color.Gray
                                val sel = idx == editSlot
                                Box(
                                    modifier = Modifier
                                        .size(if (sel) 38.dp else 32.dp)
                                        .clip(CircleShape)
                                        .background(c)
                                        .border(
                                            width = if (sel) 2.5.dp else 1.dp,
                                            color = if (sel) palette.onGlass else Color.White.copy(alpha = 0.5f),
                                            shape = CircleShape,
                                        )
                                        .clickable { editSlot = idx },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MiuixText(
                                        "${idx + 1}",
                                        color = if (c.luminanceCompat() > 0.6f) Color.Black else Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    // Free HSV colour wheel dock (16.7M colours) + quick pure-colour row.
                    val slotIndex = editSlot.coerceIn(0, (colors.size - 1).coerceAtLeast(0))
                    val currentHex = (colors.getOrNull(slotIndex) ?: "#FFFFFF").uppercase()
                    val updateSlotColor: (String) -> Unit = { hex ->
                        if (colors.isNotEmpty()) {
                            val copy = colors.toMutableList()
                            val i = editSlot.coerceIn(0, copy.lastIndex)
                            if (!copy[i].equals(hex, ignoreCase = true)) {
                                copy[i] = hex
                                colors = copy
                                dirty = true
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .smoothSurface(
                                shape = remember { SmoothCornerShape(24.dp) },
                                fill = palette.subtleFill,
                                borderWidth = 1.dp,
                                borderColor = palette.subtleBorder,
                            )
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MiuixText(
                                if (multiColor) "自由调色 · 第 ${slotIndex + 1} 色" else "自由调色",
                                color = palette.onGlass,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            val hexInteraction = remember { MutableInteractionSource() }
                            val hexHaptic = rememberHaptic()
                            Row(
                                modifier = Modifier
                                    .pressFeedback(hexInteraction, pressedScale = 0.93f)
                                    .smoothSurface(
                                        shape = remember { SmoothCornerShape(999.dp) },
                                        fill = if (palette.dark) Color.White.copy(alpha = 0.09f)
                                        else Color.White.copy(alpha = 0.62f),
                                        borderWidth = 1.dp,
                                        borderColor = palette.accent.copy(alpha = 0.32f),
                                    )
                                    .clickable(interactionSource = hexInteraction, indication = null) {
                                        hexHaptic()
                                        hexDialogSlot = slotIndex
                                    }
                                    .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(parseHexColor(currentHex) ?: Color.White)
                                        .border(
                                            width = 1.dp,
                                            color = palette.onGlass.copy(alpha = 0.25f),
                                            shape = CircleShape,
                                        )
                                )
                                Spacer(Modifier.width(6.dp))
                                MiuixText(
                                    text = currentHex,
                                    color = palette.onGlass,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Spacer(Modifier.width(4.dp))
                                MiuixText(
                                    text = "✎",
                                    color = palette.accent,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        ColorWheelPicker(
                            selectedHex = currentHex,
                            onColorChange = { hex -> updateSlotColor(hex) },
                            wheelSize = 196.dp,
                        )
                        Spacer(Modifier.height(10.dp))
                        MiuixText(
                            "点击或拖动色轮自由取色（V=1 全饱和，亮度由上方滑块控制）",
                            color = palette.onGlassSecondary,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        // 12 quick pure colours, two compact centred rows of 6.
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            LedPalette.chunked(6).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { hex ->
                                        val c = parseHexColor(hex) ?: Color.Gray
                                        val active = currentHex.equals(hex, ignoreCase = true)
                                        val dotInteraction = remember { MutableInteractionSource() }
                                        val dotHaptic = rememberHaptic()
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .pressFeedback(dotInteraction, pressedScale = 0.88f)
                                                .clip(CircleShape)
                                                .background(c)
                                                .border(
                                                    width = if (active) 2.dp else 1.dp,
                                                    color = if (active) palette.onGlass else Color.White.copy(alpha = 0.55f),
                                                    shape = CircleShape,
                                                )
                                                .clickable(
                                                    interactionSource = dotInteraction,
                                                    indication = null,
                                                ) {
                                                    dotHaptic()
                                                    updateSlotColor(hex)
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallChip("恢复默认颜色", palette, outlineOnly = true) {
                            colors = defaultColorsFor(selected)
                            editSlot = 0
                            dirty = true
                        }
                        SmallChip("同步设备灯效", palette, outlineOnly = true) {
                            dirty = false
                            vm.action("requestLedSync")
                        }
                    }
                } else if (isRhythmColorful) {
                    Spacer(Modifier.height(4.dp))
                    MiuixText(
                        "炫彩律动采用设备内置彩虹频谱，不支持单独调色，仅可调节亮度。",
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    SmallChip("同步设备灯效", palette, outlineOnly = true) {
                        dirty = false
                        vm.action("requestLedSync")
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    MiuixText(
                        if (selected.supportsSpeed) {
                            "此灯效配色由设备内置，仅可调节速度与亮度。"
                        } else {
                            "此灯效配色由设备内置，仅可调节亮度。"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    SmallChip("同步设备灯效", palette, outlineOnly = true) {
                        dirty = false
                        vm.action("requestLedSync")
                    }
                }

                Spacer(Modifier.height(14.dp))
                GlassActionButton(
                    text = "应用灯效 · ${selected.name}",
                    onClick = {
                        val sendColors = if (colors.isNotEmpty()) colors else defaultColorsFor(selected)
                        if (!snapshot.lightOn) vm.action("setLightPower") { put("enabled", true) }
                        dirty = false
                        vm.action("setLedConfig") {
                            put("effect", selected.id)
                            if (selected.supportsSpeed) put("speed", speed)
                            put("brightness", brightness.roundToInt())
                            put("colors", JSONArray(sendColors))
                            if (selected.supportsColorMode) put("colorMode", colorMode)
                        }
                    },
                    backdrop = backdrop,
                    refresh = refresh,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = snapshot.connected && (isRhythmColorful || (colors.size >= selected.minColors &&
                        if (selected.maxColors > 0) colors.size <= selected.maxColors else true)),
                )
                if (!isRhythmColorful && (colors.size < selected.minColors || colors.size > selected.maxColors)) {
                    Spacer(Modifier.height(6.dp))
                    MiuixText(
                        "该灯效需要 ${selected.minColors}–${selected.maxColors} 种颜色。",
                        color = palette.warning,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }

    // Manual hex colour editor dialog, rendered in its own full-screen Dialog
    // window so the scrim covers the top bar, bottom nav and every card.
    if (hexDialogSlot in 0..colors.lastIndex) {
        HexColorEditDialog(
            slotNumber = if (selected.maxColors > 1) hexDialogSlot + 1 else null,
            initialHex = colors[hexDialogSlot],
            onDismiss = { hexDialogSlot = -1 },
            onConfirm = { hex ->
                val i = hexDialogSlot
                if (i in 0..colors.lastIndex) {
                    val copy = colors.toMutableList()
                    copy[i] = hex.uppercase()
                    colors = copy
                    dirty = true
                }
                hexDialogSlot = -1
            },
        )
    }
}

/**
 * Opaque ice-crystal dialog for typing a `#RRGGBB` colour by hand. Hosted in
 * an Android [Dialog] with `usePlatformDefaultWidth = false` so it floats in
 * its own window above the app chrome: full-screen soft scrim (covers top bar
 * and bottom nav), no square frame, no black border, no bleed-through.
 */
@Suppress("DEPRECATION")
@Composable
private fun HexColorEditDialog(
    slotNumber: Int?,
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val palette = glassPalette()
    val shape = remember { SmoothCornerShape(30.dp) }
    // Same opaque ice-crystal container as GlassDialogHost — 100% hides the page.
    val fillBrush = rememberOverlayFillBrush(palette.dark)
    val rimBrush = rememberOverlayRimBrush(palette.dark)
    val scrimColor = remember(palette.dark) { overlayScrimColor(palette.dark) }
    val initialClean = remember(initialHex) { sanitizeHexInput(initialHex) }
    var rawHex by remember(initialHex) { mutableStateOf(initialClean) }
    var lastValidHex by remember(initialHex) {
        mutableStateOf(normalizeHexColorOrNull(initialHex) ?: "#FFFFFF")
    }
    val validHex = normalizeHexColorOrNull(rawHex)
    val previewHex = validHex ?: lastValidHex
    val haptic = rememberHaptic()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val submit: () -> Unit = {
        val norm = normalizeHexColorOrNull(rawHex)
        if (norm != null) {
            haptic()
            keyboard?.hide()
            onConfirm(norm)
        }
    }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onDismiss() }
                .imePadding()
                .padding(horizontal = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* consume taps inside the card */ }
                    .smoothSurface(
                        shape = shape,
                        fillBrush = fillBrush,
                        borderWidth = 1.dp,
                        borderBrush = rimBrush,
                        shadowAlpha = if (palette.dark) 0.60f else 0.26f,
                        shadowBlurRadius = 30.dp,
                        shadowOffsetY = 12.dp,
                    )
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                CompositionLocalProvider(LocalOverlaySurface provides true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .smoothSurface(
                                    shape = remember { SmoothCornerShape(12.dp) },
                                    fill = palette.accent.copy(alpha = 0.16f),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            MiuixText("✎", color = palette.accent, fontSize = 18.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            MiuixText(
                                text = if (slotNumber != null) "自定义颜色 · 第 $slotNumber 色" else "自定义颜色",
                                color = palette.onGlass,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            MiuixText(
                                text = "输入 6 位十六进制色值，实时预览",
                                color = palette.onGlassSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(parseHexColor(previewHex) ?: Color.White)
                                .border(
                                    width = 2.dp,
                                    color = if (palette.dark) Color.White.copy(alpha = 0.34f)
                                    else Color.White.copy(alpha = 0.92f),
                                    shape = CircleShape,
                                ),
                        )
                        Spacer(Modifier.width(12.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .smoothSurface(
                                    shape = remember { SmoothCornerShape(16.dp) },
                                    fill = if (palette.dark) Color.White.copy(alpha = 0.07f)
                                    else Color.White.copy(alpha = 0.74f),
                                    borderWidth = 1.5.dp,
                                    borderColor = if (validHex != null) {
                                        palette.accent.copy(alpha = 0.80f)
                                    } else {
                                        palette.subtleBorder
                                    },
                                )
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MiuixText(
                                text = "#",
                                color = palette.onGlassSecondary,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.width(4.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (rawHex.isEmpty()) {
                                    MiuixText(
                                        text = "RRGGBB",
                                        color = palette.onGlassSecondary.copy(alpha = 0.5f),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                BasicTextField(
                                    value = rawHex,
                                    onValueChange = { input ->
                                        val next = sanitizeHexInput(input)
                                        rawHex = next
                                        normalizeHexColorOrNull(next)?.let { lastValidHex = it }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester),
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = palette.onGlass,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 1.5.sp,
                                    ),
                                    cursorBrush = SolidColor(palette.accent),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Characters,
                                        autoCorrectEnabled = false,
                                        keyboardType = KeyboardType.Ascii,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { submit() }),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val statusText = if (validHex != null) {
                        val r = validHex.substring(1, 3).toInt(16)
                        val g = validHex.substring(3, 5).toInt(16)
                        val b = validHex.substring(5, 7).toInt(16)
                        "R $r · G $g · B $b"
                    } else {
                        "请输入 6 位十六进制色值（0–9 / A–F）"
                    }
                    MiuixText(
                        text = statusText,
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                        fontFamily = if (validHex != null) FontFamily.Monospace else FontFamily.Default,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(start = 56.dp),
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassActionButton(
                            text = "取消",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                            accent = palette.accentSecondary,
                        )
                        GlassActionButton(
                            text = "确定",
                            onClick = submit,
                            modifier = Modifier.weight(1f),
                            enabled = validHex != null,
                            accent = palette.accent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallChip(
    text: String,
    palette: GlassPalette,
    outlineOnly: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    MiuixText(
        text = text,
        color = if (outlineOnly) palette.onGlass else Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .pressFeedback(interaction, pressedScale = 0.94f)
            .smoothSurface(
                shape = remember { SmoothCornerShape(999.dp) },
                fill = if (outlineOnly) palette.subtleFill else palette.accent.copy(alpha = 0.85f),
                borderWidth = if (outlineOnly) 1.dp else 0.dp,
                borderColor = palette.subtleBorder,
            )
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

private fun Color.luminanceCompat(): Float =
    0.2126f * red + 0.7152f * green + 0.0722f * blue
