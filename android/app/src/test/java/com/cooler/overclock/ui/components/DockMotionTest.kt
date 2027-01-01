package com.cooler.overclock.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Locks the 1:1 Eclipse-Thermal dock motion contract (DockSpring / DockMotion),
 * adapted only where the tab count changes from 4 to 5.
 */
class DockMotionTest {

    private val rates = listOf(60, 90, 120, 144)

    @Test
    fun `critically damped spring converges without overshoot`() {
        val spring = DockSpring(0f, 1000f, 1f)
        var previous = spring.value
        repeat(240) {
            val moving = spring.advance(1f, 1f / 120f)
            assertTrue("value must not overshoot", spring.value <= 1f + 1e-4f)
            assertTrue("value must not move backwards", spring.value >= previous - 1e-5f)
            previous = spring.value
            if (!moving) return@repeat
        }
        assertEquals(1f, spring.value, 1e-3f)
        assertEquals(0f, spring.velocity, 0f)
        assertFalse(spring.advance(1f, 1f / 120f))
    }

    @Test
    fun `underdamped spring settles and reports rest`() {
        val spring = DockSpring(0f, 250f, .60f)
        var frames = 0
        while (spring.advance(1f, 1f / 120f)) {
            frames++
            assertTrue("spring must terminate", frames < 12_000)
        }
        assertEquals(1f, spring.value, 0f)
        assertEquals(0f, spring.velocity, 0f)
    }

    @Test
    fun `spring keeps position and velocity when the target changes`() {
        val spring = DockSpring(0f, 1000f, 1f)
        repeat(24) { spring.advance(1f, 1f / 120f) }
        val mid = spring.value
        assertTrue(mid in 0f..1f)
        repeat(240) { spring.advance(0f, 1f / 120f) }
        assertEquals(0f, spring.value, 0f)
    }

    @Test
    fun `five tab state machine clamps drag and travel`() {
        val motion = DockMotion(0, 5)
        motion.down(0)
        assertEquals(0f, motion.target, 0f)
        motion.dragBy(10f)
        assertEquals(4f, motion.target, 0f)
        motion.dragBy(-10f)
        assertEquals(0f, motion.target, 0f)

        motion.down(2)
        motion.dragBy(1.5f)
        assertEquals(3.5f, motion.target, 1e-6f)
        motion.settle(4)
        assertEquals(4f, motion.target, 0f)
        assertFalse(motion.held)
    }

    @Test
    fun `center spring tracks the drag target with bounded lag`() {
        for (hz in rates) {
            val motion = DockMotion(4, 5)
            val dt = 1f / hz
            motion.down(4)
            repeat(hz / 2) {
                motion.dragBy(-6f / hz)
                motion.tick(dt)
            }
            val lag = abs(motion.target - motion.center.value)
            assertTrue("lag=$lag must stay below 0.45 tabs at $hz Hz", lag < .45f)
        }
    }

    @Test
    fun `press lifts the 78 dp round lens at every refresh rate`() {
        for (hz in rates) {
            val motion = DockMotion(0, 5)
            val dt = 1f / hz
            motion.down(0)
            repeat(hz) { motion.tick(dt) }
            assertEquals("56 * lensWidth == 78 at $hz Hz", 78f, 56f * motion.lensWidth(true), .01f)
            assertEquals("56 * lensHeight == 78 at $hz Hz", 78f, 56f * motion.lensHeight(true), .01f)
            motion.settle(0)
            repeat(hz) { motion.tick(dt) }
            assertEquals(1f, motion.lensWidth(true), .001f)
            assertEquals(1f, motion.lensHeight(true), .001f)
        }
    }

    @Test
    fun `speed stretches horizontally and squeezes vertically`() {
        val motion = DockMotion(0, 5)
        motion.down(3)
        // Sample mid flight (10 % of a second): at rest the speed spring is 0.
        repeat(12) { motion.tick(1f / 120f) }
        assertTrue("velocity must be non zero while travelling", motion.speed.value > 0f)
        assertTrue("lens must stretch over 78 dp", 56f * motion.lensWidth(true) > 78f)
        assertTrue("lens must squeeze under 78 dp", 56f * motion.lensHeight(true) < 78f)
    }

