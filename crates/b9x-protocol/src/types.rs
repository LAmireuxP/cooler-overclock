//! Core data types for the Flydigi B9X protocol.

use std::fmt;

use crate::codec::CodecError;
use crate::constants::*;

/// An RGB colour as three bytes (red, green, blue), not scaled by brightness.
pub type Rgb = [u8; 3];

// ---------------------------------------------------------------------------
// Modes and presets
// ---------------------------------------------------------------------------

/// Cooling run mode (`0x20`[1], status `[2]` high nibble).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum RunMode {
    /// Smart / automatic variable power (智能变频).
    Smart = 0,
    /// Manual / fixed power (手动调节 / 固定功率).
    Fixed = 1,
    /// Overclock (legacy mode value).
    Overclock = 2,
    /// Smart Expert mode (智能变频·专家模式).
    Expert = 3,
    /// Custom temperature curve (自由变频).
    Custom = 4,
}

impl RunMode {
    /// Every mode value.
    pub const ALL: [RunMode; 5] = [
        RunMode::Smart,
        RunMode::Fixed,
        RunMode::Overclock,
        RunMode::Expert,
        RunMode::Custom,
    ];

    /// Raw byte value.
    pub const fn code(self) -> u8 {
        self as u8
    }

    /// Decode a raw byte value.
    pub const fn from_code(code: u8) -> Option<RunMode> {
        match code {
            0 => Some(RunMode::Smart),
            1 => Some(RunMode::Fixed),
            2 => Some(RunMode::Overclock),
            3 => Some(RunMode::Expert),
            4 => Some(RunMode::Custom),
            _ => None,
        }
    }

    /// Chinese UI label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            RunMode::Smart => "智能变频",
            RunMode::Fixed => "手动调节",
            RunMode::Overclock => "超频",
            RunMode::Expert => "智能变频·专家模式",
            RunMode::Custom => "自由变频",
        }
    }

    /// English UI label.
    pub const fn name_en(self) -> &'static str {
        match self {
            RunMode::Smart => "Smart",
            RunMode::Fixed => "Fixed",
            RunMode::Overclock => "Overclock",
            RunMode::Expert => "Expert",
            RunMode::Custom => "Custom",
        }
    }

    /// Whether this mode can be selected as a long-press quick-switch target.
    pub const fn can_be_quick_switch(self) -> bool {
        matches!(self, RunMode::Smart | RunMode::Fixed | RunMode::Custom)
    }
}

impl fmt::Display for RunMode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.name_en())
    }
}

/// Sub-preset of Smart mode (智能变频 has only two B9X presets).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SmartPreset {
    /// 静音 Silent: target byte 6, cold 145, fan 4000 RPM.
    Silent,
    /// 极寒 Max: target byte 0, cold 175, fan 5500 RPM.
    Max,
}

impl SmartPreset {
    /// All Smart presets.
    pub const ALL: [SmartPreset; 2] = [SmartPreset::Max, SmartPreset::Silent];

    /// The `0x20`[5] / status `[6]` target-temperature byte.
    pub const fn target_byte(self) -> u8 {
        match self {
            SmartPreset::Silent => SMART_TARGET_SILENT,
            SmartPreset::Max => SMART_TARGET_MAX,
        }
    }

    /// Decode the target byte.
    pub const fn from_target_byte(b: u8) -> Option<SmartPreset> {
        match b {
            SMART_TARGET_SILENT => Some(SmartPreset::Silent),
            SMART_TARGET_MAX => Some(SmartPreset::Max),
            _ => None,
        }
    }

    /// Cold level written in the `0x20` frame.
    pub const fn cold_level(self) -> u8 {
        match self {
            SmartPreset::Silent => COLD_LEVEL_SAVING,
            SmartPreset::Max => COLD_LEVEL_MAX,
        }
    }

    /// Fan setpoint (RPM).
    pub const fn wind_level(self) -> u16 {
        match self {
            SmartPreset::Silent => WIND_LEVEL_MIN_B9X,
            SmartPreset::Max => WIND_LEVEL_MAX_SMART,
        }
    }

    /// Chinese UI label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            SmartPreset::Silent => "静音",
            SmartPreset::Max => "极寒",
        }
    }

    /// English UI label.
    pub const fn name_en(self) -> &'static str {
        match self {
            SmartPreset::Silent => "Silent",
            SmartPreset::Max => "Max",
        }
    }
}

impl fmt::Display for SmartPreset {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.name_en())
    }
}

/// Sub-preset of Fixed mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum FixedPreset {
    /// 节能 Energy saving: cold 145, fan 4000 RPM.
    EnergySaving,
    /// 强劲 Strong: cold 155, fan 4500 RPM (requires >= 20 W).
    Strong,
    /// 极强 Max: cold 175, fan 5700 RPM (requires >= 30 W).
    Max,
}

impl FixedPreset {
    /// All Fixed presets.
    pub const ALL: [FixedPreset; 3] = [
        FixedPreset::EnergySaving,
        FixedPreset::Strong,
        FixedPreset::Max,
    ];

    /// Cold level written in the `0x20` frame.
    pub const fn cold_level(self) -> u8 {
        match self {
            FixedPreset::EnergySaving => COLD_LEVEL_SAVING,
            FixedPreset::Strong => COLD_LEVEL_STRONG,
            FixedPreset::Max => COLD_LEVEL_MAX,
        }
    }

