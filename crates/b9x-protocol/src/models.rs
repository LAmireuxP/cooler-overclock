//! All-model support for the Flydigi cooler family described in
//! `docs/all-models-protocol.md` (10 Bluetooth names / 9 device codes).
//!
//! This module adds:
//! * [`CoolerModel`] and [`ProtocolFamily`]
//! * [`CoolerCapabilities`] (per-model, firmware-gated)
//! * [`parse_status_for`] with the five documented `0x13` status layouts
//! * model-aware safe-whitelist validation [`validate_frame_for`]
//! * legacy-model encoders (`B3`/`B5`/`B6`/`B7`/`B8X`) and the unified
//!   [`encode_model_action`] entry point
//! * B5 voltage helpers and intensity thresholds.

use std::fmt;

use crate::codec::{
    self, encode_cold_protection, encode_custom_curve, encode_expert, encode_fixed_preset,
    encode_handshake, encode_light, encode_query_curve, encode_query_experimental,
    encode_query_led, encode_query_mac, encode_query_shutdown, encode_query_temp_history,
    encode_quick_switch, encode_smart_preset, encode_timed_shutdown, encode_led_select, Frame,
};
use crate::codec::CodecError;
use crate::codec::DecodeError;
use crate::constants::*;
use crate::types::*;

// ---------------------------------------------------------------------------
// CoolerModel / ProtocolFamily
// ---------------------------------------------------------------------------

/// The five `0x13` status-frame parsing branches documented in
/// `docs/all-models-protocol.md` §2.
#[allow(non_camel_case_types)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ProtocolFamily {
    /// B3: 9-byte legacy status frame.
    GroupA_B3,
    /// B5 / B5Pro / B5X: 10-16 byte status frame with little-endian speed.
    GroupB_B5,
    /// B6 / B6X: 20-byte status frame with split wind bytes and nibble alarms.
    GroupC_B6,
    /// B7 / B7X: 18+ byte status frame without timed/freeze bits.
    GroupD_B7,
    /// B8X / B9X: complete 20-byte status frame.
    GroupE_B8_B9,
}

/// All cooler models supported by the official app (10 Bluetooth names, 9
/// device codes; [`CoolerModel::B5Pro`] and [`CoolerModel::B5X`] share `b5p`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CoolerModel {
    /// 蜂翼 2 Pro (Waspwing2 Pro), device code `b3`.
    B3,
    /// B5, device code `b5`.
    B5,
    /// B5 Pro, device code `b5p`.
    B5Pro,
    /// B5X, device code `b5p`.
    B5X,
    /// B6, device code `b6`.
    B6,
    /// B6X, device code `b6x`.
    B6X,
    /// B7, device code `b7`.
    B7,
    /// B7X, device code `b7x`.
    B7X,
    /// B8X, device code `b8x`.
    B8X,
    /// B9X, device code `b9x`.
    B9X,
}

impl CoolerModel {
    /// All ten models in Bluetooth-name order.
    pub const ALL: [CoolerModel; 10] = [
        CoolerModel::B3,
        CoolerModel::B5,
        CoolerModel::B5Pro,
        CoolerModel::B5X,
        CoolerModel::B6,
        CoolerModel::B6X,
        CoolerModel::B7,
        CoolerModel::B7X,
        CoolerModel::B8X,
        CoolerModel::B9X,
    ];

    /// Constant array of all ten models.
    pub const fn all() -> [CoolerModel; 10] {
        Self::ALL
    }

    /// Exact, case-insensitive match against all ten official Bluetooth names.
    pub fn from_bt_name(name: &str) -> Option<CoolerModel> {
        Self::ALL
            .iter()
            .copied()
            .find(|model| model.bt_name().eq_ignore_ascii_case(name))
    }

    /// Exact Bluetooth advertising name.
    pub const fn bt_name(self) -> &'static str {
        match self {
            CoolerModel::B3 => "Flydigi Waspwing2 Pro",
            CoolerModel::B5 => "Flydigi B5",
            CoolerModel::B5Pro => "Flydigi B5Pro",
            CoolerModel::B5X => "Flydigi B5X",
            CoolerModel::B6 => "Flydigi B6",
            CoolerModel::B6X => "Flydigi B6X",
            CoolerModel::B7 => "Flydigi B7",
            CoolerModel::B7X => "Flydigi B7X",
            CoolerModel::B8X => "Flydigi B8X",
            CoolerModel::B9X => "Flydigi B9X",
        }
    }

    /// App device code (`DeviceCode`); B5Pro and B5X share `b5p`.
    pub const fn device_code(self) -> &'static str {
        match self {
            CoolerModel::B3 => "b3",
            CoolerModel::B5 => "b5",
            CoolerModel::B5Pro | CoolerModel::B5X => "b5p",
            CoolerModel::B6 => "b6",
            CoolerModel::B6X => "b6x",
            CoolerModel::B7 => "b7",
            CoolerModel::B7X => "b7x",
            CoolerModel::B8X => "b8x",
            CoolerModel::B9X => "b9x",
        }
    }

    /// Chinese product display name.
    pub const fn display_name(self) -> &'static str {
        match self {
            CoolerModel::B3 => "蜂翼 2 Pro",
            CoolerModel::B5 => "飞智 B5",
            CoolerModel::B5Pro => "飞智 B5 Pro",
            CoolerModel::B5X => "飞智 B5X",
            CoolerModel::B6 => "飞智 B6",
            CoolerModel::B6X => "飞智 B6X",
            CoolerModel::B7 => "飞智 B7",
            CoolerModel::B7X => "飞智 B7X",
            CoolerModel::B8X => "飞智 B8X",
            CoolerModel::B9X => "飞智 B9X",
        }
    }

    /// Status-frame parsing family.
    pub const fn protocol_family(self) -> ProtocolFamily {
        match self {
            CoolerModel::B3 => ProtocolFamily::GroupA_B3,
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => ProtocolFamily::GroupB_B5,
            CoolerModel::B6 | CoolerModel::B6X => ProtocolFamily::GroupC_B6,
            CoolerModel::B7 | CoolerModel::B7X => ProtocolFamily::GroupD_B7,
            CoolerModel::B8X | CoolerModel::B9X => ProtocolFamily::GroupE_B8_B9,
        }
    }

    /// Capability matrix for this model, optionally gated by the firmware
    /// version string pushed by the device (e.g. `Some("0.3.0")`).
    ///
    /// Firmware-gated features:
    /// * B8X `0x26` Anti-freeze / Freeze requires `fw >= 0.3.1`.
    /// * B8X Always-on LED effect (`0x0B`) requires `fw >= 0.5.0`.
    ///
    /// When `fw_version` is `None` (not yet known) gated features are reported
    /// as unavailable.
    pub fn capabilities(&self, fw_version: Option<&str>) -> CoolerCapabilities {
        let model = *self;
        let family = model.protocol_family();
        let power_tier_mode = match model {
            CoolerModel::B3 => PowerTierMode::None,
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X | CoolerModel::B6 | CoolerModel::B6X => {
                PowerTierMode::OverclockBool
            }
            CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X | CoolerModel::B9X => {
                PowerTierMode::ThreeTier10_20_30W
            }
        };
        let smart_presets: &'static [SmartPresetInfo] = match model {
            CoolerModel::B3 => &NO_SMART,
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => &SMART_B5,
            CoolerModel::B6 | CoolerModel::B6X => &SMART_B6,
            CoolerModel::B7 | CoolerModel::B7X => &SMART_B7,
            CoolerModel::B8X => &SMART_B8X,
            CoolerModel::B9X => &SMART_B9X,
        };
        let fixed = fixed_capabilities(model);
        let supports_custom_curve = model == CoolerModel::B9X;
        let expert = match model {
            CoolerModel::B7 | CoolerModel::B7X => Some(ExpertModeInfo {
                target_min: 6,
                target_max: 16,
                wind_min: 4500,
                wind_max: 5500,
                cold_max: 199,
            }),
            CoolerModel::B8X => Some(ExpertModeInfo {
                target_min: 1,
                target_max: 20,
                wind_min: 4000,
                wind_max: 5500,
                cold_max: 175,
            }),
            CoolerModel::B9X => Some(ExpertModeInfo {
                target_min: 0,
                target_max: 20,
                wind_min: 4000,
                wind_max: 5500,
                cold_max: 184,
            }),
            _ => None,
        };
        let supports_quick_switch = matches!(
            family,
            ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9
        );
        let supports_timed_shutdown = matches!(model, CoolerModel::B8X | CoolerModel::B9X);
        let supports_freeze = match model {
            CoolerModel::B9X => true,
            CoolerModel::B8X => fw_version_gate(fw_version, "0.3.1"),
            _ => false,
        };
        let supports_protection_alerts = matches!(
            family,
            ProtocolFamily::GroupC_B6 | ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9
        );
        let supports_experimental_set = matches!(model, CoolerModel::B6 | CoolerModel::B6X);
        let supports_experimental_mode = supports_experimental_set
            || matches!(family, ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9);

        let always_on_b8x = fw_version_gate(fw_version, "0.5.0");
        let led = match model {
            CoolerModel::B3 | CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => LedCapabilities {
                support: LedCapability::SwitchOnly,
                configurable: false,
                supports_switch: true,
                editable_colors: false,
                effects: &LED_NONE,
                smart_control_dynamic: false,
                always_on_min_firmware: None,
            },
            CoolerModel::B6 | CoolerModel::B7 => LedCapabilities {
                support: LedCapability::EffectsNoColor,
                configurable: true,
                supports_switch: true,
                editable_colors: false,
                effects: &LED_B6_B7_BASE,
                smart_control_dynamic: true,
                always_on_min_firmware: None,
            },
            CoolerModel::B6X | CoolerModel::B7X => LedCapabilities {
                support: LedCapability::FullEffects,
                configurable: true,
                supports_switch: true,
                editable_colors: true,
                effects: &LED_B6X_B7X_BASE,
                smart_control_dynamic: true,
                always_on_min_firmware: None,
            },
            CoolerModel::B8X => LedCapabilities {
                support: LedCapability::FullEffects,
                configurable: true,
                supports_switch: true,
                editable_colors: true,
                effects: if always_on_b8x {
                    &LED_B8X_FULL
                } else {
                    &LED_B8X_WITHOUT_ALWAYS_ON
                },
                smart_control_dynamic: true,
                always_on_min_firmware: Some("0.5.0"),
            },
            CoolerModel::B9X => LedCapabilities {
                support: LedCapability::FullEffects,
                configurable: true,
                supports_switch: true,
                editable_colors: true,
                effects: &LED_B9X_BASE,
                smart_control_dynamic: true,
                always_on_min_firmware: None,
            },
        };

        CoolerCapabilities {
            model,
            power_tier_mode,
            smart_presets,
            supports_smart: !smart_presets.is_empty(),
            fixed,
            supports_custom_curve,
            custom_curve_points: if supports_custom_curve { Some(9) } else { None },
            supports_expert_mode: expert.is_some(),
            expert,
            supports_quick_switch,
            supports_timed_shutdown,
            supports_freeze,
            supports_protection_alerts,
            supports_protection_switch: supports_protection_alerts,
            supports_led_switch: true,
            supports_temp_history: true,
            supports_experimental_mode,
            supports_experimental_set,
            led,
            cold_intensity_thresholds: ColdIntensityThresholds::for_model(model),
        }
    }
}

impl fmt::Display for CoolerModel {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.display_name())
    }
}

// ---------------------------------------------------------------------------
// Firmware version helpers
// ---------------------------------------------------------------------------

