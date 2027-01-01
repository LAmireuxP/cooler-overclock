package com.cooler.overclock.ui.components.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Continuous-curvature ("squircle") rounded rectangle: Apple's
 * `CALayer.cornerCurve = .continuous` geometry, expressed in exactly three
 * cubic Bezier segments per corner.
 *
 * A plain circular corner joins the straight edge with a curvature jump
 * (G1 only: `0 -> 1/r`), which the eye reads as a visible seam. Here the
 * circular arc is preceded and followed by a short easing curve that ramps the
 * curvature from `0` to `1/r` and back, so position, tangent *and* curvature
 * are continuous (G2).
 *
 * Corner local frame: the vertex is `(0, 0)`, the incoming straight edge lies
 * on `y = 0` (`x <= 0`), the outgoing straight edge on `x = 0` (`y >= 0`) and
 * the circular arc centre is `(-r, r)`.
 *
 * Only arithmetic on path points is done on the CPU, and each path is built
 * once per size and cached by [SmoothCornerShape] - the draw phase just replays
 * 12 cubic Beziers, with no polyline sampling, no `arcTo` seams, no per-frame
 * path allocation.
 */
object SmoothCornerGeometry {

    /**
     * Default corner smoothing: the "continuous" corner curve Apple uses for
     * `CALayer.cornerCurve = .continuous` / SwiftUI `.rect(cornerRadius:)`.
     * `0f` degenerates to a plain circular corner, `1f` is the roundest
     * continuous corner still free of straight-edge overlap.
     */
    const val DEFAULT_SMOOTHING = 0.6f

    private const val EPS = 1e-4f
    private const val HALF_PI = (PI / 2.0).toFloat()

    /** A cubic Bezier segment with helpers used by the unit tests. */
    data class Cubic(val p0: Offset, val p1: Offset, val p2: Offset, val p3: Offset) {

        fun pointAt(t: Float): Offset {
            val mt = 1f - t
            val a = mt * mt * mt
            val b = 3f * mt * mt * t
            val c = 3f * mt * t * t
            val d = t * t * t
            return Offset(
                a * p0.x + b * p1.x + c * p2.x + d * p3.x,
                a * p0.y + b * p1.y + c * p2.y + d * p3.y,
            )
        }

        fun derivativeAt(t: Float): Offset {
            val mt = 1f - t
            val a = 3f * mt * mt
            val b = 6f * mt * t
            val c = 3f * t * t
            return Offset(
                a * (p1.x - p0.x) + b * (p2.x - p1.x) + c * (p3.x - p2.x),
                a * (p1.y - p0.y) + b * (p2.y - p1.y) + c * (p3.y - p2.y),
            )
        }

        fun secondDerivativeAt(t: Float): Offset {
            val a = 6f * (1f - t)
            val b = 6f * t
            return Offset(
                a * (p2.x - 2f * p1.x + p0.x) + b * (p3.x - 2f * p2.x + p1.x),
                a * (p2.y - 2f * p1.y + p0.y) + b * (p3.y - 2f * p2.y + p1.y),
            )
        }

        /** Curvature `kappa = |B' x B''| / |B'|^3` at parameter [t]. */
        fun curvatureAt(t: Float): Float {
            val d1 = derivativeAt(t)
            val d2 = secondDerivativeAt(t)
            val speed = d1.getDistance()
            if (speed < 1e-6f) return 0f
            return abs(d1.x * d2.y - d1.y * d2.x) / (speed * speed * speed)
        }
    }

    /**
     * Resolves the four physical corner radii (top-left, top-right,
     * bottom-right, bottom-left, in px) so that no two corners on the same edge
     * can ever overlap: each radius is first clamped to half of the shorter
     * side, then the two radii of every edge are scaled down proportionally -
     * Compose's standard `CornerBasedShape` shrink, applied per corner so a
     * radius stays single-valued.
     */
    fun resolveRadii(width: Float, height: Float, radiiPx: FloatArray): FloatArray {
        val w = if (width.isFinite()) width.coerceAtLeast(0f) else 0f
        val h = if (height.isFinite()) height.coerceAtLeast(0f) else 0f
        val limit = min(w, h) * 0.5f
        val r = FloatArray(4) { i ->
            val v = radiiPx.getOrElse(i) { 0f }
            if (v.isFinite()) v.coerceIn(0f, limit) else 0f
        }
        val scale = floatArrayOf(1f, 1f, 1f, 1f)
        fun shrinkEdge(length: Float, a: Int, b: Int) {
            val sum = r[a] + r[b]
            if (sum > length && sum > 0f) {
                val k = length / sum
                if (k < scale[a]) scale[a] = k
                if (k < scale[b]) scale[b] = k
            }
        }
        shrinkEdge(w, 0, 1) // top:    TL, TR
        shrinkEdge(h, 1, 2) // right:  TR, BR
        shrinkEdge(w, 3, 2) // bottom: BL, BR
        shrinkEdge(h, 0, 3) // left:   TL, BL
        for (i in 0..3) r[i] *= scale[i]
        return r
    }

