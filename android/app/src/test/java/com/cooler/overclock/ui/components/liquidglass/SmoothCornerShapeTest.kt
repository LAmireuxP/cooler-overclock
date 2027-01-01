package com.cooler.overclock.ui.components.liquidglass

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure JVM verification of the G2 (continuous-curvature) corner geometry plus
 * the [SmoothCornerShape] path cache.
 *
 * The curvature checks are the whole point of the shape: a plain circular
 * corner jumps from curvature `0` on the straight edge to `1 / r` on the arc
 * (G1 only), while every join produced here is continuous in both tangent and
 * curvature (G2).
 */
class SmoothCornerShapeTest {

    private val density = Density(density = 3f, fontScale = 1f)
    private val s = SmoothCornerGeometry.DEFAULT_SMOOTHING
    private val gammaMax = (PI / 4.0).toFloat() * SmoothCornerGeometry.DEFAULT_SMOOTHING

    private fun px(value: Int): Float = with(density) { value.dp.toPx() }

    // ---------------------------------------------------------------- G2 math

    @Test
    fun `apple continuous smoothing is 0_6`() {
        assertEquals(0.6f, SmoothCornerGeometry.DEFAULT_SMOOTHING, 0f)
        assertEquals(0.6f, LiquidGlassGeometry.DefaultSmoothing, 0f)
    }

    @Test
    fun `in bend leaves the straight edge with zero curvature`() {
        val r = 96f
        val cubic = SmoothCornerGeometry.inBendCubic(r, r * (1f + s), gammaMax)!!
        // P0, P1 and P2 all sit on the straight edge: kappa(0) is exactly zero.
        assertEquals(0f, cubic.p0.y, 0f)
        assertEquals(0f, cubic.p1.y, 0f)
        assertEquals(0f, cubic.p2.y, 0f)
        assertEquals(0f, cubic.curvatureAt(0f), 1e-6f)
        // The tangent at the edge is exactly horizontal.
        assertEquals(0f, cubic.derivativeAt(0f).y, 0f)
    }

    @Test
    fun `in bend meets the arc with matching tangent and curvature`() {
        val r = 64f
        val g = gammaMax
        val cubic = SmoothCornerGeometry.inBendCubic(r, r * (1f + s), g)!!
        // Curvature at the arc join is exactly 1 / r.
        assertEquals(1f / r, cubic.curvatureAt(1f), 1e-3f)
        // Tangent at the join is parallel to the circle tangent (cos g, sin g).
        val d = cubic.derivativeAt(1f)
        val cross = d.x * sin(g) - d.y * cos(g)
        assertEquals(0f, cross / d.getDistance(), 1e-3f)
        // And the join point lies on the radius circle centred at (-r, r).
        assertEquals(r, hypot(cubic.p3.x + r, cubic.p3.y - r), 1e-3f)
    }

    @Test
    fun `out bend lands on the straight edge with zero curvature`() {
        val r = 64f
        val g = gammaMax
        val cubic = SmoothCornerGeometry.outBendCubic(r, r * (1f + s), g)!!
        assertEquals(0f, cubic.curvatureAt(1f), 1e-6f)
        assertEquals(1f / r, cubic.curvatureAt(0f), 1e-3f)
        assertEquals(r, hypot(cubic.p0.x + r, cubic.p0.y - r), 1e-3f)
        // It ends on the outgoing edge with a degenerate (straight-ahead) handle.
        assertEquals(0f, cubic.p3.x, 0f)
        assertEquals(r * (1f + s), cubic.p3.y, 1e-4f)
    }

    @Test
    fun `corner arc is a true circular arc of radius r`() {
        val r = 80f
        val arc = SmoothCornerGeometry.cornerArcCubic(r, gammaMax, gammaMax)!!
        assertEquals(1f / r, arc.curvatureAt(0f), 1e-3f)
        assertEquals(1f / r, arc.curvatureAt(1f), 1e-3f)
        assertEquals(r, hypot(arc.p0.x + r, arc.p0.y - r), 1e-3f)
        assertEquals(r, hypot(arc.p3.x + r, arc.p3.y - r), 1e-3f)
        // The arc spans pi/2 - 2 * gamma, so it stops short of both edges.
        assertTrue(arc.p0.y < r && arc.p0.x > -r)
        assertTrue(arc.p3.x < 0f && arc.p3.y < r)
    }

