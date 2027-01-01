package com.cooler.overclock.core

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {

    private fun caps(runModes: List<Int> = listOf(0, 1, 3)) = Capabilities(
        modelCode = "b9x",
        modeTabs = listOf("智能", "固定", "专家"),
        modeTabRunModes = runModes,
    )

    @Test
    fun `modeLabel resolves the active tab name from runMode`() {
        val base = Snapshot(hasStatus = true, capabilities = caps(), runMode = 0)
        assertEquals("智能", base.modeLabel())
        assertEquals("固定", base.copy(runMode = 1).modeLabel())
        assertEquals("专家", base.copy(runMode = 3).modeLabel())
    }

    @Test
    fun `modeLabel falls back to dash without a status frame or matching tab`() {
        val base = Snapshot(hasStatus = true, capabilities = caps(), runMode = 0)
        assertEquals("—", base.copy(hasStatus = false).modeLabel())
        assertEquals("—", Snapshot(hasStatus = true, runMode = 0).modeLabel())
        // Unknown runMode falls back through tabIndexForRunMode -> fixed tab (1).
        val fallback = base.copy(runMode = 99, capabilities = caps(runModes = listOf(0, 1, 3)))
        assertEquals("固定", fallback.modeLabel())
    }

    @Test
    fun `raw tick dedupe only accepts a different raw frame`() {
        val a = """{"outboundHex":[],"snapshot":{"coldTempC":-8.4}}"""
        val b = """{"outboundHex":[],"snapshot":{"coldTempC":-8.5}}"""
        val c = """{"outboundHex":["A5A00000"],"snapshot":{"coldTempC":-8.5}}"""
        var last: String? = null
        var parses = 0
        fun feed(raw: String) {
            if (isNewTickJson(raw, last)) {
                last = raw
                parses++
            }
        }
        feed(a)
        feed(a)
        feed(a)
        assertEquals(1, parses)
        feed(b)
        feed(b)
        assertEquals(2, parses)
        feed(c)
        feed(c)
        feed(c)
        assertEquals(3, parses)
        // First frame after a reset is always treated as new.
        assertTrue(isNewTickJson(a, null))
        assertTrue(!isNewTickJson(a, a))
    }

    @Test
    fun `outbound ticks are never cached so identical outbound frames still parse`() {
        val outbound = """{"outboundHex":["A5A00000"],"snapshot":{"coldTempC":-8.5}}"""
        val steady = """{"outboundHex":[],"snapshot":{"coldTempC":-8.4}}"""
        var last: String? = null
        var parses = 0
        fun feed(raw: String, hasOutbound: Boolean) {
            if (isNewTickJson(raw, last)) {
                parses++
                last = nextCachedRawTickJson(raw, hasOutbound)
            }
        }
        // Consecutive identical outbound frames must each be parsed and written.
        feed(outbound, true)
        feed(outbound, true)
        feed(outbound, true)
        assertEquals(3, parses)
        assertNull(last)
        // Steady frames (no outbound write) still dedupe at 100%.
        feed(steady, false)
        feed(steady, false)
        feed(steady, false)
        assertEquals(4, parses)
        assertEquals(steady, last)
    }

    @Test
    fun `app version comes from BuildConfig and latest display has one v prefix`() {
        assertEquals("1.0.0", APP_VERSION)
        assertEquals("v1.2.3", UpdateCheckResult("1.0.2", latestVersion = "1.2.3").latestDisplay)
        assertEquals("v1.2.3", UpdateCheckResult("1.0.2", latestVersion = "v1.2.3").latestDisplay)
    }

    // ------------------------------------------------------------------
    // isSmartPresetSelected
    // ------------------------------------------------------------------

    private val b5Presets = listOf(
        SmartPreset(0, "静音", "Silent", 18, 77, 115, 77, 134),
        SmartPreset(1, "标准", "Standard", 16, 95, 115, 95, 153),
        SmartPreset(2, "极寒", "Max", 16, 115, 115, 134, 173),
    )

    private fun b5Snapshot(
        targetTemp: Int,
        coldLevelOverclock: Int,
        windLevelOverclock: Int,
        runMode: Int = 0,
    ) = Snapshot(
        modelCode = "b5x",
        runMode = runMode,
        targetTemp = targetTemp,
        coldLevel = 115,
        coldLevelOverclock = coldLevelOverclock,
        windLevelOverclock = windLevelOverclock,
        capabilities = Capabilities(modelCode = "b5x", smartPresets = b5Presets),
    )

    @Test
    fun `B5 smart presets highlight exactly one row including shared target temp`() {
        // 静音: unique target temperature.
        val silent = b5Snapshot(targetTemp = 18, coldLevelOverclock = 134, windLevelOverclock = 77)
        assertEquals(
            listOf("静音"),
            b5Presets.filter { isSmartPresetSelected(silent, it) }.map { it.name },
        )
        // 标准 / 极寒 both report targetTemp 16; overclock-slot levels separate them.
        val standard = b5Snapshot(targetTemp = 16, coldLevelOverclock = 153, windLevelOverclock = 95)
        assertEquals(
            listOf("标准"),
            b5Presets.filter { isSmartPresetSelected(standard, it) }.map { it.name },
        )
        val max = b5Snapshot(targetTemp = 16, coldLevelOverclock = 173, windLevelOverclock = 134)
        assertEquals(
            listOf("极寒"),
            b5Presets.filter { isSmartPresetSelected(max, it) }.map { it.name },
        )
        // Outside smart run mode nothing is highlighted.
        val fixed = b5Snapshot(targetTemp = 16, coldLevelOverclock = 173, windLevelOverclock = 134, runMode = 1)
        assertTrue(b5Presets.none { isSmartPresetSelected(fixed, it) })
    }

    @Test
    fun `B5 smart preset falls back to coldLevel when overclock slot is empty`() {
        val b5Cold = b5Presets.map { it.copy(cold = if (it.name == "极寒") 173 else 115) }
        val snapshot = Snapshot(
            modelCode = "b5x",
            runMode = 0,
            targetTemp = 16,
            coldLevel = 173,
            coldLevelOverclock = 0,
            capabilities = Capabilities(modelCode = "b5x", smartPresets = b5Cold),
        )
        assertFalse(isSmartPresetSelected(snapshot, b5Cold[1]))
        assertTrue(isSmartPresetSelected(snapshot, b5Cold[2]))
    }

    @Test
    fun `B9X smart presets use distinct target temperatures`() {
        val b9xPresets = listOf(
            SmartPreset(0, "静音", "Silent", 6, 4000, 145, 4000, 145),
            SmartPreset(1, "极寒", "Max", 0, 5500, 175, 5500, 175),
        )
        val caps = Capabilities(modelCode = "b9x", smartPresets = b9xPresets)
        val silent = Snapshot(modelCode = "b9x", runMode = 0, targetTemp = 6, capabilities = caps)
        assertTrue(isSmartPresetSelected(silent, b9xPresets[0]))
        assertFalse(isSmartPresetSelected(silent, b9xPresets[1]))
        val max = Snapshot(modelCode = "b9x", runMode = 0, targetTemp = 0, capabilities = caps)
        assertFalse(isSmartPresetSelected(max, b9xPresets[0]))
        assertTrue(isSmartPresetSelected(max, b9xPresets[1]))
        val curve = max.copy(runMode = 4)
        assertTrue(b9xPresets.none { isSmartPresetSelected(curve, it) })
    }

    // ------------------------------------------------------------------
    // #43 snapshot fields
    // ------------------------------------------------------------------

    @Test
    fun `parseSnapshot reads overclock levels and uuidBytes`() {
        val json = JSONObject(
            """
            {
              "modelCode": "b5x",
              "coldLevel": 115,
              "coldLevelOverclock": 153,
              "windLevelOverclock": 95,
              "uuid": "102030405060708090",
              "uuidBytes": [1,2,3,4,10,20,30,40,50,250]
            }
            """.trimIndent()
        )
        val s = parseSnapshot(json)
        assertEquals(115, s.coldLevel)
        assertEquals(153, s.coldLevelOverclock)
        assertEquals(95, s.windLevelOverclock)
        assertEquals(listOf(1, 2, 3, 4, 10, 20, 30, 40, 50, 250), s.uuidBytes)
    }

    @Test
    fun `parseSnapshot defaults new fields when absent`() {
        val s = parseSnapshot(JSONObject("{}"))
        assertEquals(0, s.coldLevelOverclock)
        assertEquals(0, s.windLevelOverclock)
        assertTrue(s.uuidBytes.isEmpty())
    }

    // ------------------------------------------------------------------
    // hexToBytes
    // ------------------------------------------------------------------

    @Test
    fun `hexToBytes decodes valid frames and tolerates malformed input`() {
        assertArrayEquals(byteArrayOf(0xA5.toByte(), 0xA0.toByte()), hexToBytes(" A5A0 "))
        assertArrayEquals(ByteArray(0), hexToBytes(""))
        assertArrayEquals(ByteArray(0), hexToBytes("ABC"))
        assertArrayEquals(ByteArray(0), hexToBytes("ZZZZ"))
        assertArrayEquals(ByteArray(0), hexToBytes("A5G0"))
    }
}