    /// Fan setpoint (RPM).
    pub const fn wind_level(self) -> u16 {
        match self {
            FixedPreset::EnergySaving => WIND_LEVEL_MIN_B9X,
            FixedPreset::Strong => WIND_LEVEL_MAX_B9X,
            FixedPreset::Max => WIND_LEVEL_MAX_OVERCLOCK_B9X,
        }
    }

    /// Minimum power tier needed for this preset.
    pub const fn min_power_tier(self) -> PowerTier {
        match self {
            FixedPreset::EnergySaving => PowerTier::W10,
            FixedPreset::Strong => PowerTier::W20,
            FixedPreset::Max => PowerTier::W30,
        }
    }

    /// Chinese UI label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            FixedPreset::EnergySaving => "节能",
            FixedPreset::Strong => "强劲",
            FixedPreset::Max => "极强",
        }
    }

    /// English UI label.
    pub const fn name_en(self) -> &'static str {
        match self {
            FixedPreset::EnergySaving => "Energy saving",
            FixedPreset::Strong => "Strong",
            FixedPreset::Max => "Max",
        }
    }
}

impl fmt::Display for FixedPreset {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.name_en())
    }
}

/// Power-supply capability level reported in status `[2]` low nibble.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
#[repr(u8)]
pub enum PowerTier {
    /// 10 W (no overclock).
    W10 = 0,
    /// 20 W.
    W20 = 1,
    /// 30 W (PD 12 V / 15 V) — required for Anti-freeze / OC Experience.
    W30 = 2,
}

impl PowerTier {
    /// All tiers.
    pub const ALL: [PowerTier; 3] = [PowerTier::W10, PowerTier::W20, PowerTier::W30];

    /// Raw nibble value.
    pub const fn code(self) -> u8 {
        self as u8
    }

    /// Decode the low nibble of status `[2]`.
    pub const fn from_code(code: u8) -> Option<PowerTier> {
        match code {
            0 => Some(PowerTier::W10),
            1 => Some(PowerTier::W20),
            2 => Some(PowerTier::W30),
            _ => None,
        }
    }

    /// Nominal wattage.
    pub const fn watts(self) -> u8 {
        match self {
            PowerTier::W10 => 10,
            PowerTier::W20 => 20,
            PowerTier::W30 => 30,
        }
    }

    /// Whether Anti-freeze / OC Experience may be enabled on this tier.
    pub const fn supports_overclock(self) -> bool {
        matches!(self, PowerTier::W30)
    }

    /// Whether `preset` is usable on this tier.
    pub const fn supports(self, required: PowerTier) -> bool {
        (self as u8) >= (required as u8)
    }
}

/// Cooling-plate intensity bucket derived from the actual output (`[10]`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum ColdIntensity {
    /// `< 145`.
    Weak,
    /// `145..155`.
    Medium,
    /// `155..175`.
    Strong,
    /// `>= 175`.
    Extreme,
}

impl ColdIntensity {
    /// Classify an actual cold output value using the official thresholds.
    pub const fn from_cold_output(output: u8) -> ColdIntensity {
        if output < COLD_INTENSITY_WEAK_MAX {
            ColdIntensity::Weak
        } else if output < COLD_INTENSITY_MEDIUM_MAX {
            ColdIntensity::Medium
        } else if output < COLD_INTENSITY_STRONG_MAX {
            ColdIntensity::Strong
        } else {
            ColdIntensity::Extreme
        }
    }

    /// Chinese UI label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            ColdIntensity::Weak => "弱",
            ColdIntensity::Medium => "中",
            ColdIntensity::Strong => "强",
            ColdIntensity::Extreme => "极强",
        }
    }

    /// English UI label.
    pub const fn name_en(self) -> &'static str {
        match self {
            ColdIntensity::Weak => "Weak",
            ColdIntensity::Medium => "Medium",
            ColdIntensity::Strong => "Strong",
            ColdIntensity::Extreme => "Extreme",
        }
    }
}

// ---------------------------------------------------------------------------
// Status frame 0x13
// ---------------------------------------------------------------------------

/// Decode cold-surface temperature in tenths of a degree from status bytes `[7]` and `[8]`.
///
/// Formula (important — plain `hi + dec/10` is wrong for negative values):
/// `if hi < 0 { hi - dec / 10 } else { hi + dec / 10 }`.
pub fn decode_cold_temp_tenths(hi: i8, dec: u8) -> i16 {
    let hi = hi as i16;
    let dec = dec as i16;
    if hi < 0 {
        hi * 10 - dec
    } else {
        hi * 10 + dec
    }
}

/// Decode cold-surface temperature in degrees Celsius (see [`decode_cold_temp_tenths`]).
pub fn decode_cold_temp_c(hi: i8, dec: u8) -> f32 {
    decode_cold_temp_tenths(hi, dec) as f32 / 10.0
}

/// Encode a temperature in tenths of a degree back into status bytes `[7]` and `[8]`.
///
/// Values between `-0.9` and `-0.1` cannot be represented exactly by the signed
/// integer/fraction format and are rounded to `-1.0` (the nearest representable value).
pub fn encode_cold_temp(tenths: i16) -> (i8, u8) {
    if tenths >= 0 {
        let t = tenths as u16;
        let hi = (t / 10).min(127) as i8;
        let dec = (t % 10) as u8;
        (hi, dec)
    } else {
        let a = tenths.unsigned_abs();
        let int_part = a / 10;
        let dec = (a % 10) as u8;
        if int_part == 0 {
            (-1, 0)
        } else {
            let hi = -(int_part.min(128) as i16) as i8;
            (hi, dec)
        }
    }
}

