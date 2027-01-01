package com.cooler.overclock.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.B9xViewModel
import com.cooler.overclock.core.ScannedDevice
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.theme.glassPalette
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Bluetooth
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan
import top.yukonga.miuix.kmp.icon.symbol.Info
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Shared ice-crystal overlay container style (dialog / sheet / hex editor)
// ---------------------------------------------------------------------------

/** Unified full-screen dim behind every modal overlay. */
internal fun overlayScrimColor(dark: Boolean): Color =
    if (dark) Color.Black.copy(alpha = 0.52f) else Color(0xFF0A1A33).copy(alpha = 0.32f)

/** Opaque ice-crystal panel gradient shared by dialogs and the hex editor. */
@Composable
internal fun rememberOverlayFillBrush(dark: Boolean): Brush = remember(dark) {
    if (dark) {
        Brush.verticalGradient(listOf(Color(0xFF14233F), Color(0xFF0C1830), Color(0xFF091326)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFF9FCFF), Color(0xFFF2F9FF), Color(0xFFE8F3FF)))
    }
}

/** Gradient rim stroke shared by dialogs and the hex editor. */
@Composable
internal fun rememberOverlayRimBrush(dark: Boolean): Brush = remember(dark) {
    if (dark) {
        Brush.verticalGradient(listOf(Color(0xCCFFFFFF), Color(0x26FFFFFF)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0x80FFFFFF)))
    }
}

// ---------------------------------------------------------------------------
// Spring bottom sheet + glass dialog hosts
// ---------------------------------------------------------------------------

@Composable
fun GlassBottomSheet(
    visible: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = glassPalette()
    val shape = remember {
        SmoothCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
    }
    // Opaque frosted ice-crystal panel. Deliberately does NOT sample the page
    // backdrop: the sheet must 100% cover the cards, text and bottom bar
    // underneath (zero ghosting / bleed-through), ending at the bottom edge
    // with rounded top corners only.
    val fillBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0xFF13223E), Color(0xFF0C1830), Color(0xFF091326)))
        } else {
            Brush.verticalGradient(listOf(Color(0xFFF9FCFF), Color(0xFFF2F9FF), Color(0xFFE6F2FF)))
        }
    }
    val rimBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0xCCFFFFFF), Color(0x26FFFFFF)))
        } else {
            Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0x80FFFFFF)))
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 300f),
            initialOffsetY = { it },
        ) + fadeIn(tween(160)),
        exit = slideOutVertically(animationSpec = tween(240), targetOffsetY = { it }) + fadeOut(tween(160)),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .smoothSurface(
                        shape = shape,
                        fillBrush = fillBrush,
                        borderWidth = 1.dp,
                        borderBrush = rimBrush,
                        shadowAlpha = if (palette.dark) 0.55f else 0.24f,
                        shadowBlurRadius = 28.dp,
                        shadowOffsetY = 8.dp,
                    )
                    // Consume taps on the title / drag handle / sheet padding so
                    // they never fall through to the scrim and dismiss the sheet.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* consume */ }
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp)
                    .padding(top = 10.dp, bottom = 16.dp),
            ) {
                CompositionLocalProvider(LocalOverlaySurface provides true) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(42.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.onGlass.copy(alpha = 0.22f))
                    )
                    Spacer(Modifier.height(6.dp))
                    content()
                }
            }
        }
    }
}

