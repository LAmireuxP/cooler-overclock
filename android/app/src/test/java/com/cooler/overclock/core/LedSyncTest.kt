package com.cooler.overclock.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedSyncTest {

    private fun snapshot(
        connected: Boolean = true,
        lightOn: Boolean = true,
        ledEffect: Int = 0x0B,
        ledConfig: LedConfigInfo? = null,
        ledCapability: String = "fullEffects",
        ledConfigurable: Boolean = true,
        modelCode: String = "b9x",
        runMode: Int = 0,
    ) = Snapshot(
        modelCode = modelCode,
        connected = connected,
        lightOn = lightOn,
        ledEffect = ledEffect,
        ledConfig = ledConfig,
        runMode = runMode,
        capabilities = Capabilities(
            ledCapability = ledCapability,
            ledConfigurable = ledConfigurable,
        ),
    )

    private fun cfg(effect: Int) = LedConfigInfo(
        effect = effect,
        effectName = "",
        speed = 4,
        speedLevel = "medium",
        brightness = 80,
        colorMode = 0,
        colors = listOf("#FFFFFF"),
    )

    @Test
    fun `queries when a configurable effect has no readback yet`() {
        assertTrue(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0x0B, ledConfig = null)))
    }

    @Test
    fun `queries when readback effect does not match the active effect`() {
        val s = snapshot(ledEffect = 0x0B, ledConfig = cfg(0x05))
        assertTrue(LedSyncPolicy.needsLedConfigQuery(s))
    }

    @Test
    fun `does not query when readback already matches`() {
        val s = snapshot(ledEffect = 0x0B, ledConfig = cfg(0x0B))
        assertFalse(LedSyncPolicy.needsLedConfigQuery(s))
    }

    @Test
    fun `never queries for select-only effects`() {
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0x0C, ledConfig = null)))
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0x14, ledConfig = null)))
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0x0C, ledConfig = cfg(0x14))))
    }

    @Test
    fun `does not query when light is off`() {
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(lightOn = false, ledEffect = 0x0B)))
    }

    @Test
    fun `queries read-back when status carries no effect (B6 B6X)`() {
        // B6/B6X status frames have no ledType: the effect only lives in 0x51.
        assertTrue(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0, ledConfig = null)))
        assertTrue(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0, ledConfig = cfg(0))))
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(ledEffect = 0, ledConfig = cfg(0x0B))))
        assertFalse(
            LedSyncPolicy.needsLedConfigQuery(
                snapshot(ledEffect = 0, ledConfig = null, modelCode = "b5", ledCapability = "switchOnly", ledConfigurable = false)
            )
        )
    }

    @Test
    fun `does not query for non-configurable models or when disconnected`() {
        assertFalse(
            LedSyncPolicy.needsLedConfigQuery(
                snapshot(
                    ledEffect = 0x0B,
                    ledCapability = "switchOnly",
                    ledConfigurable = false,
                )
            )
        )
        assertFalse(
            LedSyncPolicy.needsLedConfigQuery(
                snapshot(
                    ledEffect = 0x0B,
                    ledCapability = "none",
                    ledConfigurable = false,
                )
            )
        )
        assertFalse(LedSyncPolicy.needsLedConfigQuery(snapshot(connected = false)))
        assertFalse(LedSyncPolicy.needsLedConfigQuery(null))
    }

    @Test
    fun `throttle sends once per interval for the same mismatch and resets on change`() {
        val throttle = LedSyncThrottle(minIntervalMs = 3000L)
        val mismatch = snapshot(ledEffect = 0x0B, ledConfig = null)
        assertTrue(throttle.shouldSend(mismatch, 10_000L))
        assertFalse(throttle.shouldSend(mismatch, 11_000L))
        assertFalse(throttle.shouldSend(mismatch, 12_999L))
        assertTrue("retry after interval", throttle.shouldSend(mismatch, 13_000L))
        assertFalse(throttle.shouldSend(mismatch, 13_500L))

        // A new mismatch key (effect changed) is sent immediately.
        val next = snapshot(ledEffect = 0x05, ledConfig = null)
        assertTrue(throttle.shouldSend(next, 13_600L))
        assertFalse(throttle.shouldSend(next, 14_000L))

        // A matched snapshot never sends and does not consume the throttle.
        val matched = snapshot(ledEffect = 0x0B, ledConfig = cfg(0x0B))
        assertFalse(throttle.shouldSend(matched, 14_100L))
        assertFalse(throttle.shouldSend(null, 14_200L))

        throttle.reset()
        assertTrue("after reset", throttle.shouldSend(mismatch, 14_300L))
    }
}