/// Fully decoded 20-byte status frame (`0x13`), pushed about once per second.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Status {
    /// Product / colour variant (`[1]`): 0 standard, 10 Xilian, 11 EVA.
    pub ip_type: u8,
    /// Run mode (`[2]` high nibble).
    pub run_mode: RunMode,
    /// Power-supply tier (`[2]` low nibble).
    pub power_tier: PowerTier,
    /// Active cooling setpoint (`[3]`).
    pub cold_setpoint: u8,
    /// Fan setpoint in RPM (`[4] * 100 + [5]`).
    pub wind_setpoint: u16,
    /// Smart sub-preset (`0` max / `6` silent) or Expert target temperature (`[6]`).
    pub target_temp: u8,
    /// Cold-surface temperature in °C (see [`decode_cold_temp_c`]).
    pub cold_temp_c: f32,
    /// Cold-surface temperature in exact tenths of a degree.
    pub cold_temp_tenths: i16,
    /// Hot-surface temperature integer °C (`[9]`, signed).
    pub hot_temp_c: i8,
    /// Actual cooling-plate output (`[10]`).
    pub cold_output: u8,
    /// Fan PWM duty / drive command (`[11]`).
    pub wind_duty: u8,
    /// Measured fan speed in RPM (`[12] * 100 + [13]`).
    pub fan_rpm: u16,
    /// Light on (`[14] == 0xFF`).
    pub light_on: bool,
    /// Current LED effect number (`[15]`).
    pub led_effect: u8,
    /// Long-press power-button target mode (`[16]`).
    pub quick_switch: u8,
    /// Raw flags byte (`[17]`).
    pub flags: u8,
    /// Bit 0: user over-cold-protection switch (1 = on).
    pub cold_protection_on: bool,
    /// Bit 1: `runningInMaxLevel` hint (always 1 in captures, do not rely on it).
    pub running_in_max_level: bool,
    /// Bit 2: timed shutdown repeats (1) or one-shot (0).
    pub timed_repeat: bool,
    /// Bit 3: timed shutdown is running.
    pub timed_running: bool,
    /// Bit 4: over-temperature protection triggered / alarming.
    pub hot_alarm: bool,
    /// Bit 5: over-cold protection triggered / alarming.
    pub cold_alarm: bool,
    /// Bit 6: countdown value is displayed in seconds rather than minutes.
    pub countdown_in_seconds: bool,
    /// Bit 7: Anti-freeze / OC Experience active.
    pub freeze_on: bool,
    /// Countdown raw value (`[18] << 8 | [19]`): minutes, or seconds when
    /// [`Status::countdown_in_seconds`] is set.
    pub countdown_raw: u16,
    /// Extension: boolean `overClockUsable` flag for B5/B5P/B5X/B6/B6X status
    /// layouts (which have no three-tier supply level). For B7 and newer this
    /// mirrors `power_tier != PowerTier::W10`. `None` for B3.
    pub overclock_usable_bool: Option<bool>,
    /// Extension: B6/B6X `modeCustom` flag folded from raw run mode `3`
    /// (`Some(true)` = Smart + modeCustom). `None` for other layouts.
    pub mode_custom: Option<bool>,
    /// Extension: B5/B5P/B5X `coldLevelOverclock` (`[13]`), `None` for other layouts.
    pub cold_level_overclock: Option<u8>,
    /// Extension: B5/B5P/B5X/B6/B6X `windLevelOverclock` (`[12]` / `[12]*100+[19]`),
    /// `None` for other layouts.
    pub wind_level_overclock: Option<u16>,
}

impl Status {
    /// Decode a complete 20-byte `0x13` status frame using the B9X (group E) layout.
    pub fn from_frame(frame: &[u8]) -> Result<Status, CodecError> {
        if frame.len() < NOTIFICATION_LEN {
            return Err(CodecError::truncated(NOTIFICATION_LEN, frame.len()));
        }
        if frame[0] != 0x13 {
            return Err(CodecError::unexpected(frame[0], "0x13 status frame"));
        }
        let mode_raw = frame[2] >> 4;
        let tier_raw = frame[2] & 0x0F;
        let run_mode = RunMode::from_code(mode_raw)
            .ok_or_else(|| CodecError::invalid(format!("unknown run mode {mode_raw} in status[2]")))?;
        let power_tier = PowerTier::from_code(tier_raw)
            .ok_or_else(|| CodecError::invalid(format!("unknown power tier {tier_raw} in status[2]")))?;

        let cold_hi = frame[7] as i8;
        let cold_dec = frame[8];
        let cold_temp_tenths = decode_cold_temp_tenths(cold_hi, cold_dec);

        let flags = frame[17];
        let countdown_raw = ((frame[18] as u16) << 8) | frame[19] as u16;

        Ok(Status {
            ip_type: frame[1],
            run_mode,
            power_tier,
            cold_setpoint: frame[3],
            wind_setpoint: (frame[4] as u16) * 100 + frame[5] as u16,
            target_temp: frame[6],
            cold_temp_c: cold_temp_tenths as f32 / 10.0,
            cold_temp_tenths,
            hot_temp_c: frame[9] as i8,
            cold_output: frame[10],
            wind_duty: frame[11],
            fan_rpm: (frame[12] as u16) * 100 + frame[13] as u16,
            light_on: frame[14] == 0xFF,
            led_effect: frame[15],
            quick_switch: frame[16],
            flags,
            cold_protection_on: flags & 0x01 != 0,
            running_in_max_level: flags & 0x02 != 0,
            timed_repeat: flags & 0x04 != 0,
            timed_running: flags & 0x08 != 0,
            hot_alarm: flags & 0x10 != 0,
            cold_alarm: flags & 0x20 != 0,
            countdown_in_seconds: flags & 0x40 != 0,
            freeze_on: flags & 0x80 != 0,
            countdown_raw,
            overclock_usable_bool: Some(power_tier != PowerTier::W10),
            mode_custom: None,
            cold_level_overclock: None,
            wind_level_overclock: None,
        })
    }

