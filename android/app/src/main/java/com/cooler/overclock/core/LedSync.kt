package com.cooler.overclock.core

/**
 * Gentle, deduplicated LED read-back sync policy.
 *
 * The Rust session already queues `51 00` automatically when the status
 * frame's run mode or LED effect changes (`session.rs::apply_status`) and the
 * connect init sequence sends `51 00` for configurable models, so the normal
 * path is covered without extra traffic. This fallback covers the remaining
 * gaps (for example the light is switched on later, or a read-back was dropped)
 * while the light is physically on and the active effect is a configurable,
 * non-select-only effect.
 */
object LedSyncPolicy {
    /** Select-only effects (`0x0C` 变频旋转, `0x14` 赛博朋克) have no 0x50 config. */
    fun isChoiceOnlyEffect(effect: Int): Boolean = effect == 0x0C || effect == 0x14

    fun needsLedConfigQuery(snapshot: Snapshot?): Boolean {
        if (snapshot == null || !snapshot.connected) return false
        val caps = snapshot.capabilities
        if (!caps.ledConfigurable) return false
        if (!snapshot.lightOn) return false
        val effect = snapshot.ledEffect
        val cfg = snapshot.ledConfig
        if (effect == 0) {
            // B6/B6X status frames carry no ledType byte: the active effect
            // only exists in the `51 00` read-back, so fetch it when missing.
            return cfg == null || cfg.effect == 0
        }
        if (isChoiceOnlyEffect(effect)) return false
        return cfg == null || cfg.effect != effect
    }
}

/**
 * Throttle for [LedSyncPolicy.needsLedConfigQuery]: a new mismatch state is
 * queried immediately, the same state is retried at most once per
 * [minIntervalMs] so a silent device can never be flooded.
 */
class LedSyncThrottle(private val minIntervalMs: Long = 3000L) {
    private var lastKey: String? = null
    private var lastSentAtMs: Long = 0L

    @Synchronized
    fun shouldSend(snapshot: Snapshot?, nowMs: Long): Boolean {
        if (!LedSyncPolicy.needsLedConfigQuery(snapshot)) return false
        val s = snapshot ?: return false
        val key = "${s.modelCode}|${s.runMode}|${s.ledEffect}|${s.lightOn}"
        if (key == lastKey && nowMs - lastSentAtMs < minIntervalMs) return false
        lastKey = key
        lastSentAtMs = nowMs
        return true
    }

    @Synchronized
    fun reset() {
        lastKey = null
        lastSentAtMs = 0L
    }
}
