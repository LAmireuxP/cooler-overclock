package com.cooler.overclock.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.smoothSurface
import com.cooler.overclock.ui.theme.glassPalette
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * True inside an opaque floating sheet / dialog panel.
 *
 * Surfaces that would normally sample the page backdrop (action buttons,
 * tags) switch to opaque ice-crystal fills so the page underneath can never
 * bleed through the top-most overlay.
 */
val LocalOverlaySurface = staticCompositionLocalOf { false }

/** Spring press micro-scale + tactile tick shared by every glass button/card. */
@Composable
fun Modifier.pressFeedback(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.965f,
    enabled: Boolean = true,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 720f),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Light tactile tick (a single vibration, never two in a row). */
@Composable
fun rememberHaptic(): () -> Unit {
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    return remember(view, haptic) {
        {
            val performed = try {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            } catch (_: Throwable) {
                false
            }
            if (!performed) {
                try {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                } catch (_: Throwable) {
                }
            }
        }
    }
}

@Composable
fun GlassActionButton(
    text: String,
    onClick: () -> Unit,
    backdrop: LayerBackdrop? = null,
    refresh: () -> Int = { 0 },
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    cornerRadius: Dp = 18.dp,
    compact: Boolean = false,
) {
    val palette = glassPalette()
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val a = accent ?: palette.accent
    val overlaySurface = LocalOverlaySurface.current
    val tintTop = when {
        enabled && overlaySurface -> a.copy(alpha = 0.96f)
        enabled -> a.copy(alpha = 0.88f)
        // Disabled: translucent ice white (never a murky Color.Gray block).
        palette.dark -> Color(0x1EFFFFFF)
        else -> Color(0x8CFFFFFF)
    }
    val tintBottom = when {
        enabled && overlaySurface -> a.copy(alpha = 0.82f)
        enabled -> a.copy(alpha = 0.62f)
        palette.dark -> Color(0x10FFFFFF)
        else -> Color(0x59FFFFFF)
    }
    val textColor = when {
        enabled -> Color.White
        palette.dark -> Color.White.copy(alpha = 0.62f)
        else -> palette.onGlassSecondary.copy(alpha = 0.62f)
    }
    val press = Modifier.pressFeedback(interaction, enabled = enabled)
    val clickModifier = Modifier.clickable(
        interactionSource = interaction,
        indication = null,
        enabled = enabled,
    ) {
        haptic()
        onClick()
    }
    val surfaceModifier = if (overlaySurface || backdrop == null) {
        // Inside a sheet / dialog: draw a self-contained ice-crystal pill so the
        // button never samples (and never leaks) the page behind the panel.
        val shape = remember(cornerRadius) { SmoothCornerShape(cornerRadius) }
        val fill = remember(tintTop, tintBottom) { Brush.verticalGradient(listOf(tintTop, tintBottom)) }
        val rim = remember(palette.dark) {
            if (palette.dark) {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.08f)))
            } else {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.30f)))
            }
        }
        Modifier.smoothSurface(
            shape = shape,
            fillBrush = fill,
            borderWidth = 1.dp,
            borderBrush = rim,
            shadowAlpha = if (palette.dark) 0.30f else 0.12f,
            shadowBlurRadius = 16.dp,
            shadowOffsetY = 6.dp,
        )
    } else {
        Modifier.liquidGlass(
            backdrop = backdrop,
            cornerRadius = cornerRadius,
            refresh = refresh,
            tintTop = tintTop,
            tintBottom = tintBottom,
            shadowAlpha = 0.14f,
        )
    }
    Box(
        modifier = modifier
            .then(press)
            .then(surfaceModifier)
            .then(clickModifier)
            .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 8.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        MiuixText(
            text = text,
            color = textColor,
            fontSize = if (compact) 13.sp else 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Fluid mercury-style segmented control: the selection pill slides with a
 * spring, stretches slightly along the travel direction and carries a real
 * liquid-glass lens refraction.
 */
@Composable
fun GlassSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    height: Dp = 42.dp,
) {
    if (options.isEmpty()) return
    val palette = glassPalette()
    val a = accent ?: palette.accent
    val haptic = rememberHaptic()
    val index = selectedIndex.coerceIn(0, options.lastIndex)
    val pos = remember { Animatable(index.toFloat()) }
    // When the option count changes (e.g. 4 tabs -> 3 tabs) the pill must jump
    // straight to the coerced index instead of sliding in from out of bounds.
    LaunchedEffect(options.size) {
        pos.snapTo(index.toFloat())
    }
    LaunchedEffect(index) {
        pos.animateTo(
            targetValue = index.toFloat(),
            animationSpec = spring(dampingRatio = 0.74f, stiffness = 430f, visibilityThreshold = 0.001f),
        )
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .liquidGlass(
                backdrop = backdrop,
                cornerRadius = height / 2f,
                refresh = refresh,
                shadowAlpha = 0.10f,
            )
            .padding(3.dp),
    ) {
        val n = options.size
        val itemWidth = maxWidth / n
        // pos.value / pos.velocity are read only inside the layout & draw
        // lambdas below, so the spring animation never recomposes the control.
        Box(
            modifier = Modifier
                .offset { IntOffset((pos.value * itemWidth.toPx()).roundToInt(), 0) }
                .width(itemWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    val velocity = pos.velocity
                    val stretch = (abs(velocity) / 5200f).coerceIn(0f, 0.16f)
                    val movingRight = velocity >= 0f
                    val sx = 1f + stretch * 0.45f
                    val sy = 1f - stretch * 0.28f
                    scaleX = sx
                    scaleY = sy
                    transformOrigin = TransformOrigin(if (movingRight) 0.15f else 0.85f, 0.5f)
                }
                .liquidGlass(
                    backdrop = backdrop,
                    cornerRadius = (height - 6.dp) / 2f,
                    refresh = refresh,
                    tintTop = a.copy(alpha = 0.92f),
                    tintBottom = a.copy(alpha = 0.68f),
                    shadowAlpha = 0.08f,
                ),
        )
        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, label ->
                val selected = i == index
                val textColor by animateColorAsState(
                    targetValue = if (selected) Color.White else palette.onGlassSecondary,
                    animationSpec = tween(240),
                    label = "segColor",
                )
                Box(
                    // No clip: the option draws nothing edge-to-edge (indication
                    // is null), so a per-option pill clip would only force an
                    // extra hardware layer / path mask with no visual effect.
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!selected) {
                                haptic()
                                onSelect(i)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    MiuixText(
                        text = label,
                        color = textColor,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private val TagChipShape = RoundedCornerShape(999.dp)

/** Small accent chip used for status / tags. */
@Composable
fun TagChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    val palette = glassPalette()
    // Neutral status tags (e.g. 未连接 / 已停止) used to be a 14%-navy grey
    // block. In light mode they become the same translucent snow-white ice
    // crystal pill as the top-bar buttons, with a bright white hairline.
    val neutralIce = !filled && !palette.dark && color == palette.onGlassSecondary
    val bg = when {
        filled -> color
        neutralIce -> Color(0x99FFFFFF)
        else -> color.copy(alpha = 0.14f)
    }
    val fg = if (filled) Color.White else color
    val shape = TagChipShape
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(if (neutralIce) Modifier.border(1.dp, Color(0xCCFFFFFF), shape) else Modifier)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        MiuixText(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
