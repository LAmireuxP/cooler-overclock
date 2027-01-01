package com.cooler.overclock.ui.components

import com.cooler.overclock.core.LedConfigInfo
import com.cooler.overclock.core.Snapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure-Kotlin turbine LED state model. No Android / Compose imports so the
 * whole evaluator can be covered by plain JVM unit tests.
 *
 * ## Firmware perspective
 *
 * The real Flydigi B9X is an MCU driving a ring of addressable ARGB LEDs
 * (WS2812B/SK6812) behind a smoky acrylic light-guide. Every animation frame
 * the MCU writes one RGB value per LED into a frame buffer `leds[0..N-1]`; the
 * acrylic diffuser blends neighbouring emitters into a continuous light ring.
 * This engine mirrors that exactly: [TurbineLedState] owns a 32-sample ring
 * frame buffer (`LED_COUNT` virtual LEDs, closed over 360°) and every official
 * effect writes per-LED intensities into it. Nothing is ever a flat "whole
 * ring colour swap" or a handful of disconnected arcs.
 */

/** RGB colour in 0..1 float space. */
data class LedRgb(val r: Float, val g: Float, val b: Float) {
    fun lerp(other: LedRgb, t: Float): LedRgb {
        val k = t.coerceIn(0f, 1f)
        return LedRgb(
            r + (other.r - r) * k,
            g + (other.g - g) * k,
            b + (other.b - b) * k,
        )
    }

    fun luminance(): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    fun isFinite(): Boolean = r.isFinite() && g.isFinite() && b.isFinite()

    fun matches(other: LedRgb, eps: Float = 0.002f): Boolean =
        abs(r - other.r) <= eps && abs(g - other.g) <= eps && abs(b - other.b) <= eps

