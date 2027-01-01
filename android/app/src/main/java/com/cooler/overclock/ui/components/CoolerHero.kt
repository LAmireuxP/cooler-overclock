package com.cooler.overclock.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.core.LinkState
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.formatB5Voltage
import com.cooler.overclock.ui.theme.glassPalette
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Hero cooler visual: a pure 128dp turbine orb on the left (no text overlays)
 * and an independent right column with the cold-surface temperature readout,
 * status / power capsules and three live metric tiles below.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoolerHero(
    snapshot: Snapshot?,
    phase: () -> Float,
    modifier: Modifier = Modifier,
    linkState: LinkState = LinkState.DISCONNECTED,
    trailing: @Composable (() -> Unit)? = null,
) {
    val palette = glassPalette()
    val connected = snapshot?.connected == true
    val hasStatus = snapshot?.hasStatus == true
    val rpm = snapshot?.fanRpm ?: 0
    val freeze = snapshot?.freezeOn == true
    val alarm = snapshot?.hotAlarm == true
    val connecting = linkState == LinkState.CONNECTING

    val smoothRpm by animateFloatAsState(
        targetValue = rpm.toFloat(),
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 30f),
        label = "fanRpmSmooth",
    )
    // Built once per snapshot (never per frame): drives the real-time LED ring.
    val ledInput = remember(snapshot) { turbineLedInputOf(snapshot) }

    val ringA = when {
        alarm -> Color(0xFFFF6B4A)
        freeze -> Color(0xFF9A7BFF)
        else -> Color(0xFF5CC8FF)
    }
    val ringB = when {
        alarm -> Color(0xFFFFB36B)
        freeze -> Color(0xFF7CE8FF)
        else -> Color(0xFFC9F4FF)
    }

    Column(modifier.fillMaxWidth()) {
        // ---- header row: device identity ----
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                MiuixText(
                    text = snapshot?.displayName?.ifEmpty { "飞智散热器" } ?: "飞智散热器",
                    color = palette.onGlass,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                val sub = when {
                    connecting -> "正在连接…"
                    snapshot == null -> "尚未连接"
                    snapshot.demoMode -> "${snapshot.variantName} · 演示模式"
                    else -> "${snapshot.variantName} · ${snapshot.firmware.ifEmpty { "固件未知" }}"
                }
                MiuixText(
                    text = sub,
                    color = palette.onGlassSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            trailing?.invoke()
        }

        Spacer(Modifier.height(10.dp))

        // ---- main split: pure turbine orb (left) + readout column (right) ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoolerTurbine(
                phase = phase,
                modifier = Modifier.size(128.dp),
                size = 128.dp,
                rpm = rpm.toFloat(),
                freeze = freeze,
                alarm = alarm,
                accentA = ringA,
                accentB = ringB,
                ledInput = ledInput,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                MiuixText(
                    text = "冷面温度",
                    color = palette.onGlassSecondary,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    val tempDisplay = if (connected && hasStatus) {
                        snapshot.coldTempText.replace("-", "−")
                    } else {
                        "--.-"
                    }
                    AnimatedContent(
                        targetState = tempDisplay,
                        modifier = Modifier.weight(1f, fill = false),
                        transitionSpec = {
                            (
                                slideInVertically(
                                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 340f),
                                    initialOffsetY = { it / 2 },
                                ) + fadeIn(tween(180))
                                ) togetherWith (
                                slideOutVertically(
                                    animationSpec = tween(220),
                                    targetOffsetY = { -it / 2 },
                                ) + fadeOut(tween(140))
                                ) using SizeTransform(clip = false)
                        },
                        label = "coldTempRoll",
                    ) { tempText ->
                        MiuixText(
                            text = tempText,
                            color = palette.onGlass,
                            fontSize = 40.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = (-1).sp,
                            style = TextStyle(
                                fontFeatureSettings = "tnum",
                                // Soft glow only in dark mode; the light "sunny
                                // sky ice" theme relies on pure onGlass contrast.
                                shadow = if (palette.dark) {
                                    Shadow(
                                        color = ringA.copy(alpha = 0.65f),
                                        blurRadius = 16f,
                                    )
                                } else {
                                    null
                                },
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    MiuixText(
                        text = "°C",
                        color = palette.onGlass.copy(alpha = 0.86f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 7.dp, start = 1.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (connected) {
                        val status = when {
                            alarm -> "过热保护"
                            snapshot.coldAlarm -> "过冷保护"
                            freeze -> "超频结冰中"
                            snapshot.overclockUsable -> "超频就绪"
                            else -> "制冷中"
                        }
                        StatusCapsule(text = status, accent = ringA, palette = palette)
                        if (snapshot.powerTierLabel.isNotEmpty()) {
                            StatusCapsule(
                                text = "${snapshot.powerTierLabel} PD",
                                accent = ringB,
                                palette = palette,
                            )
                        }
                    } else if (connecting) {
                        StatusCapsule(text = "正在连接…", accent = Color(0xFFFFB454), palette = palette)
                    } else {
                        StatusCapsule(text = "未连接", accent = Color(0xFF8FA8C8), palette = palette)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---- three live metrics ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val caps = snapshot?.capabilities
            MetricTile(
                label = "热面温度",
                value = if (connected && hasStatus) {
                    if (alarm) "过热" else "${snapshot.hotTempC}°C"
                } else "--",
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "风扇转速",
                value = if (connected && hasStatus) "${smoothRpm.roundToInt()} RPM" else "-- RPM",
                modifier = Modifier.weight(1f),
            )
            val thirdLabel: String
            val thirdValue: String
            when {
                caps?.voltageSemantics == true -> {
                    thirdLabel = "电压档位"
                    thirdValue = if (connected && hasStatus) formatB5Voltage(snapshot.windSetpoint) else "--"
                }
                snapshot?.modelCode == "b3" -> {
                    thirdLabel = "风扇档位"
                    thirdValue = if (connected && hasStatus) "${snapshot.windSetpoint}" else "--"
                }
                else -> {
                    thirdLabel = "制冷强度"
                    thirdValue = if (connected && hasStatus) {
                        when {
                            freeze -> "超频"
                            else -> snapshot.coldIntensity.ifEmpty { "—" }
                        }
                    } else "--"
                }
            }
            MetricTile(label = thirdLabel, value = thirdValue, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatusCapsule(
    text: String,
    accent: Color,
    palette: com.cooler.overclock.ui.theme.GlassPalette,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg = if (palette.dark) accent.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.72f)
    val border = accent.copy(alpha = if (palette.dark) 0.60f else 0.55f)
    val fg = if (palette.dark) Color.White else palette.onGlass
    Column(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MiuixText(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = glassPalette()
    val shape = remember { SmoothCornerShape(16.dp) }
    Column(
        modifier = modifier
            .smoothSurface(
                shape = shape,
                // Light mode: clear pale ice-blue fill so the metric slots keep
                // a crisp outline on the white card instead of a grey wash.
                fill = if (palette.dark) palette.subtleFill else Color(0x1E1E7BFF),
                borderWidth = 0.8.dp,
                borderColor = if (palette.dark) {
                    palette.onGlass.copy(alpha = 0.12f)
                } else {
                    Color(0x331E7BFF)
                },
            )
            .padding(horizontal = 4.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MiuixText(
            text = value,
            color = palette.onGlass,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        MiuixText(
            text = label,
            color = palette.onGlassSecondary,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}