    /// Cooling intensity bucket of the actual output (`[10]`).
    pub fn cold_intensity(&self) -> ColdIntensity {
        ColdIntensity::from_cold_output(self.cold_output)
    }

    /// Decoded LED effect, if the status byte names a known B9X effect.
    pub fn led_effect_enum(&self) -> Option<LedEffect> {
        LedEffect::from_code(self.led_effect)
    }

    /// Decoded quick-switch target, if it names a valid run mode.
    pub fn quick_switch_mode(&self) -> Option<RunMode> {
        RunMode::from_code(self.quick_switch)
    }

    /// Decoded product variant, if known.
    pub fn ip_variant(&self) -> Option<IpVariant> {
        IpVariant::from_code(self.ip_type)
    }
}

// ---------------------------------------------------------------------------
// LED effects and configuration
// ---------------------------------------------------------------------------

/// Speed level selector for effects that support speed.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum SpeedLevel {
    Slow = 0,
    Medium = 1,
    Fast = 2,
}

impl SpeedLevel {
    /// All speed levels from slow to fast.
    pub const ALL: [SpeedLevel; 3] = [SpeedLevel::Slow, SpeedLevel::Medium, SpeedLevel::Fast];

    /// Index of the level.
    pub const fn index(self) -> usize {
        self as usize
    }

    /// Chinese label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            SpeedLevel::Slow => "慢",
            SpeedLevel::Medium => "中",
            SpeedLevel::Fast => "快",
        }
    }

    /// English label.
    pub const fn name_en(self) -> &'static str {
        match self {
            SpeedLevel::Slow => "Slow",
            SpeedLevel::Medium => "Medium",
            SpeedLevel::Fast => "Fast",
        }
    }
}

/// Colour mode of the Rhythm (律动) effect (`0x50`/`0x51` `[18]`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum RhythmColorMode {
    /// 单色.
    Single = 1,
    /// 炫彩.
    Colorful = 2,
}

impl RhythmColorMode {
    /// Decode the `[18]` byte for Rhythm.
    pub const fn from_code(code: u8) -> Option<RhythmColorMode> {
        match code {
            1 => Some(RhythmColorMode::Single),
            2 => Some(RhythmColorMode::Colorful),
            _ => None,
        }
    }

    /// Raw byte.
    pub const fn code(self) -> u8 {
        self as u8
    }

    /// Chinese label.
    pub const fn name_zh(self) -> &'static str {
        match self {
            RhythmColorMode::Single => "单色",
            RhythmColorMode::Colorful => "炫彩",
        }
    }

    /// English label.
    pub const fn name_en(self) -> &'static str {
        match self {
            RhythmColorMode::Single => "Single color",
            RhythmColorMode::Colorful => "Colorful",
        }
    }
}

const FLOW_DEFAULT_COLORS: [Rgb; 1] = [[0xFF, 0x00, 0x00]];
const PULSATING_DEFAULT_COLORS: [Rgb; 2] = [[0xFF, 0x00, 0x00], [0xFF, 0x6A, 0x00]];
const ALWAYS_ON_DEFAULT_COLORS: [Rgb; 1] = [DEFAULT_ALWAYS_ON_RGB];
/// Neon cyan / magenta / purple demo palette for Cyberpunk (the real effect is
/// a firmware built-in glitch animation; these colours only drive the offline
/// simulator's read-back and the UI preview).
pub const CYBERPUNK_DEFAULT_COLORS: [Rgb; 3] = [
    [0x00, 0xE5, 0xFF],
    [0xFF, 0x2E, 0x97],
    [0x7A, 0x5C, 0xFF],
];

/// The 11 LED effects supported by the B9X.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum LedEffect {
    /// 变频旋转 / Smart Control (0x0C): Smart/Expert only, not configurable.
    SmartControl = 0x0C,
    /// 流光 / Flow (0x03): fixed colour, speeds 6/4/2.
    Flow = 0x03,
    /// 渐变 / Gradient (0x06): 2-8 colours, speeds 10/8/6.
    Gradient = 0x06,
    /// 呼吸 / Breathing (0x05): 2-8 colours, speeds 8/5/3.
    Breathing = 0x05,
    /// 切换 / Cutover (0x04): 2-8 colours, speeds 8/5/3.
    Cutover = 0x04,
    /// 常亮 / Always on (0x0B): 1 colour, no speed.
    AlwaysOn = 0x0B,
    /// 多色旋转 / Multi-color Rotation (0x10): 2-8 colours (legacy max 3), speeds 8/5/3.
    MultiColorRotation = 0x10,
    /// 跳动 / Pulsating (0x11): fixed 2 colours, no speed.
    Pulsating = 0x11,
    /// 律动 / Rhythm (0x13): 1 colour, single / colourful, no speed.
    Rhythm = 0x13,
    /// 赛博朋克 / Cyberpunk (0x14): firmware built-in glitch animation,
    /// select-only (no colour / speed / brightness parameters).
    Cyberpunk = 0x14,
    /// 碰撞 / Collision (0x15): 2-8 colours, speeds 3/5/8 (reversed direction).
    Collision = 0x15,
}