/// Parse a dotted firmware version such as `"0.3.1"` or `"v0.5.0"` into a
/// numeric triple. Suffixes after the leading digits of each component are
/// ignored. Returns `None` for unparseable strings.
pub fn parse_firmware_version(version: &str) -> Option<(u32, u32, u32)> {
    let trimmed = version.trim();
    let stripped = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    if stripped.is_empty() {
        return None;
    }
    let mut numbers = [0u32; 3];
    let mut count = 0usize;
    for (idx, part) in stripped.split('.').enumerate() {
        if idx >= 3 {
            break;
        }
        let digits: String = part.chars().take_while(|c| c.is_ascii_digit()).collect();
        if digits.is_empty() {
            return None;
        }
        numbers[idx] = digits.parse::<u32>().ok()?;
        count += 1;
    }
    if count == 0 {
        None
    } else {
        Some((numbers[0], numbers[1], numbers[2]))
    }
}

/// Numeric `version >= minimum` comparison; unparseable versions are `false`.
pub fn firmware_at_least(version: &str, minimum: &str) -> bool {
    match (
        parse_firmware_version(version),
        parse_firmware_version(minimum),
    ) {
        (Some(v), Some(m)) => v >= m,
        _ => false,
    }
}

fn fw_version_gate(fw_version: Option<&str>, minimum: &str) -> bool {
    fw_version.is_some_and(|v| firmware_at_least(v, minimum))
}

// ---------------------------------------------------------------------------
// Voltage helpers and cold-intensity thresholds
// ---------------------------------------------------------------------------

/// B5 series voltage level labels for cooling levels (`getReadableCold`).
///
/// `0 → "--"`, `19 → 1.5V`, `38 → 2.0V`, `57 → 2.5V`, `77 → 3.0V`,
/// `95 → 3.5V`, `115 → 4.0V`, `134 → 4.5V`, `153 → 5.0V`, `173 → 5.5V`;
/// other values are formatted as their decimal number.
pub fn format_b5_cold_level(level: u8) -> String {
    match level {
        0 => "--".to_string(),
        19 => "1.5V".to_string(),
        38 => "2.0V".to_string(),
        57 => "2.5V".to_string(),
        77 => "3.0V".to_string(),
        95 => "3.5V".to_string(),
        115 => "4.0V".to_string(),
        134 => "4.5V".to_string(),
        153 => "5.0V".to_string(),
        173 => "5.5V".to_string(),
        other => other.to_string(),
    }
}

/// B5 series voltage level labels for fan levels (`getReadableWind`).
///
/// `57 → 2.5V`, `77 → 3.0V`, `95 → 3.5V`, `115 → 4.0V`, `134 → 4.5V`;
/// other values are formatted as their decimal number.
pub fn format_b5_wind_level(level: u8) -> String {
    match level {
        57 => "2.5V".to_string(),
        77 => "3.0V".to_string(),
        95 => "3.5V".to_string(),
        115 => "4.0V".to_string(),
        134 => "4.5V".to_string(),
        other => other.to_string(),
    }
}

/// Short alias for [`format_b5_cold_level`].
pub fn format_b5_cold(level: u8) -> String {
    format_b5_cold_level(level)
}

/// Short alias for [`format_b5_wind_level`].
pub fn format_b5_wind(level: u8) -> String {
    format_b5_wind_level(level)
}

/// Model-specific cooling intensity thresholds from `StatisticsActivity.java:69-70`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ColdIntensityThresholds {
    /// Upper bound for Weak (exclusive for B8X/B9X, inclusive for B7/older).
    pub weak_max: u8,
    /// Upper bound for Medium (exclusive for B8X/B9X, inclusive for B7/older).
    pub medium_max: u8,
    /// Exclusive upper bound for Strong; at or above is Extreme.
    pub strong_max: u8,
    /// Whether `weak_max` is inclusive (`<=`).
    pub weak_inclusive: bool,
    /// Whether `medium_max` is inclusive (`<=`).
    pub medium_inclusive: bool,
}

impl ColdIntensityThresholds {
    /// B8X / B9X branch: `< 145` weak, `< 155` medium, `< 175` strong, `>= 175` extreme.
    pub const B8X_B9X: ColdIntensityThresholds = ColdIntensityThresholds {
        weak_max: 145,
        medium_max: 155,
        strong_max: 175,
        weak_inclusive: false,
        medium_inclusive: false,
    };

    /// B7 / B7X (and the non-B8X/B9X APK branch): `<= 104` weak, `<= 149` medium,
    /// `< 190` strong, `>= 190` extreme.
    pub const B7_B7X: ColdIntensityThresholds = ColdIntensityThresholds {
        weak_max: 104,
        medium_max: 149,
        strong_max: 190,
        weak_inclusive: true,
        medium_inclusive: true,
    };

    /// Thresholds selected by model (B8X/B9X vs the non-B8X/B9X branch).
    pub const fn for_model(model: CoolerModel) -> ColdIntensityThresholds {
        match model {
            CoolerModel::B8X | CoolerModel::B9X => Self::B8X_B9X,
            _ => Self::B7_B7X,
        }
    }

    /// Threshold tuple `(weak_max, medium_max, strong_max)`.
    pub const fn tuple(&self) -> (u8, u8, u8) {
        (self.weak_max, self.medium_max, self.strong_max)
    }

    /// Classify an actual cold output value.
    pub const fn classify(&self, cold_output: u8) -> ColdIntensity {
        let weak = if self.weak_inclusive {
            cold_output <= self.weak_max
        } else {
            cold_output < self.weak_max
        };
        if weak {
            return ColdIntensity::Weak;
        }
        let medium = if self.medium_inclusive {
            cold_output <= self.medium_max
        } else {
            cold_output < self.medium_max
        };
        if medium {
            return ColdIntensity::Medium;
        }
        if cold_output < self.strong_max {
            ColdIntensity::Strong
        } else {
            ColdIntensity::Extreme
        }
    }
}

impl Status {
    /// Model-aware cooling intensity classification of `self.cold_output`.
    pub fn cold_intensity_for(&self, model: CoolerModel) -> ColdIntensity {
        ColdIntensityThresholds::for_model(model).classify(self.cold_output)
    }

    /// Decoded product variant for this status.
    pub fn ip_variant_for(&self) -> Option<IpVariant> {
        IpVariant::from_code(self.ip_type)
    }
}

// ---------------------------------------------------------------------------
// Capability structs
// ---------------------------------------------------------------------------

/// Power-supply tier reporting mode.
#[allow(non_camel_case_types)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PowerTierMode {
    /// No supply tier (`B3`).
    None,
    /// Boolean `overClockUsable` (`B5`/`B5Pro`/`B5X`/`B6`/`B6X`).
    OverclockBool,
    /// Three-level `overClockUsableLevel`: 0 = 10 W, 1 = 20 W, 2 = 30 W
    /// (`B7`/`B7X`/`B8X`/`B9X`).
    ThreeTier10_20_30W,
}

/// One Smart-mode preset described by name, target temperature, fan levels and
/// cooling levels (regular and overclock slots).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SmartPresetInfo {
    /// Chinese preset name (静音 / 标准 / 极寒).
    pub name_zh: &'static str,
    /// English preset name (Silent / Standard / Max).
    pub name_en: &'static str,
    /// Target-temperature byte.
    pub target_temp: u8,
    /// Regular fan setting (RPM for B6+; voltage level for B5).
    pub wind: u16,
    /// Regular cooling setting.
    pub cold: u8,
    /// Overclock-slot fan setting.
    pub wind_overclock: u16,
    /// Overclock-slot cooling setting.
    pub cold_overclock: u8,
}

impl SmartPresetInfo {
    /// Chinese or English name depending on caller; returns the Chinese name.
    pub const fn name(&self) -> &'static str {
        self.name_zh
    }
}

/// One named Fixed-mode preset.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FixedPresetSpec {
    pub name_zh: &'static str,
    pub name_en: &'static str,
    pub cold: u8,
    /// Fan speed when the preset pins the fan too (`None` when wind is an
    /// independent slider, as in B7 Fixed).
    pub wind: Option<u16>,
}

/// Fixed / Manual mode description.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FixedModeInfo {
    /// Whether the model has a Fixed/Manual run mode (`false` for B3).
    pub supported: bool,
    /// Whether the fan can be adjusted with a slider.
    pub fan_slider: bool,
    /// Minimum fan value (RPM for B6+, voltage level for B5, raw for B3).
    pub fan_min: u16,
    /// Maximum fan value.
    pub fan_max: u16,
    /// Fan slider step.
    pub fan_step: u16,
    /// Fan/cold values are B5 voltage levels (`format_b5_cold_level` /
    /// `format_b5_wind_level`).
    pub voltage_semantics: bool,
    /// Allowed regular cooling preset values.
    pub cold_presets: &'static [u8],
    /// Named Fixed presets (B7 4 cold levels; B8X/B9X 3 presets).
    pub presets: &'static [FixedPresetSpec],
    /// Auxiliary low-power regular-slot cold value (92 for B8X/B9X frames) when
    /// documented separately from the main presets.
    pub regular_cold: Option<u8>,
    /// B6: manual/fixed mode is the mode-2 "fixed/overclock" mode.
    pub fixed_is_overclock: bool,
    /// Whether a mode-2 overclock frame exists (`0x23` for B5/B6, opcode-level
    /// only for B7+).
    pub supports_overclock_mode: bool,
    /// Default overclock cooling setting where a single value exists.
    pub overclock_cold: Option<u8>,
    /// Default overclock fan setting where a single value exists.
    pub overclock_wind: Option<u16>,
    /// All valid overclock cooling settings (`0x23` cold slot).
    pub overclock_cold_values: &'static [u8],
    /// Short human-readable summary.
    pub description: &'static str,
}

/// Expert mode (`mode == 3`) ranges.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ExpertModeInfo {
    pub target_min: u8,
    pub target_max: u8,
    pub wind_min: u16,
    pub wind_max: u16,
    pub cold_max: u8,
}

/// LED configuration level supported by a model.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum LedCapability {
    /// No lighting support at all (unused by current models).
    None,
    /// Only the master light switch `0x10` (B3/B5/B5Pro/B5X).
    SwitchOnly,
    /// `0x50`/`0x51` effects with speed/brightness but no colour editing (B6).
    EffectsNoColor,
    /// Full `0x50`/`0x51` effects with colour editing (B6X/B7/B7X/B8X/B9X).
    FullEffects,
}

/// LED capabilities of a model at a given firmware version.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LedCapabilities {
    /// Overall support level.
    pub support: LedCapability,
    /// Whether `0x50`/`0x51` LED configuration is available.
    pub configurable: bool,
    /// Whether the master `0x10` light switch is available.
    pub supports_switch: bool,
    /// Whether the user may edit the colour list.
    pub editable_colors: bool,
    /// Base effects available regardless of run mode (already firmware-gated;
    /// excludes the runMode-dynamic 0x0C Smart Control).
    pub effects: &'static [LedEffect],
    /// Whether `0x0C` Smart Control is added in Smart (0) / Expert (3) modes.
    pub smart_control_dynamic: bool,
    /// Minimum firmware for Always-on `0x0B` on B8X (`Some("0.5.0")`).
    pub always_on_min_firmware: Option<&'static str>,
}

impl LedCapabilities {
    /// Effects for a given raw `runMode` (`0` Smart, `1` Fixed, `2`, `3` Expert,
    /// `4` Custom). 0x0C is prepended for Smart/Expert modes when supported.
    pub fn effects_for_run_mode(&self, run_mode: u8) -> Vec<LedEffect> {
        let mut out = Vec::new();
        if !self.configurable {
            return out;
        }
        if self.smart_control_dynamic && (run_mode == 0 || run_mode == 3) {
            out.push(LedEffect::SmartControl);
        }
        out.extend_from_slice(self.effects);
        out
    }

    /// Whether `effect` is offered for `run_mode` on this model/firmware.
    pub fn supports_effect(&self, effect: LedEffect, run_mode: u8) -> bool {
        self.effects_for_run_mode(run_mode).contains(&effect)
    }

