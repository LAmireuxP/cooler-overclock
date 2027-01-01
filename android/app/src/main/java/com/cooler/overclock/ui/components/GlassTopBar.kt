package com.cooler.overclock.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cooler.overclock.ui.components.liquidglass.LiquidGlassGeometry
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Bluetooth
import top.yukonga.miuix.kmp.icon.symbol.DisplayBrightness
import top.yukonga.miuix.kmp.symbol.VariableSymbol

private val TopBarHeight = 52.dp
private val TopBarVerticalPadding = 4.dp
private val TopBarButtonSize = 40.dp
private val TopBarButtonInset = LiquidGlassGeometry.TopBarButtonInset // 6.dp

/**
 * Floating top bar in the exact same glass style as every page card.
 *
 * The bar uses `Modifier.liquidGlass` — the identical renderer behind
 * [LiquidGlassCard] — so it shares the page cards' translucent ice-crystal
 * palette tints (`glassTintTop` / `glassTintBottom`), 1 dp specular rim,
 * cached drop shadow and 26 dp continuous-curvature corner, with the same
 * 16 dp page gutter. It deliberately does NOT use the bottom bar's refracted
 * liquid-glass shader: the bar and the cards below read as one material.
 *
 * It is the only surface that keeps kyant's backdrop pass
 * (`occludeBackdrop = true`), so the ambient layer is re-drawn inside the bar
 * and cards scrolling underneath can never show through it.
 *
 * The concentric 40 dp icon buttons (20 dp smoothed corners) are clean
 * subtle-fill pills with a faint hairline and an elastic press micro-scale —
 * no nested glass frames.
 */
@Composable
fun GlassTopBar(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    backdrop: LayerBackdrop,
    refresh: () -> Int,
    onScan: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = glassPalette()

    Box(
        modifier = modifier
            .graphicsLayer {}
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                horizontal = LiquidGlassGeometry.PageHorizontalMargin,
                vertical = TopBarVerticalPadding,
            )
            .height(TopBarHeight)
            .liquidGlass(
                backdrop = backdrop,
                cornerRadius = LiquidGlassGeometry.TopBarCorner,
                refresh = refresh,
                shadowAlpha = 0.16f,
                occludeBackdrop = true,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TopBarButtonInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBack) {
                TopBarGlassButton(
                    icon = MiuixIcons.Symbol.Back,
                    onClick = onBack,
                )
                Spacer(Modifier.width(6.dp))
            }
            MiuixText(
                text = title,
                color = palette.onGlass,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (showBack) 2.dp else 12.dp, end = 6.dp),
            )
            TopBarGlassButton(
                icon = MiuixIcons.Symbol.DisplayBrightness,
                onClick = onToggleTheme,
            )
            Spacer(Modifier.width(8.dp))
            TopBarGlassButton(
                icon = MiuixIcons.Symbol.Bluetooth,
                onClick = onScan,
            )
        }
    }
}

/**
 * Concentric 40 dp icon button inside the top bar.
 *
 * It keeps the 20 dp continuous-curvature corner (outer 26 dp - 6 dp inset) and
 * the springy 0.92x elastic press, but paints a clean, light subtle fill with a
 * faint hairline instead of its own glass panel — no frame-inside-a-frame.
 */
@Composable
private fun TopBarGlassButton(
    icon: VariableSymbol,
    onClick: () -> Unit,
) {
    val palette = glassPalette()
    val haptic = rememberHaptic()
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { SmoothCornerShape(LiquidGlassGeometry.TopBarButtonCorner) }
    // Clean ice-crystal fills matching the card palettes: translucent snow
    // white in light mode (never a murky grey fill), cool translucent white
    // in dark mode.
    val fillBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color(0x0DFFFFFF)))
        } else {
            Brush.verticalGradient(listOf(Color(0xA6FFFFFF), Color(0x59FFFFFF)))
        }
    }
    val rimBrush = remember(palette.dark) {
        if (palette.dark) {
            Brush.verticalGradient(listOf(Color(0x4DFFFFFF), Color(0x14FFFFFF)))
        } else {
            Brush.verticalGradient(listOf(Color(0xE6FFFFFF), Color(0x66FFFFFF)))
        }
    }

    Box(
        modifier = Modifier
            .size(TopBarButtonSize)
            .elasticPress(interaction, pressedScale = 0.92f)
            .drawBehind {
                drawPath(shape.pathFor(size, layoutDirection, this), fillBrush)
                val stroke = 1.dp.toPx()
                drawPath(
                    path = shape.insetPathFor(size, stroke * 0.5f, layoutDirection, this),
                    brush = rimBrush,
                    style = Stroke(width = stroke),
                )
            }
            .clickable(interactionSource = interaction, indication = null) {
                haptic()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        GIcon(icon, palette.onGlass, size = 20.dp)
    }
}

/** Springy 0.92x elastic micro-scale used by the top-bar icon buttons. */
@Composable
private fun Modifier.elasticPress(
    interactionSource: MutableInteractionSource,
    pressedScale: Float,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 760f),
        label = "topBarElasticPress",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin.Center
    }
}
