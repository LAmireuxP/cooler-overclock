//! Single-writer serial command queue and aggregated B9X session state.
//!
//! The session is transport-agnostic and time-injected: the caller passes
//! `now_ms` into every method, so it is fully deterministic and easy to test
//! without threads or an async runtime.

use std::collections::VecDeque;

use crate::codec::*;
use crate::constants::*;
use crate::models::{
    encode_init_sequence_for, encode_model_action, parse_status_for, CoolerCapabilities,
    CoolerModel, ModelAction,
};
use crate::types::*;

// ---------------------------------------------------------------------------
// Serial command queue
// ---------------------------------------------------------------------------

#[derive(Debug, Clone)]
struct PendingGroup {
    frames: Vec<Frame>,
    retries_left: u8,
}

#[derive(Debug, Clone, Copy)]
struct InFlight {
    sent_at: u64,
}

#[derive(Debug, Clone)]
struct ActiveGroup {
    frames: Vec<Frame>,
    next_index: usize,
    in_flight: Option<InFlight>,
    retries_left: u8,
}

/// Serial single-writer command queue.
///
/// * At most one frame is in flight at a time.
/// * Any two writes are separated by at least [`MIN_WRITE_INTERVAL_MS`] (35 ms).
/// * If a frame gets no write-complete callback within
///   [`COMMAND_TIMEOUT_MS`] (100 ms), the queue advances to the next frame.
/// * Frames enqueued together as a *group* are sent atomically: no other
///   group's frames can be interleaved between them (used for the two-frame
///   LED configuration and its trailing `51` read-back).
/// * If a frame of a multi-frame group fails, the whole group is resent once
///   from the first frame to avoid leaving the device half-updated.
#[derive(Debug, Clone)]
pub struct CommandQueue {
    pending: VecDeque<PendingGroup>,
    active: Option<ActiveGroup>,
    last_sent_at: Option<u64>,
    min_interval_ms: u64,
    timeout_ms: u64,
}

impl Default for CommandQueue {
    fn default() -> Self {
        CommandQueue::new()
    }
}

impl CommandQueue {
    /// Queue with the documented timings (35 ms spacing, 100 ms timeout).
    pub fn new() -> CommandQueue {
        CommandQueue {
            pending: VecDeque::new(),
            active: None,
            last_sent_at: None,
            min_interval_ms: MIN_WRITE_INTERVAL_MS,
            timeout_ms: COMMAND_TIMEOUT_MS,
        }
    }

    /// Queue with custom timings (useful for tests; production uses the defaults).
    pub fn with_timings(min_interval_ms: u64, timeout_ms: u64) -> CommandQueue {
        CommandQueue {
            pending: VecDeque::new(),
            active: None,
            last_sent_at: None,
            min_interval_ms,
            timeout_ms,
        }
    }

    /// Minimum spacing between consecutive writes in milliseconds.
    pub fn min_interval_ms(&self) -> u64 {
        self.min_interval_ms
    }

    /// Per-command timeout in milliseconds.
    pub fn timeout_ms(&self) -> u64 {
        self.timeout_ms
    }

    /// Enqueue a group of frames that must be sent consecutively without
    /// interleaving. Empty groups are ignored.
    pub fn enqueue(&mut self, frames: Vec<Frame>) {
        if !frames.is_empty() {
            self.pending.push_back(PendingGroup {
                frames,
                retries_left: 1,
            });
        }
    }

    /// Enqueue a single frame.
    pub fn enqueue_frame(&mut self, frame: Frame) {
        self.enqueue(vec![frame]);
    }

    /// Drop everything queued and in flight and restart interval accounting.
    pub fn clear(&mut self) {
        self.pending.clear();
        self.active = None;
        self.last_sent_at = None;
    }

    /// Whether nothing is queued or in flight.
    pub fn is_idle(&self) -> bool {
        self.pending.is_empty() && self.active.is_none()
    }

    /// Number of frames not yet completed (queued + remaining in the active group).
    pub fn pending_len(&self) -> usize {
        let active_remaining = match &self.active {
            Some(active) => {
                let unsent = active.frames.len().saturating_sub(active.next_index);
                unsent + usize::from(active.in_flight.is_some())
            }
            None => 0,
        };
        active_remaining + self.pending.iter().map(|g| g.frames.len()).sum::<usize>()
    }