    /// Whether the effect appears for at least one run mode.
    pub fn supports_effect_any_mode(&self, effect: LedEffect) -> bool {
        self.configurable
            && (self.effects.contains(&effect)
                || (self.smart_control_dynamic && effect == LedEffect::SmartControl))
    }
}

/// Complete capability matrix entry returned by [`CoolerModel::capabilities`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CoolerCapabilities {
    /// Model this capability set belongs to.
    pub model: CoolerModel,
    /// Supply-tier reporting style.
    pub power_tier_mode: PowerTierMode,
    /// Smart-mode presets (empty for B3).
    pub smart_presets: &'static [SmartPresetInfo],
    /// Whether Smart mode is supported (`!smart_presets.is_empty()`).
    pub supports_smart: bool,
    /// Fixed / Manual mode description.
    pub fixed: FixedModeInfo,
    /// Whether the 9-point Custom curve (mode 4) is supported (B9X only).
    pub supports_custom_curve: bool,
    /// Number of curve points when supported (9 for B9X).
    pub custom_curve_points: Option<u8>,
    /// Whether Expert mode (`mode == 3`) is supported.
    pub supports_expert_mode: bool,
    /// Expert mode ranges when supported.
    pub expert: Option<ExpertModeInfo>,
    /// Whether quick-switch `0x21 <mode>` is supported (B7/B7X/B8X/B9X).
    pub supports_quick_switch: bool,
    /// Whether timed shutdown `0x60/0x61` is supported (B8X/B9X).
    pub supports_timed_shutdown: bool,
    /// Whether Anti-freeze / OC Experience `0x26` is supported
    /// (B8X fw >= 0.3.1, B9X always).
    pub supports_freeze: bool,
    /// Whether over-temperature / over-cold alarms are reported (B6+).
    pub supports_protection_alerts: bool,
    /// Protection switch capability reported by the matrix (B6+): the official
    /// 3-byte over-cold protection switch `32 00 <0|1>` (over-heat protection
    /// has no disable frame and remains forbidden).
    pub supports_protection_switch: bool,
    /// Master light switch `0x10` (all models).
    pub supports_led_switch: bool,
    /// Temperature history `0x40/0x41/0x42` (universal SDK query).
    pub supports_temp_history: bool,
    /// Experimental mode query capability.
    pub supports_experimental_mode: bool,
    /// Experimental mode set (`0x52 01 ...`, B6/B6X only).
    pub supports_experimental_set: bool,
    /// LED capabilities (firmware-gated).
    pub led: LedCapabilities,
    /// Cooling intensity thresholds for actual cold output.
    pub cold_intensity_thresholds: ColdIntensityThresholds,
}

impl CoolerCapabilities {
    /// LED effects available for a raw `runMode` byte.
    pub fn led_effects(&self, run_mode: u8) -> Vec<LedEffect> {
        self.led.effects_for_run_mode(run_mode)
    }

    /// Whether an LED effect is available for a raw `runMode`.
    pub fn supports_led_effect(&self, effect: LedEffect, run_mode: u8) -> bool {
        self.led.supports_effect(effect, run_mode)
    }

    /// Classify an actual cold output value with this model's thresholds.
    pub fn cold_intensity(&self, cold_output: u8) -> ColdIntensity {
        self.cold_intensity_thresholds.classify(cold_output)
    }

    /// Human-readable cold level: B5 voltage labels for voltage-semantics
    /// models, plain number otherwise.
    pub fn format_cold_level(&self, level: u8) -> String {
        if self.fixed.voltage_semantics {
            format_b5_cold_level(level)
        } else {
            level.to_string()
        }
    }

    /// Human-readable fan level: B5 voltage labels for voltage-semantics
    /// models, plain number otherwise.
    pub fn format_wind_level(&self, level: u16) -> String {
        if self.fixed.voltage_semantics && level <= u8::MAX as u16 {
            format_b5_wind_level(level as u8)
        } else {
            level.to_string()
        }
    }

    /// Default colour for the Always-on effect (B8X ipType 3 uses `#FFE01C`).
    pub fn always_on_default_color(&self, ip_type: u8) -> Rgb {
        if self.model == CoolerModel::B8X && ip_type == 3 {
            [0xFF, 0xE0, 0x1C]
        } else {
            DEFAULT_ALWAYS_ON_RGB
        }
    }
}

// --- static capability tables ----------------------------------------------

const NO_SMART: [SmartPresetInfo; 0] = [];
const NO_FIXED_PRESETS: [FixedPresetSpec; 0] = [];
const NO_COLD_PRESETS: [u8; 0] = [];
const NO_OVERCLOCK_COLD: [u8; 0] = [];

const SMART_B5: [SmartPresetInfo; 3] = [
    SmartPresetInfo {
        name_zh: "静音",
        name_en: "Silent",
        target_temp: 18,
        wind: 77,
        cold: 115,
        wind_overclock: 77,
        cold_overclock: 134,
    },
    SmartPresetInfo {
        name_zh: "标准",
        name_en: "Standard",
        target_temp: 16,
        wind: 95,
        cold: 115,
        wind_overclock: 95,
        cold_overclock: 153,
    },
    SmartPresetInfo {
        name_zh: "极寒",
        name_en: "Max",
        target_temp: 16,
        wind: 115,
        cold: 115,
        wind_overclock: 134,
        cold_overclock: 173,
    },
];

const SMART_B6: [SmartPresetInfo; 2] = [
    SmartPresetInfo {
        name_zh: "静音",
        name_en: "Silent",
        target_temp: 12,
        wind: 4500,
        cold: 125,
        wind_overclock: 5000,
        cold_overclock: 178,
    },
    SmartPresetInfo {
        name_zh: "极寒",
        name_en: "Max",
        target_temp: 8,
        wind: 4500,
        cold: 125,
        wind_overclock: 5500,
        cold_overclock: 178,
    },
];

const SMART_B7: [SmartPresetInfo; 2] = [
    SmartPresetInfo {
        name_zh: "静音",
        name_en: "Silent",
        target_temp: 10,
        wind: 4500,
        cold: 104,
        wind_overclock: 4500,
        cold_overclock: 155,
    },
    SmartPresetInfo {
        name_zh: "极寒",
        name_en: "Max",
        target_temp: 6,
        wind: 5500,
        cold: 104,
        wind_overclock: 5500,
        cold_overclock: 155,
    },
];

const SMART_B8X: [SmartPresetInfo; 3] = [
    SmartPresetInfo {
        name_zh: "静音",
        name_en: "Silent",
        target_temp: 6,
        wind: 4000,
        cold: 92,
        wind_overclock: 4000,
        cold_overclock: 145,
    },
    SmartPresetInfo {
        name_zh: "标准",
        name_en: "Standard",
        target_temp: 2,
        wind: 4000,
        cold: 92,
        wind_overclock: 4500,
        cold_overclock: 155,
    },
    SmartPresetInfo {
        name_zh: "极寒",
        name_en: "Max",
        target_temp: 0,
        wind: 4000,
        cold: 92,
        wind_overclock: 5700,
        cold_overclock: 175,
    },
];

const SMART_B9X: [SmartPresetInfo; 2] = [
    SmartPresetInfo {
        name_zh: "静音",
        name_en: "Silent",
        target_temp: 6,
        wind: 4000,
        cold: 145,
        wind_overclock: 4000,
        cold_overclock: 145,
    },
    SmartPresetInfo {
        name_zh: "极寒",
        name_en: "Max",
        target_temp: 0,
        wind: 5500,
        cold: 175,
        wind_overclock: 5500,
        cold_overclock: 175,
    },
];

const COLD_B5: [u8; 1] = [115];
const COLD_B6: [u8; 1] = [125];
const COLD_B7: [u8; 4] = [104, 149, 155, 199];
const COLD_B8X_B9X: [u8; 3] = [145, 155, 175];
const OC_COLD_B5: [u8; 3] = [134, 153, 173];
const OC_COLD_B6: [u8; 2] = [178, 200];

const FIXED_PRESETS_B7: [FixedPresetSpec; 4] = [
    FixedPresetSpec {
        name_zh: "节能",
        name_en: "Energy saving",
        cold: 104,
        wind: None,
    },
    FixedPresetSpec {
        name_zh: "标准",
        name_en: "Standard",
        cold: 149,
        wind: None,
    },
    FixedPresetSpec {
        name_zh: "强劲",
        name_en: "Strong",
        cold: 155,
        wind: None,
    },
    FixedPresetSpec {
        name_zh: "极强",
        name_en: "Max",
        cold: 199,
        wind: None,
    },
];

const FIXED_PRESETS_B8X_B9X: [FixedPresetSpec; 3] = [
    FixedPresetSpec {
        name_zh: "节能",
        name_en: "Energy saving",
        cold: 145,
        wind: Some(4000),
    },
    FixedPresetSpec {
        name_zh: "强劲",
        name_en: "Strong",
        cold: 155,
        wind: Some(4500),
    },
    FixedPresetSpec {
        name_zh: "极强",
        name_en: "Max",
        cold: 175,
        wind: Some(5700),
    },
];

const LED_NONE: [LedEffect; 0] = [];
const LED_B6_B7_BASE: [LedEffect; 3] = [LedEffect::Flow, LedEffect::Breathing, LedEffect::AlwaysOn];
const LED_B6X_B7X_BASE: [LedEffect; 4] = [
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
];
const LED_B8X_WITHOUT_ALWAYS_ON: [LedEffect; 6] = [
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
    LedEffect::MultiColorRotation,
    LedEffect::Pulsating,
];
const LED_B8X_FULL: [LedEffect; 7] = [
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
    LedEffect::AlwaysOn,
    LedEffect::MultiColorRotation,
    LedEffect::Pulsating,
];
const LED_B9X_BASE: [LedEffect; 10] = [
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
    LedEffect::AlwaysOn,
    LedEffect::MultiColorRotation,
    LedEffect::Pulsating,
    LedEffect::Rhythm,
    LedEffect::Cyberpunk,
    LedEffect::Collision,
];

const LED_B6_ALL: [LedEffect; 4] = [
    LedEffect::SmartControl,
    LedEffect::Flow,
    LedEffect::Breathing,
    LedEffect::AlwaysOn,
];
const LED_B6X_ALL: [LedEffect; 5] = [
    LedEffect::SmartControl,
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
];
const LED_B8X_ALL: [LedEffect; 8] = [
    LedEffect::SmartControl,
    LedEffect::Flow,
    LedEffect::Gradient,
    LedEffect::Breathing,
    LedEffect::Cutover,
    LedEffect::AlwaysOn,
    LedEffect::MultiColorRotation,
    LedEffect::Pulsating,
];
const LED_B9X_ALL: [LedEffect; 11] = LedEffect::ALL;

/// All effects a model can ever use (including runMode-dynamic 0x0C and, for
/// B8X, the firmware-gated 0x0B). Used by frame validation and the simulator.
pub(crate) fn static_effects_for_model(model: CoolerModel) -> &'static [LedEffect] {
    match model {
        CoolerModel::B3 | CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => &LED_NONE,
        CoolerModel::B6 | CoolerModel::B7 => &LED_B6_ALL,
        CoolerModel::B6X | CoolerModel::B7X => &LED_B6X_ALL,
        CoolerModel::B8X => &LED_B8X_ALL,
        CoolerModel::B9X => &LED_B9X_ALL,
    }
}

/// Whether the model supports `0x50/0x51` LED configuration.
pub(crate) fn model_has_led_config(model: CoolerModel) -> bool {
    !matches!(
        model,
        CoolerModel::B3 | CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X
    )
}