    companion object {
        val WHITE = LedRgb(1f, 1f, 1f)
        val BLACK = LedRgb(0f, 0f, 0f)

        /** Parse `#RRGGBB` / `RRGGBB`; returns `null` for anything malformed. */
        fun parseHex(hex: String): LedRgb? {
            val s = hex.trim().removePrefix("#")
            if (s.length != 6) return null
            for (c in s) {
                if (!(c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F')) return null
            }
            val v = s.toIntOrNull(16) ?: return null
            return LedRgb(
                ((v shr 16) and 0xFF) / 255f,
                ((v shr 8) and 0xFF) / 255f,
                (v and 0xFF) / 255f,
            )
        }
    }
}

enum class TurbineLedMode {
    /** Landing page / not connected: legacy glacier breathing ring. */
    SCAN,
    /** Over-temperature alarm: red/orange pulsing warning. */
    ALARM_HOT,
    /** Over-cold alarm: strong ice-blue flashing warning. */
    ALARM_COLD,
    /** Connected model without any LED (`ledCapability == "none"`). */
    NO_LED,
    /** Connected, master light switch is off. */
    OFF,
    /** Connected, light on: live effect driven ring. */
    LIVE,
}

enum class TurbineLedPattern {
    NONE,

    /** The 32-sample MCU ring frame buffer drives the light-guide ring. */
    RING,
}

/**
 * Reusable, pre-allocated output holder for [TurbineLedEngine.evaluate]. The
 * Compose draw pass mutates one remembered instance per frame, so steady-state
 * evaluation performs **zero allocations** (no lists, no boxes, no bitmaps).
 */
class TurbineLedState {
    var mode: TurbineLedMode = TurbineLedMode.SCAN
    var effect: Int = 0
    var pattern: TurbineLedPattern = TurbineLedPattern.NONE

    /** Overall ring emission 0..1 (0 when the LED is off / absent). */
    var energy: Float = 0f

    /** Glow strength 0..1 (mirrors [energy]). */
    var glowEnergy: Float = 0f

    /** Beat / breathing envelope 0..1. */
    var pulse: Float = 0f

    /** Collision / glitch burst flash 0..1. */
    var flash: Float = 0f

    /** Informational rotation of the pattern in degrees (ring buffer is absolute). */
    var rotationDeg: Float = 0f

    // Representative colours are stored as primitives so evaluate() never
    // allocates a LedRgb; the public getters build one on demand (tests / draw).
    internal var colorAR: Float = 1f
    internal var colorAG: Float = 1f
    internal var colorAB: Float = 1f
    internal var glowR: Float = 1f
    internal var glowG: Float = 1f
    internal var glowB: Float = 1f

    /** Dominant / primary colour (breath colour, cutover target, cap colour…). */
    val colorA: LedRgb get() = LedRgb(colorAR, colorAG, colorAB)

    /** Dominant colour for the ambient bloom behind the ring. */
    val glowColor: LedRgb get() = LedRgb(glowR, glowG, glowB)

    // ---- MCU ring frame buffer (N = 32 addressable LEDs, closed over 360°) ----
    // Each sample holds the final display-space emission of that virtual LED
    // after brightness + gamma modulation, including the dark acrylic channel
    // tone for unlit emitters. Index 0 sits at sweep angle 0° (3 o'clock), and
    // index increases clockwise (screen coordinates), matching SweepGradient.

    /** Per-LED red emission 0..1. */
    val ringR: FloatArray = FloatArray(LED_COUNT)

    /** Per-LED green emission 0..1. */
    val ringG: FloatArray = FloatArray(LED_COUNT)

    /** Per-LED blue emission 0..1. */
    val ringB: FloatArray = FloatArray(LED_COUNT)

    // Scratch buffers for the acrylic diffusion convolution (zero allocation).
    internal val tmpR: FloatArray = FloatArray(LED_COUNT)
    internal val tmpG: FloatArray = FloatArray(LED_COUNT)
    internal val tmpB: FloatArray = FloatArray(LED_COUNT)

    // Per-emitter HSV scratch for the saturation-preserving diffusion pass.
    internal val ringH: FloatArray = FloatArray(LED_COUNT)
    internal val ringS: FloatArray = FloatArray(LED_COUNT)
    internal val ringV: FloatArray = FloatArray(LED_COUNT)

    internal val hsvTmp: FloatArray = FloatArray(3)
    internal val hsvA: FloatArray = FloatArray(3)
    internal val mixTmp: FloatArray = FloatArray(3)

    /** Parsed colour cache keyed by config content (avoids per-frame parsing). */
    internal var cachedConfig: LedConfigInfo? = null
    internal val cachedColors: Array<LedRgb> = Array(MAX_COLORS) { LedRgb.BLACK }
    internal var cachedColorCount: Int = 0

    /** Allocated on demand (test / draw helper only — never called by evaluate). */
    fun ringColor(index: Int): LedRgb = LedRgb(ringR[index], ringG[index], ringB[index])

    /** Perceptual luminance of ring LED [index]. */
    fun ringLuminance(index: Int): Float =
        0.2126f * ringR[index] + 0.7152f * ringG[index] + 0.0722f * ringB[index]

    /** Brightest colour channel of ring LED [index]. */
    fun ringMaxChannel(index: Int): Float =
        max(ringR[index], max(ringG[index], ringB[index]))

    /** Peak channel value over the whole ring. */
    fun ringPeak(): Float {
        var peak = 0f
        for (i in 0 until LED_COUNT) {
            val m = ringMaxChannel(i)
            if (m > peak) peak = m
        }
        return peak
    }

    internal fun reset() {
        mode = TurbineLedMode.SCAN
        effect = 0
        pattern = TurbineLedPattern.NONE
        energy = 0f
        glowEnergy = 0f
        pulse = 0f
        flash = 0f
        rotationDeg = 0f
        colorAR = 1f
        colorAG = 1f
        colorAB = 1f
        glowR = 1f
        glowG = 1f
        glowB = 1f
        for (i in 0 until LED_COUNT) {
            ringR[i] = 0f
            ringG[i] = 0f
            ringB[i] = 0f
        }
    }

    fun hasLight(): Boolean = energy > 0.001f || glowEnergy > 0.001f

    companion object {
        /** 32 ring optical samples for the 12–16 physical addressable LEDs. */
        const val LED_COUNT = 32
        const val MAX_COLORS = 8
    }
}

/**
 * Everything the turbine LED evaluator needs, derived from a [Snapshot] once
 * per snapshot change (never per frame).
 */
data class TurbineLedInput(
    val connected: Boolean = true,
    val ledCapability: String = "fullEffects",
    val lightOn: Boolean = true,
    val ledEffect: Int = 0,
    val ledConfig: LedConfigInfo? = null,
    val hotAlarm: Boolean = false,
    val coldAlarm: Boolean = false,
    val freezeOn: Boolean = false,
    val coldOutput: Int = 0,
    val fanRpm: Int = 0,
    val demoMode: Boolean = false,
)

/** Build the turbine LED input from a snapshot; `null` means "landing page". */
fun turbineLedInputOf(snapshot: Snapshot?): TurbineLedInput? {
    if (snapshot == null) return null
    return TurbineLedInput(
        connected = snapshot.connected,
        ledCapability = snapshot.capabilities.ledCapability,
        lightOn = snapshot.lightOn,
        ledEffect = snapshot.ledEffect,
        ledConfig = snapshot.ledConfig,
        hotAlarm = snapshot.hotAlarm,
        coldAlarm = snapshot.coldAlarm,
        freezeOn = snapshot.freezeOn,
        coldOutput = snapshot.coldOutput,
        fanRpm = snapshot.fanRpm,
        demoMode = snapshot.demoMode,
    )
}

/**
 * Real-time LED effect evaluator for the turbine ring, modelled as the B9X
 * MCU firmware driving the 32-sample addressable LED frame buffer.
 *
 * Priority (strict):
 * 1. safety alarms (`hotAlarm` / `coldAlarm`) — never masked by dark/off light;
 * 2. disconnected / landing page — legacy [TurbineLedMode.SCAN] path;
 * 3. connected model without LED (`ledCapability == "none"`) — pure metal;
 * 4. connected with the light switch off — metal, zero RGB emission;
 * 5. connected with the light on — live effect with brightness / speed scaling.
 */
object TurbineLedEngine {
    const val EFFECT_FLOW = 0x03
    const val EFFECT_CUTOVER = 0x04
    const val EFFECT_BREATHING = 0x05
    const val EFFECT_GRADIENT = 0x06
    const val EFFECT_ALWAYS_ON = 0x0B
    const val EFFECT_SMART_CONTROL = 0x0C
    const val EFFECT_MULTI_ROTATION = 0x10
    const val EFFECT_PULSATING = 0x11
    const val EFFECT_RHYTHM = 0x13
    const val EFFECT_CYBERPUNK = 0x14
    const val EFFECT_COLLISION = 0x15

    /** All 11 B9X official effects (same order as the protocol enum). */
    val B9X_EFFECTS: IntArray = intArrayOf(
        EFFECT_SMART_CONTROL,
        EFFECT_FLOW,
        EFFECT_GRADIENT,
        EFFECT_BREATHING,
        EFFECT_CUTOVER,
        EFFECT_ALWAYS_ON,
        EFFECT_MULTI_ROTATION,
        EFFECT_PULSATING,
        EFFECT_RHYTHM,
        EFFECT_CYBERPUNK,
        EFFECT_COLLISION,
    )

    /** Official protocol default palette (8 colours). */
    private val PALETTE_8: Array<LedRgb> = arrayOf(
        LedRgb(1f, 0f, 0f),          // #FF0000
        LedRgb(1f, 0.416f, 0f),      // #FF6A00
        LedRgb(1f, 1f, 0f),          // #FFFF00
        LedRgb(0f, 1f, 0f),          // #00FF00
        LedRgb(0f, 1f, 1f),          // #00FFFF
        LedRgb(0f, 0f, 1f),          // #0000FF
        LedRgb(0.604f, 0f, 1f),      // #9A00FF
        LedRgb(1f, 0f, 0.502f),      // #FF0080
    )
    private val PALETTE_3: Array<LedRgb> = arrayOf(
        LedRgb(1f, 0f, 0f),
        LedRgb(1f, 0.416f, 0f),
        LedRgb(1f, 1f, 0f),
    )
    private val DEFAULT_ALWAYS_ON: Array<LedRgb> = arrayOf(LedRgb.WHITE)
    private val DEFAULT_SINGLE_RED: Array<LedRgb> = arrayOf(LedRgb(1f, 0f, 0f))
    private val DEFAULT_PULSATING: Array<LedRgb> = arrayOf(
        LedRgb(1f, 0f, 0f),
        LedRgb(1f, 0.416f, 0f),
    )

    /** Firmware built-in Cyberpunk neon palette (#00E5FF / #FF2E97 / #7A5CFF). */
    val CYBERPUNK_PALETTE: Array<LedRgb> = arrayOf(
        LedRgb(0f, 0.898f, 1f),
        LedRgb(1f, 0.180f, 0.592f),
        LedRgb(0.478f, 0.361f, 1f),
    )

    /** White-hot cyan glitch burst colour used by Cyberpunk. */
    private val WHITE_CYAN_GLITCH = LedRgb(0.90f, 0.99f, 1f)

    private val ALARM_HOT = arrayOf(
        LedRgb(1f, 0.231f, 0.122f),  // #FF3B1F
        LedRgb(1f, 0.478f, 0.231f),  // #FF7A45
        LedRgb(1f, 0.702f, 0.42f),   // #FFB36B
    )
    private val ALARM_COLD = arrayOf(
        LedRgb(0.184f, 0.659f, 1f),  // #2FA8FF
        LedRgb(0.608f, 0.91f, 1f),   // #9BE8FF
    )
    private val GENERIC_RING = arrayOf(
        LedRgb(0.361f, 0.784f, 1f),  // #5CC8FF
        LedRgb(0.788f, 0.957f, 1f),  // #C9F4FF
    )

    private const val N = TurbineLedState.LED_COUNT
    private const val TWO_PI = 6.2831855f
    private const val HALF_PI = 1.5707964f

    /** Shared HSV scratch for [mixSaturated] (single-threaded draw/test use). */
    private val MIX_HSV_A = FloatArray(3)
    private val MIX_HSV_B = FloatArray(3)

    /** Perceptual gamma applied to the per-LED PWM duty (brightness feel). */
    private const val GAMMA = 0.85f

    private const val DARK_R = 0.040f
    private const val DARK_G = 0.052f
    private const val DARK_B = 0.075f

    /** Ring index of the ring bottom (90° in SweepGradient coordinates). */
    private const val BOTTOM_INDEX = 8
    /** Ring index of the ring top (270° in SweepGradient coordinates). */
    private const val TOP_INDEX = 24

    /** Effects that only take a select frame (no colours / brightness / speed). */
    fun isChoiceOnlyEffect(effect: Int): Boolean =
        effect == EFFECT_SMART_CONTROL || effect == EFFECT_CYBERPUNK

    /**
     * Evaluate [input] at [phaseSeconds] into [out]. Allocation-free in steady
     * state (fixed ring arrays inside [out] are reused; colour parsing only
     * happens when the configuration content changes).
     */
    fun evaluate(input: TurbineLedInput, phaseSeconds: Float, out: TurbineLedState) {
        out.reset()
        val phase = if (phaseSeconds.isFinite()) phaseSeconds else 0f

        // 1. Safety alarms always win.
        if (input.hotAlarm) {
            evaluateAlarmHot(phase, out)
            finalize(out)
            return
        }
        if (input.coldAlarm) {
            evaluateAlarmCold(phase, out)
            finalize(out)
            return
        }
        // 2. Disconnected / landing page: legacy ring path.
        if (!input.connected) {
            out.mode = TurbineLedMode.SCAN
            return
        }
        // 3. Model without LED hardware.
        if (input.ledCapability == "none") {
            out.mode = TurbineLedMode.NO_LED
            return
        }
        // 4. Master light switch off: no RGB emission at all.
        if (!input.lightOn) {
            out.mode = TurbineLedMode.OFF
            return
        }

        // 5. Light on: live effect.
        out.mode = TurbineLedMode.LIVE
        val cfg = input.ledConfig
        // B6/B6X status frames carry no ledType byte, so their effect only
        // lives in the `51 00` read-back; fall back to `ledConfig.effect`.
        val effect = if (input.ledEffect != 0) input.ledEffect else (cfg?.effect ?: 0)
        out.effect = effect
        val cfgMatches = cfg != null && cfg.effect == effect
        refreshColorCache(out, if (cfgMatches) cfg else null)

        val colors: Array<LedRgb>
        val count: Int
        if (out.cachedColorCount > 0) {
            colors = out.cachedColors
            count = out.cachedColorCount
        } else {
            colors = defaultColorsFor(effect)
            count = colors.size
        }
        val brightness = if (cfgMatches) cfg.brightness else 100
        val speedLevel = if (cfgMatches) cfg.speedLevel else ""
        val speedByte = if (cfgMatches) cfg.speed else 0
        val colorMode = if (cfgMatches) cfg.colorMode else 0
        val speed = speedFactor(effect, speedLevel, speedByte)
        val bScale = brightnessFactor(effect, brightness)

        when (effect) {
            EFFECT_ALWAYS_ON -> evalAlwaysOn(out, colors, count, bScale)
            EFFECT_BREATHING -> evalBreathing(out, colors, count, bScale, speed, phase)
            EFFECT_GRADIENT -> evalGradient(out, colors, count, bScale, speed, phase)
            EFFECT_CUTOVER -> evalCutover(out, colors, count, bScale, speed, phase)
            EFFECT_FLOW -> evalFlow(out, colors, count, bScale, speed, phase)
            EFFECT_MULTI_ROTATION -> evalMultiRotation(out, colors, count, bScale, speed, phase)
            EFFECT_PULSATING -> evalPulsating(out, colors, count, bScale, phase)
            EFFECT_RHYTHM -> evalRhythm(out, colors, count, bScale, colorMode, phase)
            EFFECT_COLLISION -> evalCollision(out, colors, count, bScale, speed, phase)
            EFFECT_SMART_CONTROL -> evalSmartControl(out, input, bScale, speed, phase)
            EFFECT_CYBERPUNK -> evalCyberpunk(out, phase)
            else -> evalGeneric(out, bScale, phase)
        }
        finalize(out)
    }

    // ------------------------------------------------------------------
    // Priority states
    // ------------------------------------------------------------------

    private fun evaluateAlarmHot(phase: Float, out: TurbineLedState) {
        out.mode = TurbineLedMode.ALARM_HOT
        out.pattern = TurbineLedPattern.RING
        val pulse = 0.5f + 0.5f * sin(phase * TWO_PI * 1.4f)
        val e = clamp01(0.78f + 0.22f * pulse)
        val turns = phase * (24f / 360f)
        for (i in 0 until N) {
            val u = i / N.toFloat()
            putLedGradient(out, i, ALARM_HOT, ALARM_HOT.size, u - turns, e, 1f)
        }
        setColorA(out, ALARM_HOT[0])
        setGlow(out, ALARM_HOT[0])
        out.energy = e
        out.pulse = pulse
        out.rotationDeg = rot(turns * 360f)
    }

    private fun evaluateAlarmCold(phase: Float, out: TurbineLedState) {
        out.mode = TurbineLedMode.ALARM_COLD
        out.pattern = TurbineLedPattern.RING
        // Sharp 2 Hz blink: sin cubed pushes the envelope into distinct flashes.
        val s = 0.5f + 0.5f * sin(phase * TWO_PI * 2f)
        val blink = clamp01(s * s * s)
        val e = clamp01(0.42f + 0.58f * blink)
        val turns = phase * (40f / 360f)
        for (i in 0 until N) {
            val u = i / N.toFloat()
            putLedGradient(out, i, ALARM_COLD, ALARM_COLD.size, u - turns, e, 1f)
        }
        setColorA(out, ALARM_COLD[0])
        setGlow(out, ALARM_COLD[0])
        out.energy = e
        out.pulse = blink
        out.rotationDeg = rot(turns * 360f)
    }

    private fun evalGeneric(out: TurbineLedState, bScale: Float, phase: Float) {
        out.pattern = TurbineLedPattern.RING
        val breath = 0.5f + 0.5f * sin(phase * 2.2f)
        val k = 0.85f + 0.15f * breath
        val turns = phase * (30f / 360f)
        for (i in 0 until N) {
            val u = i / N.toFloat()
            putLedGradient(out, i, GENERIC_RING, GENERIC_RING.size, u - turns, k, bScale)
        }
        setColorA(out, GENERIC_RING[0])
        setGlow(out, GENERIC_RING[0])
        out.rotationDeg = rot(turns * 360f)
        out.energy = bScale * k
        out.pulse = breath
    }

    // ------------------------------------------------------------------
    // B9X effects — all write the 32-sample MCU ring buffer
    // ------------------------------------------------------------------

    /** `0x0B` LONG — steady ring, exact user colour with a faint LED ripple. */
    private fun evalAlwaysOn(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
    ) {
        val c = colors[0]
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            // 12–16 physical chips behind a diffuser are never perfectly flat:
            // a ±1.5 % equal-spaced ripple keeps the ring alive but exact.
            val u = i / N.toFloat()
            val ripple = 0.985f + 0.015f * (0.5f + 0.5f * cos(TWO_PI * 4f * u + 0.6f))
            putLed(out, i, c.r, c.g, c.b, ripple, bScale)
        }
        setColorA(out, c)
        setGlow(out, c)
        out.rotationDeg = 0f
        out.energy = bScale
        out.pulse = 0f
    }

    /**
     * `0x05` BREATH — MCU gamma breathing curve `pow(sin(πu), 2.2)`:
     * deep 4 % ember → full peak → slow ember fall, switching colour only at
     * the dark valley; a soft brightness tide circles the ring once per breath.
     */
    private fun evalBreathing(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val n = count.coerceAtLeast(1)
        val period = 2.2f / speed
        val t = phase / period
        val idx = floorMod(floor(t).toInt(), n)
        val local = t - floor(t)
        val s = sin(local * PI).toFloat().coerceIn(0f, 1f)
        val env = if (s <= 0f) 0f else s.pow(2.2f)
        val kBase = 0.04f + 0.96f * env
        val c = colors[idx]
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val wave = 0.86f + 0.14f * (0.5f + 0.5f * cos(TWO_PI * (u - local)))
            putLed(out, i, c.r, c.g, c.b, kBase * wave, bScale)
        }
        setColorA(out, c)
        setGlow(out, c)
        out.rotationDeg = 0f
        out.energy = bScale * kBase
        out.pulse = env
    }