    /// Whether a frame with exactly these bytes is still queued (or in flight).
    pub fn contains_pending(&self, bytes: &[u8]) -> bool {
        if let Some(active) = &self.active {
            let start = if active.in_flight.is_some() {
                active.next_index.saturating_sub(1)
            } else {
                active.next_index
            };
            if active.frames[start..]
                .iter()
                .any(|frame| frame.as_slice() == bytes)
            {
                return true;
            }
        }
        self.pending
            .iter()
            .any(|group| group.frames.iter().any(|frame| frame.as_slice() == bytes))
    }

    /// Time of the last frame handed to `next_due`.
    pub fn last_sent_at(&self) -> Option<u64> {
        self.last_sent_at
    }

    /// Poll the queue at `now_ms`. Returns the next frame to write, if any.
    ///
    /// Call [`CommandQueue::on_write_complete`] when the BLE write callback fires,
    /// or simply keep polling: after 100 ms without a callback the in-flight
    /// frame is considered timed out and the next one is released.
    pub fn next_due(&mut self, now_ms: u64) -> Option<Frame> {
        // Advance past an in-flight frame that timed out.
        if let Some(active) = self.active.as_mut() {
            if let Some(in_flight) = active.in_flight {
                if now_ms >= in_flight.sent_at.saturating_add(self.timeout_ms) {
                    active.in_flight = None;
                    if active.next_index >= active.frames.len() {
                        self.active = None;
                    }
                }
            }
        }

        // Start the next group if idle.
        if self.active.is_none() {
            let group = self.pending.pop_front()?;
            self.active = Some(ActiveGroup {
                frames: group.frames,
                next_index: 0,
                in_flight: None,
                retries_left: group.retries_left,
            });
        }

        // Global spacing between writes.
        if let Some(last) = self.last_sent_at {
            if now_ms < last.saturating_add(self.min_interval_ms) {
                return None;
            }
        }

        let active = self.active.as_mut()?;
        if active.in_flight.is_some() {
            return None;
        }
        if active.next_index >= active.frames.len() {
            self.active = None;
            return None;
        }
        let frame = active.frames[active.next_index].clone();
        active.in_flight = Some(InFlight { sent_at: now_ms });
        active.next_index += 1;
        self.last_sent_at = Some(now_ms);
        Some(frame)
    }

    /// Notify the queue that the in-flight write completed successfully.
    pub fn on_write_complete(&mut self, _now_ms: u64) {
        let Some(active) = self.active.as_mut() else {
            return;
        };
        if active.in_flight.take().is_none() {
            return;
        }
        if active.next_index >= active.frames.len() {
            self.active = None;
        }
    }

    /// Notify the queue that the in-flight write failed.
    ///
    /// Multi-frame groups are retried once from their first frame; single
    /// frames (and already-retried groups) are dropped.
    pub fn on_write_failed(&mut self, _now_ms: u64) {
        let Some(active) = self.active.as_mut() else {
            return;
        };
        if active.in_flight.take().is_none() {
            return;
        }
        if active.frames.len() > 1 && active.retries_left > 0 {
            active.retries_left -= 1;
            active.next_index = 0;
        } else {
            self.active = None;
        }
    }
}

// ---------------------------------------------------------------------------
// Aggregated device state
// ---------------------------------------------------------------------------

/// Aggregated state of a B9X device as decoded from notifications.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct B9xState {
    /// Whether the session believes the GATT link is up.
    pub connected: bool,
    /// Latest status frame (1 Hz).
    pub status: Option<Status>,
    /// Latest LED configuration (from `0x51`).
    pub led: Option<LedConfig>,
    /// Latest custom curve (from `0x22 04`).
    pub curve: Option<CustomCurve>,
    /// Latest timed shutdown setting (from `0x61`).
    pub timed_shutdown: Option<TimedShutdown>,
    /// Firmware / UUID / MAC / variant.
    pub identity: DeviceIdentity,
    /// Temperature history transfer.
    pub temp_history: TempHistory,
    /// Experimental / expert mode reply (`0x52`), if the device answers.
    pub experimental: Option<ExperimentalState>,
    /// Timestamp of the last notification handled.
    pub last_notification_ms: Option<u64>,
}

impl B9xState {
    /// Current run mode, if a status frame has arrived.
    pub fn run_mode(&self) -> Option<RunMode> {
        self.status.map(|s| s.run_mode)
    }

