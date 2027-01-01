package com.cooler.overclock.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class TimerScreenTest {

    @Test
    fun `plus snaps an unaligned minute up to the next multiple of five`() {
        assertEquals(15, stepTimerMinute(13, +1))
        assertEquals(15, stepTimerMinute(14, +1))
        assertEquals(5, stepTimerMinute(2, +1))
        assertEquals(0, stepTimerMinute(58, +1))
        assertEquals(0, stepTimerMinute(56, +1))
        assertEquals(0, stepTimerMinute(59, +1))
    }

    @Test
    fun `minus snaps an unaligned minute down to the previous multiple of five`() {
        assertEquals(10, stepTimerMinute(13, -1))
        assertEquals(10, stepTimerMinute(11, -1))
        assertEquals(0, stepTimerMinute(2, -1))
        assertEquals(55, stepTimerMinute(58, -1))
        assertEquals(55, stepTimerMinute(59, -1))
    }

    @Test
    fun `aligned minutes wrap by five minutes across zero`() {
        assertEquals(5, stepTimerMinute(0, +1))
        assertEquals(0, stepTimerMinute(55, +1))
        assertEquals(0, stepTimerMinute(58, +1))
        assertEquals(55, stepTimerMinute(0, -1))
        assertEquals(0, stepTimerMinute(5, -1))
        assertEquals(0, stepTimerMinute(0, 0))
        assertEquals(35, stepTimerMinute(30, +1))
        assertEquals(25, stepTimerMinute(30, -1))
    }
}
