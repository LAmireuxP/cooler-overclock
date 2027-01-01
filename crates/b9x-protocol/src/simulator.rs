//! Toggleable offline simulator with a light-weight thermal/fan model.
//!
//! The simulator behaves like a real device on the wire: it accepts only
//! whitelisted host frames for its model, answers queries with 20-byte
//! notifications, pushes a `0x13` status frame at 1 Hz in the model's own
//! layout, and closes the loop for every control command.
//!
//! * [`Simulator::new`] creates the default B9X simulator.
//! * [`Simulator::new_for`] creates a simulator for any of the ten cooler models
//!   (B3/B5/B5Pro/B5X/B6/B6X/B7/B7X/B8X/B9X).
//!
//! It is deterministic and time-injected (`now_ms`), so the UI can drive it
//! with its own clock when no real cooler is connected, and unit tests can run
//! simulated minutes in milliseconds.

use std::collections::VecDeque;

use crate::codec::*;
use crate::constants::*;
use crate::models::*;
use crate::types::*;

const STEP_MS: u64 = 100;
const STATUS_PERIOD_MS: u64 = 1000;
const RESPONSE_DELAY_MS: u64 = 20;
const HISTORY_LEN: usize = 180;
/// Jumps larger than this (app backgrounded for hours/days, clock restarts)
/// are fast-forwarded analytically instead of stepping 100 ms at a time and
/// queueing one `0x13` status frame per simulated second.
const FAST_FORWARD_THRESHOLD_MS: u64 = 10_000;

/// Cold-surface equilibrium during Anti-freeze / OC Experience (-8.4 °C).
const OC_COLD_TARGET_TENTHS: f32 = -84.0;
/// Fan target during Anti-freeze / OC Experience.
const OC_FAN_TARGET_RPM: u16 = 5700;
/// Ambient / warm equilibrium when cooling is off.
const AMBIENT_COLD_TENTHS: f32 = 260.0;
const AMBIENT_HOT_TENTHS: f32 = 280.0;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
struct ModeParams {
    cold: u8,
    wind: u16,
    target: u8,
}

#[derive(Debug, Clone)]
struct PendingOutput {
    due_ms: u64,
    payload: Vec<u8>,
}

#[derive(Debug, Clone)]
struct PendingLedWrite {
    mode_idx: usize,
    effect_idx: usize,
    effect: LedEffect,
    speed: u8,
    ncolors: u8,
    colors: Vec<Rgb>,
    brightness: u8,
    color_mode: u8,
}

fn effect_index(effect: LedEffect) -> usize {
    LedEffect::ALL
        .iter()
        .position(|e| *e == effect)
        .unwrap_or(0)
}

fn approach(current: f32, target: f32, dt_s: f32, tau_s: f32) -> f32 {
    if (target - current).abs() < 1e-6 {
        return target;
    }
    let alpha = 1.0 - (-dt_s / tau_s).exp();
    current + (target - current) * alpha
}

fn approach_snap(current: f32, target: f32, dt_s: f32, tau_s: f32, eps: f32) -> f32 {
    let next = approach(current, target, dt_s, tau_s);
    if (target - next).abs() <= eps {
        target
    } else {
        next
    }
}

/// Offline, wire-compatible simulation of a Flydigi cooler.
#[derive(Debug, Clone)]
pub struct Simulator {
    enabled: bool,
    now_ms: u64,
    next_status_ms: u64,

    model: CoolerModel,
    firmware_version: String,

    // Identity / supply
    ip_type: u8,
    power_tier: PowerTier,

    // B9X mode settings (preserved from the original B9X simulator)
    mode: RunMode,
    smart: ModeParams,
    fixed: ModeParams,
    expert: ModeParams,
    curve: CustomCurve,
    quick_switch: u8,

    // Unified active settings for non-B9X models (and B8X/B7/B6/B5/B3 status)
    active_cold: u8,
    active_wind: u16,
    active_target: u8,
    active_cold_oc: u8,
    active_wind_oc: u16,
    b6_mode_custom: bool,
    experimental_on: bool,

    // Timed shutdown
    timed_repeat: bool,
    timed_enabled: bool,
    timed_minutes: u16,
    timed_remaining_secs: u32,
    powered_off: bool,
    /// User over-cold protection switch (`32 00 <0|1>`); effective value is
    /// forced to `false` while Anti-freeze (`0x26`) is active.
    cold_protection_on: bool,

    // LED
    light_on: bool,
    led_modes: [[LedConfig; 11]; 5],
    led_current: [usize; 5],
    pending_led: Option<PendingLedWrite>,

    // Thermal / fan physics
    freeze_on: bool,
    freeze_recover_ms: u64,
    cold_tenths: f32,
    hot_tenths: f32,
    cold_output: f32,
    wind_duty: f32,
    fan_rpm: f32,

    // Outputs
    scheduled: Vec<PendingOutput>,
    ready: VecDeque<Vec<u8>>,
    notification_buf: [u8; NOTIFICATION_LEN],
    history: VecDeque<i8>,
}

impl Default for Simulator {
    fn default() -> Self {
        Simulator::new()
    }
}

impl Simulator {
    /// Create a B9X simulator (default model; same as [`Simulator::new_for`]
    /// with [`CoolerModel::B9X`]).
    pub fn new() -> Simulator {
        Simulator::new_for(CoolerModel::B9X)
    }

    /// Create a simulator for any supported cooler model.
    ///
    /// Defaults:
    /// * B9X: Smart · Silent (145/4000, target 6), firmware `0.3.0`, LED Smart
    ///   Control, 30 W supply.
    /// * B8X: Smart · Silent (effective 145/4000, target 6), firmware `0.5.0`
    ///   (so Freeze and Always-on are available), 30 W supply.
    /// * B7/B7X: Smart · Silent (104/4500, target 10).
    /// * B6/B6X: Smart · Silent (125/4500, target 12, OC 178/5000).
    /// * B5/B5Pro/B5X: Smart · Silent (115/77, target 18, OC 134/77).
    /// * B3: fan 180, cold 180.
    pub fn new_for(model: CoolerModel) -> Simulator {
        let curve = CustomCurve::new([5, 5, 5, 6, 7, 8, 8, 8, 8]).expect("default curve is valid");
        let led_modes = std::array::from_fn(|_| {
            std::array::from_fn(|i| LedConfig::default_for(LedEffect::ALL[i]))
        });
        let mut led_current = [effect_index(LedEffect::Flow); 5];
        match model {
            CoolerModel::B9X => {
                led_current[RunMode::Smart.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Fixed.code() as usize] = effect_index(LedEffect::Cutover);
                led_current[RunMode::Overclock.code() as usize] = effect_index(LedEffect::Cutover);
                led_current[RunMode::Expert.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Custom.code() as usize] = effect_index(LedEffect::Flow);
            }
            CoolerModel::B6 | CoolerModel::B7 => {
                led_current[RunMode::Smart.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Fixed.code() as usize] = effect_index(LedEffect::Flow);
                led_current[RunMode::Overclock.code() as usize] = effect_index(LedEffect::Flow);
                led_current[RunMode::Expert.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Custom.code() as usize] = effect_index(LedEffect::Flow);
            }
            CoolerModel::B6X | CoolerModel::B7X | CoolerModel::B8X => {
                led_current[RunMode::Smart.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Fixed.code() as usize] = effect_index(LedEffect::Cutover);
                led_current[RunMode::Overclock.code() as usize] = effect_index(LedEffect::Cutover);
                led_current[RunMode::Expert.code() as usize] = effect_index(LedEffect::SmartControl);
                led_current[RunMode::Custom.code() as usize] = effect_index(LedEffect::Cutover);
            }
            CoolerModel::B3 | CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                // No LED configuration page; only 0x10 light switch is available.
            }
        }
        let firmware_version = match model {
            CoolerModel::B8X => "0.5.0".to_string(),
            _ => EXPECTED_FIRMWARE.to_string(),
        };