impl LedEffect {
    /// All B9X effects in the order of the official selector.
    pub const ALL: [LedEffect; 11] = [
        LedEffect::SmartControl,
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

    /// Raw effect code (`ledType`).
    pub const fn code(self) -> u8 {
        self as u8
    }

    /// Decode an effect number.
    pub const fn from_code(code: u8) -> Option<LedEffect> {
        match code {
            0x0C => Some(LedEffect::SmartControl),
            0x03 => Some(LedEffect::Flow),
            0x06 => Some(LedEffect::Gradient),
            0x05 => Some(LedEffect::Breathing),
            0x04 => Some(LedEffect::Cutover),
            0x0B => Some(LedEffect::AlwaysOn),
            0x10 => Some(LedEffect::MultiColorRotation),
            0x11 => Some(LedEffect::Pulsating),
            0x13 => Some(LedEffect::Rhythm),
            0x14 => Some(LedEffect::Cyberpunk),
            0x15 => Some(LedEffect::Collision),
            _ => None,
        }
    }

    /// Chinese effect name.
    pub const fn name_zh(self) -> &'static str {
        match self {
            LedEffect::SmartControl => "变频旋转",
            LedEffect::Flow => "流光",
            LedEffect::Gradient => "渐变",
            LedEffect::Breathing => "呼吸",
            LedEffect::Cutover => "切换",
            LedEffect::AlwaysOn => "常亮",
            LedEffect::MultiColorRotation => "多色旋转",
            LedEffect::Pulsating => "跳动",
            LedEffect::Rhythm => "律动",
            LedEffect::Cyberpunk => "赛博朋克",
            LedEffect::Collision => "碰撞",
        }
    }

    /// English effect name (as shown by the Flutter app).
    pub const fn name_en(self) -> &'static str {
        match self {
            LedEffect::SmartControl => "Smart Control",
            LedEffect::Flow => "Flow",
            LedEffect::Gradient => "Gradient",
            LedEffect::Breathing => "Breathing",
            LedEffect::Cutover => "Cutover",
            LedEffect::AlwaysOn => "Always on",
            LedEffect::MultiColorRotation => "Multi-color Rotation",
            LedEffect::Pulsating => "Pulsating",
            LedEffect::Rhythm => "Rhythm",
            LedEffect::Cyberpunk => "Cyberpunk",
            LedEffect::Collision => "Collision",
        }
    }

    /// Valid `ncolors` range in a `0x50` configuration frame.
    ///
    /// `None` means the effect cannot be written with a full configuration frame
    /// (only the "select effect" frame `50 <effect> 00 ...` is used).
    pub const fn color_range(self) -> Option<(u8, u8)> {
        match self {
            LedEffect::SmartControl | LedEffect::Cyberpunk => None,
            LedEffect::Flow => Some((1, 1)),
            LedEffect::Gradient => Some((2, 8)),
            LedEffect::Breathing => Some((2, 8)),
            LedEffect::Cutover => Some((2, 8)),
            LedEffect::AlwaysOn => Some((1, 1)),
            LedEffect::MultiColorRotation => Some((2, 8)),
            LedEffect::Pulsating => Some((2, 2)),
            LedEffect::Rhythm => Some((1, 1)),
            LedEffect::Collision => Some((2, 8)),
        }
    }

    /// Whether the user may edit the colour list (effects without colour editing
    /// keep a fixed palette).
    pub const fn colors_configurable(self) -> bool {
        matches!(
            self,
            LedEffect::Gradient
                | LedEffect::Breathing
                | LedEffect::Cutover
                | LedEffect::AlwaysOn
                | LedEffect::MultiColorRotation
                | LedEffect::Pulsating
                | LedEffect::Rhythm
                | LedEffect::Collision
        )
    }

    /// Legacy Java UI cap of 3 colours for Multi-color Rotation, if any.
    pub const fn legacy_max_colors(self) -> Option<u8> {
        match self {
            LedEffect::MultiColorRotation => Some(3),
            _ => None,
        }
    }

    /// Speed byte table `[slow, medium, fast]`, or `None` when the effect has no speed.
    pub const fn speeds(self) -> Option<[u8; 3]> {
        match self {
            LedEffect::Flow => Some([6, 4, 2]),
            LedEffect::Gradient => Some([10, 8, 6]),
            LedEffect::Breathing => Some([8, 5, 3]),
            LedEffect::Cutover => Some([8, 5, 3]),
            LedEffect::MultiColorRotation => Some([8, 5, 3]),
            LedEffect::Collision => Some([3, 5, 8]), // reversed: larger is faster
            _ => None,
        }
    }

    /// Speed byte for a speed level.
    pub const fn speed_byte(self, level: SpeedLevel) -> Option<u8> {
        match self.speeds() {
            Some(table) => Some(table[level.index()]),
            None => None,
        }
    }

    /// Speed level corresponding to a speed byte.
    pub const fn speed_level(self, byte: u8) -> Option<SpeedLevel> {
        match self.speeds() {
            Some([a, b, c]) => {
                if byte == a {
                    Some(SpeedLevel::Slow)
                } else if byte == b {
                    Some(SpeedLevel::Medium)
                } else if byte == c {
                    Some(SpeedLevel::Fast)
                } else {
                    None
                }
            }
            None => None,
        }
    }

    /// Whether the effect supports speed adjustment.
    pub const fn supports_speed(self) -> bool {
        self.speeds().is_some()
    }

    /// `0x0C` Smart Control is offered only in Smart and Expert modes.
    pub const fn smart_expert_only(self) -> bool {
        matches!(self, LedEffect::SmartControl)
    }

    /// Whether the effect appears in the selector for `mode`.
    pub const fn available_in_mode(self, mode: RunMode) -> bool {
        if self.smart_expert_only() {
            matches!(mode, RunMode::Smart | RunMode::Expert)
        } else {
            true
        }
    }

    /// Whether the effect uses `[18]` colour mode (Rhythm only).
    pub const fn supports_color_mode(self) -> bool {
        matches!(self, LedEffect::Rhythm)
    }

    /// Default palette used by the "Reset" action.
    pub const fn default_colors(self) -> &'static [Rgb] {
        match self {
            LedEffect::Flow => &FLOW_DEFAULT_COLORS,
            LedEffect::Pulsating => &PULSATING_DEFAULT_COLORS,
            LedEffect::AlwaysOn => &ALWAYS_ON_DEFAULT_COLORS,
            LedEffect::MultiColorRotation => &DEFAULT_PALETTE_3,
            _ => &DEFAULT_PALETTE_8,
        }
    }

    /// Default speed byte (medium level) for effects with speed, otherwise 0.
    pub const fn default_speed(self) -> u8 {
        match self.speeds() {
            Some([_, medium, _]) => medium,
            None => 0,
        }
    }
}

