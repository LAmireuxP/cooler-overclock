//! Pure-Rust business core for `libb9x_core.so`.
//!
//! [`SessionManager`] maps opaque positive handles (`i64`) to [`ManagedSession`]s.
//! Each session owns a `b9x_protocol::B9xSession`; demo-mode sessions also own
//! a `b9x_protocol::Simulator` and run a real closed loop on every
//! [`ManagedSession::tick_json`]:
//!
//! 1. queued outbound frames are handed to the simulator (and treated as
//!    successfully written), and
//! 2. every simulator notification (replies and the 1 Hz `0x13` status frame)
//!    is fed back into `B9xSession::handle_notification`.
//!
//! All device commands go through `b9x_protocol`'s safe whitelist and
//! per-model capability checks (`ModelAction`, `Frame::parse_for`,
//! `B9xSession::send_action`, `set_led_config`, `set_expert_full`, …); this
//! module never constructs arbitrary bytes outside those validators.

use std::collections::HashMap;
use std::sync::{Mutex, MutexGuard, OnceLock};

use b9x_protocol::{
    CoolerCapabilities, CoolerModel, CustomCurve, FixedPreset, Frame, IpVariant, LedCapability,
    LedConfig, LedEffect, ModelAction, PowerTier, PowerTierMode, ProtocolFamily, RunMode,
    Simulator, SpeedLevel, B9xSession,
};
use serde::Serialize;
use serde_json::{Map, Value};

// ---------------------------------------------------------------------------
// Model metadata helpers
// ---------------------------------------------------------------------------

/// Contract model code (`b5pro` / `b5x` are distinct; the APK deviceCode `b5p`
/// is accepted when parsing but never emitted).
pub fn model_code(model: CoolerModel) -> &'static str {
    match model {
        CoolerModel::B3 => "b3",
        CoolerModel::B5 => "b5",
        CoolerModel::B5Pro => "b5pro",
        CoolerModel::B5X => "b5x",
        CoolerModel::B6 => "b6",
        CoolerModel::B6X => "b6x",
        CoolerModel::B7 => "b7",
        CoolerModel::B7X => "b7x",
        CoolerModel::B8X => "b8x",
        CoolerModel::B9X => "b9x",
    }
}

/// Parse a contract model code (case-insensitive, surrounding whitespace
/// ignored). Compatible with the official APK deviceCode `b5p` (mapped to
/// B5Pro) as well as `b5pro` and `b5x`.
pub fn parse_model_code(code: &str) -> Option<CoolerModel> {
    let normalized = code.trim().to_ascii_lowercase();
    match normalized.as_str() {
        "b3" => Some(CoolerModel::B3),
        "b5" => Some(CoolerModel::B5),
        "b5pro" | "b5p" | "b5_pro" | "b5 pro" => Some(CoolerModel::B5Pro),
        "b5x" => Some(CoolerModel::B5X),
        "b6" => Some(CoolerModel::B6),
        "b6x" => Some(CoolerModel::B6X),
        "b7" => Some(CoolerModel::B7),
        "b7x" => Some(CoolerModel::B7X),
        "b8x" => Some(CoolerModel::B8X),
        "b9x" => Some(CoolerModel::B9X),
        _ => None,
    }
}

/// Short display label used by the UI (`B5 Pro` for B5Pro).
pub fn short_name(model: CoolerModel) -> &'static str {
    match model {
        CoolerModel::B3 => "B3",
        CoolerModel::B5 => "B5",
        CoolerModel::B5Pro => "B5 Pro",
        CoolerModel::B5X => "B5X",
        CoolerModel::B6 => "B6",
        CoolerModel::B6X => "B6X",
        CoolerModel::B7 => "B7",
        CoolerModel::B7X => "B7X",
        CoolerModel::B8X => "B8X",
        CoolerModel::B9X => "B9X",
    }
}

fn family_name(family: ProtocolFamily) -> &'static str {
    match family {
        ProtocolFamily::GroupA_B3 => "GroupA_B3",
        ProtocolFamily::GroupB_B5 => "GroupB_B5",
        ProtocolFamily::GroupC_B6 => "GroupC_B6",
        ProtocolFamily::GroupD_B7 => "GroupD_B7",
        ProtocolFamily::GroupE_B8_B9 => "GroupE_B8_B9",
    }
}

fn power_tier_mode_name(mode: PowerTierMode) -> &'static str {
    match mode {
        PowerTierMode::None => "none",
        PowerTierMode::OverclockBool => "overclockBool",
        PowerTierMode::ThreeTier10_20_30W => "threeTier10_20_30W",
    }
}

fn led_capability_name(cap: LedCapability) -> &'static str {
    match cap {
        LedCapability::None => "none",
        LedCapability::SwitchOnly => "switchOnly",
        LedCapability::EffectsNoColor => "effectsNoColor",
        LedCapability::FullEffects => "fullEffects",
    }
}

fn mode_tabs_for(model: CoolerModel) -> (&'static [&'static str], &'static [i32]) {
    match model {
        CoolerModel::B3 => (&["风扇"], &[0]),
        CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
            (&["智能", "手动", "超频"], &[0, 1, 2])
        }
        CoolerModel::B6 | CoolerModel::B6X => (&["智能", "固定"], &[0, 1]),
        CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X => {
            (&["智能", "固定", "专家"], &[0, 1, 3])
        }
        CoolerModel::B9X => (&["智能", "固定", "自由", "专家"], &[0, 1, 4, 3]),
    }
}

fn variant_name(model: CoolerModel, ip_type: u8) -> String {
    match model {
        CoolerModel::B9X => match IpVariant::from_code(ip_type) {
            Some(IpVariant::Standard) => "标准版".to_string(),
            Some(variant) => variant.display_name().to_string(),
            None => format!("定制款 #{ip_type}"),
        },
        CoolerModel::B6X | CoolerModel::B7X | CoolerModel::B8X => {
            if ip_type == 0 {
                "标准版".to_string()
            } else {
                format!("联名款 #{ip_type}")
            }
        }
        _ => "标准版".to_string(),
    }
}

fn uppercase_hex(bytes: &[u8]) -> String {
    use std::fmt::Write as _;
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        // Writing into a String is infallible.
        let _ = write!(out, "{b:02X}");
    }
    out
}

fn hex_color(rgb: &[u8; 3]) -> String {
    use std::fmt::Write as _;
    let mut out = String::with_capacity(7);
    out.push('#');
    let _ = write!(out, "{:02X}{:02X}{:02X}", rgb[0], rgb[1], rgb[2]);
    out
}

// ---------------------------------------------------------------------------
// JSON models (serialized with camelCase keys)
// ---------------------------------------------------------------------------

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct ModelInfoJson {
    model_code: &'static str,
    bt_name: &'static str,
    display_name: &'static str,
    short_name: &'static str,
    family: &'static str,
}

