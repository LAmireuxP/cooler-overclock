package com.cooler.overclock.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import com.cooler.overclock.core.Snapshot
import kotlin.math.roundToInt

/**
 * Dynamic ambient lighting profile. Driven by the live snapshot:
 *  - normal cooling: clear glacier cyan-blue flow
 *  - freeze / 30W overclock: midnight blue-violet aurora with frost pulse
 *  - custom LED: subtle halo tinted with the device's primary LED color
 *  - over-temperature alarm: warm red-amber pulse
 *  - over-cold alarm: deep icy blue strobe
 */
data class AmbientPalette(
    val dark: Boolean,
    val baseTop: Color,
    val baseBottom: Color,
    val glow1: Color,
    val glow2: Color,
    val glow3: Color,
    val energy: Float,
    val alarm: Float,
)

fun parseHexColor(hex: String): Color? {
    val s = hex.trim().removePrefix("#")
    if (s.length != 6) return null
    return runCatching { Color(0xFF000000L or s.toLong(16)) }.getOrNull()
}

private fun blend(a: Color, b: Color, ratio: Float): Color = Color(
    red = a.red * ratio + b.red * (1f - ratio),
    green = a.green * ratio + b.green * (1f - ratio),
    blue = a.blue * ratio + b.blue * (1f - ratio),
    alpha = 1f,
)

fun ambientFor(snapshot: Snapshot?, dark: Boolean): AmbientPalette {
    val baseTop = if (dark) Color(0xFF040915) else Color(0xFFEAF6FF)
    val baseBottom = if (dark) Color(0xFF0A1428) else Color(0xFFD4EBFF)
    var g1 = Color(0xFF3EA8FF)
    var g2 = Color(0xFF35E0D0)
    var g3 = Color(0xFF6E8DFF)
    var energy = 0.46f
    var alarm = 0f

    if (snapshot != null) {
        when {
            snapshot.hotAlarm -> {
                g1 = Color(0xFFFF5A3C)
                g2 = Color(0xFFFFA23A)
                g3 = Color(0xFFFF3D5A)
                energy = 0.95f
                alarm = 1f
            }

            snapshot.coldAlarm -> {
                g1 = Color(0xFF2F7BFF)
                g2 = Color(0xFF7FE3FF)
                g3 = Color(0xFFC2F5FF)
                energy = 1.05f
            }

            snapshot.freezeOn -> {
                g1 = Color(0xFF4B6BFF)
                g2 = Color(0xFF9A6BFF)
                g3 = Color(0xFF5CE1FF)
                energy = 1.3f
            }

            else -> {
                energy = 0.46f + (if (snapshot.connected) 0.08f else 0f) +
                    snapshot.powerTier.coerceIn(0, 2) * 0.06f +
                    (snapshot.coldOutput / 255f) * 0.12f
            }
        }
        val ledColor = snapshot.ledConfig?.colors?.firstOrNull()?.let(::parseHexColor)
        if (!snapshot.isAlarm && !snapshot.freezeOn && snapshot.lightOn && ledColor != null) {
            g3 = blend(ledColor, g3, 0.62f)
        }
    }

    // Light theme needs slightly lower glow energy to keep the sky clean.
    val finalEnergy = if (dark) energy else energy * 0.82f
    return AmbientPalette(
        dark = dark,
        baseTop = baseTop,
        baseBottom = baseBottom,
        glow1 = g1,
        glow2 = g2,
        glow3 = g3,
        energy = finalEnergy,
        alarm = alarm,
    )
}