        let mut sim = Simulator {
            enabled: true,
            now_ms: 0,
            next_status_ms: STATUS_PERIOD_MS,
            model,
            firmware_version,
            ip_type: IpVariant::Standard.code(),
            power_tier: PowerTier::W30,
            mode: RunMode::Smart,
            smart: ModeParams {
                cold: COLD_LEVEL_SAVING,
                wind: WIND_LEVEL_MIN_B9X,
                target: SMART_TARGET_SILENT,
            },
            fixed: ModeParams {
                cold: COLD_LEVEL_SAVING,
                wind: WIND_LEVEL_MIN_B9X,
                target: 0,
            },
            expert: ModeParams {
                cold: COLD_LEVEL_FULL,
                wind: WIND_LEVEL_MAX_B9X,
                target: 10,
            },
            curve,
            quick_switch: RunMode::Fixed.code(),
            active_cold: 145,
            active_wind: 4000,
            active_target: 6,
            active_cold_oc: 145,
            active_wind_oc: 4000,
            b6_mode_custom: false,
            experimental_on: false,
            timed_repeat: false,
            timed_enabled: false,
            timed_minutes: 0,
            timed_remaining_secs: 0,
            powered_off: false,
            cold_protection_on: true,
            light_on: true,
            led_modes,
            led_current,
            pending_led: None,
            freeze_on: false,
            freeze_recover_ms: 0,
            cold_tenths: 0.0,
            hot_tenths: 0.0,
            cold_output: 0.0,
            wind_duty: 0.0,
            fan_rpm: 0.0,
            scheduled: Vec::new(),
            ready: VecDeque::new(),
            notification_buf: [0u8; NOTIFICATION_LEN],
            history: VecDeque::new(),
        };