@Composable
fun GlassDialogHost(
    show: Boolean,
    dismissOnOutside: Boolean = true,
    onDismiss: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = glassPalette()
    val shape = remember { SmoothCornerShape(30.dp) }
    // Same opaque ice-crystal treatment as the bottom sheet: every card, label
    // and button on the page below is completely hidden behind the dialog.
    val fillBrush = rememberOverlayFillBrush(palette.dark)
    val rimBrush = rememberOverlayRimBrush(palette.dark)
    AnimatedVisibility(
        visible = show,
        enter = scaleIn(
            animationSpec = spring(dampingRatio = 0.68f, stiffness = 340f),
            initialScale = 0.86f,
        ) + fadeIn(tween(180)),
        exit = scaleOut(animationSpec = tween(180), targetScale = 0.90f) + fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Always consume taps on the backdrop: when outside-dismiss is
                // disabled (AlarmDialog) taps must not leak to scrims / sheets
                // or a back-layer dialog underneath.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { if (dismissOnOutside) onDismiss() }
                .padding(horizontal = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* consume */ }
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
                    content()
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Scan bottom sheet content
// ---------------------------------------------------------------------------

@Composable
fun ScanSheetContent(
    vm: B9xViewModel,
    onConnectedNavigate: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = glassPalette()
    val scanning by vm.scanning.collectAsState()
    val scanned by vm.scanned.collectAsState()
    val scanError by vm.scanError.collectAsState()
    val connectingMac by vm.connectingMac.collectAsState()

    LaunchedEffect(Unit) { vm.startScan() }
    DisposableEffect(Unit) {
        onDispose { vm.stopScan() }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MiuixText("扫描附近散热器", color = palette.onGlass, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                MiuixText(
                    "自动识别全系 10 款飞智散热器（B3 / B5 系 / B6 系 / B7 系 / B8X / B9X）",
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                )
            }
            if (scanning) {
                TagChip("扫描中", palette.accent, filled = true)
            } else {
                TagChip("已停止", palette.onGlassSecondary)
            }
        }
        Spacer(Modifier.height(4.dp))
        scanError?.let {
            MiuixText(it, color = palette.danger, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(4.dp))

        if (scanned.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    GIcon(MiuixIcons.Symbol.Bluetooth, palette.accent, size = 26.dp)
                }
                Spacer(Modifier.height(10.dp))
                MiuixText(
                    text = if (scanning) "正在搜索附近的散热器…" else "未发现散热器",
                    color = palette.onGlass,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(3.dp))
                MiuixText(
                    text = if (scanning) "请确认散热器已开机，并靠近手机" else "点击下方重新扫描",
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 330.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(scanned, key = { it.mac }) { device ->
                    ScanDeviceRow(
                        device = device,
                        connecting = connectingMac == device.mac,
                        palette = palette,
                        onClick = {
                            if (vm.connectTo(device)) onConnectedNavigate()
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassActionButton(
                text = if (scanning) "重新扫描" else "开始扫描",
                onClick = { vm.startScan() },
                modifier = Modifier.weight(1f),
                accent = palette.accentSecondary,
            )
            GlassActionButton(
                text = "关闭",
                onClick = onClose,
                modifier = Modifier.weight(1f),
                accent = palette.accent,
            )
        }
    }
}

@Composable
internal fun ScanDeviceRow(
    device: ScannedDevice,
    connecting: Boolean,
    palette: com.cooler.overclock.ui.theme.GlassPalette,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val rowShape = remember { SmoothCornerShape(20.dp) }
    val iconShape = remember { SmoothCornerShape(14.dp) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(interaction, pressedScale = 0.975f)
            .smoothSurface(
                shape = rowShape,
                fill = palette.subtleFill,
                borderWidth = 1.dp,
                borderColor = palette.subtleBorder,
            )
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .smoothSurface(
                    shape = iconShape,
                    fill = palette.accent.copy(alpha = 0.16f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            GIcon(MiuixIcons.Symbol.CoolingFan, palette.accent, size = 22.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiuixText(device.model.displayName, color = palette.onGlass, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(6.dp))
                TagChip(device.model.shortName, palette.accent)
            }
            Spacer(Modifier.height(2.dp))
            MiuixText(
                text = "${device.mac} · ${device.advertisedName.ifEmpty { device.model.btName }}",
                color = palette.onGlassSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            SignalBars(rssi = device.rssi, palette = palette)
            Spacer(Modifier.height(2.dp))
            MiuixText(
                text = if (connecting) "连接中…" else "${device.rssi} dBm",
                color = if (connecting) palette.accent else palette.onGlassSecondary,
                fontSize = 10.sp,
                fontWeight = if (connecting) FontWeight.SemiBold else FontWeight.Normal,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun SignalBars(rssi: Int, palette: com.cooler.overclock.ui.theme.GlassPalette) {
    val strength = ((rssi + 95) / 50f).coerceIn(0f, 1f)
    val bars = (strength * 4f).roundToInt().coerceIn(1, 4)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until 4) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height((5 + i * 3).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (i < bars) palette.accent else palette.onGlass.copy(alpha = 0.15f))
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 30 W Freeze confirmation dialog with 7 s safety countdown
// ---------------------------------------------------------------------------

@Composable
fun FreezeConfirmDialog(
    show: Boolean,
    snapshotPowerTier: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = glassPalette()
    var remaining by remember { mutableIntStateOf(7) }
    LaunchedEffect(show) {
        if (show) {
            remaining = 7
            while (remaining > 0) {
                delay(1000)
                remaining -= 1
            }
        }
    }
    GlassDialogHost(
        show = show,
        dismissOnOutside = true,
        onDismiss = onDismiss,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .smoothSurface(
                        shape = remember { SmoothCornerShape(13.dp) },
                        fill = Color(0xFF6B5BFF).copy(alpha = 0.18f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                GIcon(CoolerIcons.Bolt, Color(0xFF8E82FF), size = 21.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                MiuixText("开启超频结冰？", color = palette.onGlass, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                MiuixText("30W PD 满功率 · 7 秒安全确认", color = palette.onGlassSecondary, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        MiuixText(
            "开启后散热器将持续以满功率（约 30W）运行，冷面可低至约 -9°C，并会临时关闭过冷保护。",
            color = palette.onGlassSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(8.dp))
        WarningBullet("请勿长时间连续使用，避免结冰或冷凝水损坏设备。", palette)
        WarningBullet("干燥环境下可在冷面滴少量水，更容易结冰。", palette)
        WarningBullet("退出结冰或断开连接后设备会自动恢复过冷保护。", palette)
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .smoothSurface(
                    shape = remember { SmoothCornerShape(20.dp) },
                    fill = Color(0xFF6B5BFF).copy(alpha = 0.12f),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                MiuixText(
                    text = if (remaining > 0) "安全确认倒计时" else "确认已就绪",
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                )
                MiuixText(
                    text = if (remaining > 0) "请阅读以上提示，倒计时结束后可开启" else "点击下方按钮立即开启超频结冰",
                    color = palette.onGlass,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            MiuixText(
                text = if (remaining > 0) "$remaining" else "✓",
                color = Color(0xFF6B5BFF),
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.height(14.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassActionButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                accent = palette.accentSecondary,
            )
            GlassActionButton(
                text = if (remaining > 0) "请稍候 ($remaining)" else "已了解风险 · 开启",
                onClick = {
                    if (remaining <= 0) {
                        onConfirm()
                        onDismiss()
                    }
                },
                modifier = Modifier.weight(1.3f),
                enabled = remaining <= 0,
                accent = Color(0xFF6B5BFF),
            )
        }
        if (snapshotPowerTier != 2) {
            Spacer(Modifier.height(6.dp))
            MiuixText(
                "提示：当前供电为 ${if (snapshotPowerTier == 1) "20W" else "10W"}，设备会拒绝开启 30W 超频结冰。",
                color = palette.warning,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun WarningBullet(text: String, palette: com.cooler.overclock.ui.theme.GlassPalette) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        MiuixText("•", color = Color(0xFF8E82FF), fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        MiuixText(text, color = palette.onGlassSecondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

// ---------------------------------------------------------------------------
// Non-cancellable global alarm dialog (hot / cold protection)
// ---------------------------------------------------------------------------

@Composable
fun AlarmDialog(
    show: Boolean,
    hot: Boolean,
) {
    val palette = glassPalette()
    val accent = if (hot) palette.danger else palette.accent
    GlassDialogHost(
        show = show,
        dismissOnOutside = false,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                GIcon(MiuixIcons.Symbol.Info, accent, size = 24.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                MiuixText(
                    text = if (hot) "过热保护已触发" else "过冷保护已触发",
                    color = accent,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                MiuixText("设备已自动进入保护状态", color = palette.onGlassSecondary, fontSize = 11.sp)
            }
            TagChip("不可取消", accent, filled = true)
        }
        Spacer(Modifier.height(12.dp))
        MiuixText(
            text = if (hot) {
                "已进入过热保护状态：可能是进/出风口（正面金属网孔）被堵塞，设备已停止制冷并闪烁告警。请移除遮挡物，待设备冷却后轻按电源键即可恢复。"
            } else {
                "已进入过冷保护状态：冷面温度过低或处于空载状态，设备已自动断电以防止冷凝水损坏。轻按电源键即可恢复运行。"
            },
            color = palette.onGlassSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .smoothSurface(
                    shape = remember { SmoothCornerShape(18.dp) },
                    fill = accent.copy(alpha = 0.12f),
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GIcon(MiuixIcons.Symbol.CoolingFan, accent, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                MiuixText(
                    text = "轻按散热器电源键即可恢复",
                    color = palette.onGlass,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        MiuixText(
            "该告警弹窗将在设备解除保护状态后自动关闭。",
            color = palette.onGlassSecondary.copy(alpha = 0.8f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