    /**
     * `0x06` GRADIENT — the whole ring flows smoothly between `colors[i]` and
     * `colors[i+1]` with a gentle 12 % spatial phase lag so the new hue washes
     * around the light-guide like a tide (softer than the FLOW rainbow).
     */
    private fun evalGradient(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val n = count.coerceAtLeast(1)
        val turns = phase * speed * 0.25f      // 90°/s at medium — gentle tide
        val tide = phase * speed * 0.10f
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val p = u - turns + 0.12f * sin(TWO_PI * (u - tide))
            putLedGradient(out, i, colors, n, p, 1f, bScale)
        }
        setColorA(out, colors[0])
        setGlow(out, colors[0])
        out.rotationDeg = rot(turns * 360f)
        out.energy = bScale
        out.pulse = 0.15f
    }

    /**
     * `0x04` CORONA (切换) — circular colour wipe, exactly like the firmware:
     * the previous colour fills the whole ring; the next colour sweeps LED by
     * LED clockwise (0° → 360°) over 85 % of the slot, led by a 2–3 LED
     * same-hue corona head; then it dwells ~15 % before the next colour wipes
     * over it. The ring is never swapped all at once.
     *
     * Colour hand-over uses the saturation-preserving hue interpolation so a
     * red → blue wipe passes through neon magenta instead of a dull grey.
     */
    private fun evalCutover(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val n = count.coerceAtLeast(1)
        val slot = 2.6f / speed
        val t = phase / slot
        val slotIdx = floor(t).toInt()
        val u = t - floor(t)
        val from = colors[floorMod(slotIdx, n)]
        val to = colors[floorMod(slotIdx + 1, n)]
        val wipeSpan = 0.85f
        val w = if (u < wipeSpan) (u / wipeSpan).coerceIn(0f, 1f) else 1f
        val headGain = smoothStep((min(w, 1f - w) / 0.06f).coerceIn(0f, 1f))
        out.pattern = TurbineLedPattern.RING
        val front = w
        for (i in 0 until N) {
            val uLed = i / N.toFloat()
            // Linear sweep coordinate: 0° (LED 0) → 360° (LED 31), never wrapped.
            val delta = (uLed - front) * N
            val tNew = smoothStep((0.25f - delta * 0.5f).coerceIn(0f, 1f))
            val head = if (headGain > 0f && abs(delta) < 5f) {
                val x = delta / 1.7f
                exp(-x * x) * headGain
            } else {
                0f
            }
            mixSaturated(out.mixTmp, from, to, tNew)
            putLed(out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2], 0.92f + 0.08f * head, bScale)
        }
        setColorA(out, to)
        // Spatial average colour: the ambient bloom cross-fades with the wipe.
        mixSaturated(out.mixTmp, from, to, w)
        out.glowR = out.mixTmp[0]
        out.glowG = out.mixTmp[1]
        out.glowB = out.mixTmp[2]
        out.rotationDeg = 0f
        out.energy = bScale
        out.pulse = 0.1f
    }

    /**
     * `0x03` FLOW (流光) — 360° continuous HSV rainbow (or the user's multi
     * colour ring when ≥2 colours are configured) flowing fast around the ring,
     * overlaid with a slower co-rotating brightness crest. The crest only
     * raises the same hue's intensity — it never adds white.
     */
    private fun evalFlow(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val turns = phase * speed * 0.60f        // 216°/s at medium
        val crestTurns = phase * speed * 0.22f   // slower same-direction crest
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val sd = frac(u - crestTurns + 0.5f) - 0.5f
            val lobe = if (abs(sd) < 0.16f) {
                val c = cos(sd / 0.16f * HALF_PI)
                c * c
            } else {
                0f
            }
            val k = 0.78f + 0.22f * lobe
            if (count >= 2) {
                putLedGradient(out, i, colors, count, u - turns, k, bScale)
            } else {
                putLedHsv(out, i, frac(u - turns), 1f, 1f, k, bScale)
            }
        }
        out.rotationDeg = rot(turns * 360f)
        if (count >= 2) {
            setColorA(out, colors[0])
            setGlow(out, colors[0])
        } else {
            hsvTo(out.hsvTmp, frac(crestTurns), 1f, 1f)
            out.glowR = out.hsvTmp[0]
            out.glowG = out.hsvTmp[1]
            out.glowB = out.hsvTmp[2]
            out.colorAR = out.glowR
            out.colorAG = out.glowG
            out.colorAB = out.glowB
        }
        out.energy = bScale
        out.pulse = 0.2f
    }

    /**
     * `0x10` ROTATION_MULTIPLE_COLOR — the user colours tile the ring as
     * continuous sectors (no black gaps): each sector starts slightly brighter
     * at its head and blends smoothly into the next colour at its tail, and the
     * whole ring spins continuously.
     */
    private fun evalMultiRotation(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val n = count.coerceAtLeast(1)
        val turns = phase * speed * 0.45f
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val p = frac(u - turns) * n
            val f0 = floor(p)
            val seg = floorMod(f0.toInt(), n)
            val f = p - f0
            val c0 = colors[seg]
            val c1 = colors[(seg + 1) % n]
            val blend = smoothStep(((f - 0.82f) / 0.18f).coerceIn(0f, 1f))
            val head = if (f < 0.20f) 0.5f + 0.5f * cos(f / 0.20f * PI).toFloat() else 0f
            mixSaturated(out.mixTmp, c0, c1, blend)
            putLed(out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2], 0.90f + 0.10f * head, bScale)
        }
        setColorA(out, colors[0])
        setGlow(out, colors[0])
        out.rotationDeg = rot(turns * 360f)
        out.energy = bScale
        out.pulse = 0.15f
    }

    /**
     * `0x11` THROB (跳动) — two-colour heartbeat energy shock rings:
     * beat 1 explodes `c0` from the top/bottom nodes and spreads around the
     * ring; beat 2 launches `c1` from the orthogonal left/right nodes and
     * spreads across the fading first beat.
     */
    private fun evalPulsating(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        phase: Float,
    ) {
        val c0 = colors[0]
        val c1 = if (count >= 2) colors[1] else c0
        val cycle = 1.1f
        val t = phase / cycle
        val local = (t - floor(t)) * cycle
        val age1 = local - 0.12f
        val age2 = local - 0.40f
        val env1 = if (age1 < 0f) 0f else exp(-age1 / 0.13f)
        val env2 = if (age2 < 0f) 0f else exp(-age2 / 0.13f)
        val front1 = if (age1 > 0f) age1 * 1150f else 0f
        val front2 = if (age2 > 0f) age2 * 1150f else 0f
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val ang = i * (360f / N)
            val d1 = dualNodeDist(ang, 270f)   // beat 1: top / bottom nodes
            val d2 = dualNodeDist(ang, 0f)     // beat 2: left / right nodes
            val lit1 = if (env1 > 0.001f) {
                smoothStep(((front1 - d1 + 10f) / 16f).coerceIn(0f, 1f))
            } else {
                0f
            }
            val lit2 = if (env2 > 0.001f) {
                smoothStep(((front2 - d2 + 10f) / 16f).coerceIn(0f, 1f))
            } else {
                0f
            }
            val e1 = env1 * lit1
            val e2 = env2 * lit2
            val eSum = e1 + e2
            val k = 0.05f + 0.95f * clamp01(eSum)
            // Overlapping beats cross-fade through a saturated hue path instead
            // of muddying the two colours in linear RGB.
            mixSaturated(out.mixTmp, c0, c1, if (eSum > 1e-4f) e2 / eSum else 0f)
            putLed(out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2], k, bScale)
        }
        val envMax = max(env1, env2)
        val wSum = env1 + env2
        if (wSum > 1e-4f) {
            out.glowR = (c0.r * env1 + c1.r * env2) / wSum
            out.glowG = (c0.g * env1 + c1.g * env2) / wSum
            out.glowB = (c0.b * env1 + c1.b * env2) / wSum
        } else {
            setGlow(out, c0)
        }
        setColorA(out, if (env2 * 0.9f > env1) c1 else c0)
        out.rotationDeg = 0f
        out.energy = bScale * clamp01(0.12f + 0.88f * envMax)
        out.pulse = clamp01(envMax)
    }

    /**
     * `0x13` RHYTHM (律动) — symmetric dual level-meter columns growing from
     * the ring bottom outwards on both sides with fast rise / exponential
     * release, a bright white peak-hold LED riding above each column; single
     * colour mode uses the exact user colour + white cap, colourful mode maps
     * the rainbow along the column length.
     */
    private fun evalRhythm(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        colorMode: Int,
        phase: Float,
    ) {
        val period = 0.85f
        val t = phase / period
        val local = (t - floor(t)) * period
        val e1 = beatEnv(local, 0.10f, 0.10f, 1.00f)
        val e2 = beatEnv(local, 0.28f, 0.07f, 0.70f)
        val e3 = beatEnv(local, 0.47f, 0.10f, 0.90f)
        val e4 = beatEnv(local, 0.66f, 0.07f, 0.60f)
        val env = max(max(e1, e2), max(e3, e4))
        val hold = max(
            max(beatEnv(local, 0.10f, 0.24f, 1.00f), beatEnv(local, 0.28f, 0.24f, 0.70f)),
            max(beatEnv(local, 0.47f, 0.24f, 0.90f), beatEnv(local, 0.66f, 0.24f, 0.60f)),
        )
        val h = env * 17f
        val peakIdx = (hold * 16f + 0.5f).toInt().coerceIn(0, 16)
        val showPeak = hold > 0.03f
        val single = colorMode != 2
        val c = colors[0]
        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val d = abs(floorMod(i - BOTTOM_INDEX + 16, N) - 16)
            val fill = clamp01(h - d)
            val isPeak = showPeak && d == peakIdx
            if (isPeak) {
                // Peak-hold LED: bright white pip riding above the column.
                putLed(out, i, 1f, 0.985f, 0.965f, 1f, bScale)
            } else if (fill <= 0.001f) {
                putLed(out, i, c.r, c.g, c.b, 0f, bScale)
            } else if (single) {
                val k = 0.86f + 0.14f * fill
                putLed(out, i, c.r, c.g, c.b, k, bScale)
            } else {
                val hue = frac(0.02f + d / 16f * 0.85f + phase * 0.08f)
                val k = 0.86f + 0.14f * fill
                putLedHsv(out, i, hue, 1f, 1f, k, bScale)
            }
        }
        if (single) {
            setColorA(out, c)
            setGlow(out, c)
        } else {
            hsvTo(out.hsvTmp, frac(phase * 0.35f + env * 0.25f), 0.85f, 1f)
            out.colorAR = out.hsvTmp[0]
            out.colorAG = out.hsvTmp[1]
            out.colorAB = out.hsvTmp[2]
            out.glowR = out.hsvTmp[0]
            out.glowG = out.hsvTmp[1]
            out.glowB = out.hsvTmp[2]
        }
        out.rotationDeg = 0f
        out.energy = bScale * clamp01(0.16f + 0.84f * env)
        out.pulse = clamp01(env)
    }

    /**
     * `0x15` COLLISION (碰撞) — two coloured comets with long exponential
     * tails race from the bottom along the left/right halves towards the top:
     * accelerate → white-hot impact shockwave expands back down both sides →
     * two sparks switch to the next colour pair and rebound with decay.
     */
    private fun evalCollision(
        out: TurbineLedState,
        colors: Array<LedRgb>,
        count: Int,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val n = count.coerceAtLeast(1)
        val period = 1.25f / speed
        val t = phase / period
        val cycleIdx = floor(t).toInt()
        val u = t - floor(t)
        val cA = colors[floorMod(cycleIdx, n)]
        val cB = colors[floorMod(cycleIdx + 1, n)]
        val cC = colors[floorMod(cycleIdx + 2, n)]
        out.pattern = TurbineLedPattern.RING

        val decay = 2.4f
        if (u < 0.62f) {
            // Accelerating approach from the bottom (d = 0 → 16 at the top).
            val p = u / 0.62f
            val dHead = 16f * p * p
            val amp = 0.88f + 0.12f * p
            for (i in 0 until N) {
                val s = floorMod(i - BOTTOM_INDEX + 16, N) - 16
                val d = abs(s)
                val onA = s >= 0 || d == 16
                val onB = s < 0 || d == 16
                val tailA = if (onA) cometTail(d.toFloat(), dHead, decay) else 0f
                val tailB = if (onB) cometTail(d.toFloat(), dHead, decay) else 0f
                val wSum = tailA + tailB
                if (wSum <= 0.001f) {
                    putLed(out, i, cA.r, cA.g, cA.b, 0f, bScale)
                    continue
                }
                // Two comets meeting at the top cross-fade through a saturated
                // hue (red + green → neon yellow), never through muddy olive.
                mixSaturated(out.mixTmp, cA, cB, tailB / wSum)
                val head = gauss(d - dHead, 0.9f)
                putLed(
                    out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2],
                    clamp01(wSum * amp * (1f + 0.12f * head)), bScale,
                )
            }
            setColorA(out, cA)
            setGlow(out, cA)
            out.flash = 0f
            out.energy = bScale * (0.72f + 0.28f * p)
        } else if (u < 0.78f) {
            // Collision at the top: narrow white-hot core + expanding shockwave
            // back down both halves, tinted by the saturated collision colour.
            val p = (u - 0.62f) / 0.16f
            val flash = sin(p * PI).toFloat().coerceIn(0f, 1f)
            val shockR = 13f * p
            mixSaturated(out.mixTmp, cA, cB, 0.5f)
            val mr = out.mixTmp[0]
            val mg = out.mixTmp[1]
            val mb = out.mixTmp[2]
            for (i in 0 until N) {
                val s = floorMod(i - BOTTOM_INDEX + 16, N) - 16
                val d = abs(s)
                val dt = (16 - d).toFloat()
                val core = gauss(dt, 3.2f) * flash
                val shock = gauss(dt - shockR, 1.4f) * (1f - 0.35f * p)
                val k = clamp01(1.05f * core + 1.0f * shock)
                // White only at the single impact die, never along the shock ring.
                val whiten = clamp01(0.85f * flash * gauss(dt, 1.5f))
                putLed(out, i, mr, mg, mb, k, bScale, whiten)
            }
            setColorA(out, cA)
            out.glowR = mr + (1f - mr) * 0.45f * flash
            out.glowG = mg + (1f - mg) * 0.45f * flash
            out.glowB = mb + (1f - mb) * 0.45f * flash
            out.flash = flash
            out.energy = bScale * (1f + 0.25f * flash)
        } else {
            // Rebound towards the bottom with the next colour pair, decaying.
            val p = (u - 0.78f) / 0.22f
            val dHead = 16f * (1f - p) * (1f - p)
            val amp = 1f - 0.50f * p
            for (i in 0 until N) {
                val s = floorMod(i - BOTTOM_INDEX + 16, N) - 16
                val d = abs(s)
                val onA = s >= 0 || d == 16
                val onB = s < 0 || d == 16
                val tailA = if (onA) reboundTail(d.toFloat(), dHead, decay) else 0f
                val tailB = if (onB) reboundTail(d.toFloat(), dHead, decay) else 0f
                val wSum = tailA + tailB
                if (wSum <= 0.001f) {
                    putLed(out, i, cB.r, cB.g, cB.b, 0f, bScale)
                    continue
                }
                mixSaturated(out.mixTmp, cB, cC, tailB / wSum)
                val head = gauss(d - dHead, 0.9f)
                putLed(
                    out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2],
                    clamp01(wSum * amp * (1f + 0.12f * head)), bScale,
                )
            }
            setColorA(out, cB)
            setGlow(out, cB)
            out.flash = 0f
            out.energy = bScale * (1f - 0.50f * p)
        }
        out.rotationDeg = 0f
        out.pulse = out.flash
    }

    /**
     * `0x0C` RAINBOW_SMART (变频旋转) — the SDK enum name is exactly
     * `RAINBOW_SMART`, and it is the B9X factory-default effect in Smart mode:
     * a full 360° high-saturation RGB rainbow **rotating around the ring**,
     * whose rotation speed, ring energy and crest bloom follow the live
     * cooling load in real time:
     *
     * * low load: a soft, slow rainbow tide (never a single icy-blue colour);
     * * high load: a fast, vivid neon rainbow with a bright co-rotating crest;
     * * `freezeOn` (30 W over-clock freeze): pinned to maximum speed/energy.
     */
    private fun evalSmartControl(
        out: TurbineLedState,
        input: TurbineLedInput,
        bScale: Float,
        speed: Float,
        phase: Float,
    ) {
        val load = if (input.freezeOn) {
            1f
        } else {
            max(input.coldOutput / 255f, input.fanRpm / 5700f).coerceIn(0f, 1f)
        }
        // Rotation climbs from a calm 0.08 turn/s to a fast 1.0 turn/s.
        val turnsPerSec = 0.08f + 0.92f * load
        val rotTurns = phase * speed * turnsPerSec
        // Even at low load the ring stays clearly coloured; high load / freeze
        // saturates every emitter and adds a bright rotating crest.
        val baseK = 0.58f + 0.30f * load
        val crestGain = 0.16f + 0.24f * load

        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val hue = frac(u - rotTurns)
            // Two opposite crests rotating with the rainbow, same hue only.
            val crest = 0.5f + 0.5f * cos(TWO_PI * (u - rotTurns) * 2f)
            val k = clamp01(baseK + crestGain * crest * crest)
            putLedHsv(out, i, hue, 1f, 1f, k, bScale)
        }
        // Representative colour at a fixed screen angle cycles through the
        // whole spectrum as the rainbow rotates.
        hsvTo(out.hsvTmp, frac(-rotTurns), 1f, 1f)
        out.colorAR = out.hsvTmp[0]
        out.colorAG = out.hsvTmp[1]
        out.colorAB = out.hsvTmp[2]
        out.glowR = out.hsvTmp[0]
        out.glowG = out.hsvTmp[1]
        out.glowB = out.hsvTmp[2]
        out.rotationDeg = rot(rotTurns * 360f)
        out.energy = bScale * clamp01(0.55f + 0.45f * load)
        out.pulse = 0.15f + 0.20f * load
    }

    /**
     * `0x14` CYBERPUNK — firmware built-in neon duel: a fast clockwise neon
     * cyan comet and a counter-clockwise cyber magenta comet chase each other
     * continuously around the ring, while deterministic glitch bursts flash
     * electric purple / white-cyan locally for a fraction of a frame step.
     */
    private fun evalCyberpunk(out: TurbineLedState, phase: Float) {
        val cyan = CYBERPUNK_PALETTE[0]
        val magenta = CYBERPUNK_PALETTE[1]
        val purple = CYBERPUNK_PALETTE[2]
        val stepLen = 0.075f
        val rawStep = phase / stepLen
        val step = floor(rawStep).toInt()
        val local = rawStep - floor(rawStep)
        val h = hash32(step)

        val hC = frac(phase * 0.85f)      // clockwise cyan comet
        val hM = frac(-phase * 0.75f)     // counter-clockwise magenta comet

        val glitchA = (h and 0x3) != 0
        val glitchCenterA = ((h ushr 3) and 0xFF) / 256f
        val glitchWidthA = 1.4f + ((h ushr 11) and 0x3) * 0.45f
        val glitchAmpA = (1f - local) * (1f - local) * (0.55f + 0.45f * ((h % 5) / 4f))
        val glitchPurpleA = ((h ushr 13) and 0x3) != 0
        val glitchB = (h and 0x7) != 0
        val glitchCenterB = ((h ushr 15) and 0xFF) / 256f
        val glitchWidthB = 1.0f + ((h ushr 23) and 0x1) * 0.5f
        val glitchAmpB = (1f - local) * (1f - local) * 0.55f
        val glitchPurpleB = !glitchPurpleA

        out.pattern = TurbineLedPattern.RING
        for (i in 0 until N) {
            val u = i / N.toFloat()
            val behindC = frac(hC - u)
            val behindM = frac(u - hM)
            val tailC = exp(-behindC * 4.8f)
            val tailM = exp(-behindM * 4.8f)
            val wC = tailC + 0.12f
            val wM = tailM + 0.12f
            // Cyan ↔ magenta cross-fades through electric blue/violet — bright
            // neon instead of a washed-out pale mix.
            mixSaturated(out.mixTmp, cyan, magenta, wM / (wC + wM))
            var r = out.mixTmp[0]
            var g = out.mixTmp[1]
            var b = out.mixTmp[2]
            // Keep the whole ring neon-lit: no dead dark-grey valleys.
            var k = clamp01(0.46f + 0.62f * tailC + 0.62f * tailM)

            if (glitchA) {
                val gd = (frac(u - glitchCenterA + 0.5f) - 0.5f) * N
                val gi = clamp01(gauss(gd, glitchWidthA) * glitchAmpA)
                if (gi > 0.002f) {
                    val gc = if (glitchPurpleA) purple else WHITE_CYAN_GLITCH
                    mixSaturated(out.mixTmp, r, g, b, gc.r, gc.g, gc.b, gi)
                    r = out.mixTmp[0]
                    g = out.mixTmp[1]
                    b = out.mixTmp[2]
                    k = clamp01(k + 0.85f * gi)
                }
            }
            if (glitchB) {
                val gd = (frac(u - glitchCenterB + 0.5f) - 0.5f) * N
                val gi = clamp01(gauss(gd, glitchWidthB) * glitchAmpB)
                if (gi > 0.002f) {
                    val gc = if (glitchPurpleB) purple else WHITE_CYAN_GLITCH
                    mixSaturated(out.mixTmp, r, g, b, gc.r, gc.g, gc.b, gi)
                    r = out.mixTmp[0]
                    g = out.mixTmp[1]
                    b = out.mixTmp[2]
                    k = clamp01(k + 0.75f * gi)
                }
            }
            putLed(out, i, r, g, b, k, 1f)
        }
        val flick = 0.62f + 0.38f * ((h % 7) / 6f)
        val mix = 0.5f + 0.5f * sin(TWO_PI * phase * 0.85f)
        out.glowR = cyan.r + (magenta.r - cyan.r) * mix
        out.glowG = cyan.g + (magenta.g - cyan.g) * mix
        out.glowB = cyan.b + (magenta.b - cyan.b) * mix
        out.colorAR = out.glowR
        out.colorAG = out.glowG
        out.colorAB = out.glowB
        out.rotationDeg = 0f
        out.energy = clamp01(flick)
        out.pulse = clamp01(flick)
        out.flash = if (glitchA) 0.32f * glitchAmpA else 0f
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /**
     * Write one virtual LED: colour × intensity × brightness, perceptual gamma
     * shaped, blended from the dark acrylic channel base (unlit) to the exact
     * colour (full). Optional [whiten] pushes the emitter toward white-hot.
     */
    private fun putLed(
        out: TurbineLedState,
        i: Int,
        r: Float,
        g: Float,
        b: Float,
        k: Float,
        bScale: Float,
        whiten: Float = 0f,
    ) {
        val raw = k * bScale
        if (!raw.isFinite() || raw <= 0.0005f) {
            out.ringR[i] = DARK_R
            out.ringG[i] = DARK_G
            out.ringB[i] = DARK_B
            return
        }
        val gk = if (raw >= 1f) 1f else raw.pow(GAMMA)
        var cr = if (r > 0f) (if (r > 1f) 1f else r) else 0f
        var cg = if (g > 0f) (if (g > 1f) 1f else g) else 0f
        var cb = if (b > 0f) (if (b > 1f) 1f else b) else 0f
        if (whiten > 0f) {
            val w = if (whiten > 1f) 1f else whiten
            cr += (1f - cr) * w
            cg += (1f - cg) * w
            cb += (1f - cb) * w
        }
        val rr = DARK_R + (cr - DARK_R) * gk
        val rg = DARK_G + (cg - DARK_G) * gk
        val rb = DARK_B + (cb - DARK_B) * gk
        out.ringR[i] = if (rr < 0f) 0f else if (rr > 1f) 1f else rr
        out.ringG[i] = if (rg < 0f) 0f else if (rg > 1f) 1f else rg
        out.ringB[i] = if (rb < 0f) 0f else if (rb > 1f) 1f else rb
    }

    /** Write the saturation-preserving blend of [colors] around a cyclic ring. */
    private fun putLedGradient(
        out: TurbineLedState,
        i: Int,
        colors: Array<LedRgb>,
        count: Int,
        pos: Float,
        k: Float,
        bScale: Float,
        whiten: Float = 0f,
    ) {
        val n = count.coerceAtLeast(1)
        val p = frac(pos) * n
        val f0 = floor(p)
        val idx = floorMod(f0.toInt(), n)
        val f = p - f0
        val c0 = colors[idx]
        val c1 = colors[(idx + 1) % n]
        mixSaturated(out.mixTmp, c0, c1, f)
        putLed(out, i, out.mixTmp[0], out.mixTmp[1], out.mixTmp[2], k, bScale, whiten)
    }

    /** Write one LED from an HSV hue (full-spectrum rainbow flow). */
    private fun putLedHsv(
        out: TurbineLedState,
        i: Int,
        h: Float,
        s: Float,
        v: Float,
        k: Float,
        bScale: Float,
        whiten: Float = 0f,
    ) {
        hsvTo(out.hsvTmp, h, s, v)
        putLed(out, i, out.hsvTmp[0], out.hsvTmp[1], out.hsvTmp[2], k, bScale, whiten)
    }

    private fun hsvTo(dst: FloatArray, h: Float, s: Float, v: Float) {
        val hh = frac(h) * 6f
        val f0 = floor(hh)
        var idx = f0.toInt()
        if (idx >= 6) idx = 0
        val f = hh - f0
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val t = v * (1f - s * (1f - f))
        when (idx) {
            0 -> { dst[0] = v; dst[1] = t; dst[2] = p }
            1 -> { dst[0] = q; dst[1] = v; dst[2] = p }
            2 -> { dst[0] = p; dst[1] = v; dst[2] = t }
            3 -> { dst[0] = p; dst[1] = q; dst[2] = v }
            4 -> { dst[0] = t; dst[1] = p; dst[2] = v }
            else -> { dst[0] = v; dst[1] = p; dst[2] = q }
        }
    }

    /** Convert one RGB triple to HSV (hue in turns 0..1) into [dst]. */
    private fun rgbToHsv(dst: FloatArray, r: Float, g: Float, b: Float) {
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        val h = if (d <= 1e-6f) {
            0f
        } else if (mx == r) {
            ((g - b) / d) % 6f
        } else if (mx == g) {
            (b - r) / d + 2f
        } else {
            (r - g) / d + 4f
        }
        val hh = if (h < 0f) h + 6f else h
        dst[0] = hh / 6f
        dst[1] = if (mx <= 0f) 0f else d / mx
        dst[2] = mx
    }

    /**
     * Saturation-preserving RGB blend used for every adjacent multi-colour
     * transition (light-pipe diffusion, gradients, wipes, comet tails).
     *
     * A plain sRGB lerp between two saturated hues collapses at the midpoint
     * into dark grey/brown (red↔green → 0.5,0.5,0 while their light should
     * physically overlap to yellow), which looked like mud under the acrylic
     * ring. Interpolating the hue along the shortest arc while keeping the
     * endpoint saturation/value yields the bright neon secondary colours that
     * real RGB LEDs mix to. Achromatic endpoints (black/white/acrylic base)
     * still use a plain linear fade — that is physically correct for them.
     */
    private fun mixSaturated(
        dst: FloatArray,
        r0: Float,
        g0: Float,
        b0: Float,
        r1: Float,
        g1: Float,
        b1: Float,
        t: Float,
    ) {
        val k = t.coerceIn(0f, 1f)
        if (k <= 0.0001f) {
            dst[0] = r0; dst[1] = g0; dst[2] = b0
            return
        }
        if (k >= 0.9999f) {
            dst[0] = r1; dst[1] = g1; dst[2] = b1
            return
        }
        val c0 = max(r0, max(g0, b0)) - min(r0, min(g0, b0))
        val c1 = max(r1, max(g1, b1)) - min(r1, min(g1, b1))
        if (c0 < 0.02f || c1 < 0.02f) {
            // One endpoint is white/grey/black: linear fade is correct.
            dst[0] = r0 + (r1 - r0) * k
            dst[1] = g0 + (g1 - g0) * k
            dst[2] = b0 + (b1 - b0) * k
            return
        }
        rgbToHsv(MIX_HSV_A, r0, g0, b0)
        rgbToHsv(MIX_HSV_B, r1, g1, b1)
        var dh = MIX_HSV_B[0] - MIX_HSV_A[0]
        if (dh > 0.5f) dh -= 1f else if (dh < -0.5f) dh += 1f
        val h = frac(MIX_HSV_A[0] + dh * k)
        val s = MIX_HSV_A[1] + (MIX_HSV_B[1] - MIX_HSV_A[1]) * k
        val v = MIX_HSV_A[2] + (MIX_HSV_B[2] - MIX_HSV_A[2]) * k
        hsvTo(dst, h, s, v)
    }

    private fun mixSaturated(dst: FloatArray, c0: LedRgb, c1: LedRgb, t: Float) =
        mixSaturated(dst, c0.r, c0.g, c0.b, c1.r, c1.g, c1.b, t)

    /**
     * One pass of light-pipe diffusion: the acrylic ring blends each emitter
     * with its two neighbours (0.14 / 0.72 / 0.14), turning discrete LEDs into
     * a continuous glowing band.
     *
     * Hue is blended with a chroma-weighted circular mean and saturation with
     * the plain optical weights, while value keeps the linear diffusion curve.
     * That keeps every boundary between differently coloured sectors vivid
     * (red next to green stays a bright amber/yellow seam instead of turning
     * into a desaturated grey-brown) and stops the dark acrylic base of an
     * unlit neighbour from dragging a lit emitter's saturation down.
     */
    private fun diffuseRing(out: TurbineLedState) {
        for (i in 0 until N) {
            rgbToHsv(out.hsvA, out.ringR[i], out.ringG[i], out.ringB[i])
            out.ringH[i] = out.hsvA[0]
            out.ringS[i] = out.hsvA[1]
            out.ringV[i] = out.hsvA[2]
        }
        for (i in 0 until N) {
            val p = if (i == 0) N - 1 else i - 1
            val q = if (i == N - 1) 0 else i + 1
            val w0 = 0.14f
            val w1 = 0.72f
            val w2 = 0.14f
            val v = w0 * out.ringV[p] + w1 * out.ringV[i] + w2 * out.ringV[q]
            val s = w0 * out.ringS[p] + w1 * out.ringS[i] + w2 * out.ringS[q]
            // Circular chroma-weighted hue mean; dim/unlit neighbours barely
            // influence the hue of a brightly lit emitter.
            var hx = 0f
            var hy = 0f
            var hw = 0f
            var idx = p
            var w = w0
            var pass = 0
            while (pass < 3) {
                val chroma = out.ringS[idx] * out.ringV[idx]
                if (chroma > 1e-4f) {
                    val ang = TWO_PI * out.ringH[idx]
                    hx += kotlin.math.cos(ang) * w * chroma
                    hy += kotlin.math.sin(ang) * w * chroma
                    hw += w * chroma
                }
                pass++
                idx = if (pass == 1) i else q
                w = if (pass == 1) w1 else w2
            }
            if (hw < 1e-5f) {
                // All taps achromatic: plain linear RGB blur.
                out.tmpR[i] = w0 * out.ringR[p] + w1 * out.ringR[i] + w2 * out.ringR[q]
                out.tmpG[i] = w0 * out.ringG[p] + w1 * out.ringG[i] + w2 * out.ringG[q]
                out.tmpB[i] = w0 * out.ringB[p] + w1 * out.ringB[i] + w2 * out.ringB[q]
            } else {
                val h = kotlin.math.atan2(hy, hx) / TWO_PI
                hsvTo(out.mixTmp, h, s, v)
                out.tmpR[i] = out.mixTmp[0]
                out.tmpG[i] = out.mixTmp[1]
                out.tmpB[i] = out.mixTmp[2]
            }
        }
        for (i in 0 until N) {
            out.ringR[i] = out.tmpR[i]
            out.ringG[i] = out.tmpG[i]
            out.ringB[i] = out.tmpB[i]
        }
    }

    private fun finalize(out: TurbineLedState) {
        diffuseRing(out)
        out.energy = clamp01(out.energy)
        out.glowEnergy = out.energy
        out.pulse = clamp01(out.pulse)
        out.flash = clamp01(out.flash)
        if (!out.rotationDeg.isFinite()) out.rotationDeg = 0f
        if (!out.colorAR.isFinite()) out.colorAR = 0f
        if (!out.colorAG.isFinite()) out.colorAG = 0f
        if (!out.colorAB.isFinite()) out.colorAB = 0f
        if (!out.glowR.isFinite()) out.glowR = 0f
        if (!out.glowG.isFinite()) out.glowG = 0f
        if (!out.glowB.isFinite()) out.glowB = 0f
    }

    private fun refreshColorCache(out: TurbineLedState, cfg: LedConfigInfo?) {
        if (cfg === out.cachedConfig) return
        if (cfg != null && cfg == out.cachedConfig) {
            out.cachedConfig = cfg
            return
        }
        out.cachedConfig = cfg
        out.cachedColorCount = 0
        if (cfg == null) return
        for (s in cfg.colors) {
            if (out.cachedColorCount >= TurbineLedState.MAX_COLORS) break
            val rgb = LedRgb.parseHex(s) ?: continue
            out.cachedColors[out.cachedColorCount++] = rgb
        }
    }

    private fun setColorA(out: TurbineLedState, c: LedRgb) {
        out.colorAR = c.r
        out.colorAG = c.g
        out.colorAB = c.b
    }

    private fun setGlow(out: TurbineLedState, c: LedRgb) {
        out.glowR = c.r
        out.glowG = c.g
        out.glowB = c.b
    }

    private fun defaultColorsFor(effect: Int): Array<LedRgb> = when (effect) {
        EFFECT_ALWAYS_ON -> DEFAULT_ALWAYS_ON
        EFFECT_PULSATING -> DEFAULT_PULSATING
        EFFECT_MULTI_ROTATION -> PALETTE_3
        EFFECT_FLOW, EFFECT_RHYTHM -> DEFAULT_SINGLE_RED
        EFFECT_GRADIENT, EFFECT_BREATHING, EFFECT_CUTOVER, EFFECT_COLLISION -> PALETTE_8
        else -> GENERIC_RING
    }

    private fun brightnessFactor(effect: Int, brightness: Int): Float {
        if (isChoiceOnlyEffect(effect)) return 1f
        if (brightness !in 20..100) return 1f
        val norm = (brightness - 20) / 80f
        return 0.25f + 0.75f * norm
    }

    /**
     * MCU speed byte / level → playback multiplier. Tables mirror the
     * protocol (`b9x-protocol::LedEffect::speeds`): FLOW 6/4/2, GRADIENT
     * 10/8/6, BREATHING / CUTOVER / MULTI_ROTATION 8/5/3, COLLISION 3/5/8
     * (reversed: 3 = slow, 5 = medium, 8 = fast).
     */
    private fun speedFactor(effect: Int, speedLevel: String, speedByte: Int): Float {
        when (speedLevel) {
            "slow" -> return 0.55f
            "fast" -> return 1.75f
            "medium" -> return 1f
        }
        if (speedByte > 0) {
            val slow: Int
            val fast: Int
            when (effect) {
                EFFECT_FLOW -> { slow = 6; fast = 2 }
                EFFECT_GRADIENT -> { slow = 10; fast = 6 }
                EFFECT_BREATHING, EFFECT_CUTOVER, EFFECT_MULTI_ROTATION -> { slow = 8; fast = 3 }
                EFFECT_COLLISION -> { slow = 3; fast = 8 }
                else -> return 1f
            }
            if (speedByte == slow) return 0.55f
            if (speedByte == fast) return 1.75f
        }
        return 1f
    }

    /** Distance (degrees) to the nearest of two opposite nodes at [nodeDeg]. */
    private fun dualNodeDist(angDeg: Float, nodeDeg: Float): Float {
        val x = floorModF(angDeg - nodeDeg + 90f, 180f) - 90f
        return abs(x)
    }

    /** Exponential comet tail: LED at distance [d] behind a head at [dHead]. */
    private fun cometTail(d: Float, dHead: Float, decay: Float): Float {
        val behind = dHead - d
        if (behind < 0f) return 0f
        return exp(-behind / decay)
    }

    /** Rebound tail: LEDs behind a head that travels towards smaller d. */
    private fun reboundTail(d: Float, dHead: Float, decay: Float): Float {
        val behind = d - dHead
        if (behind < 0f) return 0f
        return exp(-behind / decay)
    }

    /** Rhythm beat: instant attack at [start] then exponential release. */
    private fun beatEnv(local: Float, start: Float, tau: Float, amp: Float): Float {
        val age = local - start
        if (age < 0f) return 0f
        return amp * exp(-age / tau)
    }

    private fun gauss(x: Float, sigma: Float): Float {
        val t = x / sigma
        return exp(-t * t)
    }

    private fun clamp01(x: Float): Float = when {
        !x.isFinite() -> 0f
        x < 0f -> 0f
        x > 1f -> 1f
        else -> x
    }

    private fun frac(x: Float): Float = x - floor(x)

    private fun floorModF(x: Float, period: Float): Float = x - floor(x / period) * period

    private fun rot(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        val m = degrees % 360f
        return if (m < 0f) m + 360f else m
    }

    private fun floorMod(x: Int, n: Int): Int {
        val m = x % n
        return if (m < 0) m + n else m
    }

    private fun smoothStep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun hash32(x: Int): Int {
        var h = x * 0x27d4eb2d
        h = h xor (h ushr 15)
        h *= 0x85ebca6b.toInt()
        h = h xor (h ushr 13)
        return h and 0x7fffffff
    }
}