impl fmt::Display for LedEffect {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{} (0x{:02X})", self.name_en(), self.code())
    }
}

/// Complete LED configuration (as written with `0x50` and read back with `0x51`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LedConfig {
    /// Selected effect.
    pub effect: LedEffect,
    /// Speed byte; 0 for effects without speed.
    pub speed: u8,
    /// Colour list (1-8 entries, constrained by the effect).
    pub colors: Vec<Rgb>,
    /// Brightness 20..=100.
    pub brightness: u8,
    /// `0` for normal effects, `1` single / `2` colourful for Rhythm.
    pub color_mode: u8,
}

impl LedConfig {
    /// Build and validate a configuration.
    pub fn new(
        effect: LedEffect,
        speed: u8,
        colors: Vec<Rgb>,
        brightness: u8,
        color_mode: u8,
    ) -> Result<LedConfig, CodecError> {
        let cfg = LedConfig {
            effect,
            speed,
            colors,
            brightness,
            color_mode,
        };
        cfg.validate()?;
        Ok(cfg)
    }

    /// Default configuration for an effect (used by "Reset" and the simulator).
    ///
    /// For select-only effects (Smart Control / Cyberpunk) this returns a
    /// representative configuration that is not encodable as a `0x50` full write.
    pub fn default_for(effect: LedEffect) -> LedConfig {
        let (colors, color_mode) = match effect {
            LedEffect::AlwaysOn => (vec![DEFAULT_ALWAYS_ON_RGB], 0),
            LedEffect::Flow => (FLOW_DEFAULT_COLORS.to_vec(), 0),
            LedEffect::Pulsating => (PULSATING_DEFAULT_COLORS.to_vec(), 0),
            LedEffect::Rhythm => (vec![DEFAULT_PALETTE_8[0]], RhythmColorMode::Single.code()),
            LedEffect::Cyberpunk => (CYBERPUNK_DEFAULT_COLORS.to_vec(), 0),
            LedEffect::MultiColorRotation => (DEFAULT_PALETTE_3.to_vec(), 0),
            _ => (DEFAULT_PALETTE_8.to_vec(), 0),
        };
        LedConfig {
            effect,
            speed: effect.default_speed(),
            colors,
            brightness: LED_BRIGHTNESS_MAX,
            color_mode,
        }
    }

    /// Validate against the effect's constraints and the frame layout rules.
    pub fn validate(&self) -> Result<(), CodecError> {
        let Some((min, max)) = self.effect.color_range() else {
            return Err(CodecError::invalid(format!(
                "LED effect 0x{:02X} ({}) only supports select frames",
                self.effect.code(),
                self.effect.name_en()
            )));
        };
        let n = self.colors.len();
        if n < min as usize || n > max as usize {
            return Err(CodecError::invalid(format!(
                "{} takes {}-{} colours, got {}",
                self.effect.name_en(),
                min,
                max,
                n
            )));
        }
        match self.effect.speeds() {
            Some(table) => {
                if !table.contains(&self.speed) {
                    return Err(CodecError::invalid(format!(
                        "speed {} is not valid for {}",
                        self.speed,
                        self.effect.name_en()
                    )));
                }
            }
            None => {
                if self.speed != 0 {
                    return Err(CodecError::invalid(format!(
                        "{} has no speed; expected 0, got {}",
                        self.effect.name_en(),
                        self.speed
                    )));
                }
            }
        }
        if !(LED_BRIGHTNESS_MIN..=LED_BRIGHTNESS_MAX).contains(&self.brightness) {
            return Err(CodecError::invalid(format!(
                "brightness {} out of range {}..={}",
                self.brightness, LED_BRIGHTNESS_MIN, LED_BRIGHTNESS_MAX
            )));
        }
        if self.effect.supports_color_mode() {
            if RhythmColorMode::from_code(self.color_mode).is_none() {
                return Err(CodecError::invalid(format!(
                    "Rhythm color_mode must be 1 (single) or 2 (colorful), got {}",
                    self.color_mode
                )));
            }
        } else if self.color_mode != 0 {
            return Err(CodecError::invalid(format!(
                "{} must use color_mode 0, got {}",
                self.effect.name_en(),
                self.color_mode
            )));
        }
        Ok(())
    }

