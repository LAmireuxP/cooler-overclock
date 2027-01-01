package com.cooler.overclock.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------
// Pure Kotlin HSV / hex wheel math (no Android dependency -> JVM unit-testable)
// ---------------------------------------------------------------------------

/** Polar HSV coordinates of a colour on the wheel (hue 0..360, sat 0..1, val 0..1). */
data class WheelPolar(
    val hueDeg: Float,
    val saturation: Float,
    val value: Float,
)

/**
 * Cleans raw text-field input for a `#RRGGBB` manual editor: strips `#` and
 * whitespace, drops every non-hex character, upper-cases what remains and
 * truncates to at most 6 digits. Pure Kotlin, JVM unit-testable.
 */
fun sanitizeHexInput(raw: String): String {
    val out = StringBuilder(6)
    for (ch in raw) {
        val isHex = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
        if (!isHex) continue
        out.append(ch.uppercaseChar())
        if (out.length == 6) break
    }
    return out.toString()
}

/**
 * Returns an uppercase `#RRGGBB` string only when [raw] contains exactly six
 * hex digits (an optional surrounding whitespace / single leading `#` is
 * tolerated). Anything else — too short, too long, non-hex — yields `null`.
 */
fun normalizeHexColorOrNull(raw: String): String? {
    val s = raw.trim().removePrefix("#").trim()
    if (s.length != 6) return null
    for (ch in s) {
        val isHex = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
        if (!isHex) return null
    }
    return "#" + s.uppercase()
}

/** Parses `#RRGGBB` (with or without `#`) into 0..1 RGB channels, or null if malformed. */
private fun parseHexRgb(hex: String): Triple<Float, Float, Float>? {
    val s = hex.trim().removePrefix("#")
    if (s.length != 6) return null
    for (ch in s) {
        val isHex = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
        if (!isHex) return null
    }
    val r = s.substring(0, 2).toInt(16) / 255f
    val g = s.substring(2, 4).toInt(16) / 255f
    val b = s.substring(4, 6).toInt(16) / 255f
    return Triple(r, g, b)
}

