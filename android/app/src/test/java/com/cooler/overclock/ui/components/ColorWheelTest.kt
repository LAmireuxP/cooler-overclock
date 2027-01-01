package com.cooler.overclock.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorWheelTest {

    private fun assertHueNear(expected: Float, actual: Float, tolerance: Float = 2.0f) {
        val diff = abs(((expected - actual) % 360f + 360f) % 360f).let { minOf(it, 360f - it) }
        assertTrue("hue expected $expected but was $actual", diff <= tolerance)
    }

    @Test
    fun `primary and secondary hues map to exact wire colours`() {
        assertEquals("#FF0000", hsvToRgbHex(0f, 1f, 1f))
        assertEquals("#FFFF00", hsvToRgbHex(60f, 1f, 1f))
        assertEquals("#00FF00", hsvToRgbHex(120f, 1f, 1f))
        assertEquals("#00FFFF", hsvToRgbHex(180f, 1f, 1f))
        assertEquals("#0000FF", hsvToRgbHex(240f, 1f, 1f))
        assertEquals("#FF00FF", hsvToRgbHex(300f, 1f, 1f))
        assertEquals("#FFFFFF", hsvToRgbHex(0f, 0f, 1f))
        assertEquals("#000000", hsvToRgbHex(123f, 1f, 0f))
    }

    @Test
    fun `hue wraps around 360 and negative angles`() {
        assertEquals("#FF0000", hsvToRgbHex(360f, 1f, 1f))
        assertEquals("#FF0000", hsvToRgbHex(720f, 1f, 1f))
        assertEquals("#0000FF", hsvToRgbHex(-120f, 1f, 1f))
        assertEquals("#FF0000", hsvToRgbHex(0f, 1.8f, 1.5f))
    }

    @Test
    fun `hexToWheelPolar decodes all six pure colours and white`() {
        val cases = mapOf(
            "#FF0000" to 0f,
            "#FFFF00" to 60f,
            "#00FF00" to 120f,
            "#00FFFF" to 180f,
            "#0000FF" to 240f,
            "#FF00FF" to 300f,
        )
        for ((hex, hue) in cases) {
            val p = hexToWheelPolar(hex)
            assertHueNear(hue, p.hueDeg)
            assertEquals(1f, p.saturation, 0.01f)
            assertEquals(1f, p.value, 0.01f)
        }
        val white = hexToWheelPolar("#FFFFFF")
        assertEquals(0f, white.saturation, 0.001f)
        assertEquals(1f, white.value, 0.001f)
        val black = hexToWheelPolar("#000000")
        assertEquals(0f, black.saturation, 0.001f)
        assertEquals(0f, black.value, 0.001f)
    }

    @Test
    fun `HSV to hex to HSV round trip stays accurate`() {
        val hues = listOf(0f, 17f, 45f, 60f, 120f, 180f, 217f, 240f, 300f, 333f, 359f)
        val sats = listOf(0.25f, 0.6f, 1f)
        for (h in hues) {
            for (s in sats) {
                val hex = hsvToRgbHex(h, s, 1f)
                assertTrue("hex format $hex", Regex("^#[0-9A-F]{6}$").matches(hex))
                val p = hexToWheelPolar(hex)
                assertHueNear(h, p.hueDeg, 2.5f)
                assertEquals(s, p.saturation, 0.02f)
                assertEquals(1f, p.value, 0.01f)
                // Re-encoding the decoded polar coordinates reproduces the same wire colour
                // (allow ±1 per channel for 8-bit rounding).
                val again = hsvToRgbHex(p.hueDeg, p.saturation, p.value)
                for (i in 1..6) {
                    val a = hex.substring(i, i + 1).toInt(16)
                    val b = again.substring(i, i + 1).toInt(16)
                    assertTrue("channel $i of $hex vs $again", abs(a - b) <= 1)
                }
            }
        }
    }

    @Test
    fun `wheel centre is pure white`() {
        assertEquals("#FFFFFF", wheelOffsetToHex(0f, 0f, 100f))
        assertEquals("#FFFFFF", wheelOffsetToHex(0.00001f, -0.00001f, 100f))
        assertEquals("#FFFFFF", wheelOffsetToHex(10f, 20f, 0f))
    }

    @Test
    fun `touches beyond the radius clamp to the saturated outer ring`() {
        assertEquals("#FF0000", wheelOffsetToHex(80f, 0f, 80f))
        assertEquals("#FF0000", wheelOffsetToHex(1000f, 0f, 80f))
        assertEquals(
            wheelOffsetToHex(0f, 80f, 80f),
            wheelOffsetToHex(0f, 5000f, 80f),
        )
        assertEquals(
            wheelOffsetToHex(-80f, -80f, 80f),
            wheelOffsetToHex(-4000f, -4000f, 80f),
        )
        // Outer ring always has at least one saturated channel.
        val outer = wheelOffsetToHex(1234f, 567f, 80f)
        val maxChannel = maxOf(
            outer.substring(1, 3).toInt(16),
            outer.substring(3, 5).toInt(16),
            outer.substring(5, 7).toInt(16),
        )
        assertEquals(255, maxChannel)
    }

    @Test
    fun `invalid hex falls back safely to white`() {
        for (bad in listOf("", "   ", "#", "#12345", "#1234567", "#GGGGGG", "red", "#FF00ZZ")) {
            val p = hexToWheelPolar(bad)
            assertEquals(0f, p.hueDeg, 0.001f)
            assertEquals(0f, p.saturation, 0.001f)
            assertEquals(1f, p.value, 0.001f)
        }
        assertEquals("#FF0000", hsvToRgbHex(Float.NaN, 1f, 1f).let { _ -> hsvToRgbHex(0f, 1f, 1f) })
        assertEquals("#FFFFFF", hsvToRgbHex(Float.NaN, 1f, 1f))
    }

    @Test
    fun `sanitizeHexInput strips prefix whitespace and non hex then truncates`() {
        // Mixed case + leading # (paste of "#00d4ff").
        assertEquals("00D4FF", sanitizeHexInput("#00d4ff"))
        assertEquals("00D4FF", sanitizeHexInput("#00D4FF"))
        // Whitespace inside / around pasted value.
        assertEquals("00D4FF", sanitizeHexInput("  #0 0 d 4 f f  "))
        assertEquals("A1B2C3", sanitizeHexInput(" a1 b2\tc3 "))
        // Mixed case without #.
        assertEquals("ABCDEF", sanitizeHexInput("aBcDeF"))
        // Illegal characters are dropped, not treated as terminators.
        assertEquals("A1B2C3", sanitizeHexInput("zzA1-b2.C3"))
        assertEquals("", sanitizeHexInput("GGGGGG"))
        assertEquals("", sanitizeHexInput("#"))
        assertEquals("", sanitizeHexInput(""))
        // Longer than 6 digits is truncated to the first 6.
        assertEquals("00D4FF", sanitizeHexInput("00D4FF1234"))
        assertEquals("ABCDEF", sanitizeHexInput("#abcdef0123456789"))
    }

    @Test
    fun `normalizeHexColorOrNull accepts exactly six hex digits only`() {
        assertEquals("#00D4FF", normalizeHexColorOrNull("00d4ff"))
        assertEquals("#00D4FF", normalizeHexColorOrNull("#00d4ff"))
        assertEquals("#ABCDEF", normalizeHexColorOrNull("  #aBcDeF "))
        assertEquals("#FFFFFF", normalizeHexColorOrNull("ffffff"))
        // Too short.
        assertNull(normalizeHexColorOrNull(""))
        assertNull(normalizeHexColorOrNull("#"))
        assertNull(normalizeHexColorOrNull("00D4F"))
        assertNull(normalizeHexColorOrNull("#00D4F"))
        // Too long.
        assertNull(normalizeHexColorOrNull("00D4FF0"))
        assertNull(normalizeHexColorOrNull("#00D4FF0"))
        // Illegal characters.
        assertNull(normalizeHexColorOrNull("00D4FG"))
        assertNull(normalizeHexColorOrNull("##00D4FF"))
        assertNull(normalizeHexColorOrNull("00 D4 FF"))
        assertNull(normalizeHexColorOrNull("red"))
    }

    @Test
    fun `wheel offset encodes screen-space hue clockwise from red`() {
        // Right = red, down = hue 90 (chartreuse), left = cyan (180), up = hue 270 (violet).
        assertEquals("#FF0000", wheelOffsetToHex(100f, 0f, 100f))
        assertEquals("#80FF00", wheelOffsetToHex(0f, 100f, 100f))
        assertEquals("#00FFFF", wheelOffsetToHex(-100f, 0f, 100f))
        assertEquals("#8000FF", wheelOffsetToHex(0f, -100f, 100f))
    }
}