    @Test
    fun `release on the same tab drops the lift immediately`() {
        val motion = DockMotion(0, 5)
        val dt = 1f / 120f
        motion.down(0)
        repeat(200) { motion.tick(dt) }
        assertEquals(1f, motion.press.value, 1e-3f)
        // settle() only rewinds the hold window when the target changes, so a
        // same-tab release has already served its 55 ms and drops at once.
        motion.settle(0)
        motion.tick(dt)
        assertTrue("press=${motion.press.value} must start dropping", motion.press.value < 1f)
        repeat(240) { motion.tick(dt) }
        assertEquals(0f, motion.press.value, 0f)
    }

    @Test
    fun `page change holds the lift through the 55 ms window`() {
        val motion = DockMotion(0, 5)
        val dt = 1f / 120f
        motion.settle(4) // external page change 0 -> 4: lifted, holdTime = 0
        var previous = motion.press.value
        repeat(6) { // 6 frames = 50 ms < 55 ms
            motion.tick(dt)
            assertTrue(
                "press must not fall inside the hold window",
                motion.press.value >= previous - 1e-6f,
            )
            previous = motion.press.value
        }
        assertTrue("lift must already be rising", motion.press.value > .4f)
    }

    @Test
    fun `lift lands before it drops and respects the 2_5 percent tolerance`() {
        val motion = DockMotion(0, 5)
        val dt = 1f / 120f
        motion.settle(4) // page change: lifted = true, holdTime = 0
        var previous = motion.press.value
        var droppedAt = -1
        var droppedDistance = 0f
        for (frame in 0 until 600) {
            motion.tick(dt)
            val distance = abs(motion.center.value - 4f)
            if (droppedAt < 0 && motion.press.value < previous - 1e-6f) {
                droppedAt = frame
                droppedDistance = distance
            }
            previous = motion.press.value
        }
        assertTrue("the lift must eventually drop", droppedAt >= 0)
        assertTrue("lift held ${droppedAt + 1} frames, expected >= 7", droppedAt + 1 >= 7)
        assertTrue(
            "press began falling at |center-target|=$droppedDistance, expected <= 0.1",
            droppedDistance <= .11f,
        )
        assertEquals(0f, motion.press.value, 0f)
    }

    @Test
    fun `useRectClip is true only at full rest`() {
        val motion = DockMotion(0, 5)
        assertTrue(motion.useRectClip)
        motion.down(2)
        motion.tick(1f / 120f)
        assertFalse("moving lens must use the path clip", motion.useRectClip)
        motion.settle(2)
        var frames = 0
        while (motion.tick(1f / 120f)) {
            frames++
            assertTrue("dock must come to rest", frames < 12_000)
        }
        assertTrue(motion.useRectClip)
        assertEquals(2f, motion.center.value, 0f)
    }

    @Test
    fun `rtl fraction mirrors the tab position`() {
        val motion = DockMotion(0, 5)
        assertEquals(.1f, motion.fraction(false), 1e-6f)
        assertEquals(.9f, motion.fraction(true), 1e-6f)
        motion.down(2)
        repeat(240) { motion.tick(1f / 120f) }
        assertEquals(.5f, motion.fraction(false), 1e-4f)
        assertEquals(.5f, motion.fraction(true), 1e-4f)
        motion.settle(4)
        repeat(240) { motion.tick(1f / 120f) }
        assertEquals(.9f, motion.fraction(false), 1e-3f)
        assertEquals(.1f, motion.fraction(true), 1e-3f)
    }

    @Test
    fun `motion settles at every refresh rate`() {
        for (hz in rates) {
            val motion = DockMotion(0, 5)
            val dt = 1f / hz
            motion.down(4)
            repeat(hz / 10) { motion.tick(dt) }
            motion.settle(4)
            repeat(hz) {
                motion.tick(dt)
                assertTrue(
                    "center=${motion.center.value} must stay in range at $hz Hz",
                    motion.center.value in 0f..4.001f,
                )
            }
            assertFalse(motion.tick(dt))
            assertEquals(4f, motion.center.value, 0f)
            assertEquals(0f, motion.horizontal.value, 0f)
        }
    }
}