    /// Current power tier, if a status frame has arrived.
    pub fn power_tier(&self) -> Option<PowerTier> {
        self.status.map(|s| s.power_tier)
    }

    /// Whether Anti-freeze / OC Experience is reported active.
    pub fn freeze_on(&self) -> bool {
        self.status.is_some_and(|s| s.freeze_on)
    }

    /// Whether the 30 W overclock precondition is met.
    pub fn can_enable_overclock(&self) -> bool {
        self.power_tier().is_some_and(|t| t.supports_overclock())
    }
}

// ---------------------------------------------------------------------------
// Session
// ---------------------------------------------------------------------------

/// A B9X session: serializes outgoing commands and aggregates incoming state.
#[derive(Debug, Clone)]
pub struct B9xSession {
    /// Aggregated state updated from notifications.
    pub state: B9xState,
    queue: CommandQueue,
    led_reassembler: LedReassembler,
    last_run_mode: Option<RunMode>,
    last_led_effect: Option<u8>,
    model: CoolerModel,
}

impl Default for B9xSession {
    fn default() -> Self {
        B9xSession::new()
    }
}

impl B9xSession {
    /// New disconnected session for the default B9X model.
    pub fn new() -> B9xSession {
        B9xSession::new_for(CoolerModel::B9X)
    }

    /// New disconnected session for any supported cooler model.
    pub fn new_for(model: CoolerModel) -> B9xSession {
        B9xSession {
            state: B9xState::default(),
            queue: CommandQueue::new(),
            led_reassembler: LedReassembler::new(),
            last_run_mode: None,
            last_led_effect: None,
            model,
        }
    }

    /// The model this session drives.
    pub fn model(&self) -> CoolerModel {
        self.model
    }

    /// Capabilities for this session's model, gated by the firmware version
    /// received from the device (if any).
    pub fn capabilities(&self) -> CoolerCapabilities {
        let fw = if self.state.identity.firmware.is_empty() {
            None
        } else {
            Some(self.state.identity.firmware.as_str())
        };
        self.model.capabilities(fw)
    }

    /// Read-only view of the command queue.
    pub fn queue(&self) -> &CommandQueue {
        &self.queue
    }

    /// Whether the queue has drained.
    pub fn is_idle(&self) -> bool {
        self.queue.is_idle()
    }

    /// Number of frames queued or in flight.
    pub fn pending_len(&self) -> usize {
        self.queue.pending_len()
    }

    /// Call when the GATT link is established (after CCCD notifications are
    /// enabled). Queues the automatic initialization sequence for the session's
    /// model (see [`encode_init_sequence_for`]):
    ///
    /// * B9X: `A5 A0 00 00` → `51 00` → `22 04` → `24 00` → `61`
    /// * B8X: `A5 A0 00 00` → `51 00` → `24 00` → `61`
    /// * B6/B6X/B7/B7X: `A5 A0 00 00` → `51 00` → `24 00`
    /// * B3/B5/B5Pro/B5X: `A5 A0 00 00` → `24 00`
    pub fn on_connected(&mut self, _now_ms: u64) {
        self.queue.clear();
        self.led_reassembler.reset();
        self.last_run_mode = None;
        self.last_led_effect = None;
        self.state.connected = true;
        self.state.status = None;
        self.state.led = None;
        self.state.curve = None;
        self.state.timed_shutdown = None;
        self.state.temp_history = TempHistory::new();
        self.state.experimental = None;
        for frame in encode_init_sequence_for(self.model) {
            self.queue.enqueue_frame(frame);
        }
    }

    /// Call when the link drops. Clears queued frames and per-connection state
    /// (the device itself ends Anti-freeze when disconnected).
    pub fn on_disconnected(&mut self) {
        self.queue.clear();
        self.led_reassembler.reset();
        self.last_run_mode = None;
        self.last_led_effect = None;
        self.state.connected = false;
        self.state.status = None;
        self.state.led = None;
        self.state.curve = None;
        self.state.timed_shutdown = None;
        self.state.temp_history = TempHistory::new();
        self.state.experimental = None;
    }

    /// Poll the queue for the next frame to write at `now_ms`.
    pub fn next_write(&mut self, now_ms: u64) -> Option<Frame> {
        self.queue.next_due(now_ms)
    }

