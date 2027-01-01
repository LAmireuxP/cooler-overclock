package com.cooler.overclock.ui.screens

import com.cooler.overclock.core.LedEffectCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LedEffectOrderTest {

    private fun eff(id: Int, name: String, colors: Int = 1, speed: Boolean = false, colorMode: Boolean = false, editable: Boolean = true) =
        LedEffectCap(id, name, colors, colors, speed, colorMode, editable)

    private val turbo = eff(12, "变频旋转", 0, editable = false)
    private val cyber = eff(20, "赛博朋克", 0, editable = false)
    private val flow = eff(3, "流光", 1, editable = false)
    private val gradient = eff(6, "渐变", 8, true, editable = true)
    private val breath = eff(5, "呼吸", 8, true, editable = true)
    private val switchFx = eff(4, "切换", 8, true, editable = true)
    private val steady = eff(11, "常亮", 1, editable = true)
    private val multiRotate = eff(16, "多色旋转", 8, true, editable = true)
    private val jump = eff(17, "跳动", 2, editable = true)
    private val rhythm = eff(19, "律动", 1, colorMode = true, editable = true)
    private val collision = eff(21, "碰撞", 8, true, editable = true)

    // Original relative order of the 6 non-pinned effects.
    private val others = listOf(gradient, breath, switchFx, jump, rhythm, collision)

    @Test
    fun b9xSmartAndExpert_all11_topFivePinned_restUnchanged() {
        // Original B9X smart/expert ordering (0x0C first, 0x14 sits near the end).
        val original = listOf(
            turbo, flow, gradient, breath, switchFx, steady, multiRotate, jump, rhythm, cyber, collision,
        )
        val ordered = orderLedEffectsForDisplay(original)
        assertEquals(11, ordered.size)
        assertEquals(listOf(0x0C, 0x14, 0x10, 0x03, 0x0B), ordered.take(5).map { it.id })
        assertEquals(
            listOf("变频旋转", "赛博朋克", "多色旋转", "流光", "常亮"),
            ordered.take(5).map { it.name },
        )
        assertEquals(others.map { it.id }, ordered.drop(5).map { it.id })
        assertEquals(listOf(6, 5, 4, 17, 19, 21), ordered.drop(5).map { it.id })
        assertEquals(
            listOf("变频旋转", "赛博朋克", "多色旋转", "流光", "常亮", "渐变", "呼吸", "切换", "跳动", "律动", "碰撞"),
            ordered.map { it.name },
        )
    }

    @Test
    fun b9xFixedAndFree_all10_noTurbo_topFourPinned_restUnchanged() {
        // Fixed/free modes omit 0x0C; the remaining pinned effects move to the front.
        val original = listOf(
            flow, gradient, breath, switchFx, steady, multiRotate, jump, rhythm, cyber, collision,
        )
        val ordered = orderLedEffectsForDisplay(original)
        assertEquals(10, ordered.size)
        assertEquals(listOf(0x14, 0x10, 0x03, 0x0B), ordered.take(4).map { it.id })
        assertEquals(listOf("赛博朋克", "多色旋转", "流光", "常亮"), ordered.take(4).map { it.name })
        assertEquals(others.map { it.id }, ordered.drop(4).map { it.id })
        assertEquals(listOf(6, 5, 4, 17, 19, 21), ordered.drop(4).map { it.id })
        assertTrue(ordered.none { it.id == 0x0C })
    }

    @Test
    fun b6B7B8x_noCyberpunk_turboAndOthersPinned_restUnchanged() {
        val original = listOf(
            turbo, flow, gradient, breath, switchFx, steady, multiRotate, jump, rhythm, collision,
        )
        val ordered = orderLedEffectsForDisplay(original)
        assertEquals(10, ordered.size)
        assertEquals(listOf(0x0C, 0x10, 0x03, 0x0B), ordered.take(4).map { it.id })
        assertEquals(listOf("变频旋转", "多色旋转", "流光", "常亮"), ordered.take(4).map { it.name })
        assertEquals(others.map { it.id }, ordered.drop(4).map { it.id })
        assertTrue(ordered.none { it.id == 0x14 })
    }

    @Test
    fun subsetWithOnlySomePinned_pinsPresentOnesAndKeepsRestOrder() {
        // 赛博朋克 / 流光 / 常亮 pinned; 渐变 / 呼吸 keep original order.
        val original = listOf(flow, cyber, gradient, steady, breath)
        val ordered = orderLedEffectsForDisplay(original)
        assertEquals(listOf(0x14, 0x03, 0x0B, 0x06, 0x05), ordered.map { it.id })
        assertEquals(listOf("赛博朋克", "流光", "常亮", "渐变", "呼吸"), ordered.map { it.name })
    }

    @Test
    fun subsetWithoutAnyPinned_returnsOriginalOrderUnchanged() {
        val original = listOf(gradient, breath, switchFx, jump)
        val ordered = orderLedEffectsForDisplay(original)
        assertEquals(original.map { it.id }, ordered.map { it.id })
    }

    @Test
    fun emptyList_isSafe() {
        val ordered = orderLedEffectsForDisplay(emptyList())
        assertTrue(ordered.isEmpty())
    }

    @Test
    fun singleEffect_isReturnedAsIs() {
        val ordered = orderLedEffectsForDisplay(listOf(steady))
        assertEquals(listOf(0x0B), ordered.map { it.id })
    }
}