fn model_info_json(model: CoolerModel) -> ModelInfoJson {
    ModelInfoJson {
        model_code: model_code(model),
        bt_name: model.bt_name(),
        display_name: model.display_name(),
        short_name: short_name(model),
        family: family_name(model.protocol_family()),
    }
}

/// JSON array with all ten cooler models (in `CoolerModel::ALL` order).
pub fn list_all_models_json() -> String {
    let list: Vec<ModelInfoJson> = CoolerModel::ALL.iter().copied().map(model_info_json).collect();
    serde_json::to_string(&list).unwrap_or_else(|_| "[]".to_string())
}

/// Exact official Bluetooth-name match with `rssi > -90`; returns the model
/// object JSON or an empty string when the device is not a supported cooler
/// or the signal is too weak.
pub fn match_device_json(bt_name: &str, rssi: i32) -> String {
    if rssi <= -90 {
        return String::new();
    }
    match CoolerModel::from_bt_name(bt_name) {
        Some(model) => serde_json::to_string(&model_info_json(model)).unwrap_or_default(),
        None => String::new(),
    }
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct LedConfigJson {
    effect: i32,
    effect_name: String,
    speed: i32,
    speed_level: String,
    brightness: i32,
    color_mode: i32,
    colors: Vec<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct TimedShutdownJson {
    repeat: bool,
    enabled: bool,
    /// Total duration in minutes (`hour * 60 + minute`).
    minutes: i32,
    hours: i32,
    minute: i32,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct SmartPresetJson {
    index: i32,
    name: String,
    name_en: String,
    target_temp: i32,
    wind: i32,
    cold: i32,
    wind_overclock: i32,
    cold_overclock: i32,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct FixedPresetJson {
    index: i32,
    name: String,
    name_en: String,
    cold: i32,
    wind: Option<i32>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct LedEffectJson {
    id: i32,
    name: String,
    min_colors: i32,
    max_colors: i32,
    supports_speed: bool,
    supports_color_mode: bool,
    editable_colors: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct ColdIntensityThresholdsJson {
    weak_max: i32,
    medium_max: i32,
    strong_max: i32,
    weak_inclusive: bool,
    medium_inclusive: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct CapabilitiesJson {
    model_code: String,
    short_name: String,
    display_name: String,
    smart_presets: Vec<SmartPresetJson>,
    fixed_presets: Vec<FixedPresetJson>,
    cold_presets: Vec<i32>,
    mode_tabs: Vec<String>,
    mode_tab_run_modes: Vec<i32>,
    fan_min: i32,
    fan_max: i32,
    fan_step: i32,
    fan_slider: bool,
    fixed_supported: bool,
    voltage_semantics: bool,
    fixed_is_overclock: bool,
    supports_overclock_mode: bool,
    regular_cold: Option<i32>,
    overclock_cold: Option<i32>,
    overclock_wind: Option<i32>,
    overclock_cold_values: Vec<i32>,
    fixed_description: String,
    expert_target_min: Option<i32>,
    expert_target_max: Option<i32>,
    expert_wind_min: Option<i32>,
    expert_wind_max: Option<i32>,
    expert_cold_max: Option<i32>,
    supports_smart: bool,
    supports_custom_curve: bool,
    custom_curve_points: Option<i32>,
    supports_expert: bool,
    supports_quick_switch: bool,
    supports_timed_shutdown: bool,
    supports_freeze: bool,
    supports_protection_switch: bool,
    supports_protection_alerts: bool,
    supports_led_switch: bool,
    supports_temp_history: bool,
    supports_experimental_mode: bool,
    supports_experimental_set: bool,
    power_tier_mode: String,
    led_capability: String,
    led_configurable: bool,
    led_editable_colors: bool,
    led_smart_control_dynamic: bool,
    led_always_on_min_firmware: Option<String>,
    led_effects_for_current_mode: Vec<LedEffectJson>,
    cold_intensity_thresholds: ColdIntensityThresholdsJson,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct SnapshotJson {
    model_code: String,
    short_name: String,
    display_name: String,
    variant_name: String,
    demo_mode: bool,
    connected: bool,
    firmware: String,
    mac: String,
    uuid: String,
    uuid_bytes: Vec<i32>,
    has_status: bool,
    cold_temp_c: f64,
    hot_temp_c: i32,
    fan_rpm: i32,
    wind_setpoint: i32,
    cold_level: i32,
    cold_level_overclock: i32,
    wind_level_overclock: i32,
    cold_output: i32,
    cold_intensity: String,
    power_tier: i32,
    power_tier_mode: String,
    overclock_usable: bool,
    run_mode: i32,
    target_temp: i32,
    light_on: bool,
    led_effect: i32,
    led_effect_name: String,
    quick_switch_mode: i32,
    cold_protection_on: bool,
    hot_alarm: bool,
    cold_alarm: bool,
    freeze_on: bool,
    timed_running: bool,
    timed_repeat: bool,
    countdown_raw: i32,
    countdown_in_seconds: bool,
    led_config: Option<LedConfigJson>,
    custom_curve: Vec<i32>,
    timed_shutdown: Option<TimedShutdownJson>,
    temp_history: Vec<i32>,
    capabilities: CapabilitiesJson,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct TickJson {
    outbound_hex: Vec<String>,
    snapshot: SnapshotJson,
}

fn build_capabilities(model: CoolerModel, caps: &CoolerCapabilities, run_mode: RunMode) -> CapabilitiesJson {
    let smart_presets = caps
        .smart_presets
        .iter()
        .enumerate()
        .map(|(index, preset)| SmartPresetJson {
            index: index as i32,
            name: preset.name_zh.to_string(),
            name_en: preset.name_en.to_string(),
            target_temp: preset.target_temp as i32,
            wind: preset.wind as i32,
            cold: preset.cold as i32,
            wind_overclock: preset.wind_overclock as i32,
            cold_overclock: preset.cold_overclock as i32,
        })
        .collect();
    let fixed_presets = caps
        .fixed
        .presets
        .iter()
        .enumerate()
        .map(|(index, preset)| FixedPresetJson {
            index: index as i32,
            name: preset.name_zh.to_string(),
            name_en: preset.name_en.to_string(),
            cold: preset.cold as i32,
            wind: preset.wind.map(|w| w as i32),
        })
        .collect();
    let (tabs, tab_modes) = mode_tabs_for(model);
    let expert = caps.expert;
    let effects = caps
        .led_effects(run_mode.code())
        .into_iter()
        .map(|effect| {
            let (min_colors, max_colors) = effect.color_range().unwrap_or((0, 0));
            LedEffectJson {
                id: effect.code() as i32,
                name: effect.name_zh().to_string(),
                min_colors: min_colors as i32,
                max_colors: max_colors as i32,
                supports_speed: effect.supports_speed(),
                supports_color_mode: effect.supports_color_mode(),
                editable_colors: caps.led.editable_colors && effect.colors_configurable(),
            }
        })
        .collect();
    let thresholds = caps.cold_intensity_thresholds;
    CapabilitiesJson {
        model_code: model_code(model).to_string(),
        short_name: short_name(model).to_string(),
        display_name: model.display_name().to_string(),
        smart_presets,
        fixed_presets,
        cold_presets: caps.fixed.cold_presets.iter().map(|&v| v as i32).collect(),
        mode_tabs: tabs.iter().map(|s| s.to_string()).collect(),
        mode_tab_run_modes: tab_modes.to_vec(),
        fan_min: caps.fixed.fan_min as i32,
        fan_max: caps.fixed.fan_max as i32,
        fan_step: caps.fixed.fan_step as i32,
        fan_slider: caps.fixed.fan_slider,
        fixed_supported: caps.fixed.supported,
        voltage_semantics: caps.fixed.voltage_semantics,
        fixed_is_overclock: caps.fixed.fixed_is_overclock,
        supports_overclock_mode: caps.fixed.supports_overclock_mode,
        regular_cold: caps.fixed.regular_cold.map(|v| v as i32),
        overclock_cold: caps.fixed.overclock_cold.map(|v| v as i32),
        overclock_wind: caps.fixed.overclock_wind.map(|v| v as i32),
        overclock_cold_values: caps
            .fixed
            .overclock_cold_values
            .iter()
            .map(|&v| v as i32)
            .collect(),
        fixed_description: caps.fixed.description.to_string(),
        expert_target_min: expert.map(|e| e.target_min as i32),
        expert_target_max: expert.map(|e| e.target_max as i32),
        expert_wind_min: expert.map(|e| e.wind_min as i32),
        expert_wind_max: expert.map(|e| e.wind_max as i32),
        expert_cold_max: expert.map(|e| e.cold_max as i32),
        supports_smart: caps.supports_smart,
        supports_custom_curve: caps.supports_custom_curve,
        custom_curve_points: caps.custom_curve_points.map(|v| v as i32),
        supports_expert: caps.supports_expert_mode,
        supports_quick_switch: caps.supports_quick_switch,
        supports_timed_shutdown: caps.supports_timed_shutdown,
        supports_freeze: caps.supports_freeze,
        supports_protection_switch: caps.supports_protection_switch,
        supports_protection_alerts: caps.supports_protection_alerts,
        supports_led_switch: caps.supports_led_switch,
        supports_temp_history: caps.supports_temp_history,
        supports_experimental_mode: caps.supports_experimental_mode,
        supports_experimental_set: caps.supports_experimental_set,
        power_tier_mode: power_tier_mode_name(caps.power_tier_mode).to_string(),
        led_capability: led_capability_name(caps.led.support).to_string(),
        led_configurable: caps.led.configurable,
        led_editable_colors: caps.led.editable_colors,
        led_smart_control_dynamic: caps.led.smart_control_dynamic,
        led_always_on_min_firmware: caps.led.always_on_min_firmware.map(|s| s.to_string()),
        led_effects_for_current_mode: effects,
        cold_intensity_thresholds: ColdIntensityThresholdsJson {
            weak_max: thresholds.weak_max as i32,
            medium_max: thresholds.medium_max as i32,
            strong_max: thresholds.strong_max as i32,
            weak_inclusive: thresholds.weak_inclusive,
            medium_inclusive: thresholds.medium_inclusive,
        },
    }
}

// ---------------------------------------------------------------------------
// ManagedSession
// ---------------------------------------------------------------------------

/// One active session (real BLE or closed-loop demo) behind an opaque handle.
#[derive(Debug)]
pub struct ManagedSession {
    /// Opaque handle (> 0).
    pub handle: i64,
    /// Current cooler model.
    pub model: CoolerModel,
    /// Whether the offline simulator is wired into this session.
    pub demo_mode: bool,
    /// Simulated power-supply tier (demo mode only).
    pub power_tier: PowerTier,
    /// Protocol session (serial queue + aggregated state).
    pub session: B9xSession,
    simulator: Option<Simulator>,
    /// Raw caller clock of the previous tick (`None` before the first tick or
    /// after a demo-model rebuild), used to accumulate deltas.
    last_raw_ms: Option<u64>,
    /// Accumulated local simulator/session time, starting at 0 on the first
    /// tick (or after a demo-model rebuild), making the core independent of
    /// `SystemClock.elapsedRealtime()` magnitudes.
    last_local_ms: u64,
}

impl ManagedSession {
    fn new(handle: i64, model: CoolerModel, demo_mode: bool) -> ManagedSession {
        let simulator = if demo_mode {
            Some(Simulator::new_for(model))
        } else {
            None
        };
        ManagedSession {
            handle,
            model,
            demo_mode,
            power_tier: PowerTier::W30,
            session: B9xSession::new_for(model),
            simulator,
            last_raw_ms: None,
            last_local_ms: 0,
        }
    }

    /// Local (normalized) clock value of the last event.
    pub fn local_now_ms(&self) -> u64 {
        self.last_local_ms
    }

    /// Switch the demo model and supply tier (`0` = 10 W, `1` = 20 W,
    /// `2` = 30 W), rebuilding the simulator and session state immediately.
    /// A connected session is re-established (init sequence re-queued and
    /// firmware push replayed); the local clock restarts at 0.
    pub fn set_demo_model(&mut self, model: CoolerModel, power_tier: i32) {
        let tier = match power_tier {
            0 => PowerTier::W10,
            1 => PowerTier::W20,
            _ => PowerTier::W30,
        };
        let was_connected = self.session.state.connected;
        self.model = model;
        self.demo_mode = true;
        self.power_tier = tier;
        self.session = B9xSession::new_for(model);
        let mut sim = Simulator::new_for(model);
        sim.set_power_tier(tier);
        self.last_raw_ms = None;
        self.last_local_ms = 0;
        if was_connected {
            self.session.on_connected(0);
            let notes = sim.on_connect(0);
            for note in notes {
                let _ = self.session.handle_notification(&note, 0);
            }
        }
        self.simulator = Some(sim);
    }

    /// Link established: queue the per-model init sequence and, in demo mode,
    /// start the simulator (the firmware push is fed back into the session).
    pub fn on_connected(&mut self) {
        let local = self.last_local_ms;
        self.session.on_connected(local);
        if let Some(sim) = self.simulator.as_mut() {
            let notes = sim.on_connect(local);
            for note in notes {
                let _ = self.session.handle_notification(&note, local);
            }
        }
    }

    /// Link dropped: clear the queue and per-connection state, and stop the
    /// demo simulator's Freeze plus any unsent simulated replies.
    pub fn on_disconnected(&mut self) {
        self.session.on_disconnected();
        if let Some(sim) = self.simulator.as_mut() {
            sim.on_disconnect();
        }
    }

    /// Feed one FFE4 notification (raw bytes).
    pub fn on_notify(&mut self, bytes: &[u8]) {
        if bytes.is_empty() {
            return;
        }
        let local = self.last_local_ms;
        let _ = self.session.handle_notification(bytes, local);
    }

    /// Report a GATT write result (`0` = success).
    pub fn on_write_done(&mut self, status: i32) {
        let local = self.last_local_ms;
        if status == 0 {
            self.session.on_write_complete(local);
        } else {
            self.session.on_write_failed(local);
        }
    }

    /// Dispatch one action JSON. Returns an empty string on success or a
    /// Chinese error reason on rejection.
    pub fn send_action_json(&mut self, action_json: &str) -> String {
        if !self.session.state.connected {
            return "设备未连接".to_string();
        }
        match self.dispatch_action(action_json) {
            Ok(()) => String::new(),
            Err(error) => error,
        }
    }

    fn send_model_action(&mut self, action: ModelAction) -> Result<(), String> {
        self.session
            .send_action(action)
            .map_err(|e| format!("操作被协议安全校验拒绝：{e}"))
    }

    fn dispatch_action(&mut self, action_json: &str) -> Result<(), String> {
        let value: Value = serde_json::from_str(action_json)
            .map_err(|e| format!("动作 JSON 解析失败：{e}"))?;
        let map = value
            .as_object()
            .ok_or_else(|| "动作 JSON 必须是一个对象".to_string())?;
        let action_type = map
            .get("type")
            .and_then(Value::as_str)
            .ok_or_else(|| "缺少操作类型字段：type".to_string())?;

        match action_type {
            "setSmartPreset" => {
                let index_raw = req_i64(map, "index")?;
                let index = parse_index(index_raw, "智能预设")?;
                let caps = self.session.capabilities();
                let preset = caps.smart_presets.get(index).copied().ok_or_else(|| {
                    format!(
                        "{} 没有索引为 {} 的智能预设（共 {} 个）",
                        self.model.display_name(),
                        index_raw,
                        caps.smart_presets.len()
                    )
                })?;
                self.send_model_action(ModelAction::SmartPreset(preset))
            }
            "setFixedPreset" => {
                let index_raw = req_i64(map, "index")?;
                let index = parse_index(index_raw, "固定预设")?;
                match self.model {
                    CoolerModel::B8X | CoolerModel::B9X => {
                        let preset = FixedPreset::ALL.get(index).copied().ok_or_else(|| {
                            format!("固定预设索引 {} 超出范围（0..2）", index_raw)
                        })?;
                        self.send_model_action(ModelAction::FixedPreset(preset))
                    }
                    CoolerModel::B7 | CoolerModel::B7X => {
                        let caps = self.session.capabilities();
                        let spec = caps.fixed.presets.get(index).ok_or_else(|| {
                            format!(
                                "{} 没有索引为 {} 的固定预设（共 {} 个）",
                                self.model.display_name(),
                                index_raw,
                                caps.fixed.presets.len()
                            )
                        })?;
                        self.send_model_action(ModelAction::B7Fixed {
                            cold: Some(spec.cold),
                            wind: None,
                        })
                    }
                    _ => Err(format!("{} 不支持固定预设", self.model.display_name())),
                }
            }
            "setFixedManual" => {
                let cold = req_i64(map, "cold")?;
                let wind = req_i64(map, "wind")?;
                let cold_u8 = u8::try_from(cold)
                    .map_err(|_| format!("字段 cold 超出 0..255 范围：{cold}"))?;
                let wind_u16 = u16::try_from(wind)
                    .map_err(|_| format!("字段 wind 超出 0..65535 范围：{wind}"))?;
                match self.model {
                    CoolerModel::B9X | CoolerModel::B8X => {
                        let caps = self.session.capabilities();
                        if !caps.fixed.supported {
                            return Err(format!("{} 不支持固定手动模式", self.model.display_name()));
                        }
                        // Reject values whose hundreds byte would not fit in
                        // `u8` before any cast (e.g. 29600/30100 must not wrap
                        // into a valid-looking 2-byte RPM value).
                        let hi = u8::try_from(wind_u16 / 100).map_err(|_| {
                            format!("字段 wind 超出 0..=25500 范围：{wind_u16}")
                        })?;
                        if wind_u16 > 25_500 {
                            return Err(format!(
                                "字段 wind 超出 0..=25500 范围：{wind_u16}"
                            ));
                        }
                        let lo = u8::try_from(wind_u16 % 100).map_err(|_| {
                            format!("字段 wind 超出 0..=25500 范围：{wind_u16}")
                        })?;
                        let bytes = [0x20u8, 0x01, cold_u8, hi, lo, 0x00, cold_u8, hi, lo];
                        let frame = Frame::parse_for(self.model, bytes)
                            .map_err(|e| format!("操作被协议安全校验拒绝：{e}"))?;
                        self.session.enqueue_frame(frame);
                        Ok(())
                    }
                    CoolerModel::B7 | CoolerModel::B7X => self.send_model_action(ModelAction::B7Fixed {
                        cold: Some(cold_u8),
                        wind: Some(wind_u16),
                    }),
                    CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X
                    | CoolerModel::B6 | CoolerModel::B6X => {
                        self.send_model_action(ModelAction::Manual {
                            cold: cold_u8 as u16,
                            wind: wind_u16,
                        })
                    }
                    CoolerModel::B3 => {
                        Err("B3 不支持固定手动模式，请使用 setB3Fan".to_string())
                    }
                }
            }
            "setB3Fan" => {
                let level = req_u8(map, "level")?;
                self.send_model_action(ModelAction::B3Fan(level))
            }
            "setB5Manual" => {
                let wind = req_i64(map, "wind")?;
                let wind = u16::try_from(wind)
                    .map_err(|_| format!("字段 wind 超出范围：{wind}"))?;
                self.send_model_action(ModelAction::Manual { cold: 115, wind })
            }
            "setB5Overclock" => {
                let caps = self.session.capabilities();
                let allowed = caps.fixed.overclock_cold_values;
                let cold = match map.get("cold") {
                    None | Some(Value::Null) => caps.fixed.overclock_cold.unwrap_or(173),
                    Some(value) => {
                        let n = value
                            .as_i64()
                            .ok_or_else(|| "字段 cold 必须是整数".to_string())?;
                        let cold_u8 = u8::try_from(n).map_err(|_| {
                            format!("冷量档 {n} 超出范围（可选：{allowed:?}）")
                        })?;
                        if !allowed.contains(&cold_u8) {
                            return Err(format!(
                                "冷量档 {n} 不被支持（可选：{allowed:?}）"
                            ));
                        }
                        cold_u8
                    }
                };
                let wind = caps.fixed.overclock_wind.unwrap_or(134);
                self.send_model_action(ModelAction::FixedOverclock {
                    cold: cold as u16,
                    wind,
                })
            }
            "setB6Overclock" => {
                let wind = req_i64(map, "wind")?;
                let wind = u16::try_from(wind)
                    .map_err(|_| format!("字段 wind 超出范围：{wind}"))?;
                let overclock = opt_bool(map, "overclock", true)?;
                if overclock {
                    let cold = if wind >= 5500 { 200 } else { 178 };
                    self.send_model_action(ModelAction::FixedOverclock { cold, wind })
                } else {
                    self.send_model_action(ModelAction::Manual { cold: 125, wind })
                }
            }
            "setCustomCurve" => {
                let levels_value = map
                    .get("levels")
                    .ok_or_else(|| "缺少必需字段：levels".to_string())?;
                let array = levels_value
                    .as_array()
                    .ok_or_else(|| "字段 levels 必须是包含 9 个整数的数组".to_string())?;
                if array.len() != 9 {
                    return Err(format!("曲线必须包含 9 个档位，实际 {} 个", array.len()));
                }
                let mut levels = [0u8; 9];
                for (i, value) in array.iter().enumerate() {
                    let n = value
                        .as_i64()
                        .ok_or_else(|| format!("曲线第 {} 个档位必须是整数", i + 1))?;
                    levels[i] = u8::try_from(n)
                        .map_err(|_| format!("曲线第 {} 个档位超出范围：{n}", i + 1))?;
                }
                let curve =
                    CustomCurve::new(levels).map_err(|e| format!("曲线档位无效：{e}"))?;
                self.send_model_action(ModelAction::CustomCurve(curve))
            }
            "setExpert" => {
                let target = req_i64(map, "target")?;
                let wind = req_i64(map, "wind")?;
                let caps = self.session.capabilities();
                let info = caps.expert.ok_or_else(|| {
                    format!("{} 不支持专家模式", self.model.display_name())
                })?;
                let target_u8 = u8::try_from(target)
                    .ok()
                    .filter(|t| (info.target_min..=info.target_max).contains(t))
                    .ok_or_else(|| {
                        format!(
                            "专家目标温度 {target}℃ 超出范围 {}..={}℃",
                            info.target_min, info.target_max
                        )
                    })?;
                let wind_u16 = u16::try_from(wind)
                    .ok()
                    .filter(|w| (info.wind_min..=info.wind_max).contains(w))
                    .ok_or_else(|| {
                        format!(
                            "专家风速上限 {wind} RPM 超出范围 {}..={}",
                            info.wind_min, info.wind_max
                        )
                    })?;
                let cold = match map.get("cold") {
                    None | Some(Value::Null) => info.cold_max,
                    Some(value) => {
                        let n = value
                            .as_i64()
                            .ok_or_else(|| "字段 cold 必须是整数".to_string())?;
                        u8::try_from(n)
                            .ok()
                            .filter(|c| *c >= 1 && *c <= info.cold_max)
                            .ok_or_else(|| {
                                format!("专家制冷上限 {n} 超出范围 1..={}", info.cold_max)
                            })?
                    }
                };
                match self.model {
                    CoolerModel::B9X => {
                        if cold == info.cold_max {
                            self.send_model_action(ModelAction::Expert {
                                target_temp: target_u8,
                                wind_max: wind_u16,
                            })
                        } else {
                            self.session
                                .set_expert_full(target_u8, wind_u16, cold)
                                .map_err(|e| format!("操作被协议安全校验拒绝：{e}"))
                        }
                    }
                    CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X => {
                        if cold != info.cold_max {
                            return Err(format!(
                                "{} 专家模式制冷上限固定为 {}（收到 {cold}）",
                                self.model.display_name(),
                                info.cold_max
                            ));
                        }
                        self.send_model_action(ModelAction::Expert {
                            target_temp: target_u8,
                            wind_max: wind_u16,
                        })
                    }
                    _ => Err(format!("{} 不支持专家模式", self.model.display_name())),
                }
            }
            "setQuickSwitch" => {
                let mode_value = req_i64(map, "mode")?;
                let mode_code = u8::try_from(mode_value)
                    .map_err(|_| format!("快捷切换模式值无效：{mode_value}"))?;
                let mode = RunMode::from_code(mode_code).ok_or_else(|| {
                    format!("快捷切换模式值无效：{mode_value}（0 智能 / 1 固定 / 4 自由）")
                })?;
                self.send_model_action(ModelAction::QuickSwitch(mode))
            }
            "setFreeze" => {
                let enabled = req_bool(map, "enabled")?;
                if enabled {
                    let caps = self.session.capabilities();
                    if !caps.supports_freeze {
                        return Err(format!(
                            "{} 当前型号或固件不支持超频结冰体验（需 B8X 固件 ≥0.3.1 或 B9X）",
                            self.model.display_name()
                        ));
                    }
                    match self.session.state.power_tier() {
                        Some(PowerTier::W30) => {}
                        Some(tier) => {
                            return Err(format!(
                                "超频结冰体验需要 30W PD 供电（当前 {}W）",
                                tier.watts()
                            ))
                        }
                        None => {
                            return Err(
                                "尚未收到状态帧，无法确认供电档位，暂不能开启超频结冰体验"
                                    .to_string(),
                            )
                        }
                    }
                    self.send_model_action(ModelAction::Freeze(true))
                } else {
                    self.send_model_action(ModelAction::Freeze(false))
                }
            }
            "setLightPower" => {
                let enabled = req_bool(map, "enabled")?;
                self.send_model_action(ModelAction::Light(enabled))
            }
            "setLedConfig" => self.dispatch_led_config(map),
            "setLedEffectOnly" => {
                let effect_value = req_i64(map, "effect")?;
                let effect_code = u8::try_from(effect_value)
                    .map_err(|_| format!("未知的灯效编号：{effect_value}"))?;
                let effect = LedEffect::from_code(effect_code)
                    .ok_or_else(|| format!("未知的灯效编号：{effect_value}"))?;
                let caps = self.session.capabilities();
                if !caps.led.configurable {
                    return Err(format!(
                        "{} 不支持 0x50/0x51 灯效配置",
                        self.model.display_name()
                    ));
                }
                if !caps.led.supports_effect_any_mode(effect) {
                    return Err(format!(
                        "{}（固件 {}）不支持灯效 {}（0x{:02X}）",
                        self.model.display_name(),
                        if self.session.state.identity.firmware.is_empty() {
                            "未知"
                        } else {
                            self.session.state.identity.firmware.as_str()
                        },
                        effect.name_zh(),
                        effect.code()
                    ));
                }
                // Official app: `50 <effect> 00..00 <sum>` followed
                // immediately by the `51 <effect>` read-back (atomic group).
                self.session.select_led(effect);
                Ok(())
            }
            "setTimedShutdown" => {
                let enabled = req_bool(map, "enabled")?;
                let repeat = opt_bool(map, "repeat", false)?;
                let minutes_value = match map.get("minutes") {
                    None | Some(Value::Null) => 0,
                    Some(value) => value
                        .as_i64()
                        .ok_or_else(|| "字段 minutes 必须是整数".to_string())?,
                };
                let minutes = u16::try_from(minutes_value)
                    .map_err(|_| format!("定时关机分钟数无效：{minutes_value}"))?;
                self.send_model_action(ModelAction::TimedShutdown {
                    repeat,
                    enabled,
                    minutes,
                })
            }
            "setColdProtection" => {
                let enabled = req_bool(map, "enabled")?;
                self.send_model_action(ModelAction::SetColdProtection(enabled))
            }
            "requestRefresh" => {
                self.session.refresh_device_info();
                Ok(())
            }
            "requestCurve" => self.send_model_action(ModelAction::QueryCurve),
            "requestTempHistory" => self.send_model_action(ModelAction::QueryTempHistory),
            "requestLedSync" => self.send_model_action(ModelAction::QueryLed(None)),
            other => Err(format!("未知的操作类型：{other}")),
        }
    }

    fn dispatch_led_config(&mut self, map: &Map<String, Value>) -> Result<(), String> {
        let effect_value = req_i64(map, "effect")?;
        let effect_code = u8::try_from(effect_value)
            .map_err(|_| format!("未知的灯效编号：{effect_value}"))?;
        let effect = LedEffect::from_code(effect_code)
            .ok_or_else(|| format!("未知的灯效编号：{effect_value}"))?;
        let caps = self.session.capabilities();
        if !caps.led.configurable {
            return Err(format!(
                "{} 不支持 0x50/0x51 灯效配置",
                self.model.display_name()
            ));
        }
        if !caps.led.supports_effect_any_mode(effect) {
            return Err(format!(
                "{}（固件 {}）不支持灯效 {}（0x{:02X}）",
                self.model.display_name(),
                if self.session.state.identity.firmware.is_empty() {
                    "未知"
                } else {
                    self.session.state.identity.firmware.as_str()
                },
                effect.name_zh(),
                effect.code()
            ));
        }

        let brightness_value = req_i64(map, "brightness")?;
        let brightness = u8::try_from(brightness_value)
            .map_err(|_| format!("亮度超出范围：{brightness_value}"))?;

        let colors_value = map
            .get("colors")
            .ok_or_else(|| "缺少必需字段：colors".to_string())?;
        let colors_array = colors_value
            .as_array()
            .ok_or_else(|| "字段 colors 必须是颜色字符串数组".to_string())?;
        if colors_array.is_empty() {
            return Err("字段 colors 不能为空".to_string());
        }
        let mut colors = Vec::with_capacity(colors_array.len());
        for (i, value) in colors_array.iter().enumerate() {
            let text = value
                .as_str()
                .ok_or_else(|| format!("colors[{i}] 必须是 #RRGGBB 字符串"))?;
            colors.push(parse_hex_color(text).map_err(|e| format!("colors[{i}] {e}"))?);
        }

        let speed = match map.get("speed") {
            None | Some(Value::Null) => {
                if effect.supports_speed() {
                    effect.default_speed()
                } else {
                    0
                }
            }
            Some(Value::String(text)) => {
                if effect.supports_speed() {
                    let level = parse_speed_level(text).ok_or_else(|| {
                        format!("无效的速度档位：{text}（可选 slow / medium / fast）")
                    })?;
                    effect
                        .speed_byte(level)
                        .ok_or_else(|| format!("灯效 {} 不支持速度设置", effect.name_zh()))?
                } else {
                    0
                }
            }
            Some(Value::Number(number)) => {
                let raw = number
                    .as_i64()
                    .and_then(|v| u8::try_from(v).ok())
                    .ok_or_else(|| "字段 speed 必须是 slow/medium/fast 或 0..255 的整数".to_string())?;
                if effect.supports_speed() {
                    raw
                } else {
                    0
                }
            }
            Some(_) => {
                return Err("字段 speed 必须是 slow/medium/fast 或 0..255 的整数".to_string())
            }
        };

        // `colorMode` is only meaningful for Rhythm (1 single / 2 colourful).
        // Other effects always write 0 on the wire (the 0x51 read-back uses 1
        // and is normalized by the protocol), so a generic UI value of 1 is
        // accepted and normalized here.
        let color_mode = if effect.supports_color_mode() {
            match map.get("colorMode") {
                None | Some(Value::Null) => 1,
                Some(value) => {
                    let n = value
                        .as_i64()
                        .ok_or_else(|| "字段 colorMode 必须是整数".to_string())?;
                    let mode = u8::try_from(n).map_err(|_| {
                        format!("律动 colorMode 只能为 1（单色）或 2（炫彩），收到 {n}")
                    })?;
                    if mode != 1 && mode != 2 {
                        return Err(format!(
                            "律动 colorMode 只能为 1（单色）或 2（炫彩），收到 {mode}"
                        ));
                    }
                    mode
                }
            }
        } else {
            0
        };

        let config = LedConfig::new(effect, speed, colors, brightness, color_mode)
            .map_err(|e| format!("灯效配置无效：{e}"))?;
        self.session
            .set_led_config(&config)
            .map_err(|e| format!("操作被协议安全校验拒绝：{e}"))
    }

    /// Advance the session to `now_ms` (caller clock), drain outbound frames,
    /// run the demo simulator closed loop when enabled, and return the
    /// `{outboundHex, snapshot}` JSON contract.
    pub fn tick_json(&mut self, now_ms: i64) -> String {
        let now_raw = now_ms.max(0) as u64;
        // Accumulate caller-clock deltas instead of anchoring a raw base:
        // a backwards clock step contributes delta 0 (no freeze, no unwind),
        // and re-baselining on the same tick keeps the next forward tick exact.
        let delta = match self.last_raw_ms {
            Some(prev) => now_raw.saturating_sub(prev),
            None => 0,
        };
        self.last_raw_ms = Some(now_raw);
        let local_now = self.last_local_ms.saturating_add(delta);
        self.last_local_ms = local_now;

        let mut outbound_hex: Vec<String> = Vec::new();
        if self.session.state.connected {
            while let Some(frame) = self.session.next_write(local_now) {
                outbound_hex.push(uppercase_hex(frame.as_slice()));
                if self.demo_mode {
                    if let Some(sim) = self.simulator.as_mut() {
                        let _ = sim.send_command(local_now, frame.as_slice());
                    }
                    // Demo transport: every write succeeds immediately.
                    self.session.on_write_complete(local_now);
                }
            }
            if self.demo_mode {
                if let Some(sim) = self.simulator.as_mut() {
                    let notes = sim.tick(local_now);
                    for note in notes {
                        let _ = self.session.handle_notification(&note, local_now);
                    }
                }
            }
        }

        let out = TickJson {
            outbound_hex,
            snapshot: self.build_snapshot(),
        };
        serde_json::to_string(&out)
            .unwrap_or_else(|_| "{\"outboundHex\":[],\"snapshot\":null}".to_string())
    }

    fn build_snapshot(&self) -> SnapshotJson {
        let state = &self.session.state;
        let status = state.status;
        let caps = self.session.capabilities();
        let run_mode = status.map(|s| s.run_mode).unwrap_or(RunMode::Smart);
        let ip_type = status
            .map(|s| s.ip_type)
            .unwrap_or(state.identity.ip_type);

        let cold_intensity = status
            .map(|s| caps.cold_intensity(s.cold_output).name_zh().to_string())
            .unwrap_or_default();
        let led_effect_name = status
            .map(|s| {
                LedEffect::from_code(s.led_effect)
                    .map(|e| e.name_zh().to_string())
                    .unwrap_or_default()
            })
            .unwrap_or_default();

        let led_config = state.led.as_ref().map(|config| LedConfigJson {
            effect: config.effect.code() as i32,
            effect_name: config.effect.name_zh().to_string(),
            speed: config.speed as i32,
            speed_level: config
                .speed_level()
                .map(|level| level.name_en().to_ascii_lowercase())
                .unwrap_or_default(),
            brightness: config.brightness as i32,
            color_mode: config.color_mode as i32,
            colors: config.colors.iter().map(hex_color).collect(),
        });

        let custom_curve = state
            .curve
            .as_ref()
            .map(|curve| curve.levels().iter().map(|&v| v as i32).collect())
            .unwrap_or_default();

        let timed_shutdown = state.timed_shutdown.map(|setting| TimedShutdownJson {
            repeat: setting.repeat,
            enabled: setting.enabled,
            minutes: setting.minutes as i32,
            hours: (setting.minutes / 60) as i32,
            minute: (setting.minutes % 60) as i32,
        });

        let temp_history: Vec<i32> = if state.temp_history.complete {
            state
                .temp_history
                .values()
                .into_iter()
                .map(|v| v as i32)
                .collect()
        } else {
            Vec::new()
        };

        SnapshotJson {
            model_code: model_code(self.model).to_string(),
            short_name: short_name(self.model).to_string(),
            display_name: self.model.display_name().to_string(),
            variant_name: variant_name(self.model, ip_type),
            demo_mode: self.demo_mode,
            connected: state.connected,
            firmware: state.identity.firmware.clone(),
            mac: state.identity.mac.clone(),
            uuid: state.identity.uuid.clone(),
            uuid_bytes: if state.identity.has_uuid() {
                state.identity.uuid_bytes.iter().map(|&b| b as i32).collect()
            } else {
                Vec::new()
            },
            has_status: status.is_some(),
            cold_temp_c: status
                .map(|s| s.cold_temp_tenths as f64 / 10.0)
                .unwrap_or(0.0),
            hot_temp_c: status.map(|s| s.hot_temp_c as i32).unwrap_or(0),
            fan_rpm: status.map(|s| s.fan_rpm as i32).unwrap_or(0),
            wind_setpoint: status.map(|s| s.wind_setpoint as i32).unwrap_or(0),
            cold_level: status.map(|s| s.cold_setpoint as i32).unwrap_or(0),
            cold_level_overclock: status
                .and_then(|s| s.cold_level_overclock)
                .unwrap_or(0) as i32,
            wind_level_overclock: status
                .and_then(|s| s.wind_level_overclock)
                .unwrap_or(0) as i32,
            cold_output: status.map(|s| s.cold_output as i32).unwrap_or(0),
            cold_intensity,
            power_tier: status.map(|s| s.power_tier.code() as i32).unwrap_or(0),
            power_tier_mode: power_tier_mode_name(caps.power_tier_mode).to_string(),
            overclock_usable: status
                .map(|s| s.overclock_usable_bool.unwrap_or(s.power_tier != PowerTier::W10))
                .unwrap_or(false),
            run_mode: run_mode.code() as i32,
            target_temp: status.map(|s| s.target_temp as i32).unwrap_or(0),
            light_on: status.map(|s| s.light_on).unwrap_or(false),
            led_effect: status.map(|s| s.led_effect as i32).unwrap_or(0),
            led_effect_name,
            quick_switch_mode: status.map(|s| s.quick_switch as i32).unwrap_or(0),
            cold_protection_on: status.map(|s| s.cold_protection_on).unwrap_or(false),
            hot_alarm: status.map(|s| s.hot_alarm).unwrap_or(false),
            cold_alarm: status.map(|s| s.cold_alarm).unwrap_or(false),
            freeze_on: status.map(|s| s.freeze_on).unwrap_or(false),
            timed_running: status.map(|s| s.timed_running).unwrap_or(false),
            timed_repeat: status.map(|s| s.timed_repeat).unwrap_or(false),
            countdown_raw: status.map(|s| s.countdown_raw as i32).unwrap_or(0),
            countdown_in_seconds: status.map(|s| s.countdown_in_seconds).unwrap_or(false),
            led_config,
            custom_curve,
            timed_shutdown,
            temp_history,
            capabilities: build_capabilities(self.model, &caps, run_mode),
        }
    }
}

// ---------------------------------------------------------------------------
// JSON argument helpers
// ---------------------------------------------------------------------------

/// Convert a JSON index (`i64`) to a `usize` with identical 32/64-bit
/// behaviour: negative values and values above `u32::MAX` are rejected before
/// any `as usize` cast could truncate on `armv7` 32-bit targets.
fn parse_index(value: i64, what: &str) -> Result<usize, String> {
    let value_u32 = u32::try_from(value).map_err(|_| format!("{what}索引无效：{value}"))?;
    usize::try_from(value_u32).map_err(|_| format!("{what}索引无效：{value}"))
}

fn req_i64(map: &Map<String, Value>, key: &str) -> Result<i64, String> {
    match map.get(key) {
        Some(value) => value
            .as_i64()
            .ok_or_else(|| format!("字段 {key} 必须是整数")),
        None => Err(format!("缺少必需字段：{key}")),
    }
}

fn req_u8(map: &Map<String, Value>, key: &str) -> Result<u8, String> {
    let value = req_i64(map, key)?;
    u8::try_from(value).map_err(|_| format!("字段 {key} 超出 0..255 范围：{value}"))
}

fn req_bool(map: &Map<String, Value>, key: &str) -> Result<bool, String> {
    match map.get(key) {
        Some(Value::Bool(flag)) => Ok(*flag),
        Some(_) => Err(format!("字段 {key} 必须是布尔值 true/false")),
        None => Err(format!("缺少必需字段：{key}")),
    }
}

fn opt_bool(map: &Map<String, Value>, key: &str, default: bool) -> Result<bool, String> {
    match map.get(key) {
        None | Some(Value::Null) => Ok(default),
        Some(Value::Bool(flag)) => Ok(*flag),
        Some(_) => Err(format!("字段 {key} 必须是布尔值 true/false")),
    }
}

fn parse_hex_color(text: &str) -> Result<[u8; 3], String> {
    let trimmed = text.trim();
    let hex = trimmed.strip_prefix('#').unwrap_or(trimmed);
    if hex.len() != 6 || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(format!("颜色格式无效：{trimmed}（需为 #RRGGBB）"));
    }
    let r = u8::from_str_radix(&hex[0..2], 16).map_err(|_| "颜色解析失败".to_string())?;
    let g = u8::from_str_radix(&hex[2..4], 16).map_err(|_| "颜色解析失败".to_string())?;
    let b = u8::from_str_radix(&hex[4..6], 16).map_err(|_| "颜色解析失败".to_string())?;
    Ok([r, g, b])
}

fn parse_speed_level(text: &str) -> Option<SpeedLevel> {
    match text.trim().to_ascii_lowercase().as_str() {
        "slow" | "慢" => Some(SpeedLevel::Slow),
        "medium" | "normal" | "中" => Some(SpeedLevel::Medium),
        "fast" | "快" => Some(SpeedLevel::Fast),
        _ => None,
    }
}

// ---------------------------------------------------------------------------
// SessionManager
// ---------------------------------------------------------------------------

/// Handle-to-session table. Used directly by host unit tests and wrapped in a
/// process-wide mutex for the JNI entry points.
#[derive(Debug)]
pub struct SessionManager {
    next_handle: i64,
    sessions: HashMap<i64, ManagedSession>,
}

impl Default for SessionManager {
    fn default() -> Self {
        SessionManager::new()
    }
}

impl SessionManager {
    /// Empty manager; the first allocated handle is `1`.
    pub fn new() -> SessionManager {
        SessionManager {
            next_handle: 1,
            sessions: HashMap::new(),
        }
    }

    /// Create a session for `model_code`; returns `0` for an unknown model.
    pub fn create_session(&mut self, model_code: &str, demo_mode: bool) -> i64 {
        let Some(model) = parse_model_code(model_code) else {
            return 0;
        };
        let handle = self.next_handle;
        self.next_handle = self.next_handle.saturating_add(1);
        self.sessions
            .insert(handle, ManagedSession::new(handle, model, demo_mode));
        handle
    }

    /// Destroy a session (no-op for unknown handles).
    pub fn destroy_session(&mut self, handle: i64) {
        self.sessions.remove(&handle);
    }

    /// Borrow a session for inspection/tests.
    pub fn session(&self, handle: i64) -> Option<&ManagedSession> {
        self.sessions.get(&handle)
    }

    /// Number of live sessions.
    pub fn len(&self) -> usize {
        self.sessions.len()
    }

    /// Whether no session is alive.
    pub fn is_empty(&self) -> bool {
        self.sessions.is_empty()
    }

    /// Switch the demo model and supply tier (`0/1/2`) for `handle`.
    pub fn set_demo_model(&mut self, handle: i64, model_code: &str, power_tier: i32) {
        let Some(model) = parse_model_code(model_code) else {
            return;
        };
        if let Some(managed) = self.sessions.get_mut(&handle) {
            managed.set_demo_model(model, power_tier);
        }
    }

    /// Notify `handle` that the GATT link is ready.
    pub fn on_connected(&mut self, handle: i64) {
        if let Some(managed) = self.sessions.get_mut(&handle) {
            managed.on_connected();
        }
    }

    /// Notify `handle` that the link dropped.
    pub fn on_disconnected(&mut self, handle: i64) {
        if let Some(managed) = self.sessions.get_mut(&handle) {
            managed.on_disconnected();
        }
    }

    /// Feed one raw notification to `handle`.
    pub fn on_notify(&mut self, handle: i64, bytes: &[u8]) {
        if let Some(managed) = self.sessions.get_mut(&handle) {
            managed.on_notify(bytes);
        }
    }

    /// Report one GATT write completion to `handle` (`0` = success).
    pub fn on_write_done(&mut self, handle: i64, status: i32) {
        if let Some(managed) = self.sessions.get_mut(&handle) {
            managed.on_write_done(status);
        }
    }

    /// Dispatch an action JSON; empty string = accepted, otherwise Chinese
    /// error reason.
    pub fn send_action_json(&mut self, handle: i64, action_json: &str) -> String {
        match self.sessions.get_mut(&handle) {
            Some(managed) => managed.send_action_json(action_json),
            None => "会话不存在".to_string(),
        }
    }

    /// Tick `handle`; see [`ManagedSession::tick_json`].
    pub fn tick_json(&mut self, handle: i64, now_ms: i64) -> String {
        match self.sessions.get_mut(&handle) {
            Some(managed) => managed.tick_json(now_ms),
            None => "{\"outboundHex\":[],\"snapshot\":null}".to_string(),
        }
    }
}

// ---------------------------------------------------------------------------
// Process-wide manager used by the JNI layer
// ---------------------------------------------------------------------------

static GLOBAL: OnceLock<Mutex<SessionManager>> = OnceLock::new();

/// Process-wide session manager (one per process, shared by all JNI calls).
pub fn global_manager() -> &'static Mutex<SessionManager> {
    GLOBAL.get_or_init(|| Mutex::new(SessionManager::new()))
}

fn lock_global() -> MutexGuard<'static, SessionManager> {
    global_manager()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Global `create_session`.
pub fn create_session(model_code: &str, demo_mode: bool) -> i64 {
    lock_global().create_session(model_code, demo_mode)
}

/// Global `destroy_session`.
pub fn destroy_session(handle: i64) {
    lock_global().destroy_session(handle);
}

/// Global `set_demo_model`.
pub fn set_demo_model(handle: i64, model_code: &str, power_tier: i32) {
    lock_global().set_demo_model(handle, model_code, power_tier);
}

/// Global `on_connected`.
pub fn on_connected(handle: i64) {
    lock_global().on_connected(handle);
}

/// Global `on_disconnected`.
pub fn on_disconnected(handle: i64) {
    lock_global().on_disconnected(handle);
}

/// Global `on_notify`.
pub fn on_notify(handle: i64, bytes: &[u8]) {
    lock_global().on_notify(handle, bytes);
}

/// Global `on_write_done`.
pub fn on_write_done(handle: i64, status: i32) {
    lock_global().on_write_done(handle, status);
}

/// Global `send_action_json`.
pub fn send_action_json(handle: i64, action_json: &str) -> String {
    lock_global().send_action_json(handle, action_json)
}

/// Global `tick_json`.
pub fn tick_json(handle: i64, now_ms: i64) -> String {
    lock_global().tick_json(handle, now_ms)
}