fn fixed_capabilities(model: CoolerModel) -> FixedModeInfo {
    match model {
        CoolerModel::B3 => FixedModeInfo {
            supported: false,
            fan_slider: true,
            fan_min: 120,
            fan_max: 255,
            fan_step: 1,
            voltage_semantics: false,
            cold_presets: &NO_COLD_PRESETS,
            presets: &NO_FIXED_PRESETS,
            regular_cold: None,
            fixed_is_overclock: false,
            supports_overclock_mode: false,
            overclock_cold: None,
            overclock_wind: None,
            overclock_cold_values: &NO_OVERCLOCK_COLD,
            description: "B3 无模式选择：风扇滑块 120-255（0x11），制冷 0x12（SDK）",
        },
        CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => FixedModeInfo {
            supported: true,
            fan_slider: true,
            fan_min: 57,
            fan_max: 115,
            fan_step: 1,
            voltage_semantics: true,
            cold_presets: &COLD_B5,
            presets: &NO_FIXED_PRESETS,
            regular_cold: None,
            fixed_is_overclock: false,
            supports_overclock_mode: true,
            overclock_cold: Some(173),
            overclock_wind: Some(134),
            overclock_cold_values: &OC_COLD_B5,
            description: "B5 手动 22：制冷 115（4.0V），风扇电压档 57-115；超频 23：风 134 / 冷 173",
        },
        CoolerModel::B6 | CoolerModel::B6X => FixedModeInfo {
            supported: true,
            fan_slider: true,
            fan_min: 4500,
            fan_max: 5500,
            fan_step: 100,
            voltage_semantics: false,
            cold_presets: &COLD_B6,
            presets: &NO_FIXED_PRESETS,
            regular_cold: None,
            fixed_is_overclock: true,
            supports_overclock_mode: true,
            overclock_cold: Some(178),
            overclock_wind: None,
            overclock_cold_values: &OC_COLD_B6,
            description: "B6 mode 2 固定/超频 23：风扇 4500-5500，制冷 178/200；手动 22：制冷 125",
        },
        CoolerModel::B7 | CoolerModel::B7X => FixedModeInfo {
            supported: true,
            fan_slider: true,
            fan_min: 4500,
            fan_max: 5500,
            fan_step: 100,
            voltage_semantics: false,
            cold_presets: &COLD_B7,
            presets: &FIXED_PRESETS_B7,
            regular_cold: None,
            fixed_is_overclock: false,
            supports_overclock_mode: true,
            overclock_cold: None,
            overclock_wind: None,
            overclock_cold_values: &NO_OVERCLOCK_COLD,
            description: "B7 固定 mode 1：冷量预设 104/149/155/199，风速 4500-5500 步进 100",
        },
        CoolerModel::B8X => FixedModeInfo {
            supported: true,
            fan_slider: true,
            fan_min: 4000,
            fan_max: 5700,
            fan_step: 100,
            voltage_semantics: false,
            cold_presets: &COLD_B8X_B9X,
            presets: &FIXED_PRESETS_B8X_B9X,
            regular_cold: Some(92),
            fixed_is_overclock: false,
            supports_overclock_mode: true,
            overclock_cold: None,
            overclock_wind: None,
            overclock_cold_values: &NO_OVERCLOCK_COLD,
            description: "B8X 固定 mode 1 三档预设：145/4000、155/4500、175/5700（常规槽 92/4000）",
        },
        CoolerModel::B9X => FixedModeInfo {
            supported: true,
            fan_slider: true,
            fan_min: 4000,
            fan_max: 5700,
            fan_step: 100,
            voltage_semantics: false,
            cold_presets: &COLD_B8X_B9X,
            presets: &FIXED_PRESETS_B8X_B9X,
            regular_cold: Some(92),
            fixed_is_overclock: false,
            supports_overclock_mode: true,
            overclock_cold: None,
            overclock_wind: None,
            overclock_cold_values: &NO_OVERCLOCK_COLD,
            description: "B9X 固定 mode 1 三档预设：145/4000、155/4500、175/5700（Flutter 两槽同值）",
        },
    }
}

// ---------------------------------------------------------------------------
// Model-aware 0x13 status decoding
// ---------------------------------------------------------------------------

/// Decode a `0x13` status frame using the layout for `model`.
///
/// Implements the five branches of `docs/all-models-protocol.md` §2:
/// * B3: 9-byte frame (`[1]` sign, `[2]` integer temperature, `[6]` wind,
///   `[7]` cold, `[8] == 1` light, fixed run mode 1).
/// * B5 / B5Pro / B5X: 10-16+ byte frame, little-endian speed `[11]<<8 | [10]`.
/// * B6 / B6X: 20-byte frame, speed `[11]*100 + [10]`, wind `[6]*100 + [18]`,
///   mode `3` folded into Smart + `mode_custom = true`, nibble alarms in `[17]`.
/// * B7 / B7X: 18+ byte frame using the shared D/E layout, ignoring timed and
///   freeze bits in `[17]` and `[18][19]`.
/// * B8X / B9X: complete 20-byte frame (same as [`Status::from_frame`]).
pub fn parse_status_for(model: CoolerModel, data: &[u8]) -> Result<Status, DecodeError> {
    let Some(&opcode) = data.first() else {
        return Err(CodecError::truncated(1, 0));
    };
    if opcode != 0x13 {
        return Err(CodecError::unexpected(opcode, "0x13 status frame"));
    }
    match model.protocol_family() {
        ProtocolFamily::GroupA_B3 => parse_status_b3(data),
        ProtocolFamily::GroupB_B5 => parse_status_b5(data),
        ProtocolFamily::GroupC_B6 => parse_status_b6(data),
        ProtocolFamily::GroupD_B7 => parse_status_b7(data),
        ProtocolFamily::GroupE_B8_B9 => Status::from_frame(data),
    }
}

fn sign_temperature_tenths(sign_byte: u8, integer: u8, decimal: u8) -> i16 {
    let magnitude = (integer as i16) * 10 + decimal as i16;
    if sign_byte == 0 {
        -magnitude
    } else {
        magnitude
    }
}

fn parse_status_b3(data: &[u8]) -> Result<Status, DecodeError> {
    if data.len() < 9 {
        return Err(CodecError::truncated(9, data.len()));
    }
    let tenths = sign_temperature_tenths(data[1], data[2], 0);
    let wind = data[6];
    let cold = data[7];
    Ok(Status {
        ip_type: 0,
        run_mode: RunMode::Fixed,
        power_tier: PowerTier::W10,
        cold_setpoint: cold,
        wind_setpoint: wind as u16,
        target_temp: 0,
        cold_temp_c: tenths as f32 / 10.0,
        cold_temp_tenths: tenths,
        hot_temp_c: 0,
        cold_output: cold,
        wind_duty: wind,
        fan_rpm: 0,
        light_on: data[8] == 1,
        led_effect: 0,
        quick_switch: 0,
        flags: 0,
        cold_protection_on: false,
        running_in_max_level: false,
        timed_repeat: false,
        timed_running: false,
        hot_alarm: false,
        cold_alarm: false,
        countdown_in_seconds: false,
        freeze_on: false,
        countdown_raw: 0,
        overclock_usable_bool: None,
        mode_custom: None,
        cold_level_overclock: None,
        wind_level_overclock: None,
    })
}

fn parse_status_b5(data: &[u8]) -> Result<Status, DecodeError> {
    if data.len() < 10 {
        return Err(CodecError::truncated(10, data.len()));
    }
    let tenths = sign_temperature_tenths(data[1], data[2], data[3]);
    let run_mode = RunMode::from_code(data[4])
        .ok_or_else(|| CodecError::invalid(format!("B5 status run mode {} invalid", data[4])))?;
    if run_mode == RunMode::Expert || run_mode == RunMode::Custom {
        return Err(CodecError::invalid(format!(
            "B5 status run mode {} is not defined (0/1/2 only)",
            data[4]
        )));
    }
    let ok_bool = data[5] == 0xFF;
    // Speed occupies [10] (low) and [11] (high): both bytes must be present.
    let speed = if data.len() > 11 {
        ((data[11] as u16) << 8) + data[10] as u16
    } else {
        0
    };
    let wind_oc = if data.len() > 12 { Some(data[12] as u16) } else { None };
    let cold_oc = if data.len() > 13 { Some(data[13]) } else { None };
    let wind_run = if data.len() > 14 { data[14] } else { 0 };
    let cold_run = if data.len() > 15 { data[15] } else { 0 };
    Ok(Status {
        ip_type: 0,
        run_mode,
        power_tier: if ok_bool { PowerTier::W30 } else { PowerTier::W10 },
        cold_setpoint: data[7],
        wind_setpoint: data[6] as u16,
        target_temp: data[9],
        cold_temp_c: tenths as f32 / 10.0,
        cold_temp_tenths: tenths,
        hot_temp_c: 0,
        cold_output: cold_run,
        wind_duty: wind_run,
        fan_rpm: speed,
        light_on: data[8] == 0xFF,
        led_effect: 0,
        quick_switch: 0,
        flags: 0,
        cold_protection_on: false,
        running_in_max_level: false,
        timed_repeat: false,
        timed_running: false,
        hot_alarm: false,
        cold_alarm: false,
        countdown_in_seconds: false,
        freeze_on: false,
        countdown_raw: 0,
        overclock_usable_bool: Some(ok_bool),
        mode_custom: None,
        cold_level_overclock: cold_oc,
        wind_level_overclock: wind_oc,
    })
}

fn parse_status_b6(data: &[u8]) -> Result<Status, DecodeError> {
    if data.len() < NOTIFICATION_LEN {
        return Err(CodecError::truncated(NOTIFICATION_LEN, data.len()));
    }
    let raw_mode = data[4];
    let (run_mode, mode_custom) = if raw_mode == 3 {
        (RunMode::Smart, true)
    } else {
        let mode = match raw_mode {
            0 => RunMode::Smart,
            1 => RunMode::Fixed,
            2 => RunMode::Overclock,
            other => {
                return Err(CodecError::invalid(format!(
                    "B6 status run mode {other} invalid (0/1/2, 3 folds to Smart+modeCustom)"
                )))
            }
        };
        (mode, false)
    };
    let ok_bool = data[5] == 0xFF;
    let tenths = decode_cold_temp_tenths(data[2] as i8, data[3]);
    let wind = (data[6] as u16) * 100 + data[18] as u16;
    let speed = (data[11] as u16) * 100 + data[10] as u16;
    let wind_oc = (data[12] as u16) * 100 + data[19] as u16;
    let high_nibble = data[17] >> 4;
    let flags = data[17];
    Ok(Status {
        ip_type: data[1],
        run_mode,
        power_tier: if ok_bool { PowerTier::W30 } else { PowerTier::W10 },
        cold_setpoint: data[7],
        wind_setpoint: wind,
        target_temp: data[9],
        cold_temp_c: tenths as f32 / 10.0,
        cold_temp_tenths: tenths,
        hot_temp_c: data[16] as i8,
        cold_output: data[15],
        wind_duty: data[14],
        fan_rpm: speed,
        light_on: data[8] == 0xFF,
        led_effect: 0,
        quick_switch: 0,
        flags,
        cold_protection_on: data[17] & 0x0F == 1,
        running_in_max_level: false,
        timed_repeat: false,
        timed_running: false,
        hot_alarm: high_nibble == 1,
        cold_alarm: high_nibble == 2,
        countdown_in_seconds: false,
        freeze_on: false,
        countdown_raw: 0,
        overclock_usable_bool: Some(ok_bool),
        mode_custom: Some(mode_custom),
        cold_level_overclock: Some(data[13]),
        wind_level_overclock: Some(wind_oc),
    })
}

