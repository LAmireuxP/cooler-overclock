package com.cooler.overclock.ui.screens

import com.cooler.overclock.core.LedEffectCap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedEditorVisibilityTest {

    private fun eff(
        id: Int,
        name: String,
        minColors: Int = 1,
        maxColors: Int = 1,
        supportsColorMode: Boolean = false,
        editableColors: Boolean = true,
    ) = LedEffectCap(id, name, minColors, maxColors, false, supportsColorMode, editableColors)

    private val rhythm = eff(19, "律动", 1, 1, supportsColorMode = true, editableColors = true)
    private val steady = eff(11, "常亮", 1, 1, supportsColorMode = false, editableColors = true)
    private val flow = eff(3, "流光", 1, 1, supportsColorMode = false, editableColors = false)

    @Test
    fun rhythmSingleColor_editorVisible_notColorful() {
        assertFalse(isRhythmColorfulMode(rhythm, 1))
        assertTrue(isColorEditorVisible(rhythm, 1))
    }

    @Test
    fun rhythmColorful_editorHidden_isColorful() {
        assertTrue(isRhythmColorfulMode(rhythm, 2))
        assertFalse(isColorEditorVisible(rhythm, 2))
    }

    @Test
    fun steadyEffect_editorVisible_regardlessOfColorMode() {
        assertFalse(isRhythmColorfulMode(steady, 1))
        assertFalse(isRhythmColorfulMode(steady, 2))
        assertTrue(isColorEditorVisible(steady, 1))
        assertTrue(isColorEditorVisible(steady, 2))
    }

    @Test
    fun flowEffect_editorHidden() {
        assertFalse(isRhythmColorfulMode(flow, 1))
        assertFalse(isRhythmColorfulMode(flow, 2))
        assertFalse(isColorEditorVisible(flow, 1))
        assertFalse(isColorEditorVisible(flow, 2))
    }
}