    @Test
    fun `zero smoothing degenerates to a plain circular corner`() {
        val r = 40f
        // No easing curve is emitted at smoothing 0 ...
        assertEquals(null, SmoothCornerGeometry.inBendCubic(r, r, 0f))
        // ... and the arc becomes the full quarter circle.
        val arc = SmoothCornerGeometry.cornerArcCubic(r, 0f, 0f)!!
        assertEquals(-r, arc.p0.x, 1e-4f)
        assertEquals(0f, arc.p0.y, 1e-4f)
        assertEquals(0f, arc.p3.x, 1e-4f)
        assertEquals(r, arc.p3.y, 1e-4f)
    }

    // ------------------------------------------------------- smoothing sweep

    @Test
    fun `bend control points stay monotonic across the smoothing range`() {
        val r = 64f
        val smoothings = listOf(0.01f, 0.1f, 0.3f, 0.6f, 0.9f, 1.0f)
        for (sm in smoothings) {
            val gamma = (PI / 4.0).toFloat() * sm
            val extent = r * (1f + sm)
            val inBend = SmoothCornerGeometry.inBendCubic(r, extent, gamma)
            val outBend = SmoothCornerGeometry.outBendCubic(r, extent, gamma)
            assertNotNull("in-bend missing at smoothing=$sm", inBend)
            assertNotNull("out-bend missing at smoothing=$sm", outBend)
            for ((label, cubic) in listOf("in" to inBend!!, "out" to outBend!!)) {
                assertTrue(
                    "$label x not monotonic at smoothing=$sm: " +
                        "${cubic.p0.x}, ${cubic.p1.x}, ${cubic.p2.x}, ${cubic.p3.x}",
                    cubic.p0.x <= cubic.p1.x &&
                        cubic.p1.x <= cubic.p2.x &&
                        cubic.p2.x <= cubic.p3.x,
                )
                assertTrue(
                    "$label y not monotonic at smoothing=$sm: " +
                        "${cubic.p0.y}, ${cubic.p1.y}, ${cubic.p2.y}, ${cubic.p3.y}",
                    cubic.p0.y <= cubic.p1.y &&
                        cubic.p1.y <= cubic.p2.y &&
                        cubic.p2.y <= cubic.p3.y,
                )
            }
        }
    }

    @Test
    fun `full smoothing drops the arc and still builds paths`() {
        val r = 64f
        val fullGamma = (PI / 4.0).toFloat()
        // gammaIn + gammaOut = pi/2 leaves no circular arc segment.
        assertEquals(null, SmoothCornerGeometry.cornerArcCubic(r, fullGamma, fullGamma))

        val shape = SmoothCornerShape(28.dp, smoothing = 1.0f)
        val size = Size(380f, 160f)
        assertNotNull(shape.pathFor(size, LayoutDirection.Ltr, density))
        assertNotNull(shape.insetPathFor(size, 1.5f, LayoutDirection.Ltr, density))

        // The full-smoothing bend cubics meet each other end to end (no gap
        // where the arc used to be) and remain finite.
        val inBend = SmoothCornerGeometry.inBendCubic(r, 2f * r, fullGamma)!!
        val outBend = SmoothCornerGeometry.outBendCubic(r, 2f * r, fullGamma)!!
        assertEquals(inBend.p3.x, outBend.p0.x, 1e-4f)
        assertEquals(inBend.p3.y, outBend.p0.y, 1e-4f)
        for (cubic in listOf(inBend, outBend)) {
            for (p in listOf(cubic.p0, cubic.p1, cubic.p2, cubic.p3)) {
                assertTrue(p.x.isFinite() && p.y.isFinite())
            }
        }
    }

    // ------------------------------------------------------- component ratios

