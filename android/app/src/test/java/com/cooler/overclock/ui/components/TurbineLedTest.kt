package com.cooler.overclock.ui.components

import com.cooler.overclock.core.Capabilities
import com.cooler.overclock.core.LedConfigInfo
import com.cooler.overclock.core.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class TurbineLedTest {

    private val N = TurbineLedState.LED_COUNT
    private val BOTTOM = 8   // 90° sweep angle
    private val TOP = 24     // 270° sweep angle

    private fun config(
        effect: Int,
        colors: List<String>,
        brightness: Int = 100,
        speedLevel: String = "medium",
        speed: Int = 0,
        colorMode: Int = 0,
    ) = LedConfigInfo(
        effect = effect,
        effectName = "",
        speed = speed,
        speedLevel = speedLevel,
        brightness = brightness,
        colorMode = colorMode,
        colors = colors,
    )

    private fun input(
        effect: Int,
        colors: List<String> = emptyList(),
        brightness: Int = 100,
        speedLevel: String = "medium",
        speed: Int = 0,
        colorMode: Int = 0,
        lightOn: Boolean = true,
        capability: String = "fullEffects",
        connected: Boolean = true,
        hotAlarm: Boolean = false,
        coldAlarm: Boolean = false,
        coldOutput: Int = 0,
        fanRpm: Int = 0,
        freezeOn: Boolean = false,
        configEffect: Int = effect,
        configColors: List<String>? = null,
    ): TurbineLedInput = TurbineLedInput(
        connected = connected,
        ledCapability = capability,
        lightOn = lightOn,
        ledEffect = effect,
        ledConfig = config(
            effect = configEffect,
            colors = configColors ?: colors,
            brightness = brightness,
            speedLevel = speedLevel,
            speed = speed,
            colorMode = colorMode,
        ),
        hotAlarm = hotAlarm,
        coldAlarm = coldAlarm,
        freezeOn = freezeOn,
        coldOutput = coldOutput,
        fanRpm = fanRpm,
    )

    private fun eval(input: TurbineLedInput, phase: Float): TurbineLedState {
        val state = TurbineLedState()
        TurbineLedEngine.evaluate(input, phase, state)
        return state
    }

    // ---- ring helpers ----

    private fun maxCh(c: LedRgb): Float = max(c.r, max(c.g, c.b))
    private fun minCh(c: LedRgb): Float = min(c.r, min(c.g, c.b))
    private fun d(a: LedRgb, b: LedRgb): Float = max(abs(a.r - b.r), max(abs(a.g - b.g), abs(a.b - b.b)))

    private fun ring(state: TurbineLedState): List<LedRgb> =
        List(N) { state.ringColor(it) }

    private fun avgMaxCh(state: TurbineLedState): Float {
        var sum = 0f
        for (i in 0 until N) sum += state.ringMaxChannel(i)
        return sum / N
    }

    private fun avgCh(state: TurbineLedState, pick: (LedRgb) -> Float): Float {
        var sum = 0f
        for (i in 0 until N) sum += pick(state.ringColor(i))
        return sum / N
    }

    private fun hueOf(c: LedRgb): Float {
        val mx = maxCh(c)
        val mn = minCh(c)
        val d = mx - mn
        if (d < 1e-4f) return -1f // grey / white — no hue
        val h = when (mx) {
            c.r -> (c.g - c.b) / d
            c.g -> (c.b - c.r) / d + 2f
            else -> (c.r - c.g) / d + 4f
        } * 60f
        return if (h < 0f) h + 360f else h
    }

    private fun assertValid(state: TurbineLedState, label: String) {
        assertTrue("$label energy finite", state.energy.isFinite())
        assertTrue("$label energy range=${state.energy}", state.energy in 0f..1f)
        assertTrue("$label glowEnergy finite", state.glowEnergy.isFinite())
        assertEquals("$label glowEnergy mirrors energy", state.energy, state.glowEnergy, 0f)
        assertTrue("$label pulse=${state.pulse}", state.pulse.isFinite() && state.pulse in 0f..1f)
        assertTrue("$label flash=${state.flash}", state.flash.isFinite() && state.flash in 0f..1f)
        assertTrue("$label rotation finite", state.rotationDeg.isFinite())
        assertTrue("$label colorA finite", state.colorA.isFinite())
        assertTrue("$label glow finite", state.glowColor.isFinite())
        for (i in 0 until N) {
            val c = state.ringColor(i)
            assertTrue("$label ring[$i]=$c finite", c.isFinite())
            assertTrue(
                "$label ring[$i]=$c in range",
                c.r in 0f..1f && c.g in 0f..1f && c.b in 0f..1f,
            )
        }
    }

    /** The acrylic diffuser channel never lets an LED drop to pure black. */
    private fun assertNoBlackHoles(state: TurbineLedState, label: String) {
        for (i in 0 until N) {
            val c = state.ringColor(i)
            assertTrue(
                "$label ring[$i]=$c collapses below the acrylic channel base",
                maxCh(c) >= 0.06f,
            )
        }
    }

    private fun assertRgb(expected: LedRgb, actual: LedRgb, label: String, eps: Float = 0.003f) {
        assertTrue(
            "$label expected=$expected actual=$actual",
            expected.matches(actual, eps),
        )
    }

    // ------------------------------------------------------------------
    // Priority states
    // ------------------------------------------------------------------

    @Test
    fun `off state emits zero light and no ring frame buffer`() {
        for (effect in TurbineLedEngine.B9X_EFFECTS) {
            val state = eval(input(effect, listOf("#FF0000"), lightOn = false), 0.37f)
            assertEquals("effect=$effect", TurbineLedMode.OFF, state.mode)
            assertEquals("effect=$effect energy", 0f, state.energy, 0f)
            assertEquals("effect=$effect glow", 0f, state.glowEnergy, 0f)
            assertEquals("effect=$effect flash", 0f, state.flash, 0f)
            assertEquals("effect=$effect pattern", TurbineLedPattern.NONE, state.pattern)
            assertFalse("effect=$effect hasLight", state.hasLight())
            for (i in 0 until N) {
                assertEquals("effect=$effect ring[$i] dark", 0f, state.ringMaxChannel(i), 0f)
            }
        }
    }

    @Test
    fun `hot alarm wins over off light and normal effects`() {
        val off = input(11, listOf("#FF0000"), lightOn = false, hotAlarm = true)
        val a = eval(off, 0.0f)
        assertEquals(TurbineLedMode.ALARM_HOT, a.mode)
        assertTrue(a.energy > 0.7f)
        assertTrue("hot glow is red/orange", a.glowColor.r > a.glowColor.b)
        assertEquals(TurbineLedPattern.RING, a.pattern)
        assertTrue("hot ring is lit", a.ringPeak() > 0.6f)
        assertValid(a, "hot alarm")
        assertNoBlackHoles(a, "hot alarm")
        val b = eval(off, 0.18f)
        assertTrue("alarm pulses", abs(a.energy - b.energy) > 0.05f)

        // Alarm also wins over a no-LED model and over normal live effects.
        val noLed = input(11, listOf("#FF0000"), capability = "none", hotAlarm = true)
        assertEquals(TurbineLedMode.ALARM_HOT, eval(noLed, 0.1f).mode)
        val live = input(11, listOf("#00FF00"), hotAlarm = true)
        val l = eval(live, 0.1f)
        assertEquals(TurbineLedMode.ALARM_HOT, l.mode)
        assertTrue(l.glowColor.r > l.glowColor.g)
    }

    @Test
    fun `cold alarm blinks ice blue and wins over off light`() {
        val off = input(11, listOf("#FF0000"), lightOn = false, coldAlarm = true)
        val dark = eval(off, 0.0f)
        val peak = eval(off, 0.125f)
        val trough = eval(off, 0.375f)
        assertEquals(TurbineLedMode.ALARM_COLD, dark.mode)
        assertEquals(TurbineLedMode.ALARM_COLD, peak.mode)
        assertTrue("ice blue glow", peak.glowColor.b > peak.glowColor.r)
        assertTrue("peak bright", peak.energy > 0.95f)
        assertTrue("trough dim", trough.energy < 0.5f)
        assertTrue("blink envelope", peak.energy > dark.energy && peak.energy > trough.energy)
        assertTrue("ring blinks too", peak.ringPeak() > trough.ringPeak() + 0.15f)
        assertValid(peak, "cold alarm")
        assertValid(trough, "cold alarm trough")
    }

    // ------------------------------------------------------------------
    // All 11 B9X effects — MCU ring frame buffer invariants
    // ------------------------------------------------------------------

    @Test
    fun `all eleven b9x effects fill the 32-sample ring frame buffer`() {
        assertEquals(32, TurbineLedState.LED_COUNT)
        val phases = floatArrayOf(0f, 0.13f, 0.4f, 0.77f, 1.3f, 2.6f, 7.1f, -1.7f)
        for (effect in TurbineLedEngine.B9X_EFFECTS) {
            val colors = when (effect) {
                0x0B, 0x13 -> listOf("#FF3366")
                0x0C, 0x14 -> emptyList()
                else -> listOf("#FF0000", "#00FF00", "#0066FF")
            }
            val inp = input(effect, colors, colorMode = 1)
            var litSomewhere = false
            for (phase in phases) {
                val label = "effect=$effect phase=$phase"
                val state = eval(inp, phase)
                assertEquals(label, TurbineLedMode.LIVE, state.mode)
                assertEquals(label, effect, state.effect)
                assertEquals(label, TurbineLedPattern.RING, state.pattern)
                assertValid(state, label)
                assertNoBlackHoles(state, label)
                assertTrue("$label must emit light", state.energy > 0.01f)
                if (state.ringPeak() > 0.45f) litSomewhere = true
                assertFalse("$label must not be NaN", state.energy.isNaN())
            }
            assertTrue("effect=$effect ring lights up at some phase", litSomewhere)
        }
        assertEquals(11, TurbineLedEngine.B9X_EFFECTS.size)
        assertEquals(11, TurbineLedEngine.B9X_EFFECTS.toSet().size)
    }

    @Test
    fun `always on reproduces the exact user rgb with a subtle led ripple`() {
        val expected = LedRgb(1f, 0.2f, 0.4f) // #FF3366
        val inp = input(0x0B, listOf("#FF3366"))
        for (phase in floatArrayOf(0f, 0.4f, 1.0f, 5.2f)) {
            val s = eval(inp, phase)
            assertEquals(TurbineLedMode.LIVE, s.mode)
            assertEquals(TurbineLedPattern.RING, s.pattern)
            assertRgb(expected, s.colorA, "always-on colorA")
            assertRgb(expected, s.glowColor, "always-on glow")
            assertEquals("steady brightness", 1f, s.energy, 1e-4f)
            assertEquals("steady rotation", 0f, s.rotationDeg, 0f)
            // Every LED close to the exact colour; the mean is exact.
            val avgR = avgCh(s) { it.r }
            val avgG = avgCh(s) { it.g }
            val avgB = avgCh(s) { it.b }
            assertTrue("avg red=$avgR", abs(avgR - 1f) < 0.02f)
            assertTrue("avg green=$avgG", abs(avgG - 0.2f) < 0.01f)
            assertTrue("avg blue=$avgB", abs(avgB - 0.4f) < 0.01f)
            for (i in 0 until N) {
                assertRgb(expected, s.ringColor(i), "always-on LED $i", eps = 0.025f)
            }
            // Micro ripple: not a dead-flat ring.
            val peaks = ring(s).map { maxCh(it) }
            assertTrue("equal-spaced LED ripple", peaks.max() - peaks.min() > 0.002f)
        }
        // Empty colour list falls back to the official white.
        val white = eval(input(0x0B, emptyList()), 0.3f)
        assertRgb(LedRgb.WHITE, white.colorA, "always-on default white")
        for (c in ring(white)) {
            assertTrue("white ring LED $c", minCh(c) > 0.97f)
        }
    }

    @Test
    fun `always on pure rgb keeps every led saturated with no white core`() {
        // The ring must reproduce the physical WS2812B die colour: pure red,
        // green and blue go in and stay pure on all 32 samples.
        for ((hex, mainIdx) in listOf("#FF0000" to 0, "#00FF00" to 1, "#0000FF" to 2)) {
            val s = eval(input(0x0B, listOf(hex)), 0.37f)
            assertEquals(hex, TurbineLedMode.LIVE, s.mode)
            assertEquals(hex, TurbineLedPattern.RING, s.pattern)
            for (i in 0 until N) {
                val c = s.ringColor(i)
                val ch = floatArrayOf(c.r, c.g, c.b)
                assertTrue("$hex led[$i] main channel=${ch[mainIdx]}", ch[mainIdx] >= 0.94f)
                for (j in 0..2) {
                    if (j != mainIdx) {
                        assertTrue("$hex led[$i] stray channel[$j]=${ch[j]}", ch[j] <= 0.06f)
                    }
                }
            }
        }

        // Turbine.kt's ACTUAL draw stops must not whiten the colour either.
        val state = TurbineLedState()
        for (i in 0 until N) {
            state.ringR[i] = 1f
            state.ringG[i] = 0f
            state.ringB[i] = 0f
        }
        val band = ringSweepColors(state, 1f)
        assertEquals(N + 1, band.size)
        for (c in band) {
            assertTrue("band stop red=${c.red}", c.red >= 0.99f)
            assertTrue("band stop green=${c.green} (pink bleach)", c.green <= 0.01f)
            assertTrue("band stop blue=${c.blue} (pink bleach)", c.blue <= 0.01f)
        }
        val filament = ringFilamentColors(state)
        for (c in filament) {
            assertTrue("filament red=${c.red}", c.red >= 0.99f)
            assertTrue("filament must stay same-hue: ${c.green}/${c.blue}", c.green <= 0.02f && c.blue <= 0.02f)
        }
    }

    @Test
    fun `breathing follows the gamma curve and switches colour in the dark valley`() {
        val red = LedRgb.parseHex("#FF0000")!!
        val blue = LedRgb.parseHex("#0000FF")!!
        val inp = input(0x05, listOf("#FF0000", "#0000FF"), speedLevel = "medium")
        val t0 = eval(inp, 0f)
        val q1 = eval(inp, 0.55f)     // local 0.25: sin = 0.707
        val peak0 = eval(inp, 1.1f)
        val t1 = eval(inp, 2.2f)
        val peak1 = eval(inp, 3.3f)
        assertTrue("ember trough ${t0.energy}", t0.energy < 0.1f)
        assertTrue("peak ${peak0.energy}", peak0.energy > 0.95f)
        // pow(sin, 2.2) at local 0.25 → 0.707^2.2 ≈ 0.466, far below a linear sine.
        assertTrue("gamma curve ${q1.energy}", q1.energy in 0.30f..0.60f)
        assertTrue("gamma curve < linear", q1.energy < 0.707f - 0.1f)
        assertRgb(red, peak0.colorA, "breathing colour 0")
        assertRgb(blue, peak1.colorA, "breathing colour 1")
        // Colour switch happens in the dark valley between the two breaths.
        assertRgb(blue, t1.colorA, "breathing switches to colour 1 at the valley")
        assertTrue("second valley dark", t1.energy < 0.1f)
        assertTrue("peak ring full", peak0.ringPeak() > 0.9f)
        assertTrue("valley ring ember", peak0.ringPeak() > t0.ringPeak() + 0.6f)
        // Ring tide: brightness surges around the ring, not one flat colour.
        val rs = ring(peak0).map { it.r }
        assertTrue("ring brightness tide ${rs.max() - rs.min()}", rs.max() - rs.min() > 0.03f)
        assertTrue(abs(t0.energy - t1.energy) < 0.01f)
        assertValid(peak0, "breath peak")
    }

    @Test
    fun `gradient flows the colour tide smoothly and slower than flow`() {
        val colors = listOf("#FF0000", "#00FF00", "#0000FF")
        val parsed = colors.map { LedRgb.parseHex(it)!! }
        val inp = input(0x06, colors)
        val grad = eval(inp, 0.3f)
        assertEquals(TurbineLedPattern.RING, grad.pattern)
        assertNoBlackHoles(grad, "gradient")
        // Every user colour is present somewhere on the ring.
        for (c in parsed) {
            val best = ring(grad).minOf { d(it, c) }
            assertTrue("gradient contains $c (closest $best)", best < 0.30f)
        }
        // Smooth: neighbouring LEDs only change slightly.
        var maxStep = 0f
        for (i in 0 until N) {
            val a = grad.ringColor(i)
            val b = grad.ringColor((i + 1) % N)
            maxStep = max(maxStep, max(abs(a.r - b.r), max(abs(a.g - b.g), abs(a.b - b.b))))
        }
        assertTrue("gradient is smooth between LEDs: $maxStep", maxStep < 0.40f)
        val gradLater = eval(inp, 1.3f)
        assertTrue("gradient rotates", abs(gradLater.rotationDeg - grad.rotationDeg) > 10f)
        // Distinct from FLOW: the tide turns far more slowly than the rainbow.
        val flow = eval(input(0x03, emptyList()), 0.3f)
        val flowLater = eval(input(0x03, emptyList()), 1.3f)
        assertTrue(
            "gradient is gentler than flow",
            abs(gradLater.rotationDeg - grad.rotationDeg) < abs(flowLater.rotationDeg - flow.rotationDeg),
        )
        assertValid(grad, "gradient")
    }

    @Test
    fun `flow fills a full 360 rainbow with a co-rotating shimmer crest`() {
        val rainbow = eval(input(0x03, emptyList()), 0.3f)
        assertEquals(TurbineLedPattern.RING, rainbow.pattern)
        assertNoBlackHoles(rainbow, "flow rainbow")
        val leds = ring(rainbow)
        assertTrue("has pure red", leds.any { it.r > 0.75f && it.g < 0.35f && it.b < 0.35f })
        assertTrue("has pure green", leds.any { it.g > 0.75f && it.r < 0.35f && it.b < 0.35f })
        assertTrue("has pure blue", leds.any { it.b > 0.75f && it.r < 0.35f && it.g < 0.35f })
        assertTrue("has cyan", leds.any { it.g > 0.55f && it.b > 0.55f && it.r < 0.35f })
        // Many distinct hues around the ring.
        val hueBuckets = leds.map { hueOf(it) }.filter { it >= 0f }.map { (it / 30f).toInt() }.toSet()
        assertTrue("rainbow hue buckets=$hueBuckets", hueBuckets.size >= 8)
        // Flowing: same hue pattern shifted between frames.
        val later = eval(input(0x03, emptyList()), 0.35f)
        assertTrue("flow rotates", abs(later.rotationDeg - rainbow.rotationDeg) > 1f)
        var diff = 0f
        for (i in 0 until N) {
            val a = rainbow.ringColor(i)
            val b = later.ringColor(i)
            diff += abs(a.r - b.r) + abs(a.g - b.g) + abs(a.b - b.b)
        }
        assertTrue("flow ring moves: $diff", diff > 2f)

        // Shimmer crest: slower, same direction, brighter — but same hue, no
        // white bleach (the crest used to wash the rainbow toward white).
        val crestTurns = 0.3f * 0.22f
        val idx = (crestTurns * N).roundToInt() % N
        val opp = (idx + N / 2) % N
        val crest = rainbow.ringColor(idx)
        val far = rainbow.ringColor(opp)
        assertTrue(
            "crest is brighter than opposite LED: $crest vs $far",
            maxCh(crest) > maxCh(far) + 0.05f,
        )
        assertTrue(
            "crest keeps a saturated hue instead of turning white: $crest",
            minCh(crest) < 0.25f,
        )

        // >=2 user colours use the user's multi-colour ring instead of HSV.
        val user = eval(input(0x03, listOf("#FF0000", "#0000FF")), 0.3f)
        val userLeds = ring(user)
        assertTrue("user colour ring has red", userLeds.any { it.r > 0.6f && it.b < 0.4f })
        assertTrue("user colour ring has blue", userLeds.any { it.b > 0.6f && it.r < 0.4f })
        assertTrue("user colour ring has no green", userLeds.all { it.g < 0.35f })
        assertTrue("user ring flows", abs(eval(input(0x03, listOf("#FF0000", "#0000FF")), 1.3f).rotationDeg - user.rotationDeg) > 10f)
        assertValid(rainbow, "flow")
    }

    @Test
    fun `cutover 0x04 is a clockwise corona wipe never an instant whole-ring swap`() {
        val red = LedRgb.parseHex("#FF0000")!!
        val blue = LedRgb.parseHex("#0000FF")!!
        val inp = input(0x04, listOf("#FF0000", "#0000FF"), speedLevel = "medium")
        // Medium slot = 2.6 s, wipe occupies 85 % → a full wipe takes 2.21 s.
        val wipeSeconds = 2.6f * 0.85f
        val mid = eval(inp, wipeSeconds * 0.5f) // w = 0.5
        assertEquals(TurbineLedMode.LIVE, mid.mode)
        assertEquals(TurbineLedPattern.RING, mid.pattern)
        assertValid(mid, "cutover mid")
        assertNoBlackHoles(mid, "cutover mid")

        // Mid-wipe: BOTH the old colour and the new colour coexist on the ring.
        val leds = ring(mid)
        val newCount = leds.count { it.b > it.r + 0.05f }
        val oldCount = leds.count { it.r > it.b + 0.05f }
        assertTrue("mid-wipe new region=$newCount", newCount in 8..22)
        assertTrue("mid-wipe old region=$oldCount", oldCount in 8..22)
        assertTrue("wipe frontier splits the ring", newCount >= 8 && oldCount >= 8)
        // The wipe is not a flat SOLID replacement: old and new halves differ.
        assertTrue("ring is spatially split", leds.any { it.b > it.r + 0.3f } && leds.any { it.r > it.b + 0.3f })

        // The frontier carries a 2–3 LED wide same-hue corona head: brighter,
        // never a white-hot stroke painted over the light guide.
        val headIdx = (0 until N).maxByOrNull { mid.ringMaxChannel(it) }!!
        assertTrue("head at frontier idx=$headIdx", abs(headIdx - N / 2) <= 2)
        val head = mid.ringColor(headIdx)
        val away = mid.ringColor((headIdx + 6) % N)
        assertTrue(
            "corona head is brighter than the settled colour: head=${mid.ringMaxChannel(headIdx)} away=${mid.ringMaxChannel((headIdx + 6) % N)}",
            mid.ringMaxChannel(headIdx) > mid.ringMaxChannel((headIdx + 6) % N) + 0.02f,
        )
        assertTrue("corona head stays a saturated hue (no white core): $head", minCh(head) < 0.25f)
        assertTrue("settled colour also saturated: $away", minCh(away) < 0.15f)
        assertRgb(blue, mid.colorA, "cutover target colour")

        // New-colour coverage grows monotonically as the wipe advances.
        val fractions = floatArrayOf(0.10f, 0.25f, 0.50f, 0.75f, 0.90f, 1.0f)
        var prevNew = -1
        for (w in fractions) {
            val s = eval(inp, wipeSeconds * w * (0.999f))
            val cnt = ring(s).count { it.b > it.r + 0.05f }
            assertTrue("wipe coverage monotonic at w=$w: $prevNew -> $cnt", cnt >= prevNew)
            prevNew = cnt
        }
        // Full wipe + ~15 % dwell: the whole ring is the new colour.
        val done = eval(inp, 2.6f * 0.93f)
        for (i in 0 until N) {
            val c = done.ringColor(i)
            assertTrue("dwell LED $i still old: $c", c.b > c.r + 0.2f)
        }
        assertEquals("dwell target colour", true, done.colorA.matches(blue, 0.002f))

        // Next slot starts from blue and wipes red around the ring again.
        val nextSlot = eval(inp, 2.6f + wipeSeconds * 0.08f)
        assertEquals("next slot targets next colour", true, nextSlot.colorA.matches(red, 0.002f))
        val nextLeds = ring(nextSlot)
        assertTrue("next slot still mostly blue", nextLeds.count { it.b > it.r + 0.05f } > 12)
        assertTrue("next slot has red at the start angle", nextSlot.ringColor(0).r > nextSlot.ringColor(0).b)

        // Head advances with time: the hot LED moves clockwise.
        val a = eval(inp, wipeSeconds * 0.3f)
        val b = eval(inp, wipeSeconds * 0.6f)
        val ha = ring(a).indices.maxByOrNull { a.ringLuminance(it) }!!
        val hb = ring(b).indices.maxByOrNull { b.ringLuminance(it) }!!
        assertTrue("front moves clockwise: $ha → $hb", hb > ha)
    }

    @Test
    fun `multi color rotation tiles continuous spinning sectors without dark gaps`() {
        val colors = listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00")
        val inp = input(0x10, colors, speedLevel = "medium")
        val s = eval(inp, 0f)
        assertEquals(TurbineLedPattern.RING, s.pattern)
        // Every single LED is lit — no disconnected arcs or black seams.
        for (i in 0 until N) {
            assertTrue(
                "LED $i maxChannel=${s.ringMaxChannel(i)}",
                s.ringMaxChannel(i) >= 0.50f,
            )
        }
        // Continuous sectors in order: mid-sector LEDs show the exact colour.
        val red = s.ringColor(4)    // segment 0, f = 0.5
        val green = s.ringColor(12) // segment 1
        val blue = s.ringColor(20)  // segment 2
        val yellow = s.ringColor(28) // segment 3
        assertTrue("red sector $red", red.r > 0.8f && red.g < 0.15f && red.b < 0.15f)
        assertTrue("green sector $green", green.g > 0.8f && green.r < 0.15f && green.b < 0.15f)
        assertTrue("blue sector $blue", blue.b > 0.8f && blue.r < 0.15f && blue.g < 0.15f)
        assertTrue("yellow sector $yellow", yellow.r > 0.8f && yellow.g > 0.8f && yellow.b < 0.15f)
        // Sector head slightly brighter than its tail (soft hand-off to next).
        assertTrue(
            "head brighter than tail: ${s.ringMaxChannel(0)} vs ${s.ringMaxChannel(7)}",
            s.ringMaxChannel(0) > s.ringMaxChannel(7) + 0.02f,
        )
        // Smooth hand-off: at the boundary the two colours blend as a bright
        // saturated amber (red + green mixed in hue, not muddy linear RGB).
        val boundary = s.ringColor(7) // f = 0.875: tail hand-off red → green
        assertTrue("boundary mixes red→green $boundary", boundary.g > 0.15f && boundary.r > 0.35f)
        assertTrue("boundary stays neon (no grey mud): $boundary", boundary.b < 0.20f && boundary.r + boundary.g > 0.9f)

        // Spins: red sector centroid moves clockwise.
        fun redCentroid(st: TurbineLedState): Float {
            var x = 0f
            var y = 0f
            for (i in 0 until N) {
                val c = st.ringColor(i)
                val w = max(0f, c.r - max(c.g, c.b))
                val a = i * (2f * Math.PI.toFloat() / N)
                x += cos(a) * w
                y += kotlin.math.sin(a) * w
            }
            val deg = Math.toDegrees(kotlin.math.atan2(y, x).toDouble()).toFloat()
            return if (deg < 0f) deg + 360f else deg
        }
        val c0 = redCentroid(s)                 // 45°
        val sLater = eval(inp, 0.3f)
        val c1 = redCentroid(sLater)            // 45° + 48.6°
        var delta = c1 - c0
        if (delta < -180f) delta += 360f
        assertTrue("sector spins clockwise Δ=$delta", delta in 35f..65f)
        assertTrue("rotation advances", abs(sLater.rotationDeg - s.rotationDeg) > 10f)
        assertValid(s, "multi rotation")
    }

    @Test
    fun `throb launches two alternating colour shock rings from orthogonal nodes`() {
        val red = LedRgb.parseHex("#FF0000")!!
        val orange = LedRgb.parseHex("#FF6A00")!!
        val inp = input(0x11, listOf("#FF0000", "#FF6A00"))
        // Beat 1 starts at 0.12 s from the top / bottom nodes, colour c0.
        val first = eval(inp, 0.12f)
        assertRgb(red, first.colorA, "beat 1 colour")
        assertTrue("first beat strong ${first.energy}", first.energy > 0.9f)
        val n1 = ring(first)
        assertTrue("bottom node bursts red-white ${n1[BOTTOM]}", n1[BOTTOM].r > 0.45f && n1[BOTTOM].r > n1[BOTTOM].b + 0.12f)
        assertTrue("top node bursts red-white ${n1[TOP]}", n1[TOP].r > 0.45f && n1[TOP].r > n1[TOP].b + 0.12f)
        assertTrue("orthogonal side not yet reached", n1[0].r < 0.25f && n1[16].r < 0.25f)

        // Expanding front reaches the sides within a few frames.
        val spread = eval(inp, 0.16f)
        assertTrue("front spreads to 22° off-node", spread.ringColor(10).r > 0.45f)
        val full = eval(inp, 0.21f) // age 0.09 s → front > 90°, whole ring lit
        assertTrue("front fills the ring", full.ringColor(0).r > 0.35f && full.ringColor(16).r > 0.35f)

        // Beat 2 at 0.40 s: colour c1 launches from the left / right nodes.
        val second = eval(inp, 0.40f)
        assertRgb(orange, second.colorA, "beat 2 colour")
        assertTrue("second beat strong", second.energy > 0.8f)
        val n2 = ring(second)
        // Same-hue saturation: the node is a vivid orange (no white bleach).
        assertTrue(
            "left/right nodes lit orange ${n2[0]}",
            n2[0].r > 0.45f && n2[0].g > 0.18f && n2[0].b < 0.10f && n2[0].g > n2[0].b + 0.10f &&
                n2[16].g > 0.18f && n2[16].r > 0.45f,
        )
        assertTrue("top/bottom are fading red", n2[TOP].g < 0.18f && n2[BOTTOM].g < 0.18f)
        // Mid overlap: both colours visibly coexist at orthogonal sectors.
        val overlap = eval(inp, 0.42f)
        assertTrue("orange at sides", overlap.ringColor(0).g > 0.2f)
        assertTrue("red embers at top", overlap.ringColor(TOP).g < 0.16f && overlap.ringColor(TOP).r > 0.05f)

        // Rest between heartbeats is dim.
        val rest = eval(inp, 0.75f)
        assertTrue("rest is dim ${rest.energy}", rest.energy < 0.2f)

        // Default two-colour palette when no config colours were read back.
        val defaults = eval(input(0x11, emptyList()), 0.12f)
        assertRgb(red, defaults.colorA, "throb default 0")
        val defaults2 = eval(input(0x11, emptyList()), 0.40f)
        assertRgb(orange, defaults2.colorA, "throb default 1")
        assertValid(first, "throb")
        assertValid(second, "throb 2")
    }

    @Test
    fun `rhythm is a symmetric dual level meter with peak hold and rainbow mode`() {
        val pink = LedRgb.parseHex("#FF3366")!!
        val single = input(0x13, listOf("#FF3366"), colorMode = 1)
        val peak = eval(single, 0.10f)
        val rest = eval(single, 0.0f)
        assertRgb(pink, peak.colorA, "rhythm single colour")
        assertRgb(pink, rest.colorA, "rhythm single colour stays")
        assertTrue("beat rises ${peak.energy} vs ${rest.energy}", peak.energy > rest.energy + 0.4f)
        // Full-scale column lights every LED: exact pink body at the bottom.
        assertRgb(pink, peak.ringColor(BOTTOM), "rhythm bottom LED exact user colour", eps = 0.02f)
        assertTrue("column reaches the top", minCh(peak.ringColor(TOP)) > 0.65f) // white peak-hold pip
        // Symmetric left / right columns around the bottom.
        for (k in 1..5) {
            val l = peak.ringColor((BOTTOM + k) % N)
            val r = peak.ringColor((BOTTOM - k + N) % N)
            assertTrue("symmetric pair k=$k: $l vs $r", maxCh(l) - maxCh(r) in -0.08f..0.08f)
            assertTrue("pink body k=$k", l.r > l.g && l.b > l.g)
        }
        // Fast rise / exponential release: bar shrinks but peak-hold pip rides above.
        val decay = eval(single, 0.25f) // 0.15 s after beat 1
        assertTrue("bottom still lit", decay.ringMaxChannel(BOTTOM) > 0.7f)
        assertTrue("bar above d=6 is dark", decay.ringMaxChannel((BOTTOM + 6) % N) < 0.18f)
        assertTrue("peak-hold pip stays lit above the bar", decay.ringMaxChannel((BOTTOM + 9) % N) > 0.55f)
        assertTrue("peak-hold pip is white", minCh(decay.ringColor((BOTTOM + 9) % N)) > 0.45f)
        val anotherPeak = eval(single, 0.47f)
        assertTrue("second peak rises", anotherPeak.energy > rest.energy + 0.4f)
        // Quiet at rest: no lit bar.
        assertTrue("rest bar dark", rest.ringMaxChannel(BOTTOM) < 0.12f)

        // Colourful mode: rainbow mapped along the column length.
        val colourful = input(0x13, listOf("#FF3366"), colorMode = 2)
        val cPeak = eval(colourful, 0.10f)
        val cRest = eval(colourful, 0.0f)
        val hues = (0..14).map { d -> hueOf(cPeak.ringColor((BOTTOM + d) % N)) }.filter { it >= 0f }
        val hueBuckets = hues.map { (it / 36f).toInt() }.toSet()
        assertTrue("rhythm rainbow buckets=$hueBuckets", hueBuckets.size >= 5)
        assertTrue("colourful rhythm flashes", cPeak.energy > cRest.energy + 0.3f)
        assertFalse("colourful glow is not the single colour", cPeak.glowColor.matches(pink, 0.05f))
        assertTrue("rainbow bar still symmetric", (cPeak.ringMaxChannel((BOTTOM + 3) % N) - cPeak.ringMaxChannel((BOTTOM - 3 + N) % N)) in -0.1f..0.1f)
        assertValid(peak, "rhythm peak")
        assertValid(cPeak, "rhythm colourful")
    }

    @Test
    fun `collision comets race from the bottom to the top, burst and rebound`() {
        val red = LedRgb.parseHex("#FF0000")!!
        val green = LedRgb.parseHex("#00FF00")!!
        val inp = input(0x15, listOf("#FF0000", "#00FF00"), speedLevel = "medium")
        // period = 1.25 s → u = phase / 1.25

        // Approach: two comets on opposite halves, red left (clockwise), green right.
        val approach = eval(inp, 0.25f) // u = 0.2 → p = 0.3226 → dHead ≈ 1.67
        assertEquals(TurbineLedPattern.RING, approach.pattern)
        assertEquals("no flash before impact", 0f, approach.flash, 0f)
        assertRgb(red, approach.colorA, "approach colour A")
        assertTrue("left half red", approach.ringColor(BOTTOM + 1).r > approach.ringColor(BOTTOM + 1).g)
        assertTrue("right half green", approach.ringColor(BOTTOM - 1).g > approach.ringColor(BOTTOM - 1).r)
        // Symmetric heads around the bottom.
        val headL = argmaxDistance(approach)
        val headR = argmaxDistanceReverse(approach)
        assertTrue("heads symmetric: $headL / $headR", abs(headL - headR) <= 1)

        // Accelerating: distance covered grows super-linearly in time.
        val u1 = eval(inp, 0.15f * 1.25f) // u = 0.15
        val u2 = eval(inp, 0.30f * 1.25f) // u = 0.30
        val u3 = eval(inp, 0.45f * 1.25f) // u = 0.45
        val d1 = argmaxDistance(u1)
        val d2 = argmaxDistance(u2)
        val d3 = argmaxDistance(u3)
        assertTrue("comets accelerate: $d1 → $d2 → $d3", (d2 - d1) < (d3 - d2) && d1 < d2 && d2 < d3)

        // Long exponential tails: ~5–6 LEDs behind each head, fading smoothly.
        val far = eval(inp, 0.55f * 1.25f) // u = 0.55 → dHead ≈ 12.6
        val tailCount = (1..15).count { d ->
            far.ringMaxChannel((BOTTOM + d) % N) > 0.11f
        }
        assertTrue("tail length ~5-6 LEDs, counted $tailCount", tailCount in 4..9)
        val nearHead = far.ringMaxChannel((BOTTOM + 12) % N)
        val midTail = far.ringMaxChannel((BOTTOM + 10) % N)
        val farTail = far.ringMaxChannel((BOTTOM + 8) % N)
        assertTrue("tail decays: $nearHead > $midTail > $farTail", nearHead > midTail && midTail > farTail)

        // Collision at the top: u = 0.70 → phase 0.875 s, peak flash.
        val burst = eval(inp, 0.875f)
        assertTrue("burst flash=${burst.flash}", burst.flash > 0.9f)
        assertEquals("burst energy max", 1f, burst.energy, 1e-4f)
        val top = burst.ringColor(TOP)
        assertTrue("white-hot impact at the top: $top", minCh(top) > 0.70f)
        // Shockwave expands symmetrically back down both halves.
        val shockLeft = burst.ringMaxChannel((BOTTOM + 10) % N)
        val shockRight = burst.ringMaxChannel((BOTTOM - 10 + N) % N)
        assertTrue("shock ring lit on both sides: $shockLeft / $shockRight", shockLeft > 0.4f && shockRight > 0.4f)
        assertTrue("shock symmetric", abs(shockLeft - shockRight) < 0.08f)
        // The red + green collision mixes to a bright saturated amber on the
        // shock ring — not the old dark olive linear blend.
        val shockColor = burst.ringColor((BOTTOM + 10) % N)
        assertTrue(
            "shock ring is saturated amber: $shockColor",
            shockColor.r > 0.5f && shockColor.g > 0.5f && shockColor.b < 0.20f,
        )
        assertTrue("bottom not yet reached", burst.ringMaxChannel(BOTTOM) < 0.2f)
        // Shock travels downward over the collision phase.
        val earlyShock = eval(inp, 0.62f * 1.25f + 0.25f * 0.16f * 1.25f) // p = 0.25
        val lateShock = eval(inp, 0.62f * 1.25f + 0.8125f * 0.16f * 1.25f) // p ≈ 0.81
        assertTrue("shock not near bottom at p=0.25", earlyShock.ringMaxChannel((BOTTOM + 6) % N) < 0.15f)
        assertTrue("shock reaches d=6 at p≈0.81", lateShock.ringMaxChannel((BOTTOM + 6) % N) > 0.3f)

        // Rebound: u = 0.90 → phase 1.125 s, next colour pair heading back down.
        val rebound = eval(inp, 1.125f)
        assertRgb(green, rebound.colorA, "rebound switches to next colour")
        assertEquals("rebound has no burst flash", 0f, rebound.flash, 0f)
        assertTrue("rebound is dimmer than burst", rebound.energy < burst.energy)
        assertTrue("left half rebounds green", rebound.ringColor(BOTTOM + 3).g > rebound.ringColor(BOTTOM + 3).r)
        assertTrue("right half rebounds red", rebound.ringColor(BOTTOM - 3).r > rebound.ringColor(BOTTOM - 3).g)
        assertTrue("rebound progressed back towards bottom", argmaxDistance(rebound) in 2..6)

        // Speed bytes: 3 = slow, 5 = medium, 8 = fast (reversed table).
        val byteSlow = eval(input(0x15, listOf("#FF0000", "#00FF00"), speedLevel = "", speed = 3), 0.3f)
        val byteMed = eval(input(0x15, listOf("#FF0000", "#00FF00"), speedLevel = "", speed = 5), 0.3f)
        val byteFast = eval(input(0x15, listOf("#FF0000", "#00FF00"), speedLevel = "", speed = 8), 0.3f)
        val medium = eval(inp, 0.3f)
        assertTrue(
            "byte 8 faster than byte 3: ${argmaxDistance(byteFast)} vs ${argmaxDistance(byteSlow)}",
            argmaxDistance(byteFast) > argmaxDistance(byteSlow) + 2,
        )
        assertEquals("byte 5 == medium speed", medium.energy, byteMed.energy, 1e-5f)
        assertValid(approach, "collision approach")
        assertValid(burst, "collision burst")
        assertValid(rebound, "collision rebound")
    }

    private fun argmaxDistance(state: TurbineLedState): Int {
        var best = 0
        var bestV = -1f
        for (d in 1..16) {
            val v = state.ringMaxChannel((BOTTOM + d) % N)
            if (v > bestV) { bestV = v; best = d }
        }
        return best
    }

    private fun argmaxDistanceReverse(state: TurbineLedState): Int {
        var best = 0
        var bestV = -1f
        for (d in 1..16) {
            val v = state.ringMaxChannel((BOTTOM - d + N) % N)
            if (v > bestV) { bestV = v; best = d }
        }
        return best
    }

    @Test
    fun `smart control 0x0c is a full saturation rainbow whose speed follows load`() {
        val low = eval(input(0x0C, emptyList(), coldOutput = 20, fanRpm = 1000), 0.5f)
        val mid = eval(input(0x0C, emptyList(), coldOutput = 128, fanRpm = 1000), 0.5f)
        val high = eval(input(0x0C, emptyList(), coldOutput = 240, fanRpm = 5500), 0.5f)
        val frozen = eval(
            input(0x0C, emptyList(), coldOutput = 0, fanRpm = 0, freezeOn = true),
            0.5f,
        )
        // Factory default RAINBOW_SMART: a full 360° RGB rainbow at EVERY load,
        // never a single icy-blue comet.
        val samples = listOf("low" to low, "mid" to mid, "high" to high, "frozen" to frozen)
        for ((label, s) in samples) {
            assertEquals(label, TurbineLedMode.LIVE, s.mode)
            assertEquals(label, TurbineLedPattern.RING, s.pattern)
            assertValid(s, label)
            assertNoBlackHoles(s, label)
            val leds = ring(s)
            val buckets = leds.map { hueOf(it) }.filter { it >= 0f }.map { (it / 30f).toInt() }.toSet()
            assertTrue("$label covers the full spectrum: buckets=$buckets", buckets.size >= 8)
            // No LED is washed toward white (all hues stay at full saturation).
            val washed = leds.count { minCh(it) > 0.35f && maxCh(it) > 0.4f }
            assertEquals("$label has no white-washed LED", 0, washed)
            // Neon purity: a fully lit LED has at least one channel near zero.
            val saturated = leds.count { (maxCh(it) - minCh(it)) / maxCh(it) > 0.85f }
            assertTrue("$label stays saturated ($saturated/$N)", saturated >= N - 4)
        }
        // Rotation speed climbs with the live cooling load; freeze pins max.
        assertTrue(
            "load speeds rotation up: low=${low.rotationDeg} mid=${mid.rotationDeg} high=${high.rotationDeg}",
            mid.rotationDeg > low.rotationDeg && high.rotationDeg > mid.rotationDeg,
        )
        assertTrue("freeze is at least as fast as high load", frozen.rotationDeg >= high.rotationDeg)
        // High load drives the ring brighter/fuller.
        assertTrue("high load ring brighter: ${avgMaxCh(low)} -> ${avgMaxCh(high)}", avgMaxCh(high) > avgMaxCh(low) + 0.08f)
        assertTrue("high load energy: ${low.energy} -> ${high.energy}", high.energy > low.energy + 0.2f)
        // Frozen = full load energy.
        assertEquals(1f, frozen.energy, 1e-4f)
        // Rotation is real: same phase step moves the whole hue wheel.
        val later = eval(input(0x0C, emptyList(), coldOutput = 240, fanRpm = 5500), 0.55f)
        assertTrue("rainbow rotates", abs(later.rotationDeg - high.rotationDeg) > 5f)
    }

    @Test
    fun `cyberpunk runs chasing neon comets with local glitch bursts`() {
        val palette = TurbineLedEngine.CYBERPUNK_PALETTE
        assertRgb(LedRgb(0f, 0.898f, 1f), palette[0], "cyberpunk cyan")
        assertRgb(LedRgb(1f, 0.180f, 0.592f), palette[1], "cyberpunk magenta")
        assertRgb(LedRgb(0.478f, 0.361f, 1f), palette[2], "cyberpunk purple")

        // Continuous neon base + two chasing heads at phase 0.2:
        // cyan clockwise at 0.17 turn (LED ~5.4), magenta CCW at 0.85 (~27.2).
        val s = eval(input(0x14, emptyList()), 0.2f)
        assertEquals(TurbineLedMode.LIVE, s.mode)
        assertEquals(TurbineLedPattern.RING, s.pattern)
        assertValid(s, "cyberpunk")
        assertNoBlackHoles(s, "cyberpunk")
        val leds = ring(s)
        val cyanIdx = (0 until N).maxByOrNull { leds[it].g + leds[it].b - 2f * leds[it].r }!!
        val magIdx = (0 until N).maxByOrNull { leds[it].r - leds[it].g }!!
        assertTrue("cyan comet head near idx 5: $cyanIdx", abs(cyanIdx - 5) <= 2)
        assertTrue("magenta comet head near idx 27: $magIdx", abs(magIdx - 27) <= 2)
        assertTrue("cyan head is cyan-ish ${leds[cyanIdx]}", leds[cyanIdx].b > 0.7f && leds[cyanIdx].g > leds[cyanIdx].r)
        assertTrue("magenta head is magenta-ish ${leds[magIdx]}", leds[magIdx].r > leds[magIdx].g + 0.15f && leds[magIdx].b > 0.4f)

        // Opposite directions: cyan advances clockwise, magenta counter-clockwise.
        val later = eval(input(0x14, emptyList()), 0.3f) // +0.1 s
        val leds2 = ring(later)
        val cyanIdx2 = (0 until N).maxByOrNull { leds2[it].g + leds2[it].b - 2f * leds2[it].r }!!
        val magIdx2 = (0 until N).maxByOrNull { leds2[it].r - leds2[it].g }!!
        assertTrue("cyan moves clockwise: $cyanIdx → $cyanIdx2", cyanIdx2 > cyanIdx)
        assertTrue("magenta moves counter-clockwise: $magIdx → $magIdx2", magIdx2 < magIdx)

        // Deterministic glitch bursts jump locally between 75 ms steps.
        val energies = HashSet<Int>()
        var sawFlash = false
        var sawWhiteBurst = false
        var sawPurpleBurst = false
        var maxJump = 0f
        var prevRing: List<LedRgb>? = null
        for (step in 0 until 120) {
            val t = step * 0.075f + 0.012f
            val st = eval(input(0x14, emptyList()), t)
            assertEquals(TurbineLedMode.LIVE, st.mode)
            assertValid(st, "cyberpunk step $step")
            assertNoBlackHoles(st, "cyberpunk step $step")
            energies.add((st.energy * 100f).roundToInt())
            if (st.flash > 0.05f) sawFlash = true
            val r = ring(st)
            if (r.any { minCh(it) > 0.55f && it.b > 0.8f }) sawWhiteBurst = true
            if (r.any { it.r > 0.30f && it.g < it.r - 0.02f && it.b > 0.75f && it.b > it.r + 0.2f }) sawPurpleBurst = true
            val prev = prevRing
            if (prev != null) {
                var jump = 0f
                for (i in 0 until N) {
                    val a = prev[i]
                    val b = r[i]
                    jump = max(jump, max(abs(a.r - b.r), max(abs(a.g - b.g), abs(a.b - b.b))))
                }
                if (jump > maxJump) maxJump = jump
            }
            prevRing = r
        }
        assertTrue("glitch flicker varies (${energies.size} energy levels)", energies.size >= 2)
        assertTrue("glitch flash present", sawFlash)
        assertTrue("white-hot cyan glitch burst appears", sawWhiteBurst)
        assertTrue("electric purple glitch burst appears", sawPurpleBurst)
        assertTrue("glitch jumps frames abruptly: $maxJump", maxJump > 0.35f)
    }

    // ------------------------------------------------------------------
    // Brightness / speed scaling
    // ------------------------------------------------------------------

    @Test
    fun `brightness 20 percent is clearly dimmer than 100 percent`() {
        val dim = eval(input(0x0B, listOf("#FF0000"), brightness = 20), 0.4f)
        val bright = eval(input(0x0B, listOf("#FF0000"), brightness = 100), 0.4f)
        assertTrue("dim energy ${dim.energy} < bright ${bright.energy}", dim.energy < bright.energy)
        assertTrue("20% is visibly soft", dim.energy <= 0.3f)
        assertTrue("100% is full", bright.energy >= 0.99f)
        assertTrue("ring dims too", avgMaxCh(dim) < avgMaxCh(bright) - 0.3f)

        val dimBreath = eval(input(0x05, listOf("#FF0000", "#00FFFF"), brightness = 20), 1.1f)
        val brightBreath = eval(input(0x05, listOf("#FF0000", "#00FFFF"), brightness = 100), 1.1f)
        assertTrue(dimBreath.energy < brightBreath.energy)
        assertTrue("breath ring dims", dimBreath.ringPeak() < brightBreath.ringPeak() - 0.3f)

        // Out-of-range brightness falls back to full output.
        val fallback = eval(input(0x0B, listOf("#FF0000"), brightness = 0), 0.4f)
        assertEquals(1f, fallback.energy, 1e-4f)
        // Choice-only effects ignore brightness (always full).
        val cpLow = eval(input(0x14, emptyList(), brightness = 20), 0.2f)
        val cpHigh = eval(input(0x14, emptyList(), brightness = 100), 0.2f)
        assertEquals(cpHigh.energy, cpLow.energy, 1e-5f)
    }

    @Test
    fun `speed fast is faster than medium and slow`() {
        val colors = listOf("#FF0000", "#00FF00", "#0000FF")
        val slow = eval(input(0x10, colors, speedLevel = "slow"), 1.0f)
        val medium = eval(input(0x10, colors, speedLevel = "medium"), 1.0f)
        val fast = eval(input(0x10, colors, speedLevel = "fast"), 1.0f)
        assertTrue("fast ${fast.rotationDeg} > medium ${medium.rotationDeg}", fast.rotationDeg > medium.rotationDeg)
        assertTrue("medium ${medium.rotationDeg} > slow ${slow.rotationDeg}", medium.rotationDeg > slow.rotationDeg)

        // Numeric speed byte fallback (multi-colour rotation table 8/5/3).
        val byteSlow = eval(input(0x10, colors, speedLevel = "", speed = 8), 1.0f)
        val byteFast = eval(input(0x10, colors, speedLevel = "", speed = 3), 1.0f)
        assertTrue(byteFast.rotationDeg > byteSlow.rotationDeg)

        // Breathing speed: fast reaches its peak sooner than slow.
        val slowBreath = eval(input(0x05, listOf("#FF0000", "#00FFFF"), speedLevel = "slow"), 0.8f)
        val fastBreath = eval(input(0x05, listOf("#FF0000", "#00FFFF"), speedLevel = "fast"), 0.8f)
        assertTrue(fastBreath.energy > slowBreath.energy)

        // Cutover: faster speed wipes further through the ring at the same time.
        val cutSlow = eval(input(0x04, listOf("#FF0000", "#0000FF"), speedLevel = "slow"), 1.0f)
        val cutFast = eval(input(0x04, listOf("#FF0000", "#0000FF"), speedLevel = "fast"), 1.0f)
        val newSlow = ring(cutSlow).count { it.b > it.r + 0.05f }
        val newFast = ring(cutFast).count { it.b > it.r + 0.05f }
        assertTrue("cutover fast wipes further: $newSlow vs $newFast", newFast > newSlow + 5)
    }

    // ------------------------------------------------------------------
    // Boundaries / fallbacks
    // ------------------------------------------------------------------

    @Test
    fun `disconnected snapshot-less and no-led boundaries are safe`() {
        val disconnected = eval(input(0x0B, listOf("#FF0000"), connected = false), 0.4f)
        assertEquals(TurbineLedMode.SCAN, disconnected.mode)
        assertFalse(disconnected.hasLight())
        assertValid(disconnected, "disconnected")

        val noLedOn = eval(input(0x0B, listOf("#FF0000"), capability = "none", lightOn = true), 0.4f)
        assertEquals(TurbineLedMode.NO_LED, noLedOn.mode)
        assertEquals(0f, noLedOn.energy, 0f)
        assertEquals(0f, noLedOn.glowEnergy, 0f)
        assertEquals(TurbineLedPattern.NONE, noLedOn.pattern)
        assertEquals(0f, noLedOn.ringPeak(), 0f)
        assertFalse(noLedOn.hasLight())

        val noLedOff = eval(input(0x0B, listOf("#FF0000"), capability = "none", lightOn = false), 0.4f)
        assertEquals(TurbineLedMode.NO_LED, noLedOff.mode)
        assertFalse(noLedOff.hasLight())

        // Landing page: no snapshot -> no LED input.
        assertNull(turbineLedInputOf(null))
    }

    @Test
    fun `switch-only and unknown effects fall back to a calm ice cyan ring`() {
        val switchOnly = eval(input(0, listOf("#FF0000"), capability = "switchOnly", lightOn = true), 0.4f)
        assertEquals(TurbineLedMode.LIVE, switchOnly.mode)
        assertEquals(TurbineLedPattern.RING, switchOnly.pattern)
        assertTrue(switchOnly.energy > 0.7f)
        assertTrue("ice cyan is blue dominant", switchOnly.glowColor.b > switchOnly.glowColor.r)
        assertTrue("ice cyan ring is lit", switchOnly.ringPeak() > 0.7f)
        assertNoBlackHoles(switchOnly, "switchOnly")
        assertValid(switchOnly, "switchOnly")

        val unknown = eval(input(99, listOf("#FF0000")), 0.4f)
        assertEquals(TurbineLedMode.LIVE, unknown.mode)
        assertTrue(unknown.glowColor.b > unknown.glowColor.r)
        assertValid(unknown, "unknown effect")

        val b6NoColor = eval(input(0x03, emptyList(), capability = "effectsNoColor"), 0.4f)
        assertEquals(TurbineLedMode.LIVE, b6NoColor.mode)
        assertTrue(b6NoColor.energy > 0.5f)
    }

    @Test
    fun `empty and malformed colour lists use official defaults without NaN`() {
        for (effect in TurbineLedEngine.B9X_EFFECTS) {
            val s = eval(input(effect, emptyList(), colorMode = 1), 0.25f)
            assertEquals(TurbineLedMode.LIVE, s.mode)
            assertValid(s, "empty colors effect=$effect")
            assertNoBlackHoles(s, "empty colors effect=$effect")
            assertTrue("empty colors effect=$effect emits", s.energy > 0.01f)
        }
        // Always-on default white.
        assertRgb(LedRgb.WHITE, eval(input(0x0B, emptyList()), 0.1f).colorA, "default always-on")
        // Multi-colour rotation default 3-colour palette (#FF0000/#FF6A00/#FFFF00).
        val rot = eval(input(0x10, emptyList()), 0f)
        assertRgb(LedRgb.parseHex("#FF0000")!!, rot.colorA, "rotation default 0")
        val rotLeds = ring(rot)
        assertTrue("default rotation has red", rotLeds.any { it.r > 0.8f && it.g < 0.15f && it.b < 0.15f })
        assertTrue("default rotation has orange", rotLeds.any { it.r > 0.8f && it.g in 0.3f..0.55f && it.b < 0.15f })
        assertTrue("default rotation has yellow", rotLeds.any { it.r > 0.8f && it.g > 0.8f && it.b < 0.15f })
        assertTrue("default rotation stays warm (no blue)", rotLeds.all { it.b < 0.2f })
        // Malformed hex strings are skipped -> defaults apply.
        val malformed = eval(input(0x0B, listOf("#ZZZZZZ", "red", "", "#12")), 0.1f)
        assertRgb(LedRgb.WHITE, malformed.colorA, "malformed fallback")
        assertValid(malformed, "malformed")
    }

    @Test
    fun `stale readback for a different effect falls back to defaults`() {
        // Status reports effect 11 (Always on) while the readback still belongs
        // to effect 5: colors must not leak from the previous effect.
        val stale = input(
            effect = 0x0B,
            colors = listOf("#00FF00"),
            configEffect = 0x05,
            configColors = listOf("#00FF00"),
        )
        val s = eval(stale, 0.4f)
        assertEquals(TurbineLedMode.LIVE, s.mode)
        assertEquals(0x0B, s.effect)
        assertRgb(LedRgb.WHITE, s.colorA, "stale readback uses white default")
        assertTrue("stale ring is white", minCh(s.ringColor(4)) > 0.95f)
    }

    @Test
    fun `state holder is reusable across frames and phase is NaN safe`() {
        val state = TurbineLedState()
        val inp = input(0x10, listOf("#FF0000", "#00FF00", "#0000FF"))
        TurbineLedEngine.evaluate(inp, 0.3f, state)
        val firstRing = ring(state)
        val firstRotation = state.rotationDeg
        TurbineLedEngine.evaluate(inp, Float.NaN, state)
        assertValid(state, "NaN phase")
        assertEquals(TurbineLedMode.LIVE, state.mode)
        assertTrue("NaN phase behaves like phase 0", abs(state.rotationDeg - 0f) < 1e-3f)
        TurbineLedEngine.evaluate(inp, 0.3f, state)
        for (i in 0 until N) {
            assertRgb(firstRing[i], state.ringColor(i), "reuse ring[$i]", eps = 0f)
        }
        assertEquals(firstRotation, state.rotationDeg, 0f)
    }

    @Test
    fun `status without ledType resolves the effect from the read-back (B6 B6X)`() {
        // B6/B6X 0x13 status frames carry no ledType (effect stays 0); the
        // active effect comes from the 51 00 read-back.
        val inp = input(
            effect = 0,
            colors = listOf("#FF3366"),
            configEffect = 0x0B,
            configColors = listOf("#FF3366"),
        )
        val s = eval(inp, 0.4f)
        assertEquals(TurbineLedMode.LIVE, s.mode)
        assertEquals(0x0B, s.effect)
        assertRgb(LedRgb(1f, 0.2f, 0.4f), s.colorA, "read-back always-on colour")
        assertTrue("read-back ring is the user colour", avgMaxCh(s) > 0.85f)

        // Multi-colour rotation read-back on B6X: five colours → five sectors.
        val b6x = input(
            effect = 0,
            colors = listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00", "#FF00FF"),
            configEffect = 0x10,
            configColors = listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00", "#FF00FF"),
            speedLevel = "fast",
        )
        val r = eval(b6x, 0.2f)
        assertEquals(0x10, r.effect)
        assertEquals(TurbineLedPattern.RING, r.pattern)
        // Fast rotation table for 0x10: 1.75x of 0.45 turns/s × 360° × 0.2 s = 56.7°
        assertEquals(56.7f, r.rotationDeg, 0.2f)
        assertRgb(LedRgb(1f, 0f, 0f), r.colorA, "B6X sector 0 colour")

        // No status effect and no read-back yet: calm generic ring, no crash.
        val empty = eval(input(0, emptyList(), configEffect = 0, configColors = emptyList()), 0.3f)
        assertEquals(TurbineLedMode.LIVE, empty.mode)
        assertEquals(0, empty.effect)
        assertTrue(empty.glowColor.b > empty.glowColor.r)
    }

    @Test
    fun `turbineLedInputOf maps the snapshot fields`() {
        val caps = Capabilities(ledCapability = "fullEffects", ledConfigurable = true)
        val cfg = config(0x0B, listOf("#112233"), brightness = 60, speedLevel = "fast")
        val snapshot = Snapshot(
            modelCode = "b9x",
            demoMode = true,
            connected = true,
            lightOn = true,
            ledEffect = 0x0B,
            ledConfig = cfg,
            hotAlarm = false,
            coldAlarm = true,
            freezeOn = true,
            coldOutput = 175,
            fanRpm = 5500,
            capabilities = caps,
        )
        val mapped = turbineLedInputOf(snapshot)
        assertNotNull(mapped)
        val m = mapped!!
        assertTrue(m.connected)
        assertTrue(m.lightOn)
        assertEquals(0x0B, m.ledEffect)
        assertEquals(cfg, m.ledConfig)
        assertEquals("fullEffects", m.ledCapability)
        assertTrue(m.coldAlarm)
        assertTrue(m.freezeOn)
        assertEquals(175, m.coldOutput)
        assertEquals(5500, m.fanRpm)
        assertTrue(m.demoMode)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `evaluate allocates nothing in steady state`() {
        // android.jar hides java.lang.management from the unit-test compile
        // classpath, so reach the HotSpot thread allocation counter reflectively.
        val bean: Any?
        val alloc: java.lang.reflect.Method
        try {
            bean = Class.forName("java.lang.management.ManagementFactory")
                .getMethod("getThreadMXBean").invoke(null)
            alloc = Class.forName("com.sun.management.ThreadMXBean")
                .getMethod("getThreadAllocatedBytes", java.lang.Long.TYPE)
        } catch (e: Throwable) {
            // Non-HotSpot JVM: allocation counters unavailable, skip cleanly.
            return
        }
        val state = TurbineLedState()
        val inputs = TurbineLedEngine.B9X_EFFECTS.map { effect ->
            input(
                effect,
                when (effect) {
                    0x0B, 0x13 -> listOf("#FF3366")
                    0x0C, 0x14 -> emptyList()
                    else -> listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00")
                },
                brightness = 80,
                colorMode = 1,
            )
        }
        // Warm up the JIT and the parsed colour cache.
        var round = 0
        while (round < 500) {
            var idx = 0
            while (idx < inputs.size) {
                TurbineLedEngine.evaluate(inputs[idx], round * 0.031f + idx * 0.17f, state)
                idx++
            }
            round++
        }
        val tid = Thread.currentThread().id
        var totalBytes = 0L
        val perEffect = LongArray(inputs.size)
        var e = 0
        while (e < inputs.size) {
            val before = alloc.invoke(bean, tid) as Long
            var k = 0
            while (k < 1000) {
                TurbineLedEngine.evaluate(inputs[e], 50f + k * 0.031f + e * 0.17f, state)
                k++
            }
            val after = alloc.invoke(bean, tid) as Long
            perEffect[e] = after - before
            totalBytes += after - before
            e++
        }
        val perCall = totalBytes.toDouble() / (inputs.size * 1000)
        println("alloc per effect (bytes/1000 calls): " + perEffect.joinToString(","))
        assertTrue("evaluate allocated $perCall bytes/call in steady state", perCall < 8.0)
    }
}