    /// Rhythm colour mode, if this is a Rhythm configuration with a valid mode byte.
    pub fn rhythm_color_mode(&self) -> Option<RhythmColorMode> {
        if self.effect == LedEffect::Rhythm {
            RhythmColorMode::from_code(self.color_mode)
        } else {
            None
        }
    }

    /// Speed level of the current speed byte, if the effect has speed.
    pub fn speed_level(&self) -> Option<SpeedLevel> {
        self.effect.speed_level(self.speed)
    }
}

// ---------------------------------------------------------------------------
// Custom cooling curve
// ---------------------------------------------------------------------------

/// Nine-point custom cooling curve (Custom mode 4).
///
/// Temperature points are fixed to `-12, -9, -6, -3, 0, 3, 6, 9, 12 °C`; each
/// level is in `1..=8`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct CustomCurve([u8; CUSTOM_CURVE_POINTS]);

impl CustomCurve {
    /// Temperature points of the nine knobs.
    pub const TEMPS_C: [i8; CUSTOM_CURVE_POINTS] = CUSTOM_CURVE_TEMPS_C;
    /// Minimum level.
    pub const MIN_LEVEL: u8 = CUSTOM_CURVE_MIN_LEVEL;
    /// Maximum level.
    pub const MAX_LEVEL: u8 = CUSTOM_CURVE_MAX_LEVEL;

    /// Validate and create a curve from nine levels.
    pub fn new(levels: [u8; CUSTOM_CURVE_POINTS]) -> Result<CustomCurve, CodecError> {
        let curve = CustomCurve(levels);
        curve.validate()?;
        Ok(curve)
    }

    /// Create from a slice of at least nine bytes (the first nine are used).
    pub fn from_slice(bytes: &[u8]) -> Result<CustomCurve, CodecError> {
        if bytes.len() < CUSTOM_CURVE_POINTS {
            return Err(CodecError::truncated(CUSTOM_CURVE_POINTS, bytes.len()));
        }
        let mut levels = [0u8; CUSTOM_CURVE_POINTS];
        levels.copy_from_slice(&bytes[..CUSTOM_CURVE_POINTS]);
        CustomCurve::new(levels)
    }

    /// Validate every level is within `1..=8`.
    pub fn validate(&self) -> Result<(), CodecError> {
        for (i, &level) in self.0.iter().enumerate() {
            if !(Self::MIN_LEVEL..=Self::MAX_LEVEL).contains(&level) {
                return Err(CodecError::invalid(format!(
                    "curve level[{}] = {} out of range {}..={}",
                    i,
                    level,
                    Self::MIN_LEVEL,
                    Self::MAX_LEVEL
                )));
            }
        }
        Ok(())
    }

    /// Raw levels.
    pub const fn levels(&self) -> &[u8; CUSTOM_CURVE_POINTS] {
        &self.0
    }

    /// Mutable-free replacement for the old `levels_mut`: validate and set one
    /// level (`index` in `0..9`, `level` in `1..=8`). Keeping levels immutable
    /// through the public API preserves [`CustomCurve::validate`] invariants.
    pub fn set_level(&mut self, index: usize, level: u8) -> Result<(), CodecError> {
        let slot = self.0.get_mut(index).ok_or_else(|| {
            CodecError::invalid(format!(
                "curve level index {index} out of range 0..{CUSTOM_CURVE_POINTS}"
            ))
        })?;
        if !(Self::MIN_LEVEL..=Self::MAX_LEVEL).contains(&level) {
            return Err(CodecError::invalid(format!(
                "curve level[{index}] = {level} out of range {}..={}",
                Self::MIN_LEVEL,
                Self::MAX_LEVEL
            )));
        }
        *slot = level;
        Ok(())
    }

    /// Whether all nine levels are zero (the "keep stored curve" tab-switch frame).
    pub fn is_all_zero(&self) -> bool {
        self.0.iter().all(|&v| v == 0)
    }

    /// Level for the given temperature point index (0..9).
    pub fn level_at(&self, index: usize) -> Option<u8> {
        self.0.get(index).copied()
    }

    /// Sample the curve at a cold-surface temperature in °C with piecewise-linear
    /// interpolation, returning a level clamped to `1..=8`.
    pub fn sample_level(&self, temp_c: f32) -> u8 {
        let temps = Self::TEMPS_C;
        if temp_c <= temps[0] as f32 {
            return self.0[0].clamp(Self::MIN_LEVEL, Self::MAX_LEVEL);
        }
        if temp_c >= temps[CUSTOM_CURVE_POINTS - 1] as f32 {
            return self.0[CUSTOM_CURVE_POINTS - 1].clamp(Self::MIN_LEVEL, Self::MAX_LEVEL);
        }
        for i in 0..CUSTOM_CURVE_POINTS - 1 {
            let a = temps[i] as f32;
            let b = temps[i + 1] as f32;
            if temp_c >= a && temp_c <= b {
                let frac = (temp_c - a) / (b - a);
                let va = self.0[i] as f32;
                let vb = self.0[i + 1] as f32;
                let v = va + frac * (vb - va);
                return (v.round() as i32).clamp(Self::MIN_LEVEL as i32, Self::MAX_LEVEL as i32) as u8;
            }
        }
        self.0[CUSTOM_CURVE_POINTS - 1]
    }
}

