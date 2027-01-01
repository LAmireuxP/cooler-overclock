package com.cooler.overclock.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/**
 * Pure circular turbine visual shared by the connect-device landing page and
 * the home hero: a translucent metal cold ring, orbiting frost arcs, a deep
 * inner cavity, a nine-blade inertial turbine, a chrome hub and small frost
 * crystals. It contains **no text or number overlays** — callers place text
 * beside it.
 *
 * When [ledInput] is supplied (home hero with a snapshot) the ring is driven in
 * real time by [TurbineLedEngine] — physical light switch, LED capability,
 * brightness, speed, all 11 B9X effects and safety alarms. With `ledInput ==
 * null` (connect landing page) the legacy glacier-blue breathing ring and scan
 * halo are rendered unchanged.
 *
 * @param rpm measured fan speed; drives the blade angle through a spring so
 *   the rotor coasts with inertia.
 * @param scanning true on the landing page while a BLE scan is running; the
 *   blades idle slowly and halo arcs sweep faster.
 */
@Composable
fun CoolerTurbine(
    phase: () -> Float,
    modifier: Modifier = Modifier,
    size: Dp = 128.dp,
    rpm: Float = 0f,
    freeze: Boolean = false,
    alarm: Boolean = false,
    scanning: Boolean = false,
    idleSpin: Boolean = false,
    accentA: Color = Color(0xFF5CC8FF),
    accentB: Color = Color(0xFFC9F4FF),
    ledInput: TurbineLedInput? = null,
) {
    val smoothRpmState = animateFloatAsState(
        targetValue = rpm,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 30f),
        label = "turbineRpmSmooth",
    )
    val fanAngle = remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val rotorPx = with(density) { size.toPx() }
    // The rotor bitmap stays a neutral cool-silver metal tone and is keyed
    // ONLY on its pixel size — never on the dynamic LED colours — so it is
    // rasterised once and never rebuilt while the light effect animates.
    val cachedRotor = remember(rotorPx, density) {
        buildTurbineRotor(rotorPx, ROTOR_ACCENT_A, ROTOR_ACCENT_B, density)
    }
    DisposableEffect(cachedRotor) {
        onDispose { cachedRotor?.release() }
    }
    val ledState = remember { TurbineLedState() }
    // Reused 33-colour ring buffers (32 LEDs + closing stop): the live ring
    // updates them in place each frame instead of allocating two lists at 120 Hz.
    val ringSweepBuffer = remember {
        ArrayList<Color>(TurbineLedState.LED_COUNT + 1).apply {
            repeat(TurbineLedState.LED_COUNT + 1) { add(Color.Transparent) }
        }
    }
    val ringFilamentBuffer = remember {
        ArrayList<Color>(TurbineLedState.LED_COUNT + 1).apply {
            repeat(TurbineLedState.LED_COUNT + 1) { add(Color.Transparent) }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, scanning, idleSpin) {
        // Integrate rotation only while RESUMED; re-anchoring after resume
        // prevents a jump, and background work is zero.
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            var pendingAngle = 0f
            var lastPublish = 0L
            while (true) {
                androidx.compose.runtime.withFrameNanos { t ->
                    if (last != 0L) {
                        val dt = ((t - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        val curRpm = smoothRpmState.value
                        val revPerSec = when {
                            scanning -> 0.55f
                            curRpm > 1f -> (curRpm / 5700f).coerceIn(0f, 1f) * 2.2f
                            idleSpin -> 0.12f
                            else -> 0f
                        }
                        if (revPerSec > 0f) {
                            pendingAngle = (pendingAngle + revPerSec * 360f * dt) % 360f
                            // Publish the rotor angle at 30 fps for the slow
                            // idle spin and 60 fps for the fast spin (nine
                            // blades are 40 deg apart, slower cadences would
                            // alias). Publishing every vsync invalidated the
                            // glass card tree 120 times a second for a purely
                            // decorative rotor; the host capture re-recorded
                            // the whole screen every frame because of it.
                            val intervalNs = if (revPerSec > 0.9f) 16_666_667L else 33_333_333L
                            if (t - lastPublish >= intervalNs) {
                                fanAngle.floatValue = (fanAngle.floatValue + pendingAngle) % 360f
                                pendingAngle = 0f
                                lastPublish = t
                            }
                        }
                    }
                    last = t
                }
            }
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val ph = phase()
        val arcAngle = (ph * if (scanning) 64f else 22f) % 360f
        val pulse = 0.5f + 0.5f * kotlin.math.sin(ph * 2.2f)
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val radius = (minOf(this.size.width, this.size.height) / 2f) * 0.86f

        // Evaluate the LED state in the draw pass: no recomposition, no
        // per-frame bitmap allocation, no extra offscreen RenderTarget.
        val state = ledState
        val live = if (ledInput != null) {
            TurbineLedEngine.evaluate(ledInput, ph, state)
            state.mode != TurbineLedMode.SCAN
        } else {
            false
        }

        if (live) {
            drawLiveRing(
                ph, cx, cy, radius, state, pulse,
                sweepColors = ringSweepBuffer,
                filamentColors = ringFilamentBuffer,
            )
        } else {
            drawLegacyRing(ph, cx, cy, radius, scanning, pulse, arcAngle, accentA, accentB, alarm, freeze)
        }

        // Inner dark cavity.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xCC051224),
                    Color(0xB3081830),
                    Color(0x66081830),
                ),
                center = Offset(cx, cy),
                radius = radius * 0.94f,
            ),
            radius = radius - 12.dp.toPx(),
            center = Offset(cx, cy),
        )

        // ---- nine-blade inertial turbine ----
        // The rotor (nine gradient blades + chrome hub) is rasterised once
        // into a small cached bitmap and rotated as a single textured quad:
        // drawing 18 cubic-path fills/strokes with gradients every frame cost
        // ~22 path ops per frame through the host layer replay.
        translate(left = cx, top = cy) {
            rotate(degrees = fanAngle.floatValue, pivot = Offset.Zero) {
                val rotor = cachedRotor
                if (rotor != null && rotor.image != null) {
                    drawImage(
                        image = rotor.image,
                        topLeft = Offset(-rotor.halfSize, -rotor.halfSize),
                    )
                } else {
                    drawRotorVector(radius = radius, accentA = ROTOR_ACCENT_A, accentB = ROTOR_ACCENT_B)
                }
            }
        }

        // Sweep highlight on the ring glass. While the physical-style LED ring
        // is really emitting, the glass reflection is skipped entirely: a
        // 4 dp white arc painted over the lit band bleached whichever LEDs it
        // crossed (pure red read back as pink). It is kept only for the
        // landing/scan ring and for the unlit metal ring states.
        val highlightAlpha = when {
            !live -> 0.55f
            state.mode == TurbineLedMode.NO_LED || state.mode == TurbineLedMode.OFF -> 0.18f
            else -> 0f
        }
        if (highlightAlpha > 0.001f) {
            drawArc(
                color = Color.White.copy(alpha = highlightAlpha),
                startAngle = -58f + (ph * 16f) % 360f,
                sweepAngle = 42f,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // Frost crystals + ice mist ONLY while the 30 W overclock freeze is
        // really active. In normal operation the RGB light-guide ring stays
        // clean and uncovered — the decorative `*` flakes used to sit on top
        // of the real LED ring and made it look cheap.
        if (freeze) {
            val crystalAlpha = 0.55f + 0.18f * pulse
            for (i in 0 until 6) {
                val a = (i * 360f / 6f + 18f + ph * 14f) % 360f
                val rad = Math.toRadians(a.toDouble())
                val rr = radius * (1.01f + 0.02f * kotlin.math.sin(ph * 2.6f + i))
                val px = cx + kotlin.math.cos(rad).toFloat() * rr
                val py = cy + kotlin.math.sin(rad).toFloat() * rr
                drawFrostCrystal(
                    center = Offset(px, py),
                    arm = 5.2f.dp.toPx(),
                    color = Color(0xFFE6F8FF),
                    alpha = crystalAlpha.coerceIn(0f, 0.95f),
                )
            }
            for (i in 0 until 14) {
                val a = (i * 360f / 14f + ph * 30f) % 360f
                val rad = Math.toRadians(a.toDouble())
                val rr = radius * (0.90f + 0.06f * kotlin.math.sin(ph * 3f + i))
                val px = cx + kotlin.math.cos(rad).toFloat() * rr
                val py = cy + kotlin.math.sin(rad).toFloat() * rr
                drawCircle(
                    color = Color(0xFFE6F8FF).copy(alpha = 0.25f + 0.45f * pulse),
                    radius = 1.6f.dp.toPx(),
                    center = Offset(px, py),
                )
            }
        }

        // Scanning halo sweep on the landing page.
        if (scanning && !live) {
            rotate(degrees = -(ph * 120f) % 360f, pivot = Offset(cx, cy)) {
                drawArc(
                    color = accentB.copy(alpha = 0.55f + 0.25f * pulse),
                    startAngle = 0f,
                    sweepAngle = 36f,
                    useCenter = false,
                    topLeft = Offset(cx - radius * 1.18f, cy - radius * 1.18f),
                    size = Size(radius * 2.36f, radius * 2.36f),
                    style = Stroke(width = 2.2f.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** Legacy landing / scan ring: glacier blue breathing ring + orbiting arcs. */
private fun DrawScope.drawLegacyRing(
    ph: Float,
    cx: Float,
    cy: Float,
    radius: Float,
    scanning: Boolean,
    pulse: Float,
    arcAngle: Float,
    accentA: Color,
    accentB: Color,
    alarm: Boolean,
    freeze: Boolean,
) {
    // Ambient energy bloom behind the ring.
    val bloomBase = when {
        alarm -> 0.44f
        freeze -> 0.46f
        scanning -> 0.34f
        else -> 0.30f
    }
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                accentA.copy(alpha = bloomBase + 0.08f * pulse),
                accentA.copy(alpha = 0.10f),
                Color.Transparent,
            ),
            center = Offset(cx, cy),
            radius = radius * 1.28f,
        ),
        radius = radius * 1.28f,
        center = Offset(cx, cy),
    )

    // Frost energy arcs orbiting outside the cold ring.
    rotate(degrees = arcAngle, pivot = Offset(cx, cy)) {
        drawArc(
            brush = Brush.sweepGradient(
                colors = listOf(Color.Transparent, accentB, Color.Transparent),
                center = Offset(cx, cy),
            ),
            startAngle = 15f,
            sweepAngle = if (scanning) 96f else 78f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.07f, cy - radius * 1.07f),
            size = Size(radius * 2.14f, radius * 2.14f),
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
            alpha = 0.9f,
        )
        drawArc(
            color = accentB.copy(alpha = 0.75f),
            startAngle = 168f,
            sweepAngle = 40f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.12f, cy - radius * 1.12f),
            size = Size(radius * 2.24f, radius * 2.24f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
    rotate(degrees = -arcAngle * 0.6f, pivot = Offset(cx, cy)) {
        drawArc(
            color = accentB.copy(alpha = 0.55f + 0.3f * pulse),
            startAngle = 250f,
            sweepAngle = 56f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.02f, cy - radius * 1.02f),
            size = Size(radius * 2.04f, radius * 2.04f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }

    // Translucent metal cold ring.
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                accentB.copy(alpha = 0.95f),
                Color.White.copy(alpha = 0.65f),
                accentA.copy(alpha = 0.95f),
                Color.White.copy(alpha = 0.80f),
                accentB.copy(alpha = 0.95f),
            ),
            center = Offset(cx, cy),
        ),
        radius = radius,
        center = Offset(cx, cy),
        style = Stroke(width = 11.dp.toPx()),
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.30f),
        radius = radius + 8.dp.toPx(),
        center = Offset(cx, cy),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = accentA.copy(alpha = 0.35f),
        radius = radius - 8.dp.toPx(),
        center = Offset(cx, cy),
        style = Stroke(width = 1.dp.toPx()),
    )
}

/** Live ring driven by [TurbineLedState]: alarms, metal-only, off and RGB. */
private fun DrawScope.drawLiveRing(
    ph: Float,
    cx: Float,
    cy: Float,
    radius: Float,
    state: TurbineLedState,
    pulse: Float,
    sweepColors: ArrayList<Color>,
    filamentColors: ArrayList<Color>,
) {
    val center = Offset(cx, cy)
    val strokePx = 11.dp.toPx()
    val mode = state.mode

    // ---- no RGB emission: cold metal ring (no fake lighting) ----
    if (mode == TurbineLedMode.NO_LED || mode == TurbineLedMode.OFF) {
        val metal = if (mode == TurbineLedMode.NO_LED) {
            listOf(
                Color(0xFFB9CADC),
                Color(0xFF7C91A8),
                Color(0xFFE4EFFA),
                Color(0xFF8CA2BA),
                Color(0xFFB9CADC),
            )
        } else {
            // Light off: dark, cool brushed metal with a faint ambient sheen.
            listOf(
                Color(0xFF2B3C50),
                Color(0xFF162334),
                Color(0xFF3B5067),
                Color(0xFF162334),
                Color(0xFF2B3C50),
            )
        }
        val arcAlpha = if (mode == TurbineLedMode.NO_LED) 0.22f else 0.14f
        val arcColor = Color(0xFFC9D8E8)
        val arcAngle = (ph * 18f) % 360f
        rotate(degrees = arcAngle, pivot = center) {
            drawArc(
                color = arcColor.copy(alpha = arcAlpha),
                startAngle = 15f,
                sweepAngle = 78f,
                useCenter = false,
                topLeft = Offset(cx - radius * 1.07f, cy - radius * 1.07f),
                size = Size(radius * 2.14f, radius * 2.14f),
                style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = arcColor.copy(alpha = arcAlpha * 0.8f),
                startAngle = 168f,
                sweepAngle = 40f,
                useCenter = false,
                topLeft = Offset(cx - radius * 1.12f, cy - radius * 1.12f),
                size = Size(radius * 2.24f, radius * 2.24f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        rotate(degrees = -arcAngle * 0.6f, pivot = center) {
            drawArc(
                color = arcColor.copy(alpha = arcAlpha * 0.7f),
                startAngle = 250f,
                sweepAngle = 56f,
                useCenter = false,
                topLeft = Offset(cx - radius * 1.02f, cy - radius * 1.02f),
                size = Size(radius * 2.04f, radius * 2.04f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        drawCircle(
            brush = Brush.sweepGradient(colors = metal, center = center),
            radius = radius,
            center = center,
            style = Stroke(width = strokePx),
        )
        val rimAlpha = if (mode == TurbineLedMode.NO_LED) 0.28f else 0.14f
        drawCircle(
            color = Color.White.copy(alpha = rimAlpha),
            radius = radius + 8.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )
        drawCircle(
            color = Color(0xFF8FB4D6).copy(alpha = rimAlpha * 0.8f),
            radius = radius - 8.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )
        return
    }

    // ---- emissive: alarms + live effects, driven by the 32-LED MCU buffer ----
    val emission = state.energy.coerceIn(0f, 1f)
    val glowRgb = state.glowColor
    val rgbScale = 0.45f + 0.55f * emission
    val glow = glowRgb.toCompose(alpha = 1f, scale = rgbScale)

    // Ambient bloom behind the ring (dominant colour), scaled by brightness +
    // beat + flash. The per-sector hue spill lives on the ring layers below.
    val bloom = (0.34f * emission + 0.10f * state.pulse * emission + 0.20f * state.flash)
        .coerceIn(0f, 0.55f)
    if (bloom > 0.005f) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glow.copy(alpha = bloom),
                    glow.copy(alpha = bloom * 0.28f),
                    Color.Transparent,
                ),
                center = center,
                radius = radius * 1.28f,
            ),
            radius = radius * 1.28f,
            center = center,
        )
    }

    // Subtle orbiting energy arcs tinted by the dominant LED glow.
    val arcAngle = (ph * 22f) % 360f
    rotate(degrees = arcAngle, pivot = center) {
        drawArc(
            color = glow.copy(alpha = (0.42f * emission).coerceIn(0f, 0.7f)),
            startAngle = 15f,
            sweepAngle = 78f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.07f, cy - radius * 1.07f),
            size = Size(radius * 2.14f, radius * 2.14f),
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
            color = glow.copy(alpha = (0.36f * emission).coerceIn(0f, 0.65f)),
            startAngle = 168f,
            sweepAngle = 40f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.12f, cy - radius * 1.12f),
            size = Size(radius * 2.24f, radius * 2.24f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
    rotate(degrees = -arcAngle * 0.6f, pivot = center) {
        drawArc(
            color = glow.copy(alpha = ((0.36f + 0.24f * pulse) * emission).coerceIn(0f, 0.7f)),
            startAngle = 250f,
            sweepAngle = 56f,
            useCenter = false,
            topLeft = Offset(cx - radius * 1.02f, cy - radius * 1.02f),
            size = Size(radius * 2.04f, radius * 2.04f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }

    // ---- physical acrylic light-guide ring, driven by the 32-LED MCU buffer ----
    // Four optical layers, all native GPU circle strokes over the SAME closed
    // 32-point SweepGradient (no BlurMaskFilter, no extra RenderTarget, no
    // per-frame bitmap): opaque dark diffuser channel → spatial multi-colour
    // bloom → 11 dp light-guide band → thin same-hue emitter filament.
    if (state.pattern == TurbineLedPattern.RING) {
        // 1. Opaque smoky-acrylic light-guide channel. The extra 2.5 dp on both
        //    sides of the band seals it from the pale card background in light
        //    theme, so the emitting band never looks washed-out or floating.
        drawCircle(
            color = Color(0xFF0A111C).copy(alpha = 0.98f),
            radius = radius,
            center = center,
            style = Stroke(width = strokePx + 5.dp.toPx()),
        )
        // 2. Spatial multi-colour bloom: the same 32-point gradient at low
        //    alpha spills each sector's own hue outward — a green half stays
        //    green and a purple half stays purple instead of one flat glow.
        // One shared opaque sweep gradient for all three ring layers; the
        // bloom layers control their strength through the draw alpha instead
        // of allocating two extra 33-colour lists + SweepGradients per frame.
        ringSweepColorsInto(state, sweepColors, alpha = 1f)
        val ringSweep = Brush.sweepGradient(
            colors = sweepColors,
            center = center,
        )
        val bloomAlphaOuter = 0.18f * emission
        val bloomAlphaInner = 0.30f * emission
        if (bloomAlphaOuter > 0.004f) {
            drawCircle(
                brush = ringSweep,
                radius = radius,
                center = center,
                style = Stroke(width = 26.dp.toPx()),
                alpha = bloomAlphaOuter,
            )
            drawCircle(
                brush = ringSweep,
                radius = radius,
                center = center,
                style = Stroke(width = 18.dp.toPx()),
                alpha = bloomAlphaInner,
            )
        }
        // 3. Main light-guide band (11 dp): the buffered LED colours, already
        //    folded through the acrylic diffusion convolution in the engine.
        //    This is the layer pixel-sampled for colour fidelity: pure #FF0000
        //    in means pure saturated red out.
        drawCircle(
            brush = ringSweep,
            radius = radius,
            center = center,
            style = Stroke(width = strokePx),
        )
        // 4. Thin emitter filament (1.8 dp): same-hue value lift only. It adds
        //    a subtle hot centre line without ever mixing the colour with
        //    white, so saturated reds/greens/blues stay saturated.
        ringFilamentColorsInto(state, filamentColors)
        drawCircle(
            brush = Brush.sweepGradient(
                colors = filamentColors,
                center = center,
            ),
            radius = radius,
            center = center,
            style = Stroke(width = 1.8f.dp.toPx()),
        )
    }

    // Collision / glitch burst flash: a soft bloom tinted by the live ring
    // colour (never a white wash that would bleach the whole ring).
    if (state.flash > 0.01f) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glow.copy(alpha = 0.22f * state.flash),
                    Color.Transparent,
                ),
                center = center,
                radius = radius * 1.2f,
            ),
            radius = radius * 1.2f,
            center = center,
        )
    }

    // Thin outer / inner rims.
    drawCircle(
        color = Color.White.copy(alpha = 0.22f + 0.10f * emission),
        radius = radius + 8.dp.toPx(),
        center = center,
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = glowRgb.toCompose(alpha = (0.35f * emission).coerceIn(0f, 0.5f), scale = rgbScale),
        radius = radius - 8.dp.toPx(),
        center = center,
        style = Stroke(width = 1.dp.toPx()),
    )
}

/**
 * Build the closed N+1 stop colours of the light-guide SweepGradient straight
 * from the 32-sample MCU LED frame buffer: stop k maps to LED k at angle
 * k·(360°/N), and stop N closes the ring back to LED 0.
 *
 * The returned colours are the exact buffered emitter colours — this is the
 * actual layer painted on the light-guide band. There is deliberately **no**
 * white-hot core lift: pure `#FF0000` / `#00FF00` / `#0000FF` must stay at full
 * saturation instead of being diluted toward pink / mint / baby blue.
 */
internal fun ringSweepColors(state: TurbineLedState, alpha: Float = 1f): List<Color> {
    val out = ArrayList<Color>(TurbineLedState.LED_COUNT + 1)
    ringSweepColorsInto(state, out, alpha)
    return out
}

/** Allocation-free variant of [ringSweepColors] writing into a reused [out] buffer. */
internal fun ringSweepColorsInto(
    state: TurbineLedState,
    out: ArrayList<Color>,
    alpha: Float = 1f,
) {
    val n = TurbineLedState.LED_COUNT
    if (out.size != n + 1) {
        out.clear()
        repeat(n + 1) { out.add(Color.Transparent) }
    }
    for (k in 0..n) {
        val i = if (k == n) 0 else k
        out[k] = Color(state.ringR[i], state.ringG[i], state.ringB[i], alpha)
    }
}

/**
 * Thin inner filament: a same-hue value lift of [ringSweepColors]. It can only
 * brighten an emitter along its own colour (never mix towards white), giving
 * the acrylic band a hot centre line while keeping every hue pure.
 */
internal fun ringFilamentColors(state: TurbineLedState): List<Color> {
    val out = ArrayList<Color>(TurbineLedState.LED_COUNT + 1)
    ringFilamentColorsInto(state, out)
    return out
}

/** Allocation-free variant of [ringFilamentColors] writing into a reused [out] buffer. */
internal fun ringFilamentColorsInto(
    state: TurbineLedState,
    out: ArrayList<Color>,
) {
    val n = TurbineLedState.LED_COUNT
    if (out.size != n + 1) {
        out.clear()
        repeat(n + 1) { out.add(Color.Transparent) }
    }
    for (k in 0..n) {
        val i = if (k == n) 0 else k
        val r = state.ringR[i]
        val g = state.ringG[i]
        val b = state.ringB[i]
        val mx = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
        // 0..1 weight: only clearly lit emitters get the extra centre-line
        // glow; unlit acrylic channel stays exactly as buffered.
        val lit = ((mx - 0.08f) / 0.92f).coerceIn(0f, 1f)
        val lift = 1f + 0.22f * lit * lit
        out[k] = Color(
            (r * lift).coerceAtMost(1f),
            (g * lift).coerceAtMost(1f),
            (b * lift).coerceAtMost(1f),
            1f,
        )
    }
}

private fun LedRgb.toCompose(alpha: Float, scale: Float): Color = Color(
    red = (r * scale).coerceIn(0f, 1f),
    green = (g * scale).coerceIn(0f, 1f),
    blue = (b * scale).coerceIn(0f, 1f),
    alpha = alpha.coerceIn(0f, 1f),
)

private fun DrawScope.drawFrostCrystal(center: Offset, arm: Float, color: Color, alpha: Float) {
    val stroke = 1.1.dp.toPx()
    val a = color.copy(alpha = alpha)
    for (i in 0 until 3) {
        val ang = Math.toRadians(i * 60.0)
        val dx = kotlin.math.cos(ang).toFloat() * arm
        val dy = kotlin.math.sin(ang).toFloat() * arm
        drawLine(a, Offset(center.x - dx, center.y - dy), Offset(center.x + dx, center.y + dy), stroke, StrokeCap.Round)
    }
}

/** Neutral cool-silver metal palette for the rotor bitmap (never LED-driven). */
private val ROTOR_ACCENT_A = Color(0xFF6FB6E8)
private val ROTOR_ACCENT_B = Color(0xFFD6EEFF)

/** Rasterised rotor: one 9-blade turbine bitmap reused every frame. */
private class TurbineRotorHolder(
    val image: ImageBitmap?,
    val bitmap: Bitmap?,
    val halfSize: Float,
) {
    fun release() {
        bitmap?.let { if (!it.isRecycled) it.recycle() }
    }
}

private fun buildTurbineRotor(
    sizePx: Float,
    accentA: Color,
    accentB: Color,
    density: androidx.compose.ui.unit.Density,
): TurbineRotorHolder? {
    if (sizePx <= 0f) return null
    val radius = (sizePx / 2f) * 0.86f
    val side = kotlin.math.ceil(radius * 2f).toInt() + 8
    val bmp = runCatching { Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888) }.getOrNull()
        ?: return null
    val canvas = android.graphics.Canvas(bmp)
    val c = side / 2f
    canvas.save()
    canvas.translate(c, c)
    drawRotorOnCanvas(canvas, radius, accentA, accentB, with(density) { 0.8.dp.toPx() })
    canvas.restore()
    return TurbineRotorHolder(bmp.asImageBitmap(), bmp, c)
}

private fun drawRotorOnCanvas(
    canvas: android.graphics.Canvas,
    radius: Float,
    accentA: Color,
    accentB: Color,
    strokePx: Float,
) {
    val bladeOuter = radius * 0.74f
    val hub = radius * 0.16f
    val bladeCount = 9
    val step = 360f / bladeCount
    val blade = android.graphics.Path().apply {
        moveTo(hub * 0.85f, -hub * 0.34f)
        cubicTo(
            hub * 1.8f, -radius * 0.26f,
            bladeOuter * 0.72f, -radius * 0.30f,
            bladeOuter, -radius * 0.075f,
        )
        cubicTo(
            bladeOuter * 0.80f, -radius * 0.015f,
            hub * 2.2f, hub * 0.50f,
            hub * 0.85f, hub * 0.34f,
        )
        close()
    }
    val bladePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(
            hub, 0f, bladeOuter, 0f,
            intArrayOf(
                Color.White.copy(alpha = 0.55f).toArgb(),
                accentB.copy(alpha = 0.42f).toArgb(),
                accentA.copy(alpha = 0.20f).toArgb(),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    val bladeStroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = strokePx
        color = android.graphics.Color.argb(77, 255, 255, 255) // white 30%
    }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    for (i in 0 until bladeCount) {
        canvas.save()
        canvas.rotate(i * step)
        canvas.drawPath(blade, bladePaint)
        canvas.drawPath(blade, bladeStroke)
        canvas.restore()
    }
    // Chrome hub.
    paint.shader = android.graphics.RadialGradient(
        -hub * 0.3f, -hub * 0.3f, hub * 1.6f,
        intArrayOf(0xFFF4FBFF.toInt(), 0xFF9AD7FF.toInt(), 0xFF3E7FC4.toInt()),
        null,
        android.graphics.Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(0f, 0f, hub, paint)
    paint.shader = null
    paint.color = android.graphics.Color.argb(140, 0x10, 0x2A, 0x4A) // 0xFF102A4A @ 55%
    canvas.drawCircle(0f, 0f, hub * 0.46f, paint)
    paint.color = android.graphics.Color.argb(217, 255, 255, 255) // white 85%
    canvas.drawCircle(0f, 0f, hub * 0.18f, paint)
}

/** Vector fallback used only if the rotor bitmap could not be allocated. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRotorVector(
    radius: Float,
    accentA: Color,
    accentB: Color,
) {
    val bladePath = Path()
    val bladeOuter = radius * 0.74f
    val hub = radius * 0.16f
    val bladeCount = 9
    val step = 360f / bladeCount
    bladePath.moveTo(hub * 0.85f, -hub * 0.34f)
    bladePath.cubicTo(
        hub * 1.8f, -radius * 0.26f,
        bladeOuter * 0.72f, -radius * 0.30f,
        bladeOuter, -radius * 0.075f,
    )
    bladePath.cubicTo(
        bladeOuter * 0.80f, -radius * 0.015f,
        hub * 2.2f, hub * 0.50f,
        hub * 0.85f, hub * 0.34f,
    )
    bladePath.close()
    val bladeBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.55f),
            accentB.copy(alpha = 0.42f),
            accentA.copy(alpha = 0.20f),
        ),
        start = Offset(hub, 0f),
        end = Offset(bladeOuter, 0f),
    )
    val bladeStroke = Stroke(width = 0.8.dp.toPx())
    for (i in 0 until bladeCount) {
        rotate(degrees = i * step, pivot = Offset.Zero) {
            drawPath(path = bladePath, brush = bladeBrush)
            drawPath(
                path = bladePath,
                color = Color.White.copy(alpha = 0.30f),
                style = bladeStroke,
            )
        }
    }
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFF4FBFF), Color(0xFF9AD7FF), Color(0xFF3E7FC4)),
            center = Offset(-hub * 0.3f, -hub * 0.3f),
            radius = hub * 1.6f,
        ),
        radius = hub,
        center = Offset.Zero,
    )
    drawCircle(color = Color(0xFF102A4A).copy(alpha = 0.55f), radius = hub * 0.46f, center = Offset.Zero)
    drawCircle(color = Color.White.copy(alpha = 0.85f), radius = hub * 0.18f, center = Offset.Zero)
}
