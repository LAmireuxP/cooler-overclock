package com.cooler.overclock.ui.components.liquidglass

import androidx.compose.ui.unit.dp

/**
 * Shared geometric contract for the app chrome (top bar, page cards, sheets,
 * dialogs, pills and buttons).
 *
 * Every floating surface and every in-page card uses the same continuous
 * curvature (`SmoothCornerGeometry.DEFAULT_SMOOTHING`, Apple's
 * `cornerCurve = .continuous`) and a strictly concentric inner = outer -
 * padding relationship. The bottom navigation does not live here: it is a 1:1
 * port of the Eclipse-Thermal dock (see `GlassBottomNav.kt` / `DockMotion.kt`),
 * which keeps its own 32 dp pill geometry.
 */
object LiquidGlassGeometry {
    /** Corner smoothing shared by every glass surface in the app. */
    const val DefaultSmoothing = SmoothCornerGeometry.DEFAULT_SMOOTHING

    /** Page card / top bar horizontal gutter. */
    val PageHorizontalMargin = 16.dp

    /** Standard in-page card corner (Hero cards use 32.dp). */
    val CardCorner = 28.dp
    val HeroCardCorner = 32.dp

    /** Top bar: 52.dp capsule with 6.dp-inset 40.dp icon buttons. */
    val TopBarCorner = 26.dp
    val TopBarButtonInset = 6.dp
    val TopBarButtonCorner = TopBarCorner - TopBarButtonInset // 20.dp
}