    /**
     * Distributes the two corner extents of one edge of length [length].
     *
     * The desired extent of a corner is `r * (1 + smoothing)` (the length the
     * curvature easing needs). When both corners fit, they get exactly that;
     * otherwise the leftover `length - r_a - r_b` is shared in proportion to
     * the radii, so `r_i <= p_i <= r_i * (1 + smoothing)` and
     * `p_a + p_b <= length` always hold and corners never overlap - including
     * unequal corners (bottom sheets) and full pills (`999.dp`).
     */
    fun edgeExtensions(length: Float, ra: Float, rb: Float, smoothing: Float): FloatArray {
        val l = if (length.isFinite()) length.coerceAtLeast(0f) else 0f
        val s = sanitizeSmoothing(smoothing)
        if (ra <= 0f && rb <= 0f) return floatArrayOf(0f, 0f)
        val reach = (ra + rb) * (1f + s)
        if (reach <= l) return floatArrayOf(ra * (1f + s), rb * (1f + s))
        val avail = (l - ra - rb).coerceAtLeast(0f)
        val sum = ra + rb
        if (sum <= 0f) return floatArrayOf(0f, 0f)
        return floatArrayOf(ra + avail * ra / sum, rb + avail * rb / sum)
    }

    /**
     * Horizontal in-bend: eases the straight edge (`P0`, on `y = 0`) into the
     * circular arc at sweep angle [gamma]. Returns `null` when the corner needs
     * no easing (zero radius / zero smoothing).
     *
     * `P1` and `P2` both sit on the straight edge, so `kappa(0) == 0` exactly;
     * `P2`, `P3` and the arc are collinear, and `b` is solved from
     * `kappa(1) = 1/r`, so the join is G2 in tangent *and* curvature.
     */
    fun inBendCubic(radiusPx: Float, extentPx: Float, gamma: Float): Cubic? {
        val r = radiusPx
        val p = extentPx
        if (r <= EPS || p <= EPS || gamma <= EPS) return null
        val dTan = r * tan(gamma * 0.5f)
        val p2x = -r + dTan
        val sinGamma = sin(gamma)
        val b = if (sinGamma <= EPS) 0f else min(1.5f * dTan * dTan / (r * sinGamma), 0.9f * (p + p2x))
        return Cubic(
            p0 = Offset(-p, 0f),
            p1 = Offset(p2x - b, 0f),
            p2 = Offset(p2x, 0f),
            p3 = Offset(-r + r * sinGamma, r * (1f - cos(gamma))),
        )
    }

    /**
     * Vertical out-bend: the exact mirror of [inBendCubic]; eases the arc out
     * onto the straight edge (`P3`, on `x = 0`) with `kappa = 0` there.
     */
    fun outBendCubic(radiusPx: Float, extentPx: Float, gamma: Float): Cubic? {
        val r = radiusPx
        val p = extentPx
        if (r <= EPS || p <= EPS || gamma <= EPS) return null
        val dTan = r * tan(gamma * 0.5f)
        val p2y = r - dTan
        val sinGamma = sin(gamma)
        val b = if (sinGamma <= EPS) 0f else min(1.5f * dTan * dTan / (r * sinGamma), 0.9f * (p - p2y))
        return Cubic(
            p0 = Offset(-r * (1f - cos(gamma)), r - r * sin(gamma)),
            p1 = Offset(0f, p2y),
            p2 = Offset(0f, p2y + b),
            p3 = Offset(0f, p),
        )
    }