    /// Report a completed write.
    pub fn on_write_complete(&mut self, now_ms: u64) {
        self.queue.on_write_complete(now_ms);
    }

    /// Report a failed write.
    pub fn on_write_failed(&mut self, now_ms: u64) {
        self.queue.on_write_failed(now_ms);
    }

    /// Enqueue a single pre-validated frame.
    pub fn enqueue_frame(&mut self, frame: Frame) {
        self.queue.enqueue_frame(frame);
    }

    /// Enqueue an atomic group of frames.
    pub fn enqueue_group(&mut self, frames: Vec<Frame>) {
        self.queue.enqueue(frames);
    }

    fn enqueue_if_absent(&mut self, frame: Frame) {
        if !self.queue.contains_pending(frame.as_slice()) {
            self.queue.enqueue_frame(frame);
        }
    }

    /// Feed one notification from FFE4.
    ///
    /// Status frames are decoded with the session model's `0x13` layout via
    /// [`parse_status_for`]; all other frames use the universal parser.
    /// Updates [`B9xSession::state`] and returns the decoded notification. A
    /// completed `0x51` pair is returned as `Notification::LedConfig`; the first
    /// frame of a pair alone is returned as `Notification::LedFrame`.
    ///
    /// Side effects on status frames:
    /// * when the run mode or LED effect changed (after the first status), the
    ///   session queues `51 00` to refresh the LED configuration — only for
    ///   models that support `0x50/0x51` LED configuration (B6 and newer);
    /// * when the run mode becomes Custom (or the curve is not loaded yet) on a
    ///   model that supports the custom curve (B9X), it queues `22 04`.
    pub fn handle_notification(
        &mut self,
        frame: &[u8],
        now_ms: u64,
    ) -> Result<Notification, CodecError> {
        if frame.first() == Some(&0x13) {
            let status = parse_status_for(self.model, frame)?;
            self.state.last_notification_ms = Some(now_ms);
            self.apply_status(status);
            return Ok(Notification::Status(status));
        }
        let notification = parse_notification(frame)?;
        self.state.last_notification_ms = Some(now_ms);
        match notification {
            Notification::Status(status) => {
                self.apply_status(status);
                Ok(Notification::Status(status))
            }
            Notification::Curve(curve) => {
                self.state.curve = Some(curve);
                Ok(Notification::Curve(curve))
            }
            Notification::Mac(mac) => {
                self.state.identity.mac = mac.clone();
                Ok(Notification::Mac(mac))
            }
            Notification::LedFrame(part) => match self.led_reassembler.push(frame)? {
                Some(config) => {
                    self.state.led = Some(config.clone());
                    Ok(Notification::LedConfig(config))
                }
                None => Ok(Notification::LedFrame(part)),
            },
            Notification::LedConfig(config) => {
                self.state.led = Some(config.clone());
                Ok(Notification::LedConfig(config))
            }
            Notification::TimedShutdown(setting) => {
                self.state.timed_shutdown = Some(setting);
                Ok(Notification::TimedShutdown(setting))
            }
            Notification::TempHistoryLen(total) => {
                self.state.temp_history.set_expected(total);
                Ok(Notification::TempHistoryLen(total))
            }
            Notification::TempHistoryPage(page) => {
                self.state.temp_history.apply_page(page.page, &page.samples)?;
                Ok(Notification::TempHistoryPage(page))
            }
            Notification::TempHistoryDone => {
                self.state.temp_history.mark_complete();
                Ok(Notification::TempHistoryDone)
            }
            Notification::Handshake(handshake) => {
                self.state.identity.uuid = handshake.uuid.clone();
                self.state.identity.uuid_bytes = handshake.uuid_bytes;
                self.state.identity.mac = handshake.mac.clone();
                Ok(Notification::Handshake(handshake))
            }
            Notification::Experimental(state) => {
                self.state.experimental = Some(state);
                Ok(Notification::Experimental(state))
            }
            Notification::Firmware(version) => {
                self.state.identity.firmware = version.clone();
                Ok(Notification::Firmware(version))
            }
            Notification::Unknown => Ok(Notification::Unknown),
        }
    }