    @Test
    fun `every app component stays inside the smoothing budget without overlap`() {
        val cases = listOf(
            Triple("Hero 380x220 r=32", Size(380f, 220f), 32f),
            Triple("Card 380x160 r=28", Size(380f, 160f), 28f),
            Triple("MetricTile 108x58 r=16", Size(108f, 58f), 16f),
            Triple("QuickPresetTile 110x52 r=16", Size(110f, 52f), 16f),
            Triple("GlassActionButton 340x48 r=18", Size(340f, 48f), 18f),
            Triple("GlassTopBar 380x52 r=26", Size(380f, 52f), 26f),
            Triple("BottomSheet 380x420 r=32", Size(380f, 420f), 32f),
            Triple("Toast 300x52 r=999", Size(300f, 52f), 999f),
            Triple("Tiny tag 46x20 r=999", Size(46f, 20f), 999f),
        )
        for ((name, size, radius) in cases) {
            val radii = SmoothCornerGeometry.resolveRadii(size.width, size.height, FloatArray(4) { radius })
            val limit = minOf(size.width, size.height) * 0.5f
            for (r in radii) {
                assertTrue("$name radius $r must be clamped to $limit", r <= limit + 1e-3f)
                assertTrue("$name radius $r must be positive", r > 0f)
            }
            val edges = listOf(
                size.width to SmoothCornerGeometry.edgeExtensions(size.width, radii[0], radii[1], s),
                size.height to SmoothCornerGeometry.edgeExtensions(size.height, radii[1], radii[2], s),
                size.width to SmoothCornerGeometry.edgeExtensions(size.width, radii[3], radii[2], s),
                size.height to SmoothCornerGeometry.edgeExtensions(size.height, radii[0], radii[3], s),
            )
            for ((length, ext) in edges) {
                assertTrue(
                    "$name corner extents overlap on a $length px edge: ${ext[0]} + ${ext[1]}",
                    ext[0] + ext[1] <= length + 1e-3f,
                )
                // Each extent stays between its radius and r * (1 + smoothing).
                for ((extent, r) in listOf(ext[0] to radii[0], ext[1] to radii[1])) {
                    assertTrue("$name extent $extent below radius $r", extent >= r - 1e-3f)
                    assertTrue(
                        "$name extent $extent above r * (1 + s) = ${r * (1f + s)}",
                        extent <= r * (1f + s) + 1e-3f,
                    )
                }
            }
        }
    }

    @Test
    fun `bottom sheet unequal corners keep square bottom corners`() {
        val shape = SmoothCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
        val ltr = shape.radiiPx(LayoutDirection.Ltr, density)
        assertEquals(px(32), ltr[0], 1e-3f)
        assertEquals(px(32), ltr[1], 1e-3f)
        assertEquals(0f, ltr[2], 1e-3f)
        assertEquals(0f, ltr[3], 1e-3f)
        val ext = SmoothCornerGeometry.edgeExtensions(380f, 0f, px(32), s)
        assertEquals(0f, ext[0], 0f)
        assertEquals(px(32) * (1f + s), ext[1], 1e-3f)
    }

    @Test
    fun `rtl layout mirrors start and end corners`() {
        val shape = SmoothCornerShape(topStart = 10.dp, topEnd = 20.dp, bottomEnd = 30.dp, bottomStart = 40.dp)
        val ltr = shape.radiiPx(LayoutDirection.Ltr, density)
        assertEquals(listOf(px(10), px(20), px(30), px(40)), ltr.toList())
        val rtl = shape.radiiPx(LayoutDirection.Rtl, density)
        assertEquals(listOf(px(20), px(10), px(40), px(30)), rtl.toList())
    }

    // -------------------------------------------------------------- defences

    @Test
    fun `degenerate sizes and non finite radii never throw`() {
        assertEquals(s, SmoothCornerGeometry.sanitizeSmoothing(Float.NaN), 0f)
        assertEquals(1f, SmoothCornerGeometry.sanitizeSmoothing(4f), 0f)
        assertEquals(0f, SmoothCornerGeometry.sanitizeSmoothing(-2f), 0f)

        val radii = SmoothCornerGeometry.resolveRadii(
            Float.NaN,
            0f,
            floatArrayOf(Float.NaN, -5f, 10f, Float.POSITIVE_INFINITY),
        )
        radii.forEach { assertEquals(0f, it, 0f) }

        val ext = SmoothCornerGeometry.edgeExtensions(Float.NaN, 0f, 0f, Float.NaN)
        assertEquals(0f, ext[0], 0f)
        assertEquals(0f, ext[1], 0f)

        val shape = SmoothCornerShape(28.dp)
        assertNotNull(shape.pathFor(Size(0f, 0f), LayoutDirection.Ltr, density))
        assertNotNull(shape.pathFor(Size(Float.NaN, 40f), LayoutDirection.Ltr, density))
        assertNotNull(shape.pathFor(Size(380f, Float.POSITIVE_INFINITY), LayoutDirection.Ltr, density))
        assertNotNull(SmoothCornerShape(0.dp).pathFor(Size(120f, 60f), LayoutDirection.Ltr, density))
    }