        match model {
            CoolerModel::B9X => {
                // Original B9X defaults already set in the struct literal.
            }
            CoolerModel::B8X => {
                sim.mode = RunMode::Smart;
                sim.quick_switch = RunMode::Fixed.code();
                sim.active_cold = 145;
                sim.active_wind = 4000;
                sim.active_target = 6;
                sim.active_cold_oc = 145;
                sim.active_wind_oc = 4000;
            }
            CoolerModel::B7 | CoolerModel::B7X => {
                sim.mode = RunMode::Smart;
                sim.quick_switch = RunMode::Fixed.code();
                sim.active_cold = 104;
                sim.active_wind = 4500;
                sim.active_target = 10;
                sim.active_cold_oc = 155;
                sim.active_wind_oc = 4500;
            }
            CoolerModel::B6 | CoolerModel::B6X => {
                sim.mode = RunMode::Smart;
                sim.quick_switch = 0;
                sim.active_cold = 125;
                sim.active_wind = 4500;
                sim.active_target = 12;
                sim.active_cold_oc = 178;
                sim.active_wind_oc = 5000;
            }
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                sim.mode = RunMode::Smart;
                sim.quick_switch = 0;
                sim.active_cold = 115;
                sim.active_wind = 77;
                sim.active_target = 18;
                sim.active_cold_oc = 134;
                sim.active_wind_oc = 77;
            }
            CoolerModel::B3 => {
                sim.mode = RunMode::Fixed;
                sim.quick_switch = 0;
                sim.active_cold = 180;
                sim.active_wind = 180;
                sim.active_target = 0;
                sim.active_cold_oc = 0;
                sim.active_wind_oc = 0;
            }
        }
        sim.init_physics_state();
        sim
    }

    fn init_physics_state(&mut self) {
        let (out, fan, cold_eq) = self.current_physics_targets();
        self.cold_output = out;
        self.fan_rpm = fan;
        self.wind_duty = (fan / 30.0).min(255.0);
        self.cold_tenths = cold_eq;
        self.hot_tenths = AMBIENT_HOT_TENTHS + out * 0.92;
        let sample = (self.cold_tenths / 10.0).round() as i8;
        self.history = std::iter::repeat_n(sample, HISTORY_LEN).collect();
    }

    /// Simulator with a specific power-supply tier (B9X).
    pub fn with_power_tier(tier: PowerTier) -> Simulator {
        let mut sim = Simulator::new();
        sim.power_tier = tier;
        sim
    }

    /// Toggle the simulator on/off (off: commands are ignored and nothing is emitted).
    pub fn set_enabled(&mut self, enabled: bool) {
        if self.enabled == enabled {
            return;
        }
        self.enabled = enabled;
        if !enabled {
            self.scheduled.clear();
            self.ready.clear();
            self.pending_led = None;
        } else {
            self.next_status_ms = self.now_ms + STATUS_PERIOD_MS;
        }
    }

    /// Whether the simulator is emitting notifications and reacting to commands.
    pub fn is_enabled(&self) -> bool {
        self.enabled
    }

    /// The simulated cooler model.
    pub fn model(&self) -> CoolerModel {
        self.model
    }

    /// Simulated firmware version string.
    pub fn firmware_version(&self) -> &str {
        &self.firmware_version
    }

    /// Override the simulated firmware version (affects B8X feature gating).
    pub fn set_firmware_version(&mut self, version: impl Into<String>) {
        self.firmware_version = version.into();
    }

    /// Capabilities of the simulated model with its current firmware version.
    pub fn capabilities(&self) -> CoolerCapabilities {
        self.model
            .capabilities(Some(self.firmware_version.as_str()))
    }

    /// Change the simulated supply tier (`PowerTier::W30` enables Anti-freeze).
    pub fn set_power_tier(&mut self, tier: PowerTier) {
        self.power_tier = tier;
    }

    /// Change the simulated product variant (`ipType`).
    pub fn set_ip_type(&mut self, ip_type: u8) {
        self.ip_type = ip_type;
    }

    /// Simulated power-supply tier.
    pub fn power_tier(&self) -> PowerTier {
        self.power_tier
    }

    /// Current simulated time.
    pub fn now_ms(&self) -> u64 {
        self.now_ms
    }

    /// Current simulated run mode.
    pub fn run_mode(&self) -> RunMode {
        self.mode
    }

    /// Whether Anti-freeze / OC Experience is active in the simulation.
    pub fn freeze_on(&self) -> bool {
        self.freeze_on
    }

    /// Simulate the connection being opened: schedule the unsolicited firmware
    /// version push and return any notifications due right now.
    pub fn on_connect(&mut self, now_ms: u64) -> Vec<Vec<u8>> {
        if !self.enabled {
            return Vec::new();
        }
        self.advance_to(now_ms);
        let t = self.now_ms;
        let mut payload: Vec<u8> = self
            .firmware_version
            .as_bytes()
            .iter()
            .copied()
            .take(5)
            .collect();
        payload.push(0x00);
        self.schedule_at(t, 0, payload);
        self.drain_scheduled();
        self.ready.drain(..).collect()
    }

    /// Simulate the connection being dropped: Anti-freeze ends immediately and
    /// any unsent scheduled replies / queued notifications are discarded.
    pub fn on_disconnect(&mut self) {
        self.freeze_on = false;
        self.pending_led = None;
        self.scheduled.clear();
        self.ready.clear();
    }

    /// Feed a host-to-device command at `now_ms`.
    ///
    /// The frame must pass the model-specific safety whitelist. The simulator
    /// applies it immediately; any response is scheduled and returned by a
    /// following [`Simulator::tick`].
    pub fn send_command(
        &mut self,
        now_ms: u64,
        frame: impl AsRef<[u8]>,
    ) -> Result<(), CodecError> {
        let frame = frame.as_ref();
        validate_frame_for(self.model, frame)?;
        if self.model == CoolerModel::B8X {
            let caps = self.capabilities();
            if frame.first() == Some(&0x26) && !caps.supports_freeze {
                return Err(CodecError::invalid(format!(
                    "B8X firmware {} does not support 0x26 Anti-freeze (requires >= 0.3.1)",
                    self.firmware_version
                )));
            }
            if (frame.first() == Some(&0x50) || frame.first() == Some(&0x51))
                && frame.len() > 1
                && frame[1] == LedEffect::AlwaysOn.code()
                && !caps.led.supports_effect_any_mode(LedEffect::AlwaysOn)
            {
                return Err(CodecError::invalid(format!(
                    "B8X firmware {} does not support Always-on 0x0B (requires >= 0.5.0)",
                    self.firmware_version
                )));
            }
        }
        if !self.enabled {
            return Ok(());
        }
        self.advance_to(now_ms);
        self.apply_command(frame);
        Ok(())
    }

    /// Advance the simulation to `now_ms`, returning all notifications emitted
    /// since the previous call (scheduled replies, 1 Hz status frames).
    pub fn tick(&mut self, now_ms: u64) -> Vec<Vec<u8>> {
        if !self.enabled {
            self.now_ms = self.now_ms.max(now_ms);
            self.next_status_ms = self.now_ms + STATUS_PERIOD_MS;
            return Vec::new();
        }
        self.advance_to(now_ms);
        self.drain_scheduled();
        self.ready.drain(..).collect()
    }

    /// The 20-byte status notification the simulated device would send right
    /// now (model-specific layout, zero-padded tail).
    pub fn status_frame(&self) -> [u8; NOTIFICATION_LEN] {
        self.build_status_frame()
    }

    /// Decoded snapshot of the simulated device state for the simulated model.
    pub fn status(&self) -> Status {
        parse_status_for(self.model, &self.build_status_frame())
            .expect("simulator status frame is valid")
    }

    // --- simulation internals -------------------------------------------

    fn overclock_usable_bool(&self) -> bool {
        self.power_tier != PowerTier::W10
    }

    fn schedule_at(&mut self, now_ms: u64, delay_ms: u64, payload: Vec<u8>) {
        self.scheduled.push(PendingOutput {
            due_ms: now_ms + delay_ms,
            payload,
        });
    }

    fn schedule(&mut self, payload: Vec<u8>) {
        let t = self.now_ms;
        self.schedule_at(t, RESPONSE_DELAY_MS, payload);
    }

    fn emit(&mut self, payload: &[u8]) -> Vec<u8> {
        let n = payload.len().min(NOTIFICATION_LEN);
        self.notification_buf[..n].copy_from_slice(&payload[..n]);
        self.notification_buf.to_vec()
    }

    fn drain_scheduled(&mut self) {
        let mut i = 0;
        while i < self.scheduled.len() {
            if self.scheduled[i].due_ms <= self.now_ms {
                let item = self.scheduled.remove(i);
                let frame = self.emit(&item.payload);
                self.ready.push_back(frame);
            } else {
                i += 1;
            }
        }
    }

    fn emit_status(&mut self) {
        let frame = self.build_status_frame();
        self.notification_buf = frame;
        self.ready.push_back(frame.to_vec());
    }

    fn advance_to(&mut self, now_ms: u64) {
        if now_ms <= self.now_ms {
            return;
        }
        if now_ms - self.now_ms > FAST_FORWARD_THRESHOLD_MS {
            self.fast_forward_to(now_ms);
            return;
        }
        while self.now_ms < now_ms {
            let next = (self.now_ms + STEP_MS).min(now_ms);
            let dt_ms = next - self.now_ms;
            let prev_second = self.now_ms / 1000;
            let next_second = next / 1000;
            self.now_ms = next;
            self.physics_step(dt_ms as f32 / 1000.0);
            if next_second > prev_second {
                self.tick_second();
            }
            self.drain_scheduled();
            while self.now_ms >= self.next_status_ms {
                self.emit_status();
                self.next_status_ms += STATUS_PERIOD_MS;
            }
        }
    }

    /// Advance a long interval (backgrounded app, hours/days of elapsed time)
    /// in O(1): countdown is applied in bulk, the thermal/fan model is stepped
    /// analytically toward its equilibrium, and only the single latest status
    /// frame is queued instead of thousands of historical `0x13` frames.
    fn fast_forward_to(&mut self, now_ms: u64) {
        let start = self.now_ms;
        let end = now_ms;
        let secs = (end / 1000).saturating_sub(start / 1000);

        // Timed shutdown countdown: the power-off moment is the second
        // boundary at which `timed_remaining_secs` reaches zero.
        let mut expiry: Option<u64> = None;
        if self.timed_enabled && self.timed_remaining_secs > 0 {
            if secs >= self.timed_remaining_secs as u64 {
                expiry = Some(
                    (start / 1000 + self.timed_remaining_secs as u64)
                        .saturating_mul(1000),
                );
                self.timed_remaining_secs = 0;
            } else {
                self.timed_remaining_secs -= secs as u32;
            }
        }

        match expiry {
            Some(expiry) => {
                let pre_end = expiry.min(end);
                if pre_end > start {
                    self.now_ms = pre_end;
                    self.physics_step((pre_end - start) as f32 / 1000.0);
                }
                // Countdown reached zero: the cooler powers itself off.
                self.timed_enabled = false;
                self.timed_repeat = false;
                self.powered_off = true;
                self.freeze_on = false;
                self.light_on = false;
                self.now_ms = end;
                if end > pre_end {
                    self.physics_step((end - pre_end) as f32 / 1000.0);
                }
            }
            None => {
                self.now_ms = end;
                self.physics_step((end - start) as f32 / 1000.0);
            }
        }

        // Collapse the elapsed seconds in the history ring to the settled
        // sample (keeps the 180-sample ring full without a per-second loop).
        let sample = (self.cold_tenths / 10.0).round() as i8;
        let pushes = secs.min(HISTORY_LEN as u64) as usize;
        for _ in 0..pushes {
            self.history.push_back(sample);
        }
        while self.history.len() > HISTORY_LEN {
            self.history.pop_front();
        }

        // Release replies that became due during the skipped window (bounded:
        // only explicitly scheduled responses), then collapse the 1 Hz status
        // stream to the latest single frame in O(1) (no per-second loop).
        self.drain_scheduled();
        if self.next_status_ms <= end {
            let steps = (end - self.next_status_ms) / STATUS_PERIOD_MS + 1;
            self.next_status_ms = self
                .next_status_ms
                .saturating_add(steps.saturating_mul(STATUS_PERIOD_MS));
            self.emit_status();
        }
    }

    fn tick_second(&mut self) {
        if self.timed_enabled && self.timed_remaining_secs > 0 {
            self.timed_remaining_secs -= 1;
            if self.timed_remaining_secs == 0 {
                // Countdown reached zero: the cooler powers itself off.
                self.timed_enabled = false;
                self.timed_repeat = false;
                self.powered_off = true;
                self.freeze_on = false;
                self.light_on = false;
            }
        }
        let sample = (self.cold_tenths / 10.0).round() as i8;
        self.history.push_back(sample);
        while self.history.len() > HISTORY_LEN {
            self.history.pop_front();
        }
    }

    fn current_params(&self) -> (u8, u16, u8) {
        // B9X-specific parameter selection; non-B9X models use active_* fields.
        match self.mode {
            RunMode::Smart => (self.smart.cold, self.smart.wind, self.smart.target),
            RunMode::Fixed => (self.fixed.cold, self.fixed.wind, 0),
            RunMode::Overclock => (self.expert.cold, self.expert.wind, self.expert.target),
            RunMode::Expert => (self.expert.cold, self.expert.wind, self.expert.target),
            RunMode::Custom => (COLD_LEVEL_CUSTOM, WIND_LEVEL_CUSTOM, 0),
        }
    }

    fn model_physics_targets(&self) -> (f32, f32, f32) {
        let cold_eq = |out: f32| (AMBIENT_COLD_TENTHS - out * 0.95).max(50.0);
        match self.model {
            CoolerModel::B3 => {
                let out = self.active_cold as f32;
                (out, self.active_wind as f32 * 20.0, cold_eq(out))
            }
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                let cold_level = if self.mode == RunMode::Fixed {
                    self.active_cold
                } else {
                    self.active_cold_oc
                };
                let out = (cold_level as f32 * 1.2).min(255.0);
                let wind_level = if self.mode == RunMode::Fixed {
                    self.active_wind
                } else {
                    self.active_wind_oc
                };
                (out, wind_level as f32 * 40.0, cold_eq(out))
            }
            CoolerModel::B6 | CoolerModel::B6X => {
                let out = if self.mode == RunMode::Fixed {
                    self.active_cold as f32
                } else {
                    self.active_cold_oc as f32
                };
                let fan = if self.mode == RunMode::Fixed {
                    self.active_wind as f32
                } else {
                    self.active_wind_oc as f32
                };
                (out, fan, cold_eq(out))
            }
            CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X => {
                let out = self.active_cold as f32;
                (out, self.active_wind as f32, cold_eq(out))
            }
            CoolerModel::B9X => {
                let (cold_sp, wind_sp, _target) = self.current_params();
                let out = match self.mode {
                    RunMode::Custom => self.custom_output_level() as f32,
                    _ => cold_sp as f32,
                };
                (out, wind_sp as f32, cold_eq(out))
            }
        }
    }

    fn current_physics_targets(&self) -> (f32, f32, f32) {
        if self.powered_off {
            (0.0, 0.0, AMBIENT_COLD_TENTHS)
        } else if self.freeze_on {
            (
                COLD_LEVEL_FULL as f32,
                OC_FAN_TARGET_RPM as f32,
                OC_COLD_TARGET_TENTHS,
            )
        } else {
            self.model_physics_targets()
        }
    }

    fn physics_step(&mut self, dt_s: f32) {
        let (out_target, fan_target, cold_eq) = self.current_physics_targets();

        // Cooling plate actual output: ramps fast during Anti-freeze, drops to
        // 1 right after leaving it (captured behaviour), then recovers.
        let recovering = !self.freeze_on && self.now_ms < self.freeze_recover_ms;
        let out_goal = if recovering { 1.0 } else { out_target };
        let out_tau = if self.freeze_on {
            1.0
        } else if recovering {
            4.0
        } else {
            2.0
        };
        self.cold_output = approach(self.cold_output, out_goal, dt_s, out_tau);

        let cold_tau = if self.freeze_on { 6.0 } else { 15.0 };
        self.cold_tenths = approach_snap(self.cold_tenths, cold_eq, dt_s, cold_tau, 0.15);

        let hot_eq = if self.powered_off {
            AMBIENT_HOT_TENTHS
        } else {
            AMBIENT_HOT_TENTHS + self.cold_output * 0.92
        };
        self.hot_tenths = approach_snap(self.hot_tenths, hot_eq, dt_s, 8.0, 0.15);

        self.fan_rpm = approach_snap(self.fan_rpm, fan_target, dt_s, 2.5, 3.0);
        // About 30 RPM per duty unit.
        let duty_target = (fan_target / 30.0).min(255.0);
        self.wind_duty = approach_snap(self.wind_duty, duty_target, dt_s, 1.5, 0.2);
    }

    fn custom_output_level(&self) -> u8 {
        let level = self.curve.sample_level(self.cold_tenths / 10.0);
        30 + level.saturating_sub(1) * 18
    }

    fn countdown_state(&self) -> (u16, bool) {
        if !self.timed_enabled || self.timed_remaining_secs == 0 {
            return (0, false);
        }
        let rem = self.timed_remaining_secs;
        if rem < 60 {
            (rem as u16, true)
        } else {
            (rem.div_ceil(60) as u16, false)
        }
    }

    fn effective_cold_protection(&self) -> bool {
        self.cold_protection_on && !self.freeze_on
    }

    fn cold_alarm_active(&self) -> bool {
        self.effective_cold_protection() && self.cold_tenths <= 0.0
    }

    fn hot_alarm_active(&self) -> bool {
        self.hot_tenths >= 600.0
    }

    fn build_status_frame(&self) -> [u8; NOTIFICATION_LEN] {
        match self.model {
            CoolerModel::B3 => self.build_status_b3(),
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => self.build_status_b5(),
            CoolerModel::B6 | CoolerModel::B6X => self.build_status_b6(),
            CoolerModel::B7 | CoolerModel::B7X => self.build_status_b7(),
            CoolerModel::B8X => self.build_status_b8x(),
            CoolerModel::B9X => self.build_status_b9x(),
        }
    }

    fn build_status_b3(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let tenths = self.cold_tenths.round() as i16;
        let negative = tenths < 0;
        let magnitude = tenths.unsigned_abs();
        f[0] = 0x13;
        f[1] = if negative { 0x00 } else { 0x01 };
        f[2] = (magnitude / 10).min(255) as u8;
        f[6] = self.active_wind.min(255) as u8;
        f[7] = self.active_cold;
        f[8] = if self.light_on { 0x01 } else { 0x00 };
        f
    }

    fn build_status_b5(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let tenths = self.cold_tenths.round() as i16;
        let negative = tenths < 0;
        let magnitude = tenths.unsigned_abs();
        f[0] = 0x13;
        f[1] = if negative { 0x00 } else { 0x01 };
        f[2] = (magnitude / 10).min(255) as u8;
        f[3] = (magnitude % 10) as u8;
        f[4] = self.mode.code();
        f[5] = if self.overclock_usable_bool() { 0xFF } else { 0x00 };
        f[6] = self.active_wind.min(255) as u8;
        f[7] = self.active_cold;
        f[8] = if self.light_on { 0xFF } else { 0x00 };
        f[9] = self.active_target;
        let speed = self.fan_rpm.round().clamp(0.0, 65535.0) as u16;
        f[10] = (speed & 0xFF) as u8;
        f[11] = (speed >> 8) as u8;
        f[12] = self.active_wind_oc.min(255) as u8;
        f[13] = self.active_cold_oc;
        f[14] = self.wind_duty.round().clamp(0.0, 255.0) as u8;
        f[15] = self.cold_output.round().clamp(0.0, 255.0) as u8;
        f
    }

    fn build_status_b6(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let cold_t10 = self.cold_tenths.round() as i16;
        let (hi, dec) = encode_cold_temp(cold_t10);
        f[0] = 0x13;
        f[1] = self.ip_type;
        f[2] = hi as u8;
        f[3] = dec;
        f[4] = if self.b6_mode_custom {
            3
        } else {
            self.mode.code()
        };
        f[5] = if self.overclock_usable_bool() { 0xFF } else { 0x00 };
        let wind = self.active_wind;
        f[6] = (wind / 100) as u8;
        f[18] = (wind % 100) as u8;
        f[7] = self.active_cold;
        f[8] = if self.light_on { 0xFF } else { 0x00 };
        f[9] = self.active_target;
        let speed = self.fan_rpm.round().clamp(0.0, 9999.0) as u16;
        f[11] = (speed / 100) as u8;
        f[10] = (speed % 100) as u8;
        let wind_oc = self.active_wind_oc;
        f[12] = (wind_oc / 100) as u8;
        f[19] = (wind_oc % 100) as u8;
        f[13] = self.active_cold_oc;
        f[14] = self.wind_duty.round().clamp(0.0, 255.0) as u8;
        f[15] = self.cold_output.round().clamp(0.0, 255.0) as u8;
        f[16] = (self.hot_tenths / 10.0).round() as i8 as u8;
        let alarm_nibble = if self.hot_alarm_active() {
            1u8
        } else if self.cold_alarm_active() {
            2u8
        } else {
            0u8
        };
        let low = if self.effective_cold_protection() { 1u8 } else { 0u8 };
        f[17] = (alarm_nibble << 4) | low;
        f
    }

    fn build_status_b7(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let (cold_sp, wind_sp, target) = (self.active_cold, self.active_wind, self.active_target);
        f[0] = 0x13;
        f[1] = self.ip_type;
        f[2] = ((self.mode.code() & 0x0F) << 4) | (self.power_tier.code() & 0x0F);
        f[3] = cold_sp;
        f[4] = (wind_sp / 100) as u8;
        f[5] = (wind_sp % 100) as u8;
        f[6] = target;
        let cold_t10 = self.cold_tenths.round() as i16;
        let (hi, dec) = encode_cold_temp(cold_t10);
        f[7] = hi as u8;
        f[8] = dec;
        f[9] = (self.hot_tenths / 10.0).round() as i8 as u8;
        f[10] = self.cold_output.round().clamp(0.0, 255.0) as u8;
        f[11] = self.wind_duty.round().clamp(0.0, 255.0) as u8;
        let rpm = self.fan_rpm.round().clamp(0.0, 9999.0) as u16;
        f[12] = (rpm / 100) as u8;
        f[13] = (rpm % 100) as u8;
        f[14] = if self.light_on { 0xFF } else { 0x00 };
        let mode_idx = self.mode.code().min(4) as usize;
        f[15] = LedEffect::ALL[self.led_current[mode_idx]].code();
        f[16] = self.quick_switch;
        let mut flags = if self.effective_cold_protection() {
            0x01u8
        } else {
            0x00u8
        };
        if self.hot_alarm_active() {
            flags |= 0x10;
        }
        if self.cold_alarm_active() {
            flags |= 0x20;
        }
        f[17] = flags;
        // B7/B7X do not parse timed/freeze bits or [18][19]; leave them zero.
        f
    }

    fn build_status_b8x(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let (cold_sp, wind_sp, target) = (self.active_cold, self.active_wind, self.active_target);
        f[0] = 0x13;
        f[1] = self.ip_type;
        f[2] = ((self.mode.code() & 0x0F) << 4) | (self.power_tier.code() & 0x0F);
        f[3] = cold_sp;
        f[4] = (wind_sp / 100) as u8;
        f[5] = (wind_sp % 100) as u8;
        f[6] = target;
        let cold_t10 = self.cold_tenths.round() as i16;
        let (hi, dec) = encode_cold_temp(cold_t10);
        f[7] = hi as u8;
        f[8] = dec;
        f[9] = (self.hot_tenths / 10.0).round() as i8 as u8;
        f[10] = self.cold_output.round().clamp(0.0, 255.0) as u8;
        f[11] = self.wind_duty.round().clamp(0.0, 255.0) as u8;
        let rpm = self.fan_rpm.round().clamp(0.0, 9999.0) as u16;
        f[12] = (rpm / 100) as u8;
        f[13] = (rpm % 100) as u8;
        f[14] = if self.light_on { 0xFF } else { 0x00 };
        let mode_idx = self.mode.code().min(4) as usize;
        f[15] = LedEffect::ALL[self.led_current[mode_idx]].code();
        f[16] = self.quick_switch;
        self.fill_group_e_flags(&mut f, target);
        f
    }

    fn build_status_b9x(&self) -> [u8; NOTIFICATION_LEN] {
        let mut f = [0u8; NOTIFICATION_LEN];
        let (cold_sp, wind_sp, target) = self.current_params();
        f[0] = 0x13;
        f[1] = self.ip_type;
        f[2] = ((self.mode.code() & 0x0F) << 4) | (self.power_tier.code() & 0x0F);
        f[3] = cold_sp;
        f[4] = (wind_sp / 100) as u8;
        f[5] = (wind_sp % 100) as u8;
        f[6] = target;
        let cold_t10 = self.cold_tenths.round() as i16;
        let (hi, dec) = encode_cold_temp(cold_t10);
        f[7] = hi as u8;
        f[8] = dec;
        f[9] = (self.hot_tenths / 10.0).round() as i8 as u8;
        f[10] = self.cold_output.round().clamp(0.0, 255.0) as u8;
        f[11] = self.wind_duty.round().clamp(0.0, 255.0) as u8;
        let rpm = self.fan_rpm.round().clamp(0.0, 9999.0) as u16;
        f[12] = (rpm / 100) as u8;
        f[13] = (rpm % 100) as u8;
        f[14] = if self.light_on { 0xFF } else { 0x00 };
        let led_idx = self.led_current[self.mode.code() as usize];
        f[15] = LedEffect::ALL[led_idx].code();
        f[16] = self.quick_switch;
        self.fill_group_e_flags(&mut f, target);
        f
    }

    fn fill_group_e_flags(&self, f: &mut [u8; NOTIFICATION_LEN], _target: u8) {
        // bit0: effective user cold-protection switch (forced off during Freeze);
        // bit1: captured runningInMaxLevel hint.
        let mut flags = 0x02u8;
        if self.effective_cold_protection() {
            flags |= 0x01;
        }
        if self.timed_repeat {
            flags |= 0x04;
        }
        if self.timed_enabled && self.timed_remaining_secs > 0 {
            flags |= 0x08;
        }
        if self.hot_alarm_active() {
            flags |= 0x10;
        }
        if self.cold_alarm_active() {
            flags |= 0x20;
        }
        let (raw, in_seconds) = self.countdown_state();
        if in_seconds {
            flags |= 0x40;
        }
        if self.freeze_on {
            flags |= 0x80;
        }
        f[17] = flags;
        f[18] = (raw >> 8) as u8;
        f[19] = (raw & 0xFF) as u8;
    }

    // --- command application --------------------------------------------

    fn apply_command(&mut self, frame: &[u8]) {
        match frame[0] {
            0x10 => {
                self.light_on = frame[1] == 0xFF;
            }
            0x11 => {
                // B3 fan level (whitelist restricts to B3, 120..=255).
                self.powered_off = false;
                self.active_wind = frame[1] as u16;
            }
            0x12 => {
                // B3 cold level.
                self.powered_off = false;
                self.active_cold = frame[1];
            }
            0x20 => self.apply_mode_frame(frame),
            0x21 => match self.model.protocol_family() {
                ProtocolFamily::GroupB_B5 => self.apply_b5_smart(frame),
                ProtocolFamily::GroupC_B6 => self.apply_b6_smart(frame),
                ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9 => {
                    self.quick_switch = frame[1];
                }
                ProtocolFamily::GroupA_B3 => {}
            },
            0x22 => match self.model {
                CoolerModel::B9X => {
                    // 22 04 -> curve reply.
                    let mut payload = vec![0x22, 0x04];
                    payload.extend_from_slice(self.curve.levels());
                    self.schedule(payload);
                }
                CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                    self.apply_b5_manual(frame)
                }
                CoolerModel::B6 | CoolerModel::B6X => self.apply_b6_manual(frame),
                _ => {}
            },
            0x23 => match self.model {
                CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                    self.apply_b5_overclock(frame)
                }
                CoolerModel::B6 | CoolerModel::B6X => self.apply_b6_overclock(frame),
                _ => {}
            },
            0x24 => {
                let payload = vec![0x24, 0x55, 0x44, 0x33, 0x22, 0x11, 0x02];
                self.schedule(payload);
            }
            0x26 => {
                let on = frame[1] == 1;
                if on {
                    if self.power_tier.supports_overclock() {
                        self.freeze_on = true;
                        self.powered_off = false;
                        self.freeze_recover_ms = 0;
                    }
                } else if self.freeze_on {
                    self.freeze_on = false;
                    self.freeze_recover_ms = self.now_ms + 3000;
                    self.cold_output = 1.0;
                }
            }
            0x32 => {
                // Only 32 00 <0|1> reaches here (model whitelist enforces it).
                if frame.len() == 3 && frame[1] == 0x00 {
                    self.cold_protection_on = frame[2] == 1;
                }
            }
            0x40 => self.schedule_history(),
            0x50 => self.apply_led_frame(frame),
            0x51 => self.respond_led_query(frame[1]),
            0x52 => {
                if matches!(self.model, CoolerModel::B6 | CoolerModel::B6X) {
                    if frame.len() == 4 {
                        // `52 01 00 00` is the documented "off" frame
                        // (docs/protocol.md §5.13): any non-zero cold/wind
                        // parameter turns experimental mode on.
                        self.experimental_on =
                            frame[1] == 1 && (frame[2] != 0 || frame[3] != 0);
                    }
                    let value = if self.experimental_on { 230 } else { 0 };
                    self.schedule(vec![0x52, 0x00, value, 57]);
                }
                // B9X fw 0.3.0 and B7/B8X do not answer 0x52.
            }
            0x60 => {
                let repeat = frame[1] == 1;
                let enable = frame[2] == 1;
                let minutes = ((frame[3] as u16) << 8) | frame[4] as u16;
                self.timed_minutes = minutes;
                if enable {
                    self.timed_repeat = repeat;
                    self.timed_enabled = true;
                    self.timed_remaining_secs = minutes as u32 * 60;
                    self.powered_off = false;
                } else {
                    self.timed_repeat = false;
                    self.timed_enabled = false;
                    self.timed_remaining_secs = 0;
                }
            }
            0x61 => {
                let hi = (self.timed_minutes >> 8) as u8;
                let lo = (self.timed_minutes & 0xFF) as u8;
                let payload = vec![
                    0x61,
                    self.timed_repeat as u8,
                    self.timed_enabled as u8,
                    hi,
                    lo,
                ];
                self.schedule(payload);
            }
            0xA5 => {
                self.schedule(SAMPLE_HANDSHAKE_REPLY.to_vec());
            }
            _ => {}
        }
    }

    fn apply_mode_frame(&mut self, frame: &[u8]) {
        match self.model {
            CoolerModel::B9X => self.apply_mode_frame_b9x(frame),
            CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X => {
                self.apply_mode_frame_d(frame)
            }
            _ => {}
        }
    }

    fn model_smart_preset_for_target(&self, target: u8) -> Option<SmartPresetInfo> {
        self.model
            .capabilities(None)
            .smart_presets
            .iter()
            .copied()
            .find(|preset| preset.target_temp == target)
    }

    fn apply_mode_frame_d(&mut self, frame: &[u8]) {
        self.powered_off = false;
        let mode_code = frame[1];
        let Some(mode) = RunMode::from_code(mode_code) else {
            return;
        };
        let cold_oc = frame[2];
        let wind_oc = (frame[3] as u16) * 100 + frame[4] as u16;
        let target = frame[5];
        let cold = frame[6];
        let wind = (frame[7] as u16) * 100 + frame[8] as u16;
        let any_param = cold_oc != 0 || wind_oc != 0 || cold != 0 || wind != 0;
        self.mode = mode;

        if self.model == CoolerModel::B8X {
            if !any_param {
                if mode == RunMode::Smart {
                    if let Some(spec) = self.model_smart_preset_for_target(target) {
                        self.active_cold_oc = spec.cold_overclock;
                        self.active_wind_oc = spec.wind_overclock;
                        if self.power_tier != PowerTier::W10 {
                            self.active_cold = spec.cold_overclock;
                            self.active_wind = spec.wind_overclock;
                        } else {
                            self.active_cold = spec.cold;
                            self.active_wind = spec.wind;
                        }
                        self.active_target = spec.target_temp;
                    }
                } else if mode == RunMode::Expert {
                    if target != 0 {
                        self.active_target = target;
                    }
                } else {
                    self.active_target = 0;
                }
                return;
            }
            if cold_oc != 0 {
                self.active_cold_oc = cold_oc;
            }
            if wind_oc != 0 {
                self.active_wind_oc = wind_oc;
            }
            let prefer_oc = self.power_tier != PowerTier::W10;
            self.active_cold = if prefer_oc {
                if cold_oc != 0 {
                    cold_oc
                } else if cold != 0 {
                    cold
                } else {
                    self.active_cold
                }
            } else if cold != 0 {
                cold
            } else if cold_oc != 0 {
                cold_oc
            } else {
                self.active_cold
            };
            self.active_wind = if prefer_oc {
                if wind_oc != 0 {
                    wind_oc
                } else if wind != 0 {
                    wind
                } else {
                    self.active_wind
                }
            } else if wind != 0 {
                wind
            } else if wind_oc != 0 {
                wind_oc
            } else {
                self.active_wind
            };
            match mode {
                RunMode::Smart => self.active_target = target,
                RunMode::Expert => {
                    if target != 0 {
                        self.active_target = target;
                    }
                }
                _ => self.active_target = 0,
            }
        } else {
            // B7 / B7X: regular slot preferred; zero fields keep stored values.
            if !any_param {
                if mode == RunMode::Smart {
                    if let Some(spec) = self.model_smart_preset_for_target(target) {
                        self.active_cold = spec.cold;
                        self.active_wind = spec.wind;
                        self.active_target = spec.target_temp;
                        self.active_cold_oc = spec.cold_overclock;
                        self.active_wind_oc = spec.wind_overclock;
                    }
                } else if mode == RunMode::Expert {
                    if target != 0 {
                        self.active_target = target;
                    }
                } else {
                    self.active_target = 0;
                }
                return;
            }
            if cold_oc != 0 {
                self.active_cold_oc = cold_oc;
            }
            if wind_oc != 0 {
                self.active_wind_oc = wind_oc;
            }
            self.active_cold = if cold != 0 {
                cold
            } else if cold_oc != 0 {
                cold_oc
            } else {
                self.active_cold
            };
            self.active_wind = if wind != 0 {
                wind
            } else if wind_oc != 0 {
                wind_oc
            } else {
                self.active_wind
            };
            match mode {
                RunMode::Smart => self.active_target = target,
                RunMode::Expert => {
                    if target != 0 {
                        self.active_target = target;
                    }
                }
                _ => self.active_target = 0,
            }
        }
    }

    fn apply_mode_frame_b9x(&mut self, frame: &[u8]) {
        self.powered_off = false;
        if frame.len() == 11 {
            // Custom mode 4: 20 04 <L1..L9>.
            self.mode = RunMode::Custom;
            let levels: [u8; CUSTOM_CURVE_POINTS] = frame[2..11].try_into().expect("11-byte frame");
            if levels.iter().any(|&v| v != 0) {
                if let Ok(curve) = CustomCurve::new(levels) {
                    self.curve = curve;
                }
            }
            return;
        }
        let mode_code = frame[1];
        let cold_oc = frame[2];
        let wind_oc = (frame[3] as u16) * 100 + frame[4] as u16;
        let target = frame[5];
        let cold = frame[6];
        let wind = (frame[7] as u16) * 100 + frame[8] as u16;
        let any_param = cold_oc != 0 || wind_oc != 0 || cold != 0 || wind != 0;

        match RunMode::from_code(mode_code) {
            Some(RunMode::Smart) => {
                self.mode = RunMode::Smart;
                if !any_param {
                    // Target byte picks the preset: 0 = Max, 6 = Silent.
                    let preset = SmartPreset::from_target_byte(target).unwrap_or(SmartPreset::Silent);
                    self.smart = ModeParams {
                        cold: preset.cold_level(),
                        wind: preset.wind_level(),
                        target: preset.target_byte(),
                    };
                } else {
                    let use_cold = if cold != 0 { cold } else { cold_oc };
                    let use_wind = if wind != 0 { wind } else { wind_oc };
                    self.smart = ModeParams {
                        cold: use_cold,
                        wind: use_wind,
                        target,
                    };
                }
            }
            Some(RunMode::Fixed) => {
                self.mode = RunMode::Fixed;
                if any_param {
                    let use_cold = if cold != 0 { cold } else { cold_oc };
                    let use_wind = if wind != 0 { wind } else { wind_oc };
                    self.fixed = ModeParams {
                        cold: use_cold,
                        wind: use_wind,
                        target: 0,
                    };
                }
            }
            Some(RunMode::Expert) => {
                self.mode = RunMode::Expert;
                if any_param {
                    let use_cold = if cold_oc != 0 { cold_oc } else { cold };
                    let use_wind = if wind_oc != 0 { wind_oc } else { wind };
                    self.expert = ModeParams {
                        cold: use_cold,
                        wind: use_wind,
                        target,
                    };
                }
            }
            Some(RunMode::Overclock) => {
                self.mode = RunMode::Overclock;
                if any_param {
                    let use_cold = if cold_oc != 0 { cold_oc } else { cold };
                    let use_wind = if wind_oc != 0 { wind_oc } else { wind };
                    self.expert = ModeParams {
                        cold: use_cold,
                        wind: use_wind,
                        target,
                    };
                }
            }
            Some(RunMode::Custom) | None => {}
        }
    }

    fn apply_b5_smart(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Smart;
        self.active_target = frame[1];
        self.active_cold = frame[2];
        self.active_wind = frame[3] as u16;
        self.active_cold_oc = frame[4];
        self.active_wind_oc = frame[5] as u16;
    }

    fn apply_b5_manual(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Fixed;
        self.active_cold = frame[1];
        self.active_wind = frame[2] as u16;
        self.active_target = 0;
    }

    fn apply_b5_overclock(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Overclock;
        self.active_cold_oc = frame[1];
        self.active_wind_oc = frame[2] as u16;
        self.active_target = 0;
    }

    fn apply_b6_smart(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Smart;
        self.b6_mode_custom = frame[8] != 0;
        self.active_target = frame[1];
        self.active_cold = frame[2];
        self.active_wind = (frame[3] as u16) * 100 + frame[6] as u16;
        self.active_cold_oc = frame[4];
        self.active_wind_oc = (frame[5] as u16) * 100 + frame[7] as u16;
    }

    fn apply_b6_manual(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Fixed;
        self.b6_mode_custom = false;
        self.active_cold = frame[1];
        self.active_wind = (frame[2] as u16) * 100 + frame[3] as u16;
        self.active_target = 0;
    }

    fn apply_b6_overclock(&mut self, frame: &[u8]) {
        self.powered_off = false;
        self.mode = RunMode::Overclock;
        self.b6_mode_custom = false;
        self.active_cold_oc = frame[1];
        self.active_wind_oc = (frame[2] as u16) * 100 + frame[3] as u16;
        self.active_target = 0;
    }

    fn store_led(&mut self, mode_idx: usize, effect_idx: usize, mut config: LedConfig) {
        let ncolors = config.colors.len().min(8);
        config.colors.truncate(ncolors);
        self.led_modes[mode_idx][effect_idx] = config;
        self.led_current[mode_idx] = effect_idx;
    }

    fn apply_led_frame(&mut self, frame: &[u8]) {
        let Some(effect) = LedEffect::from_code(frame[1]) else {
            return;
        };
        let mode_idx = self.mode.code() as usize;
        let effect_idx = effect_index(effect);
        if frame[2..19].iter().all(|&b| b == 0) {
            // Select effect only: restore the stored settings for that effect.
            self.led_current[mode_idx] = effect_idx;
            return;
        }
        let speed = frame[2];
        let ncolors = frame[3];
        let pkt = frame[4];
        let brightness = frame[17];
        let color_mode = frame[18];
        let count = if pkt == 1 {
            (ncolors as usize).min(LED_COLORS_PER_FRAME)
        } else {
            (ncolors as usize).saturating_sub(LED_COLORS_PER_FRAME)
        };
        let mut colors = Vec::with_capacity(count);
        for i in 0..count {
            let base = 5 + 3 * i;
            colors.push([frame[base], frame[base + 1], frame[base + 2]]);
        }
        if pkt == 1 {
            if ncolors as usize <= LED_COLORS_PER_FRAME {
                self.pending_led = None;
                self.store_led(
                    mode_idx,
                    effect_idx,
                    LedConfig {
                        effect,
                        speed,
                        colors,
                        brightness,
                        color_mode,
                    },
                );
            } else {
                self.pending_led = Some(PendingLedWrite {
                    mode_idx,
                    effect_idx,
                    effect,
                    speed,
                    ncolors,
                    colors,
                    brightness,
                    color_mode,
                });
            }
        } else if let Some(pending) = self.pending_led.take() {
            if pending.effect == effect && pending.ncolors == ncolors {
                let mut all = pending.colors;
                all.extend(colors);
                self.store_led(
                    pending.mode_idx,
                    pending.effect_idx,
                    LedConfig {
                        effect,
                        speed: pending.speed,
                        colors: all,
                        brightness: pending.brightness,
                        color_mode: pending.color_mode,
                    },
                );
            }
        }
    }

    fn respond_led_query(&mut self, effect_code: u8) {
        let mode_idx = self.mode.code() as usize;
        let idx = if effect_code == 0 {
            self.led_current[mode_idx]
        } else {
            match LedEffect::from_code(effect_code) {
                Some(effect) => effect_index(effect),
                None => self.led_current[mode_idx],
            }
        };
        let config = self.led_modes[mode_idx][idx].clone();
        let frames = led_reply_frames(&config);
        for (i, frame) in frames.into_iter().enumerate() {
            let t = self.now_ms;
            self.schedule_at(t, RESPONSE_DELAY_MS + i as u64 * 10, frame);
        }
    }

    fn schedule_history(&mut self) {
        let total = self.history.len();
        let t = self.now_ms;
        let hi = (total / 100) as u8;
        let lo = (total % 100) as u8;
        self.schedule_at(t, RESPONSE_DELAY_MS, vec![0x41, hi, lo]);
        let pages = total.div_ceil(TempHistory::SAMPLES_PER_PAGE);
        for page in 0..pages {
            let mut payload = Vec::with_capacity(2 + TempHistory::SAMPLES_PER_PAGE);
            payload.push(0x40);
            payload.push(page as u8);
            for i in 0..TempHistory::SAMPLES_PER_PAGE {
                let sample = self
                    .history
                    .get(page * TempHistory::SAMPLES_PER_PAGE + i)
                    .copied()
                    .unwrap_or(0);
                payload.push(sample as u8);
            }
            self.schedule_at(t, RESPONSE_DELAY_MS + 10 + page as u64 * 10, payload);
        }
        self.schedule_at(t, RESPONSE_DELAY_MS + 10 + pages as u64 * 10, vec![0x42]);
    }
}

