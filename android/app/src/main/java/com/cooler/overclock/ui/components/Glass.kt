package com.cooler.overclock.ui.components

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cooler.overclock.ui.components.liquidglass.LiquidGlassGeometry
import com.cooler.overclock.ui.components.liquidglass.SmoothCornerShape
import com.cooler.overclock.ui.components.liquidglass.rememberGlassShadowPainter
import com.cooler.overclock.ui.theme.glassPalette
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol

/** Creates the shared backdrop layer used by every liquid-glass surface. */
@Composable
fun rememberGlassBackdrop(): LayerBackdrop = rememberLayerBackdrop()

/**
 * Continuous-curvature glass surface.
 *
 * Default (`occludeBackdrop == false`: every in-page card, pill, button,
 * segmented control and badge) allocates no graphics layer at all - the cached
 * drop-shadow bitmap, the G2 tint fill and the 1 dp gradient rim are drawn
 * through `drawBehind` on 12 cubic Beziers. That removes the per-card
 * `GraphicsLayer` plus software `Outline.Generic` path mask that kyant's
 * `drawBackdrop` forced on every surface, while keeping the exact same
 * palette, gradient, highlight and shadow.
 *
 * `occludeBackdrop == true` (only the floating top bar, which hovers over a
 * scrolling list) keeps kyant's backdrop pass so the ambient layer is re-drawn
 * inside the bar and scrolled cards can never show through it.
 *
 * [refresh] is read inside the draw-phase effect scope so an occluding surface
 * re-samples the animated ambient background without recomposing.
 */
@Composable
fun Modifier.liquidGlass(
    backdrop: Backdrop,
    shape: SmoothCornerShape,
    refresh: () -> Int = { 0 },
    tintTop: Color? = null,
    tintBottom: Color? = null,
    borderAlpha: Float = 1f,
    shadowAlpha: Float = 0.18f,
    occludeBackdrop: Boolean = false,
): Modifier {
    val palette = glassPalette()
    val supportsBlur = remember { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }
    val tt = tintTop ?: if (supportsBlur) palette.glassTintTop else palette.frostFallbackTop
    val tb = tintBottom ?: if (supportsBlur) palette.glassTintBottom else palette.frostFallbackBottom
    val bt = (if (palette.dark) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.85f))
        .let { it.copy(alpha = it.alpha * borderAlpha) }
    val bb = (if (palette.dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.35f))
        .let { it.copy(alpha = it.alpha * borderAlpha) }
    val shadowAlphaFinal = if (palette.dark) shadowAlpha * 1.7f else shadowAlpha
    val fillBrush = remember(tt, tb) { Brush.verticalGradient(listOf(tt, tb)) }
    val borderBrush = remember(bt, bb) { Brush.verticalGradient(listOf(bt, bb)) }
    // Cached bitmap shadow: identical geometry (22 dp blur, 10 dp drop) but a
    // single textured blit per frame instead of a per-frame software
    // BlurMaskFilter path mask + texture upload.
    val shadowPainter = rememberGlassShadowPainter(
        shape = shape,
        blurRadius = 22.dp,
        offsetY = 10.dp,
    )

    if (!occludeBackdrop) {
        return this.drawBehind {
            shadowPainter.draw(this, shadowAlphaFinal.coerceIn(0f, 0.6f))
            drawPath(shape.pathFor(size, layoutDirection, this), fillBrush)
            val stroke = 1.dp.toPx()
            // Concentric inset outline: the hairline sits exactly half a stroke
            // inside the silhouette, so no rounded corner is ever cut off.
            drawPath(
                path = shape.insetPathFor(size, stroke * 0.5f, layoutDirection, this),
                brush = borderBrush,
                style = Stroke(width = stroke),
            )
        }
    }

    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            // Observe the animation token so the occluding surface re-samples
            // the moving ambient light without recomposition.
            val _ = refresh()
        },
        highlight = null,
        shadow = null,
        onDrawBehind = {
            shadowPainter.draw(this, shadowAlphaFinal.coerceIn(0f, 0.6f))
        },
        onDrawSurface = {
            drawRect(fillBrush)
        },
        onDrawFront = {
            val stroke = 1.dp.toPx()
            drawPath(
                path = shape.insetPathFor(size, stroke * 0.5f, layoutDirection, this),
                brush = borderBrush,
                style = Stroke(width = stroke),
            )
        },
    )
}

