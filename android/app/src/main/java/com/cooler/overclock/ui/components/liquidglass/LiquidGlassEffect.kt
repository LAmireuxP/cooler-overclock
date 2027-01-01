package com.cooler.overclock.ui.components.liquidglass

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Remembers a [GlassShadowPainter] and recycles its cached bitmap when the
 * surface leaves composition or its geometry changes.
 */
@Composable
fun rememberGlassShadowPainter(
    shape: SmoothCornerShape,
    blurRadius: Dp = 22.dp,
    offsetY: Dp = 10.dp,
    rasterScale: Float = 0.5f,
): GlassShadowPainter {
    val density = LocalDensity.current
    val offsetPx = with(density) { offsetY.toPx() }
    val blurPx = with(density) { blurRadius.toPx() }
    val painter = remember(shape, blurPx, offsetPx, rasterScale) {
        GlassShadowPainter(shape, blurPx, offsetPx, rasterScale)
    }
    DisposableEffect(painter) {
        onDispose { painter.release() }
    }
    return painter
}

/**
 * Caches the EvenOdd card shadow as a rasterised bitmap per size, so the draw
 * phase only issues one filtered bitmap blit (alpha modulated) instead of a
 * software blurred-path mask every frame.
 *
 * The shadow is drawn behind the glass (never inside a captured backdrop layer)
 * and clipped by an EvenOdd ring (expanded rounded rect minus the exact
 * continuous-curvature path), so there can be no rectangular 90-degree corner
 * block behind a transparent card.
 */
class GlassShadowPainter(
    private val shape: SmoothCornerShape,
    private val blurPx: Float,
    private val offsetPx: Float,
    private val rasterScale: Float = 0.5f,
) {
    private var bitmap: Bitmap? = null
    private var cachedWidth = -1f
    private var cachedHeight = -1f
    private var extent = 0f
    private val drawPaint = AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG)
    private val dstRect = RectF()

    /** Releases the cached bitmap; the painter must not be drawn afterwards. */
    fun release() {
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        bitmap = null
        cachedWidth = -1f
        cachedHeight = -1f
    }

    fun draw(scope: DrawScope, alpha: Float) {
        val size = scope.size
        if (size.width <= 0f || size.height <= 0f) return
        if (bitmap == null || size.width != cachedWidth || size.height != cachedHeight) {
            rebuild(scope, size)
        }
        val bmp = bitmap ?: return
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.001f) return
        drawPaint.alpha = (a * 255f).roundToInt()
        dstRect.set(-extent, -extent, size.width + extent, size.height + extent)
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawBitmap(bmp, null, dstRect, drawPaint)
        }
    }

    private fun rebuild(scope: DrawScope, size: Size) {
        val scale = rasterScale.coerceIn(0.25f, 1f)
        // The shadow must contain the full 3*sigma blur halo plus the vertical
        // offset; otherwise the blur gets clipped at the rect edge.
        extent = ceil(blurPx * 3f + offsetPx + 2f)
        val fullW = size.width + extent * 2f
        val fullH = size.height + extent * 2f
        val bmpW = ceil(fullW * scale).toInt().coerceAtLeast(1)
        val bmpH = ceil(fullH * scale).toInt().coerceAtLeast(1)
        val old = bitmap
        val bmp = runCatching {
            Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        }.getOrNull()
        if (bmp == null) {
            if (old != null && !old.isRecycled) old.recycle()
            bitmap = null
            return
        }

        val nativeShape = shape.pathFor(size, scope.layoutDirection, scope).asAndroidPath()
        val ring = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(
                -extent,
                -extent,
                size.width + extent,
                size.height + extent,
                android.graphics.Path.Direction.CW,
            )
            addPath(nativeShape)
        }

        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(scale, scale)
        canvas.translate(extent, extent)
        canvas.clipPath(ring)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val blurPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                maskFilter = BlurMaskFilter(max(blurPx, 0.1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(0f, offsetPx)
            canvas.drawPath(nativeShape, blurPaint)
            canvas.restore()
        } else {
            // API 26-27 fallback: quadratic-decay thin continuous-curvature
            // shells, baked into the same cached bitmap.
            val spread = blurPx * 1.8f
            val weights = quadraticShadowWeights(FALLBACK_LAYERS)
            val radii = shape.radiiPx(scope.layoutDirection, scope)
            val smoothing = shape.smoothing
            val layerPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
            }
            for (i in 1..FALLBACK_LAYERS) {
                val t = i.toFloat() / FALLBACK_LAYERS
                val e = spread * t
                val expanded = buildSmoothRoundedRectPath(
                    Size(size.width + 2f * e, size.height + 2f * e),
                    // An expanded rounded rect keeps its optical thickness:
                    // radius grows with the layer offset (concentric shells).
                    FloatArray(4) { if (radii[it] > 0f) radii[it] + e else 0f },
                    smoothing,
                )
                layerPaint.alpha = (weights[i - 1].coerceIn(0f, 1f) * 255f).roundToInt()
                canvas.save()
                canvas.translate(-e, -e + offsetPx)
                canvas.drawPath(expanded.asAndroidPath(), layerPaint)
                canvas.restore()
            }
        }

        bitmap = bmp
        cachedWidth = size.width
        cachedHeight = size.height
        if (old != null && old !== bmp && !old.isRecycled) old.recycle()
    }

    private companion object {
        const val FALLBACK_LAYERS = 16

        /** Normalised quadratic-decay weights, strongest nearest the panel. */
        fun quadraticShadowWeights(layers: Int): FloatArray {
            val n = layers.coerceAtLeast(1)
            val weights = FloatArray(n)
            var sum = 0f
            for (i in 0 until n) {
                val k = (n - i).toFloat()
                weights[i] = k * k
                sum += weights[i]
            }
            if (sum > 0f) {
                for (i in 0 until n) weights[i] /= sum
            }
            return weights
        }
    }
}