    /**
     * The circular part of the corner between the two easing curves
     * (`beta = pi/2 - gammaIn - gammaOut`), as the standard arc cubic with
     * `k = 4/3 * tan(beta / 4)` (radial error < 0.001 px). Returns `null` when
     * the arc is degenerate.
     */
    fun cornerArcCubic(radiusPx: Float, gammaIn: Float, gammaOut: Float): Cubic? {
        val r = radiusPx
        if (r <= EPS) return null
        val beta = HALF_PI - gammaIn - gammaOut
        if (beta <= EPS) return null
        val k = (4f / 3f) * tan(beta * 0.25f)
        val t0 = -HALF_PI + gammaIn
        val t1 = -gammaOut
        val cos0 = cos(t0)
        val sin0 = sin(t0)
        val cos1 = cos(t1)
        val sin1 = sin(t1)
        val p0 = Offset(-r + r * cos0, r + r * sin0)
        val p3 = Offset(-r + r * cos1, r + r * sin1)
        val kr = k * r
        return Cubic(
            p0 = p0,
            p1 = Offset(p0.x - kr * sin0, p0.y + kr * cos0),
            p2 = Offset(p3.x + kr * sin1, p3.y - kr * cos1),
            p3 = p3,
        )
    }

    /** Sanitises a smoothing factor into `[0, 1]`; `NaN` falls back to the default. */
    fun sanitizeSmoothing(smoothing: Float): Float =
        if (smoothing.isFinite()) smoothing.coerceIn(0f, 1f) else DEFAULT_SMOOTHING

    /**
     * Builds the clockwise outline into [path].
     *
     * @param size outer bounds of the shape.
     * @param radiiPx four physical radii in px: top-left, top-right,
     *   bottom-right, bottom-left.
     * @param smoothing `0` = plain circular corners, `0.6` = Apple continuous.
     * @param insetPx shrinks every edge inwards, with the radii shrunk by the
     *   same amount, so a stroke drawn on it is exactly concentric.
     */
    fun buildPath(
        size: Size,
        radiiPx: FloatArray,
        smoothing: Float = DEFAULT_SMOOTHING,
        insetPx: Float = 0f,
        path: Path = Path(),
    ): Path {
        path.reset()
        val rawW = size.width
        val rawH = size.height
        if (!rawW.isFinite() || !rawH.isFinite() || rawW <= 0f || rawH <= 0f) return path
        val inset = if (insetPx.isFinite()) insetPx.coerceIn(0f, min(rawW, rawH) * 0.5f) else 0f
        val w = rawW - 2f * inset
        val h = rawH - 2f * inset
        if (w <= 0f || h <= 0f) return path
        val s = sanitizeSmoothing(smoothing)
        val radii = resolveRadii(
            w,
            h,
            FloatArray(4) { i -> (radiiPx.getOrElse(i) { 0f } - inset).coerceAtLeast(0f) },
        )

        // Horizontal / vertical reach of every corner (never overlapping).
        val top = edgeExtensions(w, radii[0], radii[1], s) // TL, TR
        val right = edgeExtensions(h, radii[1], radii[2], s) // TR, BR
        val bottom = edgeExtensions(w, radii[3], radii[2], s) // BL, BR
        val left = edgeExtensions(h, radii[0], radii[3], s) // TL, BL

        fun gamma(extent: Float, radius: Float): Float {
            if (radius <= EPS) return 0f
            return HALF_PI * 0.5f * (extent / radius - 1f).coerceIn(0f, s)
        }

        val x0 = inset
        val y0 = inset
        val x1 = inset + w
        val y1 = inset + h

        // Clockwise: top edge left -> right, right edge top -> bottom, ...
        // Corner entry/exit directions are unit vectors in screen space.
        path.moveTo(x0 + top[0], y0)

        // Top-right: enters along +x on the top edge (extent top[1]), leaves
        // along +y on the right edge (extent right[0]).
        path.lineTo(x1 - top[1], y0)
        emitCorner(
            path = path,
            vx = x1,
            vy = y0,
            ex = 1f,
            ey = 0f,
            ox = 0f,
            oy = 1f,
            radius = radii[1],
            inExtent = top[1],
            inGamma = gamma(top[1], radii[1]),
            outExtent = right[0],
            outGamma = gamma(right[0], radii[1]),
        )
        // Bottom-right: enters along +y on the right edge, leaves along -x.
        path.lineTo(x1, y1 - right[1])
        emitCorner(
            path = path,
            vx = x1,
            vy = y1,
            ex = 0f,
            ey = 1f,
            ox = -1f,
            oy = 0f,
            radius = radii[2],
            inExtent = right[1],
            inGamma = gamma(right[1], radii[2]),
            outExtent = bottom[1],
            outGamma = gamma(bottom[1], radii[2]),
        )
        // Bottom-left: enters along -x on the bottom edge, leaves along -y.
        path.lineTo(x0 + bottom[0], y1)
        emitCorner(
            path = path,
            vx = x0,
            vy = y1,
            ex = -1f,
            ey = 0f,
            ox = 0f,
            oy = -1f,
            radius = radii[3],
            inExtent = bottom[0],
            inGamma = gamma(bottom[0], radii[3]),
            outExtent = left[1],
            outGamma = gamma(left[1], radii[3]),
        )
        // Top-left: enters along -y on the left edge, leaves along +x.
        path.lineTo(x0, y0 + left[0])
        emitCorner(
            path = path,
            vx = x0,
            vy = y0,
            ex = 0f,
            ey = -1f,
            ox = 1f,
            oy = 0f,
            radius = radii[0],
            inExtent = left[0],
            inGamma = gamma(left[0], radii[0]),
            outExtent = top[0],
            outGamma = gamma(top[0], radii[0]),
        )
        path.close()
        return path
    }