/** HSV (hue 0..360, sat/value 0..1) -> packed 0xRRGGBB int. */
private fun hsvToRgbPacked(hueDeg: Float, saturation: Float, value: Float): Int {
    val h = ((hueDeg % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val hp = h / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val m = v - c
    val sector = hp.toInt().coerceIn(0, 5)
    val r0: Float
    val g0: Float
    val b0: Float
    when (sector) {
        0 -> { r0 = c; g0 = x; b0 = 0f }
        1 -> { r0 = x; g0 = c; b0 = 0f }
        2 -> { r0 = 0f; g0 = c; b0 = x }
        3 -> { r0 = 0f; g0 = x; b0 = c }
        4 -> { r0 = x; g0 = 0f; b0 = c }
        else -> { r0 = c; g0 = 0f; b0 = x }
    }
    val r = ((r0 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = ((g0 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = ((b0 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}

private const val HEX_DIGITS = "0123456789ABCDEF"

private fun packedToHex(rgb: Int): String {
    val chars = CharArray(7)
    chars[0] = '#'
    chars[1] = HEX_DIGITS[(rgb shr 20) and 0xF]
    chars[2] = HEX_DIGITS[(rgb shr 16) and 0xF]
    chars[3] = HEX_DIGITS[(rgb shr 12) and 0xF]
    chars[4] = HEX_DIGITS[(rgb shr 8) and 0xF]
    chars[5] = HEX_DIGITS[(rgb shr 4) and 0xF]
    chars[6] = HEX_DIGITS[rgb and 0xF]
    return String(chars)
}

/**
 * Converts HSV to an uppercase `#RRGGBB` wire string. Hue wraps around 360°,
 * saturation and value are clamped to 0..1. Out-of-range inputs never throw.
 */
fun hsvToRgbHex(hueDeg: Float, saturation: Float, value: Float = 1f): String {
    if (hueDeg.isNaN() || saturation.isNaN() || value.isNaN()) return "#FFFFFF"
    return packedToHex(hsvToRgbPacked(hueDeg, saturation, value))
}

/**
 * Converts any `#RRGGBB` string into its wheel polar position. Malformed or
 * empty input falls back safely to pure white at the wheel centre.
 */
fun hexToWheelPolar(hex: String): WheelPolar {
    val rgb = parseHexRgb(hex) ?: return WheelPolar(0f, 0f, 1f)
    val r = rgb.first
    val g = rgb.second
    val b = rgb.third
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val value = max
    val saturation = if (max <= 0f) 0f else delta / max
    val hue = if (delta <= 1e-6f) {
        0f
    } else {
        val raw = when (max) {
            r -> (g - b) / delta
            g -> 2f + (b - r) / delta
            else -> 4f + (r - g) / delta
        }
        ((raw * 60f) % 360f + 360f) % 360f
    }
    return WheelPolar(hue, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
}

/**
 * Touch offset relative to the wheel centre -> `#RRGGBB` on the V=1 plane.
 * Points outside [radius] clamp to the fully saturated outer ring; the exact
 * centre returns pure white. Screen coordinates: +x right, +y down, so hue
 * rises clockwise (0° red at right, 120° green lower-left, 240° blue upper-left).
 */
fun wheelOffsetToHex(dx: Float, dy: Float, radius: Float): String {
    if (!(radius > 0f) || dx.isNaN() || dy.isNaN() || dx.isInfinite() || dy.isInfinite()) {
        return "#FFFFFF"
    }
    val dist = hypot(dx, dy)
    if (dist < 1e-4f) return hsvToRgbHex(0f, 0f, 1f)
    val saturation = (dist / radius).coerceIn(0f, 1f)
    val hue = ((atan2(dy, dx) * 180f / PI.toFloat()) % 360f + 360f) % 360f
    return hsvToRgbHex(hue, saturation, 1f)
}

// ---------------------------------------------------------------------------
// One-shot offscreen rasterisation of the wheel (only rebuilt on size change)
// ---------------------------------------------------------------------------

private fun renderWheelBitmap(sizePx: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val centre = sizePx / 2f
    val radius = centre - 0.5f
    val pixels = IntArray(sizePx * sizePx)
    var idx = 0
    for (y in 0 until sizePx) {
        val dy = y + 0.5f - centre
        for (x in 0 until sizePx) {
            val dx = x + 0.5f - centre
            val dist = hypot(dx, dy)
            // 1px anti-aliased rim on the circle boundary.
            val edge = radius - dist + 0.5f
            if (edge <= 0f) {
                pixels[idx++] = 0
                continue
            }
            val alpha = (edge.coerceAtMost(1f) * 255f).roundToInt()
            val saturation = (dist / radius).coerceIn(0f, 1f)
            val hue = if (dist < 1e-4f) {
                0f
            } else {
                ((atan2(dy, dx) * 180f / PI.toFloat()) % 360f + 360f) % 360f
            }
            val rgb = hsvToRgbPacked(hue, saturation, 1f)
            pixels[idx++] = (alpha shl 24) or rgb
        }
    }
    bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    return bitmap
}

/**
 * Process-wide wheel bitmap cache keyed by pixel size. The bitmap is shared
 * across recompositions / screen entries and deliberately never recycled on
 * dispose (a cached instance may still be shown by another composable).
 */
private object WheelBitmapCache {
    private val lock = Any()
    private val cache = HashMap<Int, Bitmap>()

    fun obtain(sizePx: Int): Bitmap? {
        synchronized(lock) {
            cache[sizePx]?.let { if (!it.isRecycled) return it }
        }
        // OOM / allocation failures degrade to the vector fallback instead of
        // crashing the light screen.
        val created = runCatching { renderWheelBitmap(sizePx) }.getOrNull() ?: return null
        synchronized(lock) {
            val existing = cache[sizePx]
            if (existing != null && !existing.isRecycled) return existing
            cache[sizePx] = created
        }
        return created
    }
}

/**
 * Traditional circular HSV colour wheel.
 *
 * - The wheel artwork is rasterised once per pixel size into an offscreen
 *   `Bitmap` (360° hue sweep + radial saturation ramp at V = 1); the bitmap is
 *   recycled when the size changes or the composable leaves the tree.
 * - Dragging only updates the selected colour state — zero bitmap rebuilds,
 *   zero new RenderTargets, no frame drops while scrubbing.
 * - Touch inside the wheel is consumed so the enclosing `verticalScroll`
 *   never steals the gesture.
 */
@Composable
fun ColorWheelPicker(
    selectedHex: String,
    onColorChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    wheelSize: Dp = 196.dp,
) {
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    val currentOnColorChange by rememberUpdatedState(onColorChange)
    val rimBrush = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.90f),
                Color.White.copy(alpha = 0.28f),
            )
        )
    }
    val sizePx = with(density) { wheelSize.roundToPx() }.coerceAtLeast(8)

    // Process-wide cached bitmap: entering the LED screen no longer re-rasterises
    // ~400k pixels on the main thread. A failed allocation degrades to a simple
    // sweep-gradient circle.
    val bitmap = remember(sizePx) { WheelBitmapCache.obtain(sizePx) }
    val image: ImageBitmap? = remember(bitmap) { bitmap?.asImageBitmap() }

    val polar = remember(selectedHex) { hexToWheelPolar(selectedHex) }
    val thumbColor = remember(selectedHex) { parseHexColor(selectedHex) ?: Color.White }

    val apiHasBlurMask = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    val wheelShadowPaint = remember(density, apiHasBlurMask) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.argb(46, 8, 20, 40)
            if (apiHasBlurMask) {
                maskFilter = android.graphics.BlurMaskFilter(
                    with(density) { 9.dp.toPx() },
                    android.graphics.BlurMaskFilter.Blur.NORMAL,
                )
            }
        }
    }
    val thumbShadowPaint = remember(density, apiHasBlurMask) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.argb(78, 0, 0, 0)
            if (apiHasBlurMask) {
                maskFilter = android.graphics.BlurMaskFilter(
                    with(density) { 3.5.dp.toPx() },
                    android.graphics.BlurMaskFilter.Blur.NORMAL,
                )
            }
        }
    }

    val thumbDiameter = 24.dp
    val wheelRadius = wheelSize / 2f - 1.dp
    val angle = polar.hueDeg * (PI / 180.0)
    val thumbRadiusFromCentre = polar.saturation.coerceIn(0f, 1f)
    val thumbCentreX = wheelSize / 2f + wheelRadius * (cos(angle) * thumbRadiusFromCentre).toFloat()
    val thumbCentreY = wheelSize / 2f + wheelRadius * (sin(angle) * thumbRadiusFromCentre).toFloat()

    Box(
        modifier = modifier
            .size(wheelSize)
            .pointerInput(sizePx) {
                val radius = minOf(size.width, size.height) / 2f - 0.5f
                val cx = size.width / 2f
                val cy = size.height / 2f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    haptic()
                    var last = wheelOffsetToHex(down.position.x - cx, down.position.y - cy, radius)
                    currentOnColorChange(last)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        val hex = wheelOffsetToHex(change.position.x - cx, change.position.y - cy, radius)
                        if (hex != last) {
                            last = hex
                            currentOnColorChange(hex)
                        }
                    }
                }
            },
    ) {
        // Soft drop shadow under the disc.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawCircle(
                            center.x,
                            center.y,
                            size.minDimension / 2f - 1.dp.toPx(),
                            wheelShadowPaint,
                        )
                    }
                }
        )
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "HSV 自由色轮",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        } else {
            // Safe fallback when the wheel bitmap could not be allocated.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(
                        Brush.sweepGradient(
                            listOf(
                                Color.Red,
                                Color.Yellow,
                                Color.Green,
                                Color.Cyan,
                                Color.Blue,
                                Color.Magenta,
                                Color.Red,
                            )
                        )
                    )
            )
        }
        // 1dp liquid-glass hairline rim.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = 1.dp,
                    brush = rimBrush,
                    shape = CircleShape,
                )
        )
        // Selection thumb: solid fill + inner white ring + outer dark hairline.
        Box(
            modifier = Modifier
                .offset(
                    x = thumbCentreX - thumbDiameter / 2f,
                    y = thumbCentreY - thumbDiameter / 2f,
                )
                .size(thumbDiameter)
                .drawBehind {
                    val c = center
                    val rOuter = size.minDimension / 2f
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawCircle(
                            c.x,
                            c.y + 1.5.dp.toPx(),
                            rOuter + 0.5.dp.toPx(),
                            thumbShadowPaint,
                        )
                    }
                    // White ring.
                    drawCircle(Color.White, radius = rOuter, center = c)
                    // Outer dark hairline keeps the thumb visible on bright yellow / white.
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.34f),
                        radius = rOuter,
                        center = c,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    // Selected solid colour core.
                    val fillR = rOuter - 2.5.dp.toPx()
                    drawCircle(thumbColor, radius = fillR, center = c)
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.18f),
                        radius = fillR,
                        center = c,
                        style = Stroke(width = 0.75.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
        )
    }
}