private const val AMBIENT_AGSL = """
uniform float2 size;
uniform float4 baseA;
uniform float4 baseB;
uniform float4 glow1;
uniform float4 glow2;
uniform float4 glow3;
uniform float energy;
uniform float alarm;
uniform float lightMode;
uniform float2 c1;
uniform float2 c2;
uniform float2 c3;
uniform float2 c4;
uniform float4 blobAmp;
uniform float pulsePhase;
uniform float pulseStrength;

float blob(float2 p, float2 c, float r) {
    float2 d = (p - c) / r;
    return exp(-dot(d, d) * 2.4);
}

half4 main(float2 fragCoord) {
    float2 sz = max(size, float2(1.0));
    float2 uv = fragCoord / sz;
    float aspect = sz.x / sz.y;
    float2 p = float2(uv.x * aspect, uv.y);

    float3 col = mix(baseA.rgb, baseB.rgb, smoothstep(0.0, 1.0, uv.y));
    col = mix(col, baseB.rgb, 0.25 * uv.x);

    // Blob centres and amplitudes are computed once per frame on the CPU and
    // passed as uniforms; the shader only evaluates 4 exp() per pixel.
    float b1 = blob(p, c1, 0.56) * blobAmp.x;
    float b2 = blob(p, c2, 0.50) * blobAmp.y;
    float b3 = blob(p, c3, 0.60) * blobAmp.z;
    float b4 = blob(p, c4, 0.34) * blobAmp.w;

    if (lightMode > 0.5) {
        // Light theme: soft mix blending keeps pastel gradients from clipping to white.
        col = mix(col, glow1.rgb, clamp(b1 * (0.26 + 0.20 * energy), 0.0, 0.72));
        col = mix(col, glow2.rgb, clamp(b2 * (0.24 + 0.18 * energy), 0.0, 0.68));
        col = mix(col, glow3.rgb, clamp(b3 * (0.22 + 0.18 * energy), 0.0, 0.64));
        col = mix(col, float3(1.0, 1.0, 1.0), clamp(b4 * 0.16 * energy, 0.0, 0.30));
    } else {
        col += glow1.rgb * b1 * (0.34 + 0.30 * energy);
        col += glow2.rgb * b2 * (0.32 + 0.26 * energy);
        col += glow3.rgb * b3 * (0.28 + 0.28 * energy);
        col += glow3.rgb * b4 * 0.22 * energy;
    }

    // Frost pulse: a slow cold breath sweeping across the canvas during freeze.
    // Both branches are uniform-coherent (all pixels take the same path), so
    // the per-pixel sin()/mix() cost is skipped in the common non-freeze,
    // non-alarm state.
    if (pulseStrength > 0.0001) {
        float pulse = smoothstep(0.35, 1.0, sin(pulsePhase + uv.y * 2.2) * 0.5 + 0.5);
        col += float3(0.55, 0.80, 1.0) * pulse * pulseStrength;
    }

    // Over-temperature warm pulse (pre-multiplied amplitude).
    if (alarm > 0.0001) {
        col = mix(col, float3(1.0, 0.30, 0.16), alarm);
    }

    // Soft vignette (lighter in the light theme).
    float2 v = uv - 0.5;
    col *= 1.0 - mix(0.42, 0.14, lightMode) * dot(v, v);

    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/**
 * Full-screen real-time fluid light canvas. On Android 13+ (API 33) this is a
 * single AGSL [RuntimeShader] pass; Android 8-12 falls back to an equivalent
 * animated radial-gradient canvas. Never throws.
 */
@Composable
fun AmbientBackground(
    palette: AmbientPalette,
    phase: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember {
            runCatching { RuntimeShader(AMBIENT_AGSL) }.getOrNull()
        }
        val paint = remember {
            android.graphics.Paint().apply {
                isAntiAlias = false
                isDither = true
            }
        }
        // The aurora is a very smooth gradient: rasterise the AGSL pass into a
        // 1/4-resolution GraphicsLayer (forced offscreen by an identity colour
        // filter) and upscale it as a single billinear quad. The shader then
        // runs over ~290k pixels instead of 4.6M, and every glass surface that
        // re-samples the backdrop replays a cheap texture instead of the
        // full-screen shader.
        val offscreenEffect = remember {
            runCatching {
                android.graphics.RenderEffect.createColorFilterEffect(
                    android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix()),
                ).asComposeRenderEffect()
            }.getOrNull()
        }
        val lowResLayer = rememberGraphicsLayer()
        // Static effect (identity colour filter forcing an offscreen layer):
        // assign once instead of every draw frame.
        remember(lowResLayer, offscreenEffect) {
            lowResLayer.renderEffect = offscreenEffect
        }
        Box(
            modifier
                .fillMaxSize()
                .drawBehind {
                    val s = shader
                    if (s == null) {
                        drawAmbientFallback(palette, phase())
                        return@drawBehind
                    }
                    runCatching {
                        val t = phase()
                        val fullW = size.width
                        val fullH = size.height
                        val qw = (fullW / AMBIENT_DOWNSCALE).roundToInt().coerceAtLeast(1)
                        val qh = (fullH / AMBIENT_DOWNSCALE).roundToInt().coerceAtLeast(1)
                        lowResLayer.record(IntSize(qw, qh)) {
                            setAmbientUniforms(s, palette, t, qw.toFloat(), qh.toFloat())
                            paint.shader = s
                            drawContext.canvas.nativeCanvas.drawRect(
                                0f, 0f, qw.toFloat(), qh.toFloat(), paint,
                            )
                        }
                        scale(
                            scaleX = fullW / qw.toFloat(),
                            scaleY = fullH / qh.toFloat(),
                            pivot = Offset.Zero,
                        ) {
                            drawLayer(lowResLayer)
                        }
                    }.onFailure {
                        drawAmbientFallback(palette, phase())
                    }
                }
        )
        return
    }
    Box(
        modifier
            .fillMaxSize()
            .drawBehind { drawAmbientFallback(palette, phase()) }
    )
}


/** Resolution divisor for the ambient AGSL rasterisation (see composable). */
private const val AMBIENT_DOWNSCALE = 4f

private fun setAmbientUniforms(
    s: RuntimeShader,
    palette: AmbientPalette,
    t: Float,
    width: Float,
    height: Float,
) {
    val aspect = width / height.coerceAtLeast(1f)
    val lightMode = if (palette.dark) 0f else 1f
    val energy = palette.energy
    s.setFloatUniform("size", width, height)
    s.setFloatUniform("baseA", palette.baseTop.red, palette.baseTop.green, palette.baseTop.blue, 1f)
    s.setFloatUniform("baseB", palette.baseBottom.red, palette.baseBottom.green, palette.baseBottom.blue, 1f)
    s.setFloatUniform("glow1", palette.glow1.red, palette.glow1.green, palette.glow1.blue, 1f)
    s.setFloatUniform("glow2", palette.glow2.red, palette.glow2.green, palette.glow2.blue, 1f)
    s.setFloatUniform("glow3", palette.glow3.red, palette.glow3.green, palette.glow3.blue, 1f)
    s.setFloatUniform("energy", energy)
    val warn = palette.alarm * (0.16f + (0.10f - 0.16f) * lightMode) *
        (0.55f + 0.45f * kotlin.math.sin(t * 4.2f))
    s.setFloatUniform("alarm", warn)
    s.setFloatUniform("lightMode", lightMode)
    s.setFloatUniform(
        "c1",
        0.16f * aspect + 0.13f * kotlin.math.sin(t * 0.21f),
        0.20f + 0.10f * kotlin.math.cos(t * 0.17f),
    )
    s.setFloatUniform(
        "c2",
        0.86f * aspect + 0.11f * kotlin.math.cos(t * 0.19f + 1.3f),
        0.34f + 0.12f * kotlin.math.sin(t * 0.23f + 0.7f),
    )
    s.setFloatUniform(
        "c3",
        0.50f * aspect + 0.17f * kotlin.math.sin(t * 0.13f + 2.1f),
        0.82f + 0.09f * kotlin.math.cos(t * 0.29f + 1.9f),
    )
    s.setFloatUniform(
        "c4",
        0.28f * aspect + 0.20f * kotlin.math.cos(t * 0.11f + 0.3f),
        0.58f + 0.14f * kotlin.math.sin(t * 0.15f + 2.8f),
    )
    s.setFloatUniform(
        "blobAmp",
        0.58f + 0.14f * kotlin.math.sin(t * 0.9f),
        0.54f + 0.14f * kotlin.math.sin(t * 0.7f + 1.0f),
        0.50f + 0.12f * kotlin.math.sin(t * 0.8f + 2.0f),
        0.32f + 0.12f * kotlin.math.sin(t * 1.1f + 0.5f),
    )
    s.setFloatUniform("pulsePhase", t * 0.55f)
    s.setFloatUniform(
        "pulseStrength",
        0.06f * maxOf(energy - 0.6f, 0f) * (1f - 0.7f * lightMode),
    )
}

private fun DrawScope.drawAmbientFallback(p: AmbientPalette, t: Float) {
    drawRect(Brush.verticalGradient(listOf(p.baseTop, p.baseBottom)))
    val w = size.width
    val h = size.height
    val aspect = w / h.coerceAtLeast(1f)
    val e = p.energy

    fun blob(cx: Float, cy: Float, radius: Float, color: Color, alpha: Float) {
        val a = alpha.coerceIn(0f, 1f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    color.copy(alpha = a),
                    color.copy(alpha = a * 0.45f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = radius,
            ),
            radius = radius,
            center = Offset(cx, cy),
        )
    }

    val x1 = (0.16f * aspect + 0.13f * kotlin.math.sin(t * 0.21f)) / aspect * w
    val y1 = (0.20f + 0.10f * kotlin.math.cos(t * 0.17f)) * h
    val x2 = (0.86f * aspect + 0.11f * kotlin.math.cos(t * 0.19f + 1.3f)) / aspect * w
    val y2 = (0.34f + 0.12f * kotlin.math.sin(t * 0.23f + 0.7f)) * h
    val x3 = (0.50f * aspect + 0.17f * kotlin.math.sin(t * 0.13f + 2.1f)) / aspect * w
    val y3 = (0.82f + 0.09f * kotlin.math.cos(t * 0.29f + 1.9f)) * h
    val x4 = (0.28f * aspect + 0.20f * kotlin.math.cos(t * 0.11f + 0.3f)) / aspect * w
    val y4 = (0.58f + 0.14f * kotlin.math.sin(t * 0.15f + 2.8f)) * h

    val k = if (p.dark) 1f else 0.55f
    blob(x1, y1, w * 0.72f, p.glow1, (0.30f + 0.26f * e) * k)
    blob(x2, y2, w * 0.66f, p.glow2, (0.28f + 0.24f * e) * k)
    blob(x3, y3, w * 0.78f, p.glow3, (0.24f + 0.24f * e) * k)
    blob(x4, y4, w * 0.46f, p.glow3, 0.16f * e * k)

    if (p.alarm > 0.01f) {
        val warnK = if (p.dark) 0.14f else 0.09f
        val a = p.alarm * warnK * (0.55f + 0.45f * kotlin.math.sin(t * 4.2f))
        drawRect(Color(0xFFFF4D28).copy(alpha = a.coerceAtLeast(0f)))
    }
    // Subtle vignette (lighter in light mode).
    val vig = if (p.dark) 0.16f else 0.14f
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = vig)),
            center = Offset(w / 2f, h / 2f),
            radius = maxOf(w, h) * 0.78f,
        )
    )
}