    /**
     * Appends one corner: easing curve, circular arc, easing curve, in the
     * corner's local frame mapped onto the rectangle by [ex]/[ey] (incoming
     * edge direction) and [ox]/[oy] (outgoing edge direction).
     */
    private fun emitCorner(
        path: Path,
        vx: Float,
        vy: Float,
        ex: Float,
        ey: Float,
        ox: Float,
        oy: Float,
        radius: Float,
        inExtent: Float,
        inGamma: Float,
        outExtent: Float,
        outGamma: Float,
    ) {
        if (radius <= EPS) {
            path.lineTo(vx, vy)
            return
        }
        val inCubic = inBendCubic(radius, inExtent, inGamma)
        if (inCubic != null) {
            path.cubicTo(
                vx + inCubic.p1.x * ex + inCubic.p1.y * ox, vy + inCubic.p1.x * ey + inCubic.p1.y * oy,
                vx + inCubic.p2.x * ex + inCubic.p2.y * ox, vy + inCubic.p2.x * ey + inCubic.p2.y * oy,
                vx + inCubic.p3.x * ex + inCubic.p3.y * ox, vy + inCubic.p3.x * ey + inCubic.p3.y * oy,
            )
        } else {
            path.lineTo(vx - radius * ex, vy - radius * ey)
        }
        val arc = cornerArcCubic(radius, inGamma, outGamma)
        val outCubic = outBendCubic(radius, outExtent, outGamma)
        if (arc != null) {
            path.cubicTo(
                vx + arc.p1.x * ex + arc.p1.y * ox, vy + arc.p1.x * ey + arc.p1.y * oy,
                vx + arc.p2.x * ex + arc.p2.y * ox, vy + arc.p2.x * ey + arc.p2.y * oy,
                vx + arc.p3.x * ex + arc.p3.y * ox, vy + arc.p3.x * ey + arc.p3.y * oy,
            )
        } else if (outCubic != null) {
            path.lineTo(vx + outCubic.p0.x * ex + outCubic.p0.y * ox, vy + outCubic.p0.x * ey + outCubic.p0.y * oy)
        }
        if (outCubic != null) {
            path.cubicTo(
                vx + outCubic.p1.x * ex + outCubic.p1.y * ox, vy + outCubic.p1.x * ey + outCubic.p1.y * oy,
                vx + outCubic.p2.x * ex + outCubic.p2.y * ox, vy + outCubic.p2.x * ey + outCubic.p2.y * oy,
                vx + outCubic.p3.x * ex + outCubic.p3.y * ox, vy + outCubic.p3.x * ey + outCubic.p3.y * oy,
            )
        } else {
            path.lineTo(vx + outExtent * ox, vy + outExtent * oy)
        }
    }
}

/**
 * Continuous-curvature rounded rectangle as a Compose [Shape].
 *
 * `SmoothCornerShape(28.dp)` replaces `RoundedCornerShape(28.dp)` one to one;
 * the four-corner constructor covers bottom sheets, dialogs and chips.
 *
 * The outline and the inset (stroke) outline are cached per size, density and
 * layout direction, so the draw phase never allocates or re-tessellates a path.
 */