fn parse_status_b7(data: &[u8]) -> Result<Status, DecodeError> {
    if data.len() < 18 {
        return Err(CodecError::truncated(18, data.len()));
    }
    let run_mode_raw = data[2] >> 4;
    let run_mode = RunMode::from_code(run_mode_raw)
        .ok_or_else(|| CodecError::invalid(format!("B7 status run mode {run_mode_raw} invalid")))?;
    let tier_raw = data[2] & 0x0F;
    let power_tier = PowerTier::from_code(tier_raw)
        .ok_or_else(|| CodecError::invalid(format!("B7 status power tier {tier_raw} invalid")))?;
    let tenths = decode_cold_temp_tenths(data[7] as i8, data[8]);
    let flags = data[17];
    Ok(Status {
        ip_type: data[1],
        run_mode,
        power_tier,
        cold_setpoint: data[3],
        wind_setpoint: (data[4] as u16) * 100 + data[5] as u16,
        target_temp: data[6],
        cold_temp_c: tenths as f32 / 10.0,
        cold_temp_tenths: tenths,
        hot_temp_c: data[9] as i8,
        cold_output: data[10],
        wind_duty: data[11],
        fan_rpm: (data[12] as u16) * 100 + data[13] as u16,
        light_on: data[14] == 0xFF,
        led_effect: data[15],
        quick_switch: data[16],
        flags,
        cold_protection_on: flags & 0x01 != 0,
        running_in_max_level: false,
        timed_repeat: false,
        timed_running: false,
        hot_alarm: flags & 0x10 != 0,
        cold_alarm: flags & 0x20 != 0,
        countdown_in_seconds: false,
        freeze_on: false,
        countdown_raw: 0,
        overclock_usable_bool: Some(power_tier != PowerTier::W10),
        mode_custom: None,
        cold_level_overclock: None,
        wind_level_overclock: None,
    })
}

// ---------------------------------------------------------------------------
// Model-aware safe frame whitelist
// ---------------------------------------------------------------------------

/// Validate a host-to-device frame against the model-specific whitelist from
/// `docs/all-models-protocol.md` §5.3.
///
/// Universal base commands: `10 00/FF`, `A5 A0 00 00`, `24 00`, `61`, `52 00`,
/// `40 00`. `FF 0A`, `0x25`, `0x30`, `0x33`, `0x34`, `0x13` and two-byte `0x26`
/// are rejected for every model. `0x32` is allowed only as the 3-byte
/// cold-protection frame `32 00 00/01` on B6/B6X/B7/B7X/B8X/B9X
/// (`32 01 ...` over-heat protection is always rejected).
pub fn validate_frame_for(model: CoolerModel, frame: &[u8]) -> Result<(), CodecError> {
    let Some(&opcode) = frame.first() else {
        return Err(CodecError::unsafe_frame("empty frame"));
    };
    let family = model.protocol_family();
    match opcode {
        0xFF | 0x25 | 0x30 | 0x33 | 0x34 => Err(CodecError::unsafe_frame(format!(
            "opcode 0x{opcode:02X} is forbidden for all models: {}",
            codec::hex(frame)
        ))),
        0x13 => Err(CodecError::unsafe_frame(
            "0x13 is device->host only and must never be sent",
        )),
        0x10 | 0xA5 | 0x24 | 0x40 | 0x61 => codec::validate_frame(frame),
        0x32 => {
            if !matches!(
                model,
                CoolerModel::B6
                    | CoolerModel::B6X
                    | CoolerModel::B7
                    | CoolerModel::B7X
                    | CoolerModel::B8X
                    | CoolerModel::B9X
            ) {
                return Err(CodecError::unsafe_frame(format!(
                    "0x32 cold protection switch is not supported on {}",
                    model.display_name()
                )));
            }
            codec::validate_frame(frame)
        }
        0x50 | 0x51 => {
            if !model_has_led_config(model) {
                return Err(CodecError::unsafe_frame(format!(
                    "0x{opcode:02X} LED configuration is not supported on {}",
                    model.display_name()
                )));
            }
            codec::validate_frame(frame)?;
            let effect_code = frame[1];
            if opcode == 0x50 || effect_code != 0 {
                if let Some(effect) = LedEffect::from_code(effect_code) {
                    if !static_effects_for_model(model).contains(&effect) {
                        return Err(CodecError::invalid(format!(
                            "LED effect 0x{:02X} is not available on {}",
                            effect.code(),
                            model.display_name()
                        )));
                    }
                }
            }
            Ok(())
        }
        0x52 => {
            let is_set = frame.len() == 4;
            let is_b6_off = is_set && frame == [0x52, 0x00, 0x00, 0x00];
            if is_b6_off {
                if model == CoolerModel::B6 || model == CoolerModel::B6X {
                    return Ok(());
                }
                return Err(CodecError::invalid(format!(
                    "0x52 00 00 00 is only valid on B6/B6X, not {}",
                    model.display_name()
                )));
            }
            codec::validate_frame(frame)?;
            if is_set && !matches!(model, CoolerModel::B6 | CoolerModel::B6X) {
                return Err(CodecError::invalid(format!(
                    "0x52 experimental set is only supported on B6/B6X, not {}",
                    model.display_name()
                )));
            }
            Ok(())
        }
        0x20 => {
            if !matches!(family, ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9) {
                return Err(CodecError::unsafe_frame(format!(
                    "0x20 mode frame is not supported on {}; B5/B6 use 0x21/0x22/0x23",
                    model.display_name()
                )));
            }
            if model != CoolerModel::B9X && (frame.len() == 11 || (frame.len() > 1 && frame[1] == 4)) {
                return Err(CodecError::invalid(format!(
                    "0x20 mode 4 / 11-byte custom curve frame is only supported on B9X, not {}",
                    model.display_name()
                )));
            }
            validate_model_mode_frame(model, frame)
        }
        0x21 => match family {
            ProtocolFamily::GroupA_B3 => Err(CodecError::unsafe_frame(
                "0x21/0x22/0x23 mode frames are not used on B3",
            )),
            ProtocolFamily::GroupB_B5 => validate_b5_smart_frame(frame),
            ProtocolFamily::GroupC_B6 => validate_b6_smart_frame(frame),
            ProtocolFamily::GroupD_B7 | ProtocolFamily::GroupE_B8_B9 => codec::validate_frame(frame),
        },
        0x22 => match model {
            CoolerModel::B9X => codec::validate_frame(frame),
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => validate_b5_manual_frame(frame),
            CoolerModel::B6 | CoolerModel::B6X => validate_b6_manual_frame(frame),
            _ => Err(CodecError::unsafe_frame(format!(
                "0x22 is not supported on {}",
                model.display_name()
            ))),
        },
        0x23 => match model {
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                validate_b5_overclock_frame(frame)
            }
            CoolerModel::B6 | CoolerModel::B6X => validate_b6_overclock_frame(frame),
            _ => Err(CodecError::unsafe_frame(format!(
                "0x23 is not supported on {}",
                model.display_name()
            ))),
        },
        0x26 => match model {
            CoolerModel::B8X | CoolerModel::B9X => codec::validate_frame(frame),
            _ => Err(CodecError::unsafe_frame(format!(
                "0x26 Anti-freeze / OC Experience is not supported on {}",
                model.display_name()
            ))),
        },
        0x60 => match model {
            CoolerModel::B8X | CoolerModel::B9X => codec::validate_frame(frame),
            _ => Err(CodecError::unsafe_frame(format!(
                "0x60 timed shutdown is not supported on {}",
                model.display_name()
            ))),
        },
        0x11 | 0x12 => {
            if model != CoolerModel::B3 {
                return Err(CodecError::unsafe_frame(format!(
                    "legacy level command 0x{opcode:02X} is only allowed on B3, not {}",
                    model.display_name()
                )));
            }
            if frame.len() != 2 {
                return Err(CodecError::invalid(format!(
                    "0x{opcode:02X} must be 2 bytes, got {}",
                    frame.len()
                )));
            }
            if !(120..=255).contains(&frame[1]) {
                return Err(CodecError::invalid(format!(
                    "B3 level {} outside clamped range 120..=255",
                    frame[1]
                )));
            }
            Ok(())
        }
        _ => {
            if codec::is_forbidden_opcode(opcode) {
                Err(CodecError::unsafe_frame(format!(
                    "opcode 0x{opcode:02X} is forbidden for all models: {}",
                    codec::hex(frame)
                )))
            } else {
                Err(CodecError::unsafe_frame(format!(
                    "opcode 0x{opcode:02X} is not on the safe command whitelist: {}",
                    codec::hex(frame)
                )))
            }
        }
    }
}

const B5_VALID_LEVELS: [u8; 10] = [0, 19, 38, 57, 77, 95, 115, 134, 153, 173];

fn is_b5_level(value: u8) -> bool {
    B5_VALID_LEVELS.contains(&value)
}

fn validate_model_wind_slot(
    hi: u8,
    lo: u8,
    min_rpm: u16,
    max_rpm: u16,
    name: &str,
) -> Result<(), CodecError> {
    if hi == 0 && lo == 0 {
        return Ok(());
    }
    if lo > 99 {
        return Err(CodecError::invalid(format!(
            "{name} low byte {lo} must be 0..=99"
        )));
    }
    let rpm = (hi as u16) * 100 + lo as u16;
    if !(min_rpm..=max_rpm).contains(&rpm) {
        return Err(CodecError::invalid(format!(
            "{name} {rpm} RPM outside {min_rpm}..={max_rpm}"
        )));
    }
    Ok(())
}

fn validate_model_mode_frame(model: CoolerModel, frame: &[u8]) -> Result<(), CodecError> {
    match frame.len() {
        9 => {
            let mode = frame[1];
            if mode > 3 {
                return Err(CodecError::invalid(format!(
                    "{} 9-byte 0x20 frame supports modes 0..=3, got mode {mode}",
                    model.display_name()
                )));
            }
            let target = frame[5];
            let (wind_min, wind_max) = if matches!(model, CoolerModel::B7 | CoolerModel::B7X) {
                (4500u16, 5500u16)
            } else {
                (WIND_LEVEL_MIN_B9X, WIND_LEVEL_MAX_OVERCLOCK_B9X)
            };
            validate_model_wind_slot(frame[3], frame[4], wind_min, wind_max, "overclock wind slot")?;
            validate_model_wind_slot(frame[7], frame[8], wind_min, wind_max, "normal wind slot")?;
            match model {
                CoolerModel::B7 | CoolerModel::B7X => match mode {
                    0 => {
                        if target != 6 && target != 10 {
                            return Err(CodecError::invalid(format!(
                                "B7 Smart target byte {target} must be 6 or 10"
                            )));
                        }
                    }
                    1 => {
                        if target != 0 {
                            return Err(CodecError::invalid(format!(
                                "B7 Fixed target byte {target} must be 0"
                            )));
                        }
                    }
                    2 => {
                        if target > 20 {
                            return Err(CodecError::invalid(format!(
                                "B7 target byte {target} out of range 0..=20"
                            )));
                        }
                    }
                    3 => {
                        if target != 0 && !(6..=16).contains(&target) {
                            return Err(CodecError::invalid(format!(
                                "B7 Expert target {target} °C must be 6..=16 (or 0 placeholder)"
                            )));
                        }
                    }
                    _ => unreachable!(),
                },
                CoolerModel::B8X => match mode {
                    0 => {
                        if ![0u8, 2, 6].contains(&target) {
                            return Err(CodecError::invalid(format!(
                                "B8X Smart target byte {target} must be 0/2/6"
                            )));
                        }
                    }
                    1 => {
                        if target != 0 {
                            return Err(CodecError::invalid(format!(
                                "B8X Fixed target byte {target} must be 0"
                            )));
                        }
                    }
                    2 => {
                        if target > 20 {
                            return Err(CodecError::invalid(format!(
                                "B8X target byte {target} out of range 0..=20"
                            )));
                        }
                    }
                    3 => {
                        if target > 20 {
                            return Err(CodecError::invalid(format!(
                                "B8X Expert target {target} °C outside 1..=20 (or 0 placeholder)"
                            )));
                        }
                    }
                    _ => unreachable!(),
                },
                CoolerModel::B9X => match mode {
                    0 => {
                        if target != 0 && target != 6 {
                            return Err(CodecError::invalid(format!(
                                "B9X Smart target byte must be 0 (Max) or 6 (Silent), got {target}"
                            )));
                        }
                    }
                    1 => {
                        if target != 0 && target != 6 {
                            return Err(CodecError::invalid(format!(
                                "B9X Fixed target byte must be 0 (or captured tab-switch leftover 6), got {target}"
                            )));
                        }
                    }
                    2 | 3 => {
                        if target > 20 {
                            return Err(CodecError::invalid(format!(
                                "B9X target byte {target} out of range 0..=20"
                            )));
                        }
                    }
                    _ => unreachable!(),
                },
                _ => {
                    return Err(CodecError::unsafe_frame(format!(
                        "0x20 mode frame is not supported on {}",
                        model.display_name()
                    )))
                }
            }
            Ok(())
        }
        11 => {
            if model != CoolerModel::B9X {
                return Err(CodecError::invalid(format!(
                    "11-byte 0x20 custom curve frame is only supported on B9X, not {}",
                    model.display_name()
                )));
            }
            codec::validate_frame(frame)
        }
        n => Err(CodecError::invalid(format!(
            "0x20 frame must be 9 bytes or 11 bytes (B9X custom), got {n}"
        ))),
    }
}

