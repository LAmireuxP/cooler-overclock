package com.cooler.overclock.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.cooler.overclock.core.APP_VERSION
import com.cooler.overclock.core.LinkState
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.ThemeMode
import com.cooler.overclock.ui.components.GIcon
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
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Next

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    vm: B9xViewModel,
    snapshot: Snapshot?,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    contentTop: Dp,
    contentBottom: Dp,
    onOpenScan: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val palette = glassPalette()
    val models by vm.models.collectAsState()
    val demoModel by vm.demoModel.collectAsState()
    val demoTier by vm.demoTier.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val linkState by vm.linkState.collectAsState()
    val updateState by vm.updateState.collectAsState()
    val s = snapshot
    val caps = s?.capabilities
    var uuidExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentTop, bottom = contentBottom),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (vm.nativeUnavailable) {
            LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp, tintTop = Color(0x44FF8A3C)) {
                MiuixText("原生核心未加载（libb9x_core.so 缺失），当前为离线占位界面。", color = palette.onGlass, fontSize = 12.sp)
                MiuixText(com.cooler.overclock.core.B9xNativeCore.loadError ?: "", color = palette.onGlassSecondary, fontSize = 10.sp)
            }
        }

        // ---- device info ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText(
                        text = s?.displayName?.ifEmpty { "未连接散热器" } ?: "未连接散热器",
                        color = palette.onGlass,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    MiuixText(
                        text = when {
                            s == null -> "扫描附近散热器或选择离线演示"
                            s.demoMode -> "演示模式 · 纯 Rust 闭环模拟器"
                            else -> "已连接 · 真实蓝牙设备"
                        },
                        color = palette.onGlassSecondary,
                        fontSize = 12.sp,
                    )
                }
                when {
                    s?.demoMode == true -> TagChip("演示模式", palette.accentSecondary, filled = true)
                    linkState == LinkState.CONNECTED -> TagChip("已连接", palette.success, filled = true)
                    linkState == LinkState.CONNECTING -> TagChip("连接中…", palette.warning, filled = true)
                    else -> TagChip("未连接", palette.onGlassSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))

            InfoRow("型号代码", s?.modelCode ?: "—", palette)
            InfoRow("型号名称", s?.displayName ?: "—", palette)
            InfoRow("联名变体", s?.variantName ?: "—", palette)
            InfoRow("MAC 地址", s?.mac?.ifEmpty { "—" } ?: "—", palette, mono = true)
            InfoRow("固件版本", s?.firmware?.ifEmpty { "—" } ?: "—", palette, mono = true)
            InfoRow("供电档位", (s?.powerTierLabel?.ifEmpty { "—" } ?: "—") + if (s?.overclockUsable == true) " · 可超频" else "", palette)
            InfoRow("设备唯一硬件序列号", s?.uuid?.ifEmpty { "未读取" } ?: "未读取", palette, mono = true)

            if (!s?.uuid.isNullOrEmpty()) {
                Spacer(Modifier.height(4.dp))
                val interaction = remember { MutableInteractionSource() }
                val haptic = rememberHaptic()
                Row(
                    modifier = Modifier
                        .pressFeedback(interaction, pressedScale = 0.94f)
                        .smoothSurface(
                            shape = remember { SmoothCornerShape(999.dp) },
                            fill = palette.subtleFill,
                            borderWidth = 1.dp,
                            borderColor = palette.subtleBorder,
                        )
                        .clickable(interactionSource = interaction, indication = null) {
                            haptic()
                            uuidExpanded = !uuidExpanded
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    MiuixText(
                        text = if (uuidExpanded) "收起 UUID" else "展开 UUID",
                        color = palette.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (uuidExpanded) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .smoothSurface(
                                shape = remember { SmoothCornerShape(14.dp) },
                                fill = palette.subtleFill,
                                borderWidth = 1.dp,
                                borderColor = palette.subtleBorder,
                            )
                            .padding(10.dp),
                    ) {
                        val uuid = s.uuid
                        MiuixText("10 字节握手设备标识（十进制拼接）", color = palette.onGlassSecondary, fontSize = 10.sp)
                        Spacer(Modifier.height(4.dp))
                        MiuixText(uuid, color = palette.onGlass, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        if (s.uuidBytes.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            MiuixText(
                                "分段：${s.uuidBytes.joinToString(" ")}",
                                color = palette.onGlassSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassActionButton(
                    text = "刷新设备信息",
                    onClick = { vm.action("requestRefresh") },
                    backdrop = backdrop,
                    refresh = refresh,
                    modifier = Modifier.weight(1f),
                    enabled = s?.connected == true,
                    accent = palette.accentSecondary,
                )
                if (s == null || s.demoMode) {
                    GlassActionButton(
                        text = "扫描真机",
                        onClick = onOpenScan,
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    GlassActionButton(
                        text = "断开连接",
                        onClick = { vm.disconnect() },
                        backdrop = backdrop,
                        refresh = refresh,
                        modifier = Modifier.weight(1f),
                        accent = palette.danger,
                    )
                }
            }
            if (s?.demoMode == true) {
                Spacer(Modifier.height(8.dp))
                GlassActionButton(
                    text = "退出演示模式",
                    onClick = { vm.disconnect() },
                    backdrop = backdrop,
                    refresh = refresh,
                    modifier = Modifier.fillMaxWidth(),
                    accent = palette.warning,
                    compact = true,
                )
            }
        }

        // ---- appearance ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            MiuixText("外观", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            MiuixText(
                "极夜黑冰 / 晴空冰晶双模式：默认跟随系统深浅色，也可一键切换。",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            val idx = when (themeMode) {
                ThemeMode.SYSTEM -> 0
                ThemeMode.LIGHT -> 1
                ThemeMode.DARK -> 2
            }
            GlassSegmentedControl(
                options = listOf("跟随系统", "浅色 · 晴空冰晶", "深色 · 极夜黑冰"),
                selectedIndex = idx,
                onSelect = { vm.setThemeMode(ThemeMode.entries[it]) },
                backdrop = backdrop,
                refresh = refresh,
            )
        }

        // ---- demo mode ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText("离线演示模式", color = palette.onGlass, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (s?.demoMode == true) TagChip("运行中", palette.accentSecondary, filled = true)
            }
            Spacer(Modifier.height(4.dp))
            MiuixText(
                "全系 10 款型号均由纯 Rust 闭环模拟器驱动，实时响应模式、曲线、灯效、定时、结冰与温历史，不访问蓝牙。",
                color = palette.onGlassSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            MiuixText("选择演示型号", color = palette.onGlassSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                models.forEach { m ->
                    val selected = demoModel == m.modelCode
                    ModelChip(
                        text = m.shortName,
                        sub = m.displayName,
                        selected = selected,
                        palette = palette,
                        onClick = { vm.switchDemo(m.modelCode, demoTier) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            MiuixText("演示供电档位", color = palette.onGlassSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            GlassSegmentedControl(
                options = listOf("10W", "20W", "30W"),
                selectedIndex = demoTier.coerceIn(0, 2),
                onSelect = { vm.switchDemo(demoModel, it) },
                backdrop = backdrop,
                refresh = refresh,
                accent = palette.accentSecondary,
            )
            if (caps != null && s.demoMode == true) {
                Spacer(Modifier.height(8.dp))
                MiuixText(
                    "当前能力：${
                        listOfNotNull(
                            "模式 ${caps.modeTabs.joinToString("/")}",
                            if (caps.supportsFreeze) "超频结冰" else null,
                            if (caps.supportsCustomCurve) "9 点曲线" else null,
                            if (caps.ledCapability != "none") "灯效(${ledCapabilityLabel(caps.ledCapability)})" else null,
                            if (caps.supportsTimedShutdown) "定时" else null,
                        ).joinToString(" · ")
                    }",
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }

        // ---- scan entry ----
        LiquidGlassCard(backdrop = backdrop, refresh = refresh, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MiuixText("附近的飞智散热器", color = palette.onGlass, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    MiuixText("自动识别全系 10 款型号与信号强度", color = palette.onGlassSecondary, fontSize = 12.sp)
                }
                GlassActionButton(
                    text = "扫描",
                    onClick = onOpenScan,
                    backdrop = backdrop,
                    refresh = refresh,
                    compact = true,
                )
            }
        }

        // ---- about entry (with update badge when a newer version is found) ----
        LiquidGlassCard(
            backdrop = backdrop,
            refresh = refresh,
            cornerRadius = 28.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            val interaction = remember { MutableInteractionSource() }
            val haptic = rememberHaptic()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressFeedback(interaction, pressedScale = 0.975f)
                    .clickable(interactionSource = interaction, indication = null) {
                        haptic()
                        onOpenAbout()
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GIcon(MiuixIcons.Symbol.Info, palette.accent, size = 22.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    MiuixText("关于", color = palette.onGlass, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    MiuixText(
                        "v$APP_VERSION · 检查更新 · 开源项目",
                        color = palette.onGlassSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                val latest = updateState.result?.latestVersion.orEmpty()
                if (updateState.hasUpdate && latest.isNotEmpty()) {
                    TagChip("新版本 v$latest", palette.accent, filled = true)
                    Spacer(Modifier.width(4.dp))
                }
                GIcon(MiuixIcons.Symbol.Next, palette.onGlassSecondary.copy(alpha = 0.6f), size = 16.dp)
            }
        }

        Spacer(Modifier.height(4.dp))
        MiuixText(
            "散热超频 · v$APP_VERSION",
            color = palette.onGlassSecondary.copy(alpha = 0.7f),
            fontSize = 10.sp,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    palette: GlassPalette,
    mono: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiuixText(label, color = palette.onGlassSecondary, fontSize = 12.sp, modifier = Modifier.width(112.dp))
        MiuixText(
            text = value,
            color = palette.onGlass,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModelChip(
    text: String,
    sub: String,
    selected: Boolean,
    palette: GlassPalette,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val shape = remember { SmoothCornerShape(16.dp) }
    Column(
        modifier = Modifier
            .pressFeedback(interaction, pressedScale = 0.94f)
            .smoothSurface(
                shape = shape,
                fill = if (selected) palette.accent else palette.subtleFill,
                borderWidth = if (selected) 0.dp else 1.dp,
                borderColor = palette.subtleBorder,
            )
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MiuixText(
            text = text,
            color = if (selected) Color.White else palette.onGlass,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        MiuixText(
            text = sub,
            color = if (selected) Color.White.copy(alpha = 0.8f) else palette.onGlassSecondary,
            fontSize = 9.sp,
        )
    }
}

private fun ledCapabilityLabel(cap: String): String = when (cap) {
    "none" -> "无灯光"
    "switchOnly" -> "仅总开关"
    "effectsNoColor" -> "预设灯效（不可调色）"
    "fullEffects" -> "全彩灯效（可调色）"
    else -> "未知"
}