    // ------------------------------------------------------------- path cache

    @Test
    fun `outline and inset paths are reused for an unchanged size`() {
        val shape = SmoothCornerShape(28.dp)
        val size = Size(380f, 160f)
        val outer = shape.pathFor(size, LayoutDirection.Ltr, density)
        assertSame(outer, shape.pathFor(size, LayoutDirection.Ltr, density))

        val inset = shape.insetPathFor(size, 1.5f, LayoutDirection.Ltr, density)
        assertNotSame(outer, inset)
        assertSame(inset, shape.insetPathFor(size, 1.5f, LayoutDirection.Ltr, density))
        // The inset slot never invalidates the outer outline.
        assertSame(outer, shape.pathFor(size, LayoutDirection.Ltr, density))

        // A size change rebuilds once (single slot per outline kind) ...
        val resized = shape.pathFor(Size(380f, 161f), LayoutDirection.Ltr, density)
        assertNotSame(outer, resized)
        assertSame(resized, shape.pathFor(Size(380f, 161f), LayoutDirection.Ltr, density))
    }

    @Test
    fun `inset outline shrinks the radii concentrically`() {
        val e = 1.5f
        // A 52 px pill: radius is half the height, the inset outline keeps
        // exactly r - inset so a 1 dp stroke is centred on the silhouette.
        val outer = SmoothCornerGeometry.resolveRadii(380f, 52f, FloatArray(4) { 999f })
        val inner = SmoothCornerGeometry.resolveRadii(
            380f - 2f * e,
            52f - 2f * e,
            FloatArray(4) { 999f - e },
        )
        assertEquals(26f, outer[0], 1e-3f)
        assertEquals(26f - e, inner[0], 1e-3f)
        assertTrue(inner[0] > 0f && inner[0] < outer[0])

        // A 380x160 px card with a 28 px corner.
        val cardInner = SmoothCornerGeometry.resolveRadii(
            380f - 2f * e,
            160f - 2f * e,
            FloatArray(4) { 28f - e },
        )
        assertEquals(28f - e, cardInner[0], 1e-3f)
        assertTrue(cardInner[0] < 28f)
    }

    @Test
    fun `zero radius corners stay square after inset`() {
        val e = 1.5f
        // Bottom-sheet radii: rounded top, square bottom.
        val raw = floatArrayOf(px(32), px(32), 0f, 0f)
        // buildPath shrinks every radius by the inset before resolving it;
        // resolveRadii keeps the negative clamped corners at exactly 0.
        val insetRadii = SmoothCornerGeometry.resolveRadii(
            380f - 2f * e,
            420f - 2f * e,
            FloatArray(4) { i -> raw[i] - e },
        )
        assertEquals(px(32) - e, insetRadii[0], 1e-3f)
        assertEquals(px(32) - e, insetRadii[1], 1e-3f)
        assertEquals(0f, insetRadii[2], 0f)
        assertEquals(0f, insetRadii[3], 0f)

        val sheet = SmoothCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
        assertNotNull(sheet.insetPathFor(Size(380f, 420f), e, LayoutDirection.Ltr, density))
    }

    @Test
    fun `shape value equality keeps compose stable`() {
        val a = SmoothCornerShape(28.dp)
        val b = SmoothCornerShape(28.dp)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertTrue(a != SmoothCornerShape(28.dp, smoothing = 0.4f))
        assertTrue(a != SmoothCornerShape(26.dp))
        val sheet = SmoothCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
        assertTrue(sheet != SmoothCornerShape(32.dp))
        assertTrue(a.toString().contains("smoothing=0.6"))
        assertEquals(0.6f, a.smoothing, 0f)
    }
}