impl fmt::Display for CustomCurve {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        for (i, level) in self.0.iter().enumerate() {
            if i > 0 {
                f.write_str(",")?;
            }
            write!(f, "{level}")?;
        }
        Ok(())
    }
}

// ---------------------------------------------------------------------------
// Timed shutdown
// ---------------------------------------------------------------------------

/// Timed shutdown setting (`0x60` write and `0x61` reply).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct TimedShutdown {
    /// `true` = repeat, `false` = one time only.
    pub repeat: bool,
    /// `true` = timer enabled.
    pub enabled: bool,
    /// Total duration in minutes (`hour * 60 + minute`, 0..=1439; 16-bit big-endian on the wire).
    pub minutes: u16,
}

impl TimedShutdown {
    /// Create a setting.
    pub const fn new(repeat: bool, enabled: bool, minutes: u16) -> TimedShutdown {
        TimedShutdown {
            repeat,
            enabled,
            minutes,
        }
    }

    /// `hour * 60 + minute` formatted as `(hours, minutes)`.
    pub const fn hours_minutes(&self) -> (u16, u16) {
        (self.minutes / 60, self.minutes % 60)
    }
}

// ---------------------------------------------------------------------------
// Device identity and temperature history
// ---------------------------------------------------------------------------

/// Identity information gathered from multiple notifications.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct DeviceIdentity {
    /// Firmware version ASCII string (e.g. `"0.3.0"`).
    pub firmware: String,
    /// Decimal-concatenated 10-byte identifier from the `0xA5` handshake reply.
    pub uuid: String,
    /// Raw 10 handshake identifier bytes (`uuid` is their decimal concatenation);
    /// all zeros until the handshake reply arrives.
    pub uuid_bytes: [u8; 10],
    /// Normalised MAC address (`"02:11:22:33:44:55"` in sample data).
    pub mac: String,
    /// Product variant (`ipType`, status `[1]`).
    pub ip_type: u8,
}

impl DeviceIdentity {
    /// Decoded product variant, if known.
    pub fn ip_variant(&self) -> Option<IpVariant> {
        IpVariant::from_code(self.ip_type)
    }

    /// Whether the handshake identifier has been received.
    pub fn has_uuid(&self) -> bool {
        !self.uuid.is_empty()
    }
}

/// Accumulates the multi-packet temperature history transfer (`0x40`/`0x41`/`0x42`).
///
/// `41` announces the sample count, each `40` page carries up to 18 signed
/// integer-°C samples starting at `page * 18`, and `42` signals completion.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct TempHistory {
    /// Declared number of samples (from the `0x41` frame), 0 until announced.
    pub expected: u16,
    /// Samples received so far (`None` for not yet filled).
    pub samples: Vec<Option<i8>>,
    /// `true` once the `0x42` end-of-transfer frame was received.
    pub complete: bool,
}

impl TempHistory {
    /// Samples per `0x40` page.
    pub const SAMPLES_PER_PAGE: usize = 18;
    /// Legacy UI windows.
    pub const WINDOWS: [usize; 3] = [180, 540, 1080];

    /// Empty history.
    pub fn new() -> TempHistory {
        TempHistory::default()
    }

    /// Apply the sample count announced by `0x41`, resetting stored samples.
    pub fn set_expected(&mut self, total: u16) {
        self.expected = total;
        self.samples = vec![None; total as usize];
        self.complete = false;
    }

    /// Apply one `0x40` page.
    pub fn apply_page(&mut self, page: u8, data: &[i8]) -> Result<(), CodecError> {
        if data.len() > Self::SAMPLES_PER_PAGE {
            return Err(CodecError::invalid(format!(
                "temperature history page carries at most {} samples, got {}",
                Self::SAMPLES_PER_PAGE,
                data.len()
            )));
        }
        let start = page as usize * Self::SAMPLES_PER_PAGE;
        let end = start + data.len();
        if self.expected > 0 && end > self.expected as usize {
            return Err(CodecError::invalid(format!(
                "temperature history page {} overflows declared sample count {}",
                page, self.expected
            )));
        }
        if self.samples.len() < end {
            self.samples.resize(end, None);
        }
        for (i, &sample) in data.iter().enumerate() {
            self.samples[start + i] = Some(sample);
        }
        Ok(())
    }

    /// Mark the transfer finished (`0x42`).
    pub fn mark_complete(&mut self) {
        self.complete = true;
    }

    /// Number of samples received so far.
    pub fn received_count(&self) -> usize {
        self.samples.iter().filter(|s| s.is_some()).count()
    }

    /// Flattened samples; missing entries are reported as 0.
    pub fn values(&self) -> Vec<i8> {
        self.samples.iter().map(|s| s.unwrap_or(0)).collect()
    }

    /// The most recent `n` samples (from the tail), missing entries as 0.
    pub fn last_n(&self, n: usize) -> Vec<i8> {
        let all = self.values();
        let start = all.len().saturating_sub(n);
        all[start..].to_vec()
    }
}