fn validate_b5_smart_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 6 {
        return Err(CodecError::invalid(format!(
            "B5 0x21 Smart frame must be 6 bytes, got {}",
            frame.len()
        )));
    }
    let target = frame[1];
    if target != 16 && target != 18 {
        return Err(CodecError::invalid(format!(
            "B5 Smart target {target} must be 16 or 18"
        )));
    }
    for (idx, name) in [(2, "cold"), (3, "wind"), (4, "coldOverclock"), (5, "windOverclock")] {
        if !is_b5_level(frame[idx]) {
            return Err(CodecError::invalid(format!(
                "B5 Smart {name} level {} is not a voltage level",
                frame[idx]
            )));
        }
    }
    Ok(())
}

fn validate_b5_manual_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 3 {
        return Err(CodecError::invalid(format!(
            "B5 0x22 manual frame must be 3 bytes, got {}",
            frame.len()
        )));
    }
    if frame[1] != 115 {
        return Err(CodecError::invalid(format!(
            "B5 manual cold level must be 115 (4.0V), got {}",
            frame[1]
        )));
    }
    if !(57..=115).contains(&frame[2]) {
        return Err(CodecError::invalid(format!(
            "B5 manual wind level {} outside 57..=115",
            frame[2]
        )));
    }
    Ok(())
}

fn validate_b5_overclock_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 3 {
        return Err(CodecError::invalid(format!(
            "B5 0x23 overclock frame must be 3 bytes, got {}",
            frame.len()
        )));
    }
    if ![134u8, 153, 173].contains(&frame[1]) {
        return Err(CodecError::invalid(format!(
            "B5 overclock cold level {} must be 134/153/173",
            frame[1]
        )));
    }
    if ![77u8, 95, 115, 134].contains(&frame[2]) {
        return Err(CodecError::invalid(format!(
            "B5 overclock wind level {} must be 77/95/115/134",
            frame[2]
        )));
    }
    Ok(())
}

fn validate_b6_smart_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 9 {
        return Err(CodecError::invalid(format!(
            "B6 0x21 Smart frame must be 9 bytes, got {} (two-byte 0x21 is quick switch on B7+ only)",
            frame.len()
        )));
    }
    let target = frame[1];
    if target != 8 && target != 12 {
        return Err(CodecError::invalid(format!(
            "B6 Smart target {target} must be 8 or 12"
        )));
    }
    if frame[2] != 125 {
        return Err(CodecError::invalid(format!(
            "B6 Smart cold level must be 125, got {}",
            frame[2]
        )));
    }
    let wind = (frame[3] as u16) * 100 + frame[6] as u16;
    if frame[6] > 99 || !(4500..=5500).contains(&wind) {
        return Err(CodecError::invalid(format!(
            "B6 Smart wind {wind} outside 4500..=5500"
        )));
    }
    if ![178u8, 200].contains(&frame[4]) {
        return Err(CodecError::invalid(format!(
            "B6 Smart cold overclock {} must be 178 or 200",
            frame[4]
        )));
    }
    let wind_oc = (frame[5] as u16) * 100 + frame[7] as u16;
    if frame[7] > 99 || !(4500..=5500).contains(&wind_oc) {
        return Err(CodecError::invalid(format!(
            "B6 Smart wind overclock {wind_oc} outside 4500..=5500"
        )));
    }
    if frame[8] > 1 {
        return Err(CodecError::invalid(format!(
            "B6 Smart modeCustom byte {} must be 0 or 1",
            frame[8]
        )));
    }
    Ok(())
}

fn validate_b6_manual_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 4 {
        return Err(CodecError::invalid(format!(
            "B6 0x22 manual frame must be 4 bytes, got {}",
            frame.len()
        )));
    }
    if frame[1] != 125 {
        return Err(CodecError::invalid(format!(
            "B6 manual cold level must be 125, got {}",
            frame[1]
        )));
    }
    let wind = (frame[2] as u16) * 100 + frame[3] as u16;
    if frame[3] > 99 || !(4500..=5500).contains(&wind) {
        return Err(CodecError::invalid(format!(
            "B6 manual wind {wind} outside 4500..=5500"
        )));
    }
    Ok(())
}