@Composable
fun Modifier.liquidGlass(
    backdrop: Backdrop,
    cornerRadius: Dp,
    refresh: () -> Int = { 0 },
    tintTop: Color? = null,
    tintBottom: Color? = null,
    borderAlpha: Float = 1f,
    shadowAlpha: Float = 0.18f,
    occludeBackdrop: Boolean = false,
): Modifier {
    val shape = remember(cornerRadius) { SmoothCornerShape(cornerRadius) }
    return liquidGlass(
        backdrop = backdrop,
        shape = shape,
        refresh = refresh,
        tintTop = tintTop,
        tintBottom = tintBottom,
        borderAlpha = borderAlpha,
        shadowAlpha = shadowAlpha,
        occludeBackdrop = occludeBackdrop,
    )
}

/** Standard liquid-glass card container. */
@Composable
fun LiquidGlassCard(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LiquidGlassGeometry.CardCorner,
    refresh: () -> Int = { 0 },
    contentPadding: PaddingValues = PaddingValues(18.dp),
    tintTop: Color? = null,
    tintBottom: Color? = null,
    shadowAlpha: Float = 0.18f,
    onClick: (() -> Unit)? = null,
    animateSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = Modifier
        .fillMaxWidth()
        .liquidGlass(
            backdrop = backdrop,
            cornerRadius = cornerRadius,
            refresh = refresh,
            tintTop = tintTop,
            tintBottom = tintBottom,
            shadowAlpha = shadowAlpha,
        )
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val pressedModifier = if (onClick != null) Modifier.pressFeedback(interaction) else Modifier
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null) {
            haptic()
            onClick()
        }
    } else Modifier
    val sizeModifier = if (animateSize) {
        Modifier.animateContentSize(spring(dampingRatio = 0.82f, stiffness = 300f))
    } else Modifier
    Column(
        modifier = modifier
            .then(glass)
            .then(sizeModifier)
            .then(pressedModifier)
            .then(clickableModifier)
            .padding(contentPadding),
        content = content,
    )
}

/** Small glass capsule (pills, chips, icon buttons, badges). */
@Composable
fun LiquidGlassPill(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    refresh: () -> Int = { 0 },
    tintTop: Color? = null,
    tintBottom: Color? = null,
    shadowAlpha: Float = 0.12f,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val base = Modifier
        .liquidGlass(
            backdrop = backdrop,
            cornerRadius = cornerRadius,
            refresh = refresh,
            tintTop = tintTop,
            tintBottom = tintBottom,
            shadowAlpha = shadowAlpha,
        )
    val interaction = remember { MutableInteractionSource() }
    val haptic = rememberHaptic()
    val press = if (onClick != null) Modifier.pressFeedback(interaction) else Modifier
    val clickable = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null) {
            haptic()
            onClick()
        }
    } else Modifier
    Box(
        modifier = modifier.then(press).then(base).then(clickable),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Miuix symbol icon helper (icons-symbol variable weight family). */
@Composable
fun GIcon(
    symbol: VariableSymbol,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    weight: Float = SymbolWeights.Medium,
) {
    Symbol(
        symbol = symbol,
        contentDescription = null,
        modifier = modifier.size(size),
        weight = weight,
        tint = tint,
    )
}

/** Vector icon helper for hand-drawn [CoolerIcons] glyphs. */
@Composable
fun GIcon(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    Image(
        painter = rememberVectorPainter(icon),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}