    fn apply_status(&mut self, status: Status) {
        let prev_mode = self.last_run_mode;
        let prev_led = self.last_led_effect;
        self.state.identity.ip_type = status.ip_type;
        self.state.status = Some(status);
        self.last_run_mode = Some(status.run_mode);
        self.last_led_effect = Some(status.led_effect);

        let caps = self.capabilities();
        let mode_changed = prev_mode.is_some() && prev_mode != Some(status.run_mode);
        let led_changed = prev_led.is_some() && prev_led != Some(status.led_effect);
        if (mode_changed || led_changed) && caps.led.configurable {
            self.enqueue_if_absent(encode_query_led(None));
        }
        if caps.supports_custom_curve {
            let entered_custom = status.run_mode == RunMode::Custom
                && (prev_mode.is_some() && prev_mode != Some(RunMode::Custom)
                    || self.state.curve.is_none());
            if entered_custom {
                self.enqueue_if_absent(encode_query_curve());
            }
        }
    }

    /// Encode and enqueue a high-level [`ModelAction`] for this session's model.
    ///
    /// Firmware-gated actions are checked against [`B9xSession::capabilities`]
    /// (which includes the firmware version pushed by the device) before
    /// encoding/enqueuing, so `ModelAction::Freeze` is rejected on B8X firmware
    /// `< 0.3.1` and `ModelAction::LedSelect` is rejected for effects not
    /// offered by the current model/firmware (e.g. B8X Always-on below `0.5.0`).
    pub fn send_action(&mut self, action: ModelAction) -> Result<(), CodecError> {
        let caps = self.capabilities();
        match action {
            ModelAction::Freeze(_) if !caps.supports_freeze => {
                return Err(CodecError::invalid(format!(
                    "Anti-freeze / OC Experience 0x26 is not supported on {} (or firmware gate not met)",
                    self.model.display_name()
                )));
            }
            ModelAction::LedSelect(effect) => {
                if !caps.led.configurable {
                    return Err(CodecError::invalid(format!(
                        "{} has no 0x50 LED configuration",
                        self.model.display_name()
                    )));
                }
                if !caps.led.supports_effect_any_mode(effect) {
                    return Err(CodecError::invalid(format!(
                        "LED effect '{}' (0x{:02X}) is not available on {} with firmware {}",
                        effect.name_en(),
                        effect.code(),
                        self.model.display_name(),
                        if self.state.identity.firmware.is_empty() {
                            "unknown"
                        } else {
                            self.state.identity.firmware.as_str()
                        }
                    )));
                }
            }
            _ => {}
        }
        let frame = encode_model_action(self.model, action)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    // --- high level command helpers -------------------------------------

    /// Send the handshake `A5 A0 00 00`.
    pub fn handshake(&mut self) {
        self.queue.enqueue_frame(encode_handshake());
    }

    /// Query current LED configuration `51 00`.
    pub fn query_led(&mut self) {
        self.queue.enqueue_frame(encode_query_led(None));
    }

    /// Query a specific effect configuration `51 <effect>`.
    pub fn query_led_effect(&mut self, effect: LedEffect) {
        self.queue.enqueue_frame(encode_query_led(Some(effect)));
    }

    /// Query custom curve `22 04`.
    pub fn query_curve(&mut self) {
        self.queue.enqueue_frame(encode_query_curve());
    }

    /// Query MAC `24 00`.
    pub fn query_mac(&mut self) {
        self.queue.enqueue_frame(encode_query_mac());
    }

    /// Query timed shutdown `61`.
    pub fn query_shutdown(&mut self) {
        self.queue.enqueue_frame(encode_query_shutdown());
    }

    /// Query temperature history `40 00`.
    pub fn query_temp_history(&mut self) {
        self.queue.enqueue_frame(encode_query_temp_history());
    }

    /// Query experimental mode `52 00`.
    pub fn query_experimental(&mut self) {
        self.queue.enqueue_frame(encode_query_experimental());
    }

    /// Switch light master `10 FF` / `10 00`.
    pub fn set_light(&mut self, on: bool) {
        self.queue.enqueue_frame(encode_light(on));
    }

    /// Smart preset frame (`0x20`).
    pub fn set_smart_preset(&mut self, preset: SmartPreset) {
        self.queue.enqueue_frame(encode_smart_preset(preset));
    }

    /// Fixed preset frame (`0x20`).
    pub fn set_fixed_preset(&mut self, preset: FixedPreset) {
        self.queue.enqueue_frame(encode_fixed_preset(preset));
    }

    /// Switch mode keeping stored parameters (`0x20` tab-switch frame).
    pub fn set_mode(&mut self, mode: RunMode) {
        self.queue.enqueue_frame(encode_mode_switch(mode));
    }

    /// Write the custom curve (`20 04 <L1..L9>`); also switches to Custom mode.
    pub fn set_custom_curve(&mut self, curve: &CustomCurve) {
        self.queue.enqueue_frame(encode_custom_curve(curve));
    }

    /// Legacy Expert mode configuration (`20 03 B8 <wH> <wL> <target> 00 00 00`).
    pub fn set_expert(&mut self, target_temp_c: u8, wind_max: u16) -> Result<(), CodecError> {
        let frame = encode_expert(target_temp_c, wind_max)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    /// Expert mode configuration with an explicit cold ceiling.
    pub fn set_expert_full(
        &mut self,
        target_temp_c: u8,
        wind_max: u16,
        cold_max: u8,
    ) -> Result<(), CodecError> {
        let frame = encode_expert_full(target_temp_c, wind_max, cold_max)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    /// Set the quick-switch target mode (`21 <mode>`).
    pub fn set_quick_switch(&mut self, mode: RunMode) -> Result<(), CodecError> {
        let frame = encode_quick_switch(mode)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    /// Toggle Anti-freeze / OC Experience (`26 01 00 00` / `26 00 00 00`),
    /// checking the 30 W precondition from the latest status frame.
    pub fn set_overclock(&mut self, on: bool) -> Result<(), CodecError> {
        if on && !self.capabilities().supports_freeze {
            return Err(CodecError::invalid(format!(
                "Anti-freeze / OC Experience 0x26 is not supported on {} (or firmware gate not met)",
                self.model.display_name()
            )));
        }
        let tier = if on {
            match self.state.power_tier() {
                Some(tier) => tier,
                None => {
                    return Err(CodecError::invalid(
                        "cannot enable Anti-freeze before the first status frame (power tier unknown)",
                    ))
                }
            }
        } else {
            self.state.power_tier().unwrap_or(PowerTier::W10)
        };
        let frame = encode_overclock(on, tier)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    /// Toggle the user over-cold protection switch (`32 00 01` on / `32 00 00`
    /// off). Supported on B6/B6X/B7/B7X/B8X/B9X only; B3/B5/B5Pro/B5X return an
    /// unsupported-model error.
    pub fn set_cold_protection(&mut self, enabled: bool) -> Result<(), CodecError> {
        if !self.capabilities().supports_protection_switch {
            return Err(CodecError::invalid(format!(
                "0x32 cold protection switch is not supported on {}",
                self.model.display_name()
            )));
        }
        self.queue.enqueue_frame(encode_cold_protection(enabled));
        Ok(())
    }

    /// Schedule / cancel timed shutdown (`0x60`).
    pub fn set_timed_shutdown(
        &mut self,
        repeat: bool,
        enabled: bool,
        minutes: u16,
    ) -> Result<(), CodecError> {
        if !self.capabilities().supports_timed_shutdown {
            return Err(CodecError::invalid(format!(
                "timed shutdown 0x60/0x61 is not supported on {}",
                self.model.display_name()
            )));
        }
        let frame = encode_timed_shutdown(repeat, enabled, minutes)?;
        self.queue.enqueue_frame(frame);
        Ok(())
    }

    /// Write a full LED configuration atomically: the `0x50` frame(s) and the
    /// trailing `51 <effect>` read-back form one group so nothing can be
    /// interleaved between them.
    pub fn set_led_config(&mut self, config: &LedConfig) -> Result<(), CodecError> {
        let frames = encode_led_write_sequence(config)?;
        self.queue.enqueue(frames);
        Ok(())
    }

    /// Select an LED effect atomically: `50 <effect> 00...` followed by `51 <effect>`.
    pub fn select_led(&mut self, effect: LedEffect) {
        self.queue.enqueue(encode_led_select_sequence(effect));
    }

    /// Refresh identity: handshake + MAC query + timed-shutdown query.
    pub fn refresh_device_info(&mut self) {
        self.queue.enqueue_frame(encode_handshake());
        self.queue.enqueue_frame(encode_query_mac());
        self.queue.enqueue_frame(encode_query_shutdown());
    }
}