/// Build the one or two `0x51` reply frames for a stored LED configuration.
///
/// Response layout matches the write layout with `[19] = 0` and `[18] = 1` for
/// normal effects or `1`/`2` for Rhythm.
pub fn led_reply_frames(config: &LedConfig) -> Vec<Vec<u8>> {
    let total = config.colors.len().clamp(1, 8);
    let colors = &config.colors[..config.colors.len().min(total)];
    let mut frames = Vec::new();
    let chunks: Vec<&[Rgb]> = colors.chunks(LED_COLORS_PER_FRAME).collect();
    let chunks: Vec<&[Rgb]> = if chunks.is_empty() {
        vec![&[][..]]
    } else {
        chunks
    };
    for (i, chunk) in chunks.iter().enumerate() {
        let mut f = vec![0u8; LED_FRAME_LEN];
        f[0] = 0x51;
        f[1] = config.effect.code();
        f[2] = config.speed;
        f[3] = total as u8;
        f[4] = (i + 1) as u8;
        for (j, rgb) in chunk.iter().enumerate() {
            let base = 5 + 3 * j;
            f[base] = rgb[0];
            f[base + 1] = rgb[1];
            f[base + 2] = rgb[2];
        }
        f[17] = config.brightness;
        f[18] = if config.effect == LedEffect::Rhythm {
            config.color_mode
        } else {
            1
        };
        f[19] = 0;
        frames.push(f);
    }
    frames
}