fn validate_b6_overclock_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 4 {
        return Err(CodecError::invalid(format!(
            "B6 0x23 fixed/overclock frame must be 4 bytes, got {}",
            frame.len()
        )));
    }
    if ![178u8, 200].contains(&frame[1]) {
        return Err(CodecError::invalid(format!(
            "B6 overclock cold {} must be 178 or 200",
            frame[1]
        )));
    }
    let wind = (frame[2] as u16) * 100 + frame[3] as u16;
    if frame[3] > 99 || !(4500..=5500).contains(&wind) {
        return Err(CodecError::invalid(format!(
            "B6 overclock wind {wind} outside 4500..=5500"
        )));
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Legacy / newer model encoders
// ---------------------------------------------------------------------------

/// B3 fan level (`11 <fan>`), clamped range 120..=255.
pub fn encode_b3_fan(fan: u8) -> Result<Frame, CodecError> {
    if !(120..=255).contains(&fan) {
        return Err(CodecError::invalid(format!(
            "B3 fan level {fan} outside 120..=255"
        )));
    }
    Frame::parse_for(CoolerModel::B3, [0x11, fan])
}

/// B3 cooling level (`12 <cold>`), SDK-only command, clamped range 120..=255.
pub fn encode_b3_cold(cold: u8) -> Result<Frame, CodecError> {
    if !(120..=255).contains(&cold) {
        return Err(CodecError::invalid(format!(
            "B3 cold level {cold} outside 120..=255"
        )));
    }
    Frame::parse_for(CoolerModel::B3, [0x12, cold])
}

fn u8_from_u16(value: u16, what: &str) -> Result<u8, CodecError> {
    u8::try_from(value).map_err(|_| {
        CodecError::invalid(format!("{what} {value} does not fit in a single voltage-level byte"))
    })
}

/// Split an RPM value into the on-wire `(hundreds, remainder)` bytes without
/// any truncating `as u8` cast.
///
/// The two-byte RPM encoding carries `hundreds` in a `u8` and the remainder in
/// `0..=99`, so values above `25_500` RPM cannot be represented and are
/// rejected instead of silently wrapping (for example `30_100` would otherwise
/// truncate to `45 * 100 + 0 = 4_500` and bypass range checks).
fn split_wind_rpm(wind: u16, what: &str) -> Result<(u8, u8), CodecError> {
    const MAX_WIND_RPM: u16 = 25_500;
    if wind > MAX_WIND_RPM {
        return Err(CodecError::invalid(format!(
            "{what} {wind} RPM exceeds the 2-byte RPM field maximum {MAX_WIND_RPM}"
        )));
    }
    let hi = u8::try_from(wind / 100).map_err(|_| {
        CodecError::invalid(format!(
            "{what} {wind} RPM hundreds byte does not fit in a single byte"
        ))
    })?;
    let lo = u8::try_from(wind % 100).map_err(|_| {
        CodecError::invalid(format!(
            "{what} {wind} RPM remainder byte does not fit in a single byte"
        ))
    })?;
    Ok((hi, lo))
}

/// B5 / B5Pro / B5X Smart preset (`0x21`, 6 bytes):
/// `21 <target> <cold> <wind> <coldOC> <windOC>`.
pub fn encode_b5_smart(spec: &SmartPresetInfo) -> Result<Frame, CodecError> {
    let cold_oc = spec.cold_overclock;
    let wind_oc = u8_from_u16(spec.wind_overclock, "B5 wind overclock")?;
    let wind = u8_from_u16(spec.wind, "B5 wind")?;
    Frame::parse_for(
        CoolerModel::B5,
        [0x21, spec.target_temp, spec.cold, wind, cold_oc, wind_oc],
    )
}

/// B5 / B5Pro / B5X manual mode (`0x22`, 3 bytes): `22 <cold> <wind>`.
pub fn encode_b5_manual(cold_level: u8, wind_level: u8) -> Result<Frame, CodecError> {
    Frame::parse_for(CoolerModel::B5, [0x22, cold_level, wind_level])
}

/// B5 / B5Pro / B5X overclock mode (`0x23`, 3 bytes): `23 <coldOC> <windOC>`.
pub fn encode_b5_overclock(
    cold_level_overclock: u8,
    wind_level_overclock: u8,
) -> Result<Frame, CodecError> {
    Frame::parse_for(
        CoolerModel::B5,
        [0x23, cold_level_overclock, wind_level_overclock],
    )
}

/// B6 / B6X Smart preset (`0x21`, 9 bytes):
/// `21 <target> <cold> <wind/100> <coldOC> <windOC/100> <wind%100> <windOC%100> 00`.
///
/// Note the byte order differs from `0x20`: `[4]` is coldOC and `[6]` is the
/// low byte of `wind`.
pub fn encode_b6_smart(spec: &SmartPresetInfo) -> Result<Frame, CodecError> {
    encode_b6_smart_custom(spec, false)
}

/// B6 / B6X Smart preset with an explicit `modeCustom` byte.
pub fn encode_b6_smart_custom(
    spec: &SmartPresetInfo,
    mode_custom: bool,
) -> Result<Frame, CodecError> {
    let (wind_hi, wind_lo) = split_wind_rpm(spec.wind, "B6 Smart wind")?;
    let (wind_oc_hi, wind_oc_lo) = split_wind_rpm(spec.wind_overclock, "B6 Smart wind overclock")?;
    let frame = Frame::parse_for(
        CoolerModel::B6,
        [
            0x21,
            spec.target_temp,
            spec.cold,
            wind_hi,
            spec.cold_overclock,
            wind_oc_hi,
            wind_lo,
            wind_oc_lo,
            u8::from(mode_custom),
        ],
    )?;
    Ok(frame)
}

/// B6 / B6X manual mode (`0x22`, 4 bytes): `22 <cold> <wind/100> <wind%100>`.
pub fn encode_b6_manual(cold_level: u8, wind_level: u16) -> Result<Frame, CodecError> {
    let (hi, lo) = split_wind_rpm(wind_level, "B6 manual wind")?;
    Frame::parse_for(CoolerModel::B6, [0x22, cold_level, hi, lo])
}

/// B6 / B6X fixed / overclock mode (`0x23`, 4 bytes):
/// `23 <coldOC> <windOC/100> <windOC%100>`.
pub fn encode_b6_overclock(
    cold_level_overclock: u8,
    wind_level_overclock: u16,
) -> Result<Frame, CodecError> {
    let (hi, lo) = split_wind_rpm(wind_level_overclock, "B6 overclock wind")?;
    Frame::parse_for(
        CoolerModel::B6,
        [0x23, cold_level_overclock, hi, lo],
    )
}

fn b7_cold_preset(value: u8) -> bool {
    COLD_B7.contains(&value)
}

fn validate_b7_smart_spec(spec: &SmartPresetInfo) -> Result<(), CodecError> {
    if spec.target_temp != 6 && spec.target_temp != 10 {
        return Err(CodecError::invalid(format!(
            "B7 Smart target {} must be 6 or 10",
            spec.target_temp
        )));
    }
    if !b7_cold_preset(spec.cold) || !b7_cold_preset(spec.cold_overclock) {
        return Err(CodecError::invalid(format!(
            "B7 Smart cold levels {}/{} must be 104/149/155/199",
            spec.cold, spec.cold_overclock
        )));
    }
    if !(4500..=5500).contains(&spec.wind) || !(4500..=5500).contains(&spec.wind_overclock) {
        return Err(CodecError::invalid(format!(
            "B7 Smart wind {}/{} outside 4500..=5500",
            spec.wind, spec.wind_overclock
        )));
    }
    Ok(())
}

/// B7 / B7X Smart preset (`0x20`, 9 bytes):
/// `20 00 <coldOC> <windOC/100> <windOC%100> <target> <cold> <wind/100> <wind%100>`.
pub fn encode_b7_smart(spec: &SmartPresetInfo) -> Result<Frame, CodecError> {
    validate_b7_smart_spec(spec)?;
    let (wind_oc_hi, wind_oc_lo) = split_wind_rpm(spec.wind_overclock, "B7 Smart wind overclock")?;
    let (wind_hi, wind_lo) = split_wind_rpm(spec.wind, "B7 Smart wind")?;
    Frame::parse_for(
        CoolerModel::B7,
        [
            0x20,
            0x00,
            spec.cold_overclock,
            wind_oc_hi,
            wind_oc_lo,
            spec.target_temp,
            spec.cold,
            wind_hi,
            wind_lo,
        ],
    )
}

/// B7 / B7X Fixed mode (`0x20 mode 1`, 9 bytes).
///
/// The UI sends the cold preset and the fan slider as separate zero-padded
/// frames, so both parts are optional; at least one must be present.
pub fn encode_b7_fixed(cold_level: Option<u8>, wind_level: Option<u16>) -> Result<Frame, CodecError> {
    if cold_level.is_none() && wind_level.is_none() {
        return Err(CodecError::invalid(
            "B7 fixed frame needs a cold preset and/or a wind level",
        ));
    }
    if let Some(cold) = cold_level {
        if !b7_cold_preset(cold) {
            return Err(CodecError::invalid(format!(
                "B7 fixed cold {cold} must be 104/149/155/199"
            )));
        }
    }
    if let Some(wind) = wind_level {
        if !(4500..=5500).contains(&wind) {
            return Err(CodecError::invalid(format!(
                "B7 fixed wind {wind} outside 4500..=5500"
            )));
        }
    }
    let cold = cold_level.unwrap_or(0);
    let (hi, lo) = match wind_level {
        Some(wind) => split_wind_rpm(wind, "B7 fixed wind")?,
        None => (0, 0),
    };
    Frame::parse_for(
        CoolerModel::B7,
        [0x20, 0x01, cold, hi, lo, 0x00, cold, hi, lo],
    )
}

/// B7 / B7X Fixed cold preset only frame (`20 01 <cold> 00 00 00 <cold> 00 00`).
pub fn encode_b7_fixed_cold(cold_level: u8) -> Result<Frame, CodecError> {
    encode_b7_fixed(Some(cold_level), None)
}

/// B7 / B7X Fixed wind slider only frame (`20 01 00 <hi> <lo> 00 00 <hi> <lo>`).
pub fn encode_b7_fixed_wind(wind_level: u16) -> Result<Frame, CodecError> {
    encode_b7_fixed(None, Some(wind_level))
}

/// B7 / B7X Expert mode (`0x20 mode 3`, 9 bytes).
///
/// The UI sends target temperature (6-16 °C) and fan limit (4500-5500) as
/// separate frames; both parts are optional, at least one must be present.
pub fn encode_b7_expert(target_temp: Option<u8>, wind_max: Option<u16>) -> Result<Frame, CodecError> {
    if target_temp.is_none() && wind_max.is_none() {
        return Err(CodecError::invalid(
            "B7 expert frame needs a target temperature and/or a wind limit",
        ));
    }
    if let Some(target) = target_temp {
        if !(6..=16).contains(&target) {
            return Err(CodecError::invalid(format!(
                "B7 expert target {target} °C outside 6..=16"
            )));
        }
    }
    if let Some(wind) = wind_max {
        if !(4500..=5500).contains(&wind) {
            return Err(CodecError::invalid(format!(
                "B7 expert wind limit {wind} outside 4500..=5500"
            )));
        }
    }
    let (hi, lo) = match wind_max {
        Some(wind) => split_wind_rpm(wind, "B7 expert wind limit")?,
        None => (0, 0),
    };
    Frame::parse_for(
        CoolerModel::B7,
        [
            0x20,
            0x03,
            0x00,
            hi,
            lo,
            target_temp.unwrap_or(0),
            0x00,
            hi,
            lo,
        ],
    )
}

/// B7 / B7X Expert target temperature only (`20 03 00 00 00 <target> 00 00 00`).
pub fn encode_b7_expert_target(target_temp: u8) -> Result<Frame, CodecError> {
    encode_b7_expert(Some(target_temp), None)
}

/// B7 / B7X Expert wind limit only (`20 03 00 <hi> <lo> 00 00 <hi> <lo>`).
pub fn encode_b7_expert_wind(wind_max: u16) -> Result<Frame, CodecError> {
    encode_b7_expert(None, Some(wind_max))
}

fn validate_b8x_smart_spec(spec: &SmartPresetInfo) -> Result<(), CodecError> {
    if ![0u8, 2, 6].contains(&spec.target_temp) {
        return Err(CodecError::invalid(format!(
            "B8X Smart target {} must be 0/2/6",
            spec.target_temp
        )));
    }
    if ![92u8, 145, 155, 175].contains(&spec.cold) {
        return Err(CodecError::invalid(format!(
            "B8X Smart cold {} must be 92/145/155/175",
            spec.cold
        )));
    }
    if ![145u8, 155, 175].contains(&spec.cold_overclock) {
        return Err(CodecError::invalid(format!(
            "B8X Smart cold overclock {} must be 145/155/175",
            spec.cold_overclock
        )));
    }
    if !(4000..=5700).contains(&spec.wind) || !(4000..=5700).contains(&spec.wind_overclock) {
        return Err(CodecError::invalid(format!(
            "B8X Smart wind {}/{} outside 4000..=5700",
            spec.wind, spec.wind_overclock
        )));
    }
    Ok(())
}

/// B8X Smart preset (`0x20`, 9 bytes):
/// `20 00 <coldOC> <windOC/100> <windOC%100> <target> <cold> <wind/100> <wind%100>`.
pub fn encode_b8_smart(spec: &SmartPresetInfo) -> Result<Frame, CodecError> {
    validate_b8x_smart_spec(spec)?;
    let (wind_oc_hi, wind_oc_lo) = split_wind_rpm(spec.wind_overclock, "B8X Smart wind overclock")?;
    let (wind_hi, wind_lo) = split_wind_rpm(spec.wind, "B8X Smart wind")?;
    Frame::parse_for(
        CoolerModel::B8X,
        [
            0x20,
            0x00,
            spec.cold_overclock,
            wind_oc_hi,
            wind_oc_lo,
            spec.target_temp,
            spec.cold,
            wind_hi,
            wind_lo,
        ],
    )
}

/// B8X Fixed preset (`0x20 mode 1`, 9 bytes). The overclock slot holds the
/// 3 fixed presets (145/4000, 155/4500, 175/5700); the regular slot stays
/// fixed at 92 / 4000.
pub fn encode_b8_fixed(preset: FixedPreset) -> Result<Frame, CodecError> {
    let cold = preset.cold_level();
    let wind = preset.wind_level();
    let (hi, lo) = split_wind_rpm(wind, "B8X fixed wind")?;
    Frame::parse_for(
        CoolerModel::B8X,
        [
            0x20,
            0x01,
            cold,
            hi,
            lo,
            0x00,
            92,
            (WIND_LEVEL_MIN_B9X / 100) as u8,
            (WIND_LEVEL_MIN_B9X % 100) as u8,
        ],
    )
}

/// B8X Expert mode (`0x20 mode 3`, 9 bytes):
/// `20 03 AF <wind/100> <wind%100> <target> 00 00 00` (cold ceiling 175).
pub fn encode_b8_expert(target_temp_c: u8, wind_max: u16) -> Result<Frame, CodecError> {
    if !(EXPERT_TARGET_MIN + 1..=EXPERT_TARGET_MAX).contains(&target_temp_c) {
        return Err(CodecError::invalid(format!(
            "B8X expert target {target_temp_c} °C outside 1..=20"
        )));
    }
    if !(EXPERT_WIND_MIN..=EXPERT_WIND_MAX).contains(&wind_max) {
        return Err(CodecError::invalid(format!(
            "B8X expert wind limit {wind_max} outside 4000..=5500"
        )));
    }
    let (wind_hi, wind_lo) = split_wind_rpm(wind_max, "B8X expert wind limit")?;
    Frame::parse_for(
        CoolerModel::B8X,
        [
            0x20,
            0x03,
            COLD_LEVEL_MAX, // 175
            wind_hi,
            wind_lo,
            target_temp_c,
            0x00,
            0x00,
            0x00,
        ],
    )
}

fn encode_b9_smart_spec(spec: &SmartPresetInfo) -> Result<Frame, CodecError> {
    let preset = SmartPreset::from_target_byte(spec.target_temp).ok_or_else(|| {
        CodecError::invalid(format!(
            "B9X Smart target byte {} must be 0 (Max) or 6 (Silent)",
            spec.target_temp
        ))
    })?;
    if spec.cold != preset.cold_level()
        || spec.wind != preset.wind_level()
        || spec.cold_overclock != preset.cold_level()
        || spec.wind_overclock != preset.wind_level()
    {
        return Err(CodecError::invalid(
            "B9X Smart preset values do not match the documented Silent/Max presets",
        ));
    }
    Ok(encode_smart_preset(preset))
}

/// Initialization sequence for `model`:
///
/// * B9X: `A5 A0 00 00` → `51 00` → `22 04` → `24 00` → `61` (complete sequence)
/// * B8X: `A5 A0 00 00` → `51 00` → `24 00` → `61`
/// * B6/B6X/B7/B7X: `A5 A0 00 00` → `51 00` → `24 00`
/// * B3/B5/B5Pro/B5X: `A5 A0 00 00` → `24 00`
pub fn encode_init_sequence_for(model: CoolerModel) -> Vec<Frame> {
    let caps = model.capabilities(None);
    let mut frames = vec![encode_handshake()];
    if caps.led.configurable {
        frames.push(encode_query_led(None));
    }
    if caps.supports_custom_curve {
        frames.push(encode_query_curve());
    }
    frames.push(encode_query_mac());
    if caps.supports_timed_shutdown {
        frames.push(encode_query_shutdown());
    }
    frames
}

// ---------------------------------------------------------------------------
// Unified high-level action entry point
// ---------------------------------------------------------------------------

/// High-level model action accepted by [`encode_model_action`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelAction {
    /// Master light switch `10 FF` / `10 00`.
    Light(bool),
    /// Handshake `A5 A0 00 00`.
    Handshake,
    /// Query MAC `24 00`.
    QueryMac,
    /// Query timed shutdown `61`.
    QueryShutdown,
    /// Query custom curve `22 04` (B9X only).
    QueryCurve,
    /// Query LED configuration `51 00` / `51 <effect>` (B6+).
    QueryLed(Option<LedEffect>),
    /// Query temperature history `40 00`.
    QueryTempHistory,
    /// Query experimental mode `52 00`.
    QueryExperimental,
    /// B3 fan level `11 <fan>` (120..=255).
    B3Fan(u8),
    /// B3 cooling level `12 <cold>` (120..=255, SDK bridge only).
    B3Cold(u8),
    /// Switch mode keeping stored parameters (B7/B7X/B8X/B9X only).
    ModeSwitch(RunMode),
    /// Smart preset (one of [`CoolerCapabilities::smart_presets`] for the model).
    SmartPreset(SmartPresetInfo),
    /// Fixed preset (B8X / B9X 3 presets).
    FixedPreset(FixedPreset),
    /// Manual mode (`0x22`) for B5/B6 families.
    Manual { cold: u16, wind: u16 },
    /// Overclock mode (`0x23`) for B5/B6 families.
    FixedOverclock { cold: u16, wind: u16 },
    /// B7/B7X Fixed cold preset and/or wind slider frame.
    B7Fixed { cold: Option<u8>, wind: Option<u16> },
    /// Expert mode (`mode 3`) target and wind limit for B7/B7X/B8X/B9X.
    Expert { target_temp: u8, wind_max: u16 },
    /// Custom 9-point curve (B9X only).
    CustomCurve(CustomCurve),
    /// Quick switch target `21 <mode>` (B7/B7X/B8X/B9X only — B5/B6 use
    /// `0x21` for Smart presets and must never receive a 2-byte quick switch).
    QuickSwitch(RunMode),
    /// Set timed shutdown `60 ...` (B8X/B9X only).
    TimedShutdown { repeat: bool, enabled: bool, minutes: u16 },
    /// Anti-freeze / OC Experience `26 01/00 00 00` (B8X/B9X only).
    Freeze(bool),
    /// Toggle the user over-cold protection switch (`32 00 00/01`, B6+ only).
    SetColdProtection(bool),
    /// Select an LED effect (`50 <effect> 00...`, B6+).
    LedSelect(LedEffect),
}