class SmoothCornerShape(
    val topStart: Dp,
    val topEnd: Dp = topStart,
    val bottomEnd: Dp = topStart,
    val bottomStart: Dp = topStart,
    smoothing: Float = SmoothCornerGeometry.DEFAULT_SMOOTHING,
) : Shape {

    val smoothing: Float = SmoothCornerGeometry.sanitizeSmoothing(smoothing)

    private class Slot {
        var width = Float.NaN
        var height = Float.NaN
        var density = Float.NaN
        var inset = Float.NaN
        var ltr = true
        var path: Path? = null
    }

    private val outerSlot = Slot()
    private val insetSlot = Slot()

    /** Physical radii in px (top-left, top-right, bottom-right, bottom-left). */
    fun radiiPx(layoutDirection: LayoutDirection, density: Density): FloatArray {
        val ts = with(density) { topStart.toPx() }
        val te = with(density) { topEnd.toPx() }
        val be = with(density) { bottomEnd.toPx() }
        val bs = with(density) { bottomStart.toPx() }
        return if (layoutDirection == LayoutDirection.Rtl) {
            floatArrayOf(te, ts, bs, be)
        } else {
            floatArrayOf(ts, te, be, bs)
        }
    }

    /** Cached outer outline for [size] in [layoutDirection] at [density]. */
    fun pathFor(size: Size, layoutDirection: LayoutDirection, density: Density): Path =
        cached(outerSlot, size, 0f, layoutDirection, density)

    /**
     * Cached outline shrunk by [insetPx] (radii shrink by the same amount), so
     * a hairline stroke drawn on it is exactly concentric with the outer edge.
     */
    fun insetPathFor(
        size: Size,
        insetPx: Float,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path = cached(insetSlot, size, insetPx, layoutDirection, density)

    private fun cached(
        slot: Slot,
        size: Size,
        insetPx: Float,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path {
        val ltr = layoutDirection != LayoutDirection.Rtl
        val hit = slot.path
        if (hit != null &&
            slot.width == size.width &&
            slot.height == size.height &&
            slot.density == density.density &&
            slot.inset == insetPx &&
            slot.ltr == ltr
        ) {
            return hit
        }
        val path = SmoothCornerGeometry.buildPath(
            size = size,
            radiiPx = radiiPx(layoutDirection, density),
            smoothing = smoothing,
            insetPx = insetPx,
        )
        slot.path = path
        slot.width = size.width
        slot.height = size.height
        slot.density = density.density
        slot.inset = insetPx
        slot.ltr = ltr
        return path
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(pathFor(size, layoutDirection, density))

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmoothCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            smoothing == other.smoothing
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + smoothing.hashCode()
        return result
    }

    override fun toString(): String =
        "SmoothCornerShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, " +
            "bottomStart=$bottomStart, smoothing=$smoothing)"
}

/**
 * Builds a standalone continuous-curvature rounded-rect path, used by the
 * pre-API-28 shadow fallback for its concentric expanded shells.
 */
fun buildSmoothRoundedRectPath(
    size: Size,
    radiiPx: FloatArray,
    smoothing: Float = SmoothCornerGeometry.DEFAULT_SMOOTHING,
): Path = SmoothCornerGeometry.buildPath(size = size, radiiPx = radiiPx, smoothing = smoothing)

/**
 * Fills and/or strokes a [SmoothCornerShape] from cached paths, without a
 * `clip(Outline.Generic)` layer (which would force HWUI to rasterise a software
 * path mask on every frame).
 *
 * The optional drop shadow reuses the shared cached-bitmap painter, and the
 * border is drawn on the concentric inset outline so it sits fully inside the
 * shape instead of being halved by the bounds.
 */
@Composable
fun Modifier.smoothSurface(
    shape: SmoothCornerShape,
    fill: Color = Color.Unspecified,
    fillBrush: Brush? = null,
    borderWidth: Dp = 0.dp,
    borderColor: Color = Color.Unspecified,
    borderBrush: Brush? = null,
    shadowAlpha: Float = 0f,
    shadowBlurRadius: Dp = 16.dp,
    shadowOffsetY: Dp = 6.dp,
): Modifier {
    val shadowPainter = if (shadowAlpha > 0f) {
        rememberGlassShadowPainter(shape, shadowBlurRadius, shadowOffsetY)
    } else {
        null
    }
    return this.drawBehind {
        shadowPainter?.draw(this, shadowAlpha.coerceIn(0f, 1f))
        if (fillBrush != null) {
            drawPath(shape.pathFor(size, layoutDirection, this), fillBrush)
        } else if (fill != Color.Unspecified) {
            drawPath(shape.pathFor(size, layoutDirection, this), fill)
        }
        if (borderWidth > 0.dp && (borderBrush != null || borderColor != Color.Unspecified)) {
            val stroke = borderWidth.toPx()
            val strokePath = shape.insetPathFor(size, stroke * 0.5f, layoutDirection, this)
            if (borderBrush != null) {
                drawPath(strokePath, borderBrush, style = Stroke(width = stroke))
            } else {
                drawPath(strokePath, borderColor, style = Stroke(width = stroke))
            }
        }
    }
}