/// Alias for [`ModelAction`].
pub type CoolerAction = ModelAction;

fn preset_matches(a: &SmartPresetInfo, b: &SmartPresetInfo) -> bool {
    a.target_temp == b.target_temp
        && a.cold == b.cold
        && a.wind == b.wind
        && a.cold_overclock == b.cold_overclock
        && a.wind_overclock == b.wind_overclock
}

/// Encode a high-level action for `model`, strictly rejecting actions the model
/// does not support (for example quick switch / Freeze / timed shutdown on
/// B5/B6, `0x11`/`0x12` on non-B3 models, or Custom curve on non-B9X models).
pub fn encode_model_action(model: CoolerModel, action: ModelAction) -> Result<Frame, CodecError> {
    let caps = model.capabilities(None);
    match action {
        ModelAction::Light(on) => Ok(encode_light(on)),
        ModelAction::Handshake => Ok(encode_handshake()),
        ModelAction::QueryMac => Ok(encode_query_mac()),
        ModelAction::QueryShutdown => Ok(encode_query_shutdown()),
        ModelAction::QueryTempHistory => Ok(encode_query_temp_history()),
        ModelAction::QueryExperimental => Ok(encode_query_experimental()),
        ModelAction::QueryCurve => {
            if !caps.supports_custom_curve {
                return Err(CodecError::invalid(format!(
                    "0x22 04 curve query is only supported on B9X, not {}",
                    model.display_name()
                )));
            }
            Ok(encode_query_curve())
        }
        ModelAction::QueryLed(effect) => {
            if !caps.led.configurable {
                return Err(CodecError::invalid(format!(
                    "{} has no 0x51 LED configuration",
                    model.display_name()
                )));
            }
            if let Some(effect) = effect {
                if !static_effects_for_model(model).contains(&effect) {
                    return Err(CodecError::invalid(format!(
                        "LED effect 0x{:02X} is not available on {}",
                        effect.code(),
                        model.display_name()
                    )));
                }
            }
            Frame::parse_for(model, encode_query_led(effect).as_slice())
        }
        ModelAction::B3Fan(fan) => {
            if model != CoolerModel::B3 {
                return Err(CodecError::invalid(format!(
                    "0x11 fan command is only allowed on B3, not {}",
                    model.display_name()
                )));
            }
            encode_b3_fan(fan)
        }
        ModelAction::B3Cold(cold) => {
            if model != CoolerModel::B3 {
                return Err(CodecError::invalid(format!(
                    "0x12 cold command is only allowed on B3, not {}",
                    model.display_name()
                )));
            }
            encode_b3_cold(cold)
        }
        ModelAction::ModeSwitch(mode) => match model {
            CoolerModel::B9X => Ok(codec::encode_mode_switch(mode)),
            CoolerModel::B7 | CoolerModel::B7X | CoolerModel::B8X => {
                if mode == RunMode::Custom {
                    return Err(CodecError::invalid(format!(
                        "mode 4 (Custom) is only supported on B9X, not {}",
                        model.display_name()
                    )));
                }
                let mut bytes = [0u8; 9];
                bytes[0] = 0x20;
                bytes[1] = mode.code();
                if mode == RunMode::Smart {
                    // Target byte picks the Silent smart preset (10 on B7, 6 on B8X).
                    bytes[5] = if model == CoolerModel::B8X {
                        SMART_TARGET_SILENT
                    } else {
                        10
                    };
                }
                Frame::parse_for(model, bytes)
            }
            _ => Err(CodecError::invalid(format!(
                "{} has no 0x20 mode frame; use SmartPreset/Manual/FixedOverclock",
                model.display_name()
            ))),
        },
        ModelAction::SmartPreset(spec) => {
            if !caps
                .smart_presets
                .iter()
                .any(|candidate| preset_matches(candidate, &spec))
            {
                return Err(CodecError::invalid(format!(
                    "preset '{}' (target {} / cold {} / wind {}) is not in {}'s Smart preset list",
                    spec.name_en,
                    spec.target_temp,
                    spec.cold,
                    spec.wind,
                    model.display_name()
                )));
            }
            match model {
                CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => encode_b5_smart(&spec),
                CoolerModel::B6 | CoolerModel::B6X => encode_b6_smart(&spec),
                CoolerModel::B7 | CoolerModel::B7X => encode_b7_smart(&spec),
                CoolerModel::B8X => encode_b8_smart(&spec),
                CoolerModel::B9X => encode_b9_smart_spec(&spec),
                CoolerModel::B3 => Err(CodecError::invalid("B3 has no Smart presets")),
            }
        }
        ModelAction::FixedPreset(preset) => match model {
            CoolerModel::B8X => encode_b8_fixed(preset),
            CoolerModel::B9X => Ok(encode_fixed_preset(preset)),
            _ => Err(CodecError::invalid(format!(
                "FixedPreset is only supported on B8X/B9X, not {}",
                model.display_name()
            ))),
        },
        ModelAction::Manual { cold, wind } => match model {
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                let cold = u8_from_u16(cold, "B5 manual cold")?;
                let wind = u8_from_u16(wind, "B5 manual wind")?;
                encode_b5_manual(cold, wind)
            }
            CoolerModel::B6 | CoolerModel::B6X => {
                let cold = u8_from_u16(cold, "B6 manual cold")?;
                encode_b6_manual(cold, wind)
            }
            _ => Err(CodecError::invalid(format!(
                "Manual mode frame is only supported on B5/B6 families, not {}",
                model.display_name()
            ))),
        },
        ModelAction::FixedOverclock { cold, wind } => match model {
            CoolerModel::B5 | CoolerModel::B5Pro | CoolerModel::B5X => {
                let cold = u8_from_u16(cold, "B5 overclock cold")?;
                let wind = u8_from_u16(wind, "B5 overclock wind")?;
                encode_b5_overclock(cold, wind)
            }
            CoolerModel::B6 | CoolerModel::B6X => {
                let cold = u8_from_u16(cold, "B6 overclock cold")?;
                encode_b6_overclock(cold, wind)
            }
            _ => Err(CodecError::invalid(format!(
                "FixedOverclock frame is only supported on B5/B6 families, not {}",
                model.display_name()
            ))),
        },
        ModelAction::B7Fixed { cold, wind } => match model {
            CoolerModel::B7 | CoolerModel::B7X => encode_b7_fixed(cold, wind),
            _ => Err(CodecError::invalid(format!(
                "B7Fixed is only supported on B7/B7X, not {}",
                model.display_name()
            ))),
        },
        ModelAction::Expert {
            target_temp,
            wind_max,
        } => match model {
            CoolerModel::B7 | CoolerModel::B7X => {
                encode_b7_expert(Some(target_temp), Some(wind_max))
            }
            CoolerModel::B8X => encode_b8_expert(target_temp, wind_max),
            CoolerModel::B9X => encode_expert(target_temp, wind_max),
            _ => Err(CodecError::invalid(format!(
                "{} does not support Expert mode",
                model.display_name()
            ))),
        },
        ModelAction::CustomCurve(curve) => {
            if model != CoolerModel::B9X {
                return Err(CodecError::invalid(format!(
                    "Custom curve mode 4 is only supported on B9X, not {}",
                    model.display_name()
                )));
            }
            Ok(encode_custom_curve(&curve))
        }
        ModelAction::QuickSwitch(mode) => {
            if !caps.supports_quick_switch {
                return Err(CodecError::invalid(format!(
                    "quick switch 0x21 <mode> is only supported on B7/B7X/B8X/B9X, not {}",
                    model.display_name()
                )));
            }
            encode_quick_switch(mode)
        }
        ModelAction::TimedShutdown {
            repeat,
            enabled,
            minutes,
        } => {
            if !caps.supports_timed_shutdown {
                return Err(CodecError::invalid(format!(
                    "timed shutdown 0x60/0x61 is only supported on B8X/B9X, not {}",
                    model.display_name()
                )));
            }
            encode_timed_shutdown(repeat, enabled, minutes)
        }
        ModelAction::Freeze(on) => {
            if !matches!(model, CoolerModel::B8X | CoolerModel::B9X) {
                return Err(CodecError::invalid(format!(
                    "Anti-freeze 0x26 is only supported on B8X/B9X, not {}",
                    model.display_name()
                )));
            }
            Frame::parse_for(model, [0x26, u8::from(on), 0x00, 0x00])
        }
        ModelAction::SetColdProtection(enabled) => {
            if !caps.supports_protection_switch {
                return Err(CodecError::invalid(format!(
                    "0x32 cold protection switch is not supported on {}",
                    model.display_name()
                )));
            }
            let frame = encode_cold_protection(enabled);
            Frame::parse_for(model, frame.as_slice())
        }
        ModelAction::LedSelect(effect) => {
            if !caps.led.configurable {
                return Err(CodecError::invalid(format!(
                    "{} has no 0x50 LED configuration",
                    model.display_name()
                )));
            }
            if !static_effects_for_model(model).contains(&effect) {
                return Err(CodecError::invalid(format!(
                    "LED effect '{}' (0x{:02X}) is not available on {}",
                    effect.name_en(),
                    effect.code(),
                    model.display_name()
                )));
            }
            let frame = encode_led_select(effect);
            Frame::parse_for(model, frame.as_slice())
        }
    }
}
