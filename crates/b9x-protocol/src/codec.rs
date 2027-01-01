//! Wire codec for the Flydigi B9X protocol.
//!
//! Frame layout, offsets, checksums and value constraints follow
//! `docs/protocol.md` exactly.
//!
//! # Safety: strict command whitelist
//!
//! Some Flydigi firmware reacts to unknown opcodes by resetting or even wiping
//! its own flash. Therefore every host-to-device frame must be represented as a
//! [`Frame`], which can only be constructed through [`Frame::parse`] (or the
//! validated builders in this module) and which accepts only the safe opcodes
//! the official app was captured sending:
//!
//! `10 20 21 22 24 26 32 40 50 51 52 60 61 A5`
//!
//! `32` is accepted only as the official 3-byte cold-protection switch
//! `32 00 00` / `32 00 01` (`encode_cold_protection`); over-heat protection
//! frames (`32 01 ...`) are always rejected. Dangerous / legacy opcodes
//! (`11 12 13 25 30 33 34 FF`) and short `26` frames are rejected at the type
//! boundary; the serial queue only accepts [`Frame`] values, so the transport
//! layer cannot send them. Per-model restrictions live in
//! [`crate::models::validate_frame_for`]:
//!
//! * `0x11` / `0x12` are listed in [`FORBIDDEN_OPCODES`] for the universal
//!   [`validate_frame`] / [`Frame::parse`] path, so they are never accepted
//!   there; the per-model whitelist [`crate::models::validate_frame_for`] is
//!   the single place that admits them, and only for [`crate::models::CoolerModel::B3`]
//!   (2-byte level frames `11 <fan>` / `12 <cold>` with values `120..=255`).
//!   Every other model rejects them as unsafe frames.

use std::fmt;

use crate::constants::*;
use crate::types::*;

/// Errors produced while encoding or decoding B9X frames.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CodecError {
    /// Frame is not on the command whitelist or uses a dangerous opcode.
    UnsafeFrame(String),
    /// A value or field is outside the documented range / inconsistent.
    InvalidValue(String),
    /// Frame is shorter than the documented layout.
    Truncated { needed: usize, got: usize },
    /// Frame has an unexpected command byte for the parser being called.
    UnexpectedFrame { opcode: u8, expected: &'static str },
}

impl CodecError {
    pub(crate) fn unsafe_frame(msg: impl Into<String>) -> CodecError {
        CodecError::UnsafeFrame(msg.into())
    }

    pub(crate) fn invalid(msg: impl Into<String>) -> CodecError {
        CodecError::InvalidValue(msg.into())
    }

    pub(crate) fn truncated(needed: usize, got: usize) -> CodecError {
        CodecError::Truncated { needed, got }
    }

    pub(crate) fn unexpected(opcode: u8, expected: &'static str) -> CodecError {
        CodecError::UnexpectedFrame { opcode, expected }
    }
}

impl fmt::Display for CodecError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CodecError::UnsafeFrame(msg) => write!(f, "unsafe frame: {msg}"),
            CodecError::InvalidValue(msg) => write!(f, "invalid value: {msg}"),
            CodecError::Truncated { needed, got } => {
                write!(f, "truncated frame: need {needed} bytes, got {got}")
            }
            CodecError::UnexpectedFrame { opcode, expected } => {
                write!(f, "unexpected opcode 0x{opcode:02X}, expected {expected}")
            }
        }
    }
}

impl std::error::Error for CodecError {}

/// Alias used by the model-aware decoder [`crate::models::parse_status_for`].
pub type DecodeError = CodecError;

/// Format bytes as lowercase space-separated hex (used in diagnostics).
pub fn hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 3);
    for (i, b) in bytes.iter().enumerate() {
        if i > 0 {
            out.push(' ');
        }
        out.push_str(&format!("{b:02x}"));
    }
    out
}

/// Host-to-device opcodes allowed by the whitelist.
///
/// Note: `0x11` and `0x12` are intentionally absent here — they only pass the
/// per-model whitelist for B3 (`crate::models::validate_frame_for`).
pub const SAFE_OPCODES: [u8; 14] = [
    0x10, 0x20, 0x21, 0x22, 0x24, 0x26, 0x32, 0x40, 0x50, 0x51, 0x52, 0x60, 0x61, 0xA5,
];

/// Opcodes that must never be sent to the device by the universal whitelist.
///
/// `0x11` / `0x12` remain forbidden for every model except B3, where the
/// model-aware whitelist (`crate::models::validate_frame_for`) admits the
/// 2-byte level frames `11 <fan>` / `12 <cold>` (values `120..=255`).
pub const FORBIDDEN_OPCODES: [u8; 8] = [0x11, 0x12, 0x13, 0x25, 0x30, 0x33, 0x34, 0xFF];

/// Whether `opcode` is on the safe host-to-device whitelist.
pub const fn is_safe_opcode(opcode: u8) -> bool {
    let mut i = 0;
    while i < SAFE_OPCODES.len() {
        if SAFE_OPCODES[i] == opcode {
            return true;
        }
        i += 1;
    }
    false
}

/// Whether `opcode` is one of the explicitly forbidden legacy/dangerous opcodes.
pub const fn is_forbidden_opcode(opcode: u8) -> bool {
    let mut i = 0;
    while i < FORBIDDEN_OPCODES.len() {
        if FORBIDDEN_OPCODES[i] == opcode {
            return true;
        }
        i += 1;
    }
    false
}

/// A validated host-to-device command frame.
///
/// The inner bytes are private and the only constructors validate against the
/// strict whitelist, so a transport that accepts `Frame` cannot be handed a
/// dangerous frame.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct Frame(Vec<u8>);

impl Frame {
    /// Validate `bytes` against the strict whitelist and wrap them as a [`Frame`].
    pub fn parse(bytes: impl AsRef<[u8]>) -> Result<Frame, CodecError> {
        let bytes = bytes.as_ref();
        validate_frame(bytes)?;
        Ok(Frame(bytes.to_vec()))
    }

    /// Same as [`Frame::parse`] for an owned vector.
    pub fn from_vec(bytes: Vec<u8>) -> Result<Frame, CodecError> {
        validate_frame(&bytes)?;
        Ok(Frame(bytes))
    }

    /// Validate `bytes` against the model-specific safe whitelist described in
    /// `docs/all-models-protocol.md` (see [`crate::models::validate_frame_for`]).
    ///
    /// For [`CoolerModel::B9X`] this is the same conservative whitelist as
    /// [`Frame::parse`]; other models get their own opcode/layout/value rules
    /// (for example B5/B6 use `0x21/0x22/0x23` mode frames and reject two-byte
    /// quick-switch `0x21`, `0x26` and `0x60`).
    pub fn parse_for(
        model: crate::models::CoolerModel,
        bytes: impl AsRef<[u8]>,
    ) -> Result<Frame, CodecError> {
        let bytes = bytes.as_ref();
        crate::models::validate_frame_for(model, bytes)?;
        Ok(Frame(bytes.to_vec()))
    }

    /// Same as [`Frame::parse_for`] for an owned vector.
    pub fn from_vec_for(
        model: crate::models::CoolerModel,
        bytes: Vec<u8>,
    ) -> Result<Frame, CodecError> {
        crate::models::validate_frame_for(model, &bytes)?;
        Ok(Frame(bytes))
    }

    /// Build a frame from bytes that were produced by this module's own builders.
    fn trusted(bytes: &[u8]) -> Frame {
        debug_assert!(validate_frame(bytes).is_ok(), "builder produced invalid frame: {}", hex(bytes));
        Frame(bytes.to_vec())
    }

    /// Raw bytes to write to FFE1.
    pub fn as_slice(&self) -> &[u8] {
        &self.0
    }

    /// Command byte (`bytes[0]`).
    pub fn opcode(&self) -> u8 {
        self.0[0]
    }

    /// Frame length in bytes.
    pub fn len(&self) -> usize {
        self.0.len()
    }

    /// Always false for a valid frame.
    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }

    /// Owned bytes.
    pub fn into_vec(self) -> Vec<u8> {
        self.0
    }
}

impl AsRef<[u8]> for Frame {
    fn as_ref(&self) -> &[u8] {
        &self.0
    }
}

impl std::ops::Deref for Frame {
    type Target = [u8];

    fn deref(&self) -> &[u8] {
        &self.0
    }
}

impl fmt::Display for Frame {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&hex(&self.0))
    }
}

// ---------------------------------------------------------------------------
// Whitelist validation
// ---------------------------------------------------------------------------

/// Validate a raw host-to-device frame against the strict whitelist.
pub fn validate_frame(frame: &[u8]) -> Result<(), CodecError> {
    let Some(&opcode) = frame.first() else {
        return Err(CodecError::unsafe_frame("empty frame"));
    };
    match opcode {
        0x10 => validate_light(frame),
        0x20 => validate_mode_frame(frame),
        0x21 => {
            check_len(frame, 2)?;
            if !matches!(frame[1], 0 | 1 | 4) {
                return Err(CodecError::invalid(format!(
                    "quick-switch mode {} is not 0 (Smart), 1 (Fixed) or 4 (Custom)",
                    frame[1]
                )));
            }
            Ok(())
        }
        0x22 => {
            check_len(frame, 2)?;
            if frame[1] != 0x04 {
                return Err(CodecError::invalid(format!(
                    "0x22 only supports parameter 0x04 (custom curve), got 0x{:02X}",
                    frame[1]
                )));
            }
            Ok(())
        }
        0x24 => {
            check_len(frame, 2)?;
            if frame[1] != 0x00 {
                return Err(CodecError::invalid(format!(
                    "0x24 only supports parameter 0x00 (MAC), got 0x{:02X}",
                    frame[1]
                )));
            }
            Ok(())
        }
        0x26 => validate_overclock(frame),
        0x32 => validate_cold_protection(frame),
        0x40 => {
            check_len(frame, 2)?;
            if frame[1] != 0x00 {
                return Err(CodecError::invalid(format!(
                    "0x40 only supports parameter 0x00, got 0x{:02X}",
                    frame[1]
                )));
            }
            Ok(())
        }
        0x50 => validate_led_frame(frame),
        0x51 => {
            check_len(frame, 2)?;
            let code = frame[1];
            if code != 0 && LedEffect::from_code(code).is_none() {
                return Err(CodecError::invalid(format!(
                    "LED query effect 0x{code:02X} is not a known B9X effect or 0x00"
                )));
            }
            Ok(())
        }
        0x52 => validate_experimental(frame),
        0x60 => validate_timed_shutdown_frame(frame),
        0x61 => check_len(frame, 1),
        0xA5 => {
            check_len(frame, 4)?;
            if frame[1] != 0xA0 || frame[2] != 0 || frame[3] != 0 {
                return Err(CodecError::invalid(format!(
                    "handshake must be A5 A0 00 00, got {}",
                    hex(frame)
                )));
            }
            Ok(())
        }
        _ => {
            if is_forbidden_opcode(opcode) {
                Err(CodecError::unsafe_frame(format!(
                    "opcode 0x{opcode:02X} is forbidden ({}): {}",
                    "legacy/dangerous frame",
                    hex(frame)
                )))
            } else {
                Err(CodecError::unsafe_frame(format!(
                    "opcode 0x{opcode:02X} is not on the safe command whitelist: {}",
                    hex(frame)
                )))
            }
        }
    }
}

fn check_len(frame: &[u8], expected: usize) -> Result<(), CodecError> {
    if frame.len() != expected {
        return Err(CodecError::invalid(format!(
            "opcode 0x{:02X} must be {expected} bytes, got {}: {}",
            frame[0],
            frame.len(),
            hex(frame)
        )));
    }
    Ok(())
}

fn validate_light(frame: &[u8]) -> Result<(), CodecError> {
    check_len(frame, 2)?;
    if frame[1] != 0x00 && frame[1] != 0xFF {
        return Err(CodecError::invalid(format!(
            "light switch must be 10 00 or 10 FF, got {}",
            hex(frame)
        )));
    }
    Ok(())
}

fn validate_overclock(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != OVERCLOCK_FRAME_LEN {
        return Err(CodecError::invalid(format!(
            "0x26 (Anti-freeze / OC Experience) must be exactly 4 bytes, got {}: {}",
            frame.len(),
            hex(frame)
        )));
    }
    if frame[1] > 1 || frame[2] != 0 || frame[3] != 0 {
        return Err(CodecError::invalid(format!(
            "0x26 frame must be 26 00 00 00 or 26 01 00 00, got {}",
            hex(frame)
        )));
    }
    Ok(())
}

/// `0x32` protection switch: official APK `offTempProtect` only exposes the
/// 3-byte cold-protection form `32 00 <0|1>` (`00` = off, `01` = on).
///
/// Over-heat protection (`32 01 ...`) cannot be disabled by the user, so any
/// `b[1] != 0`, `b[2] > 1` or length != 3 is strictly rejected.
fn validate_cold_protection(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != 3 {
        return Err(CodecError::invalid(format!(
            "0x32 cold protection frame must be 3 bytes (32 00 00/01), got {}: {}",
            frame.len(),
            hex(frame)
        )));
    }
    if frame[1] != 0x00 {
        return Err(CodecError::invalid(format!(
            "0x32 parameter 0x{:02X} is forbidden: only cold protection (0x32 00 00/01) is exposed; over-heat protection cannot be disabled",
            frame[1]
        )));
    }
    if frame[2] > 1 {
        return Err(CodecError::invalid(format!(
            "0x32 value {} must be 0 (off) or 1 (on)",
            frame[2]
        )));
    }
    Ok(())
}

fn validate_wind_slot(hi: u8, lo: u8, name: &str) -> Result<(), CodecError> {
    if hi == 0 && lo == 0 {
        return Ok(());
    }
    if lo > 99 {
        return Err(CodecError::invalid(format!(
            "{name} low byte {lo} must be 0..=99"
        )));
    }
    let rpm = (hi as u16) * 100 + lo as u16;
    if !(WIND_LEVEL_MIN_B9X..=WIND_LEVEL_MAX_OVERCLOCK_B9X).contains(&rpm) {
        return Err(CodecError::invalid(format!(
            "{name} {rpm} RPM outside {WIND_LEVEL_MIN_B9X}..={WIND_LEVEL_MAX_OVERCLOCK_B9X}"
        )));
    }
    Ok(())
}

fn validate_mode_frame(frame: &[u8]) -> Result<(), CodecError> {
    match frame.len() {
        9 => {
            let mode = frame[1];
            if mode > 3 {
                return Err(CodecError::invalid(format!(
                    "9-byte 0x20 frame supports modes 0..=3, got mode {mode} (custom uses 11 bytes)"
                )));
            }
            let cold_oc = frame[2];
            let target = frame[5];
            let cold = frame[6];
            // Cold levels are unrestricted bytes on the wire; validate only the
            // fields with documented ranges.
            let _ = (cold_oc, cold);
            validate_wind_slot(frame[3], frame[4], "overclock wind slot")?;
            validate_wind_slot(frame[7], frame[8], "normal wind slot")?;
            match mode {
                0 => {
                    if target != SMART_TARGET_MAX && target != SMART_TARGET_SILENT {
                        return Err(CodecError::invalid(format!(
                            "Smart target byte must be 0 (Max) or 6 (Silent), got {target}"
                        )));
                    }
                }
                1 => {
                    if target != SMART_TARGET_MAX && target != SMART_TARGET_SILENT {
                        return Err(CodecError::invalid(format!(
                            "Fixed target byte must be 0 (captured tab-switch frames also use 6), got {target}"
                        )));
                    }
                }
                2 => {
                    if target > EXPERT_TARGET_MAX {
                        return Err(CodecError::invalid(format!(
                            "target byte {target} out of range 0..=20"
                        )));
                    }
                }
                3 => {
                    if target > EXPERT_TARGET_MAX {
                        return Err(CodecError::invalid(format!(
                            "Expert target {target} °C outside {EXPERT_TARGET_MIN}..={EXPERT_TARGET_MAX}"
                        )));
                    }
                }
                _ => unreachable!(),
            }
            Ok(())
        }
        11 => {
            if frame[1] != RunMode::Custom.code() {
                return Err(CodecError::invalid(format!(
                    "11-byte 0x20 frame is only valid for Custom mode 4, got mode {}",
                    frame[1]
                )));
            }
            let levels = &frame[2..11];
            if levels.iter().all(|&v| v == 0) {
                return Ok(()); // keep the stored curve
            }
            if levels
                .iter()
                .all(|&v| (CUSTOM_CURVE_MIN_LEVEL..=CUSTOM_CURVE_MAX_LEVEL).contains(&v))
            {
                return Ok(());
            }
            Err(CodecError::invalid(format!(
                "custom curve levels must be all 0 (keep) or each 1..=8, got {}",
                hex(levels)
            )))
        }
        n => Err(CodecError::invalid(format!(
            "0x20 frame must be 9 bytes (modes 0..=3) or 11 bytes (mode 4), got {n}"
        ))),
    }
}

fn validate_led_frame(frame: &[u8]) -> Result<(), CodecError> {
    if frame.len() != LED_FRAME_LEN {
        return Err(CodecError::invalid(format!(
            "0x50 frame must be {LED_FRAME_LEN} bytes, got {}",
            frame.len()
        )));
    }
    let sum = checksum(&frame[..19]);
    if sum != frame[19] {
        return Err(CodecError::invalid(format!(
            "0x50 checksum mismatch: frame[19] = 0x{:02X}, sum(frame[0..18]) & 0xFF = 0x{sum:02X}",
            frame[19]
        )));
    }
    let effect = LedEffect::from_code(frame[1])
        .ok_or_else(|| CodecError::invalid(format!("unknown LED effect 0x{:02X}", frame[1])))?;
    // Select-only frame: effect followed by zeros (checksum still enforced above).
    if frame[2..19].iter().all(|&b| b == 0) {
        return Ok(());
    }
    let Some((min, max)) = effect.color_range() else {
        return Err(CodecError::invalid(format!(
            "LED effect 0x{:02X} ({}) only supports select frames, not full configuration",
            effect.code(),
            effect.name_en()
        )));
    };
    let speed = frame[2];
    match effect.speeds() {
        Some(table) => {
            if !table.contains(&speed) {
                return Err(CodecError::invalid(format!(
                    "speed {speed} invalid for {} (allowed {:?})",
                    effect.name_en(),
                    table
                )));
            }
        }
        None => {
            if speed != 0 {
                return Err(CodecError::invalid(format!(
                    "{} has no speed, expected 0, got {speed}",
                    effect.name_en()
                )));
            }
        }
    }
    let ncolors = frame[3];
    if ncolors < min || ncolors > max {
        return Err(CodecError::invalid(format!(
            "{} takes {min}..={max} colours, got {ncolors}",
            effect.name_en()
        )));
    }
    let pkt = frame[4];
    let frames_needed = (ncolors as usize).div_ceil(LED_COLORS_PER_FRAME) as u8;
    if pkt == 0 || pkt > frames_needed {
        return Err(CodecError::invalid(format!(
            "packet number {pkt} out of range 1..={frames_needed} for {ncolors} colours"
        )));
    }
    let used = LED_COLORS_PER_FRAME.min(ncolors as usize - (pkt as usize - 1) * LED_COLORS_PER_FRAME);
    let unused_start = 5 + 3 * used;
    if frame[unused_start..17].iter().any(|&b| b != 0) {
        return Err(CodecError::invalid(format!(
            "unused colour slots [{unused_start}..17] must be zero: {}",
            hex(frame)
        )));
    }
    let brightness = frame[17];
    if !(LED_BRIGHTNESS_MIN..=LED_BRIGHTNESS_MAX).contains(&brightness) {
        return Err(CodecError::invalid(format!(
            "brightness {brightness} outside {LED_BRIGHTNESS_MIN}..={LED_BRIGHTNESS_MAX}"
        )));
    }
    let color_mode = frame[18];
    if effect.supports_color_mode() {
        if RhythmColorMode::from_code(color_mode).is_none() {
            return Err(CodecError::invalid(format!(
                "Rhythm color_mode must be 1 (single) or 2 (colorful), got {color_mode}"
            )));
        }
    } else if color_mode != 0 {
        return Err(CodecError::invalid(format!(
            "{} must use color_mode 0, got {color_mode}",
            effect.name_en()
        )));
    }
    Ok(())
}

fn validate_experimental(frame: &[u8]) -> Result<(), CodecError> {
    match frame.len() {
        2 => {
            if frame[1] != 0x00 {
                return Err(CodecError::invalid(format!(
                    "2-byte 0x52 query must be 52 00, got {}",
                    hex(frame)
                )));
            }
            Ok(())
        }
        4 => {
            if frame[1] != 0x01 {
                return Err(CodecError::invalid(format!(
                    "4-byte 0x52 set must start 52 01, got {}",
                    hex(frame)
                )));
            }
            if frame[3] > 57 {
                return Err(CodecError::invalid(format!(
                    "0x52 wind byte {} exceeds 57 (5700 RPM)", frame[3]
                )));
            }
            Ok(())
        }
        n => Err(CodecError::invalid(format!(
            "0x52 frame must be 2 or 4 bytes, got {n}"
        ))),
    }
}

fn validate_timed_shutdown_frame(frame: &[u8]) -> Result<(), CodecError> {
    check_len(frame, 5)?;
    let repeat = frame[1];
    let enable = frame[2];
    if repeat > 1 || enable > 1 {
        return Err(CodecError::invalid(format!(
            "repeat/enable must be 0 or 1, got {repeat}/{enable}"
        )));
    }
    let minutes = ((frame[3] as u16) << 8) | frame[4] as u16;
    if minutes > TIMED_SHUTDOWN_MAX_MINUTES {
        return Err(CodecError::invalid(format!(
            "timed shutdown {minutes} min exceeds {TIMED_SHUTDOWN_MAX_MINUTES}"
        )));
    }
    if enable == 1 && minutes == 0 {
        return Err(CodecError::invalid(
            "timed shutdown cannot be enabled with 0 minutes",
        ));
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Checksums
// ---------------------------------------------------------------------------

/// `sum(bytes) & 0xFF` (wrapping 8-bit sum), used by the LED `0x50` frame.
pub fn checksum(bytes: &[u8]) -> u8 {
    bytes.iter().fold(0u8, |acc, &b| acc.wrapping_add(b))
}

/// Verify the `0x50` checksum of a 20-byte LED frame.
pub fn verify_led_checksum(frame: &[u8]) -> bool {
    frame.len() == LED_FRAME_LEN && checksum(&frame[..19]) == frame[19]
}

// ---------------------------------------------------------------------------
// 0x20 / 0x21 / 0x26 / 0x60 / 0x10 encoders
// ---------------------------------------------------------------------------

fn setpoint_slot(cold: u8, wind: u16) -> [u8; 3] {
    [cold, (wind / 100) as u8, (wind % 100) as u8]
}

/// Smart mode preset frame (5 captured frames, exact bytes from protocol.md §5.2 C).
pub fn encode_smart_preset(preset: SmartPreset) -> Frame {
    let slot = setpoint_slot(preset.cold_level(), preset.wind_level());
    let mut f = [0u8; 9];
    f[0] = 0x20;
    f[1] = RunMode::Smart.code();
    f[2..5].copy_from_slice(&slot);
    f[5] = preset.target_byte();
    f[6..9].copy_from_slice(&slot);
    Frame::trusted(&f)
}

/// Fixed mode preset frame.
pub fn encode_fixed_preset(preset: FixedPreset) -> Frame {
    let slot = setpoint_slot(preset.cold_level(), preset.wind_level());
    let mut f = [0u8; 9];
    f[0] = 0x20;
    f[1] = RunMode::Fixed.code();
    f[2..5].copy_from_slice(&slot);
    f[5] = 0x00;
    f[6..9].copy_from_slice(&slot);
    Frame::trusted(&f)
}

/// Switch mode while keeping the parameters stored on the device.
///
/// Captured frames:
/// - Fixed: `20 01 00 00 00 00 00 00 00`
/// - Smart: `20 00 00 00 00 06 00 00 00` (target = 6, Silent)
/// - Custom: `20 04 00 x 9`
/// - Expert / legacy Overclock: mode byte followed by zeros.
pub fn encode_mode_switch(mode: RunMode) -> Frame {
    match mode {
        RunMode::Smart => {
            let mut f = [0u8; 9];
            f[0] = 0x20;
            f[1] = RunMode::Smart.code();
            f[5] = SMART_TARGET_SILENT;
            Frame::trusted(&f)
        }
        RunMode::Fixed | RunMode::Overclock | RunMode::Expert => {
            let mut f = [0u8; 9];
            f[0] = 0x20;
            f[1] = mode.code();
            Frame::trusted(&f)
        }
        RunMode::Custom => {
            let mut f = [0u8; 11];
            f[0] = 0x20;
            f[1] = RunMode::Custom.code();
            Frame::trusted(&f)
        }
    }
}

/// Custom curve frame: `20 04 <L1>..<L9>` (11 bytes).
///
/// Every level is clamped to `1..=8` as a defence-in-depth guard so the release
/// build can never emit an out-of-range curve frame, even if a future internal
/// constructor skipped validation.
pub fn encode_custom_curve(curve: &CustomCurve) -> Frame {
    let mut f = [0u8; 11];
    f[0] = 0x20;
    f[1] = RunMode::Custom.code();
    for (dst, &level) in f[2..11].iter_mut().zip(curve.levels().iter()) {
        *dst = level.clamp(CustomCurve::MIN_LEVEL, CustomCurve::MAX_LEVEL);
    }
    Frame::trusted(&f)
}

/// Legacy Expert mode (mode 3) frame with the fixed 184 cold ceiling:
/// `20 03 B8 <wH> <wL> <target> 00 00 00`.
pub fn encode_expert(target_temp_c: u8, wind_max: u16) -> Result<Frame, CodecError> {
    encode_expert_full(target_temp_c, wind_max, COLD_LEVEL_FULL)
}

/// Legacy Expert mode (mode 3) frame with an explicit cold ceiling.
pub fn encode_expert_full(
    target_temp_c: u8,
    wind_max: u16,
    cold_max: u8,
) -> Result<Frame, CodecError> {
    if target_temp_c > EXPERT_TARGET_MAX {
        return Err(CodecError::invalid(format!(
            "expert target {target_temp_c} °C outside {EXPERT_TARGET_MIN}..={EXPERT_TARGET_MAX}"
        )));
    }
    if !(EXPERT_WIND_MIN..=EXPERT_WIND_MAX).contains(&wind_max) {
        return Err(CodecError::invalid(format!(
            "expert wind limit {wind_max} RPM outside {EXPERT_WIND_MIN}..={EXPERT_WIND_MAX}"
        )));
    }
    let mut f = [0u8; 9];
    f[0] = 0x20;
    f[1] = RunMode::Expert.code();
    f[2] = cold_max;
    f[3] = (wind_max / 100) as u8;
    f[4] = (wind_max % 100) as u8;
    f[5] = target_temp_c;
    f[6] = 0;
    f[7] = 0;
    f[8] = 0;
    Frame::parse(f)
}

/// Quick-switch (long-press power button) target: `21 <mode>`.
///
/// Only Smart (0), Fixed (1) and Custom (4) are valid targets.
pub fn encode_quick_switch(mode: RunMode) -> Result<Frame, CodecError> {
    if !mode.can_be_quick_switch() {
        return Err(CodecError::invalid(format!(
            "{} cannot be a quick-switch target (only Smart, Fixed, Custom)",
            mode.name_en()
        )));
    }
    Frame::parse([0x21, mode.code()])
}

/// Anti-freeze / OC Experience switch: `26 01 00 00` / `26 00 00 00`.
///
/// Turning it on checks that the power tier is 30 W ([`PowerTier::W30`]); turning
/// it off is always allowed. This is the safe constructor with the 30 W guard.
pub fn encode_overclock(on: bool, power_tier: PowerTier) -> Result<Frame, CodecError> {
    if on && !power_tier.supports_overclock() {
        return Err(CodecError::invalid(format!(
            "Anti-freeze / OC Experience requires 30 W (PowerTier::W30), current tier is {} W",
            power_tier.watts()
        )));
    }
    Frame::parse([0x26, on as u8, 0x00, 0x00])
}

/// Light master switch: `10 FF` on, `10 00` off.
pub fn encode_light(on: bool) -> Frame {
    Frame::trusted(&[0x10, if on { 0xFF } else { 0x00 }])
}

/// Over-cold protection switch: `32 00 01` enable, `32 00 00` disable.
///
/// This is the only official protection-switch frame (`offTempProtect`).
/// Over-heat protection is always active and has no disable command; the
/// forbidden `32 01 ...` form is rejected by the whitelist.
pub fn encode_cold_protection(enabled: bool) -> Frame {
    Frame::trusted(&[0x32, 0x00, u8::from(enabled)])
}

/// Timed shutdown setting: `60 <repeat> <enable> <min_hi> <min_lo>`.
pub fn encode_timed_shutdown(
    repeat: bool,
    enabled: bool,
    minutes: u16,
) -> Result<Frame, CodecError> {
    if minutes > TIMED_SHUTDOWN_MAX_MINUTES {
        return Err(CodecError::invalid(format!(
            "timed shutdown {minutes} min exceeds {TIMED_SHUTDOWN_MAX_MINUTES}"
        )));
    }
    if enabled && minutes == 0 {
        return Err(CodecError::invalid(
            "timed shutdown cannot be enabled with 0 minutes",
        ));
    }
    let hi = (minutes >> 8) as u8;
    let lo = (minutes & 0xFF) as u8;
    Frame::parse([0x60, repeat as u8, enabled as u8, hi, lo])
}

// ---------------------------------------------------------------------------
// Fixed query / handshake frames
// ---------------------------------------------------------------------------

/// Handshake: `A5 A0 00 00`.
pub fn encode_handshake() -> Frame {
    let f: [u8; 4] = [0xA5, 0xA0, 0x00, 0x00];
    Frame::trusted(&f)
}

/// Query current LED configuration (`51 00`) or a specific effect (`51 <effect>`).
pub fn encode_query_led(effect: Option<LedEffect>) -> Frame {
    let code = effect.map_or(0, |e| e.code());
    Frame::trusted(&[0x51, code])
}

/// Query custom curve: `22 04`.
pub fn encode_query_curve() -> Frame {
    Frame::trusted(&[0x22, 0x04])
}

/// Query MAC: `24 00`.
pub fn encode_query_mac() -> Frame {
    Frame::trusted(&[0x24, 0x00])
}

/// Query timed shutdown setting: `61`.
pub fn encode_query_shutdown() -> Frame {
    Frame::trusted(&[0x61])
}

/// Query temperature history: `40 00`.
pub fn encode_query_temp_history() -> Frame {
    Frame::trusted(&[0x40, 0x00])
}

/// Query experimental / expert mode: `52 00` (B9X fw 0.3.0 does not answer).
pub fn encode_query_experimental() -> Frame {
    Frame::trusted(&[0x52, 0x00])
}

/// Initialization sequence sent after connecting, in order:
/// `A5 A0 00 00` → `51 00` → `22 04` → `24 00` → `61`.
pub fn encode_init_sequence() -> Vec<Frame> {
    vec![
        encode_handshake(),
        encode_query_led(None),
        encode_query_curve(),
        encode_query_mac(),
        encode_query_shutdown(),
    ]
}

// ---------------------------------------------------------------------------
// 0x50 / 0x51 LED encoders
// ---------------------------------------------------------------------------

/// Select-only LED frame: `50 <effect> 00 ... 00 <checksum>`.
pub fn encode_led_select(effect: LedEffect) -> Frame {
    let mut f = [0u8; LED_FRAME_LEN];
    f[0] = 0x50;
    f[1] = effect.code();
    f[19] = checksum(&f[..19]);
    Frame::trusted(&f)
}

/// Encode a full LED configuration as one frame (<=4 colours) or two frames (>4 colours).
///
/// Every frame has `frame[19] = sum(frame[0..18]) & 0xFF`, and `pkt` is 1 then 2.
pub fn encode_led_config(cfg: &LedConfig) -> Result<Vec<Frame>, CodecError> {
    cfg.validate()?;
    let total = cfg.colors.len();
    let chunks = total.div_ceil(LED_COLORS_PER_FRAME);
    let mut frames = Vec::with_capacity(chunks);
    for (index, chunk) in cfg.colors.chunks(LED_COLORS_PER_FRAME).enumerate() {
        let mut f = [0u8; LED_FRAME_LEN];
        f[0] = 0x50;
        f[1] = cfg.effect.code();
        f[2] = cfg.speed;
        f[3] = total as u8;
        f[4] = (index + 1) as u8;
        for (i, rgb) in chunk.iter().enumerate() {
            let base = 5 + 3 * i;
            f[base] = rgb[0];
            f[base + 1] = rgb[1];
            f[base + 2] = rgb[2];
        }
        f[17] = cfg.brightness;
        f[18] = cfg.color_mode;
        f[19] = checksum(&f[..19]);
        frames.push(Frame::parse(f)?);
    }
    Ok(frames)
}

/// Full LED write sequence: the `0x50` frame(s) followed immediately by the
/// read-back query `51 <effect>`.
pub fn encode_led_write_sequence(cfg: &LedConfig) -> Result<Vec<Frame>, CodecError> {
    let mut frames = encode_led_config(cfg)?;
    frames.push(encode_query_led(Some(cfg.effect)));
    Ok(frames)
}

/// Select-effect sequence: `50 <effect> 00..` followed by `51 <effect>`.
pub fn encode_led_select_sequence(effect: LedEffect) -> Vec<Frame> {
    vec![encode_led_select(effect), encode_query_led(Some(effect))]
}

// ---------------------------------------------------------------------------
// Incoming notification parsing
// ---------------------------------------------------------------------------

/// A single `0x51` LED response frame (one of up to two frames).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LedResponseFrame {
    pub effect: LedEffect,
    pub speed: u8,
    pub ncolors: u8,
    pub pkt: u8,
    pub colors: Vec<Rgb>,
    pub brightness: u8,
    pub color_mode: u8,
}

/// Reassemble one or two `0x51` LED response frames into a [`LedConfig`].
#[derive(Debug, Clone, Default)]
pub struct LedReassembler {
    pending: Option<LedResponseFrame>,
}

impl LedReassembler {
    /// New empty reassembler.
    pub fn new() -> LedReassembler {
        LedReassembler { pending: None }
    }

    /// Drop any partially received first frame.
    pub fn reset(&mut self) {
        self.pending = None;
    }

    /// Whether a first frame is waiting for its second frame.
    pub fn has_pending(&self) -> bool {
        self.pending.is_some()
    }

    /// Feed one notification frame. Returns `Ok(Some(config))` when a complete
    /// configuration is available, `Ok(None)` while a second frame is still needed.
    pub fn push(&mut self, frame: &[u8]) -> Result<Option<LedConfig>, CodecError> {
        let part = parse_led_frame(frame)?;
        match part.pkt {
            // pkt 0 is the firmware's select-style echo for built-in effects
            // (`51 <effect> 00...`): a complete, colour-less configuration.
            0 => {
                self.pending = None;
                Ok(Some(config_from_led_parts(&part, None)))
            }
            1 => {
                if part.ncolors as usize <= LED_COLORS_PER_FRAME {
                    self.pending = None;
                    Ok(Some(config_from_led_parts(&part, None)))
                } else {
                    self.pending = Some(part);
                    Ok(None)
                }
            }
            2 => {
                let first = self.pending.take().ok_or_else(|| {
                    CodecError::invalid("second 0x51 LED frame received without a first frame")
                })?;
                if first.effect != part.effect || first.ncolors != part.ncolors {
                    return Err(CodecError::invalid(format!(
                        "0x51 LED frame pair mismatch: first effect 0x{:02X}/{} colours, second effect 0x{:02X}/{} colours",
                        first.effect.code(),
                        first.ncolors,
                        part.effect.code(),
                        part.ncolors
                    )));
                }
                Ok(Some(config_from_led_parts(&first, Some(&part))))
            }
            other => Err(CodecError::invalid(format!(
                "0x51 pkt must be 1 or 2, got {other}"
            ))),
        }
    }
}

fn config_from_led_parts(first: &LedResponseFrame, second: Option<&LedResponseFrame>) -> LedConfig {
    let mut colors = first.colors.clone();
    if let Some(second) = second {
        colors.extend_from_slice(&second.colors);
    }
    colors.truncate(first.ncolors as usize);
    LedConfig {
        effect: first.effect,
        speed: first.speed,
        colors,
        brightness: first.brightness,
        // The device echoes `[18] = 1` for normal effects in 0x51 replies while
        // 0x50 writes use 0; normalize so a decoded config can be re-encoded.
        color_mode: if first.effect.supports_color_mode() {
            first.color_mode
        } else {
            0
        },
    }
}

/// Parse a single `0x51` LED response frame.
///
/// Built-in select-only effects (Smart Control `0x0C` / Cyberpunk `0x14`) have
/// no configurable parameters: the official app only writes the 20-byte select
/// frame `50 <effect> 00..00 <sum>` followed by `51 <effect>`, and firmware may
/// answer with a bare echo such as `51 14 00...00` where `ncolors == 0`,
/// `pkt == 0` and `brightness == 0`. Those zeroed fields are tolerated for
/// select-only effects so the session records the selected effect instead of
/// silently dropping the reply.
///
/// Real 20-byte notifications only carry the effective payload at the front;
/// every byte after it is stale residue from the previous notification buffer
/// (`docs/protocol.md` §1) and must not be assumed to be zero:
///
/// * `[18]` (color mode) is defined only for Rhythm (`0x13`). For every other
///   effect it is residue and is normalized to `0` instead of rejecting the
///   frame, so a real B9X read-back is never dropped because of a stale tail.
/// * `[17]` (brightness) is residue for select-only effects and is tolerated
///   in any range (values above 100 are clamped to 100); for configurable
///   effects it is clamped into the documented `20..=100` range.
/// * select-only effects tolerate arbitrary residue in `ncolors` / `pkt`
///   (falling back to the colour-less select echo), while a plausible colour
///   list is still decoded so firmware variants that echo stored colours keep
///   working.
///
/// Rhythm keeps strict `color_mode` 1/2 validation and configurable effects
/// keep the strict `ncolors` 1..=8 / packet-range checks. The host-to-device
/// [`validate_frame`] whitelist and `0x50` checksum stay strict and untouched.
pub fn parse_led_frame(frame: &[u8]) -> Result<LedResponseFrame, CodecError> {
    if frame.len() < NOTIFICATION_LEN {
        return Err(CodecError::truncated(NOTIFICATION_LEN, frame.len()));
    }
    if frame[0] != 0x51 {
        return Err(CodecError::unexpected(frame[0], "0x51 LED reply"));
    }
    let effect = LedEffect::from_code(frame[1])
        .ok_or_else(|| CodecError::invalid(format!("unknown LED effect 0x{:02X} in reply", frame[1])))?;
    let speed = frame[2];
    let ncolors = frame[3];
    let raw_pkt = frame[4];
    let raw_brightness = frame[17];
    let raw_color_mode = frame[18];
    let select_only = effect.color_range().is_none();

    // `[18]` is only meaningful for Rhythm; all other effects get 0.
    let color_mode = if effect.supports_color_mode() {
        if RhythmColorMode::from_code(raw_color_mode).is_none() {
            return Err(CodecError::invalid(format!(
                "0x51 Rhythm color mode {raw_color_mode} must be 1 or 2"
            )));
        }
        raw_color_mode
    } else {
        0
    };

    if select_only {
        // Select-only effects carry no parameters: treat the tail as residue.
        let brightness = if raw_brightness == 0 {
            0
        } else {
            raw_brightness.min(LED_BRIGHTNESS_MAX)
        };
        let frames_needed = (ncolors as usize).div_ceil(LED_COLORS_PER_FRAME) as u8;
        let plausible_colors = (1..=8).contains(&ncolors) && raw_pkt <= frames_needed;
        if !plausible_colors {
            return Ok(LedResponseFrame {
                effect,
                speed: 0,
                ncolors: 0,
                pkt: 0,
                colors: Vec::new(),
                brightness,
                color_mode,
            });
        }
    } else if !(1..=8).contains(&ncolors) {
        return Err(CodecError::invalid(format!(
            "0x51 ncolors {ncolors} outside 1..=8"
        )));
    }

    // Built-in effects may omit pkt (0) when echoing a single-frame state;
    // treat that as the first (and only) packet.
    let pkt = if select_only && raw_pkt == 0 { 1 } else { raw_pkt };
    let frames_needed = (ncolors as usize).div_ceil(LED_COLORS_PER_FRAME) as u8;
    if pkt == 0 || pkt > frames_needed {
        return Err(CodecError::invalid(format!(
            "0x51 packet number {pkt} out of range 1..={frames_needed}"
        )));
    }
    let count = if pkt == 1 {
        LED_COLORS_PER_FRAME.min(ncolors as usize)
    } else {
        // APK: value[3] - 4 colours start at [5].
        (ncolors as usize) - LED_COLORS_PER_FRAME
    };
    let mut colors = Vec::with_capacity(count);
    for i in 0..count {
        let base = 5 + 3 * i;
        colors.push([frame[base], frame[base + 1], frame[base + 2]]);
    }
    let brightness = if select_only {
        if raw_brightness == 0 {
            0
        } else {
            raw_brightness.min(LED_BRIGHTNESS_MAX)
        }
    } else {
        raw_brightness.clamp(LED_BRIGHTNESS_MIN, LED_BRIGHTNESS_MAX)
    };
    Ok(LedResponseFrame {
        effect,
        speed,
        ncolors,
        pkt,
        colors,
        brightness,
        color_mode,
    })
}

/// Reassemble a complete list of `0x51` frames (1 or 2) into a [`LedConfig`].
pub fn parse_led_response(frames: &[&[u8]]) -> Result<LedConfig, CodecError> {
    if frames.is_empty() {
        return Err(CodecError::truncated(1, 0));
    }
    let mut reassembler = LedReassembler::new();
    let mut result = None;
    for frame in frames {
        if let Some(cfg) = reassembler.push(frame)? {
            if result.is_some() {
                return Err(CodecError::invalid(
                    "more 0x51 frames supplied than form one LED configuration",
                ));
            }
            result = Some(cfg);
        }
    }
    result.ok_or_else(|| {
        CodecError::invalid("0x51 reply is incomplete (first frame without second frame)")
    })
}

/// Handshake reply `A5 A0 <10-byte id> <6-byte reversed MAC> ...`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Handshake {
    /// First seven bytes after `A5 A0` (`19 30 F0 F1 F2 F3 F4` on B9X).
    pub product_id: [u8; 7],
    /// The raw 10 identifier bytes `[2..12]`.
    pub uuid_bytes: [u8; 10],
    /// The 10 identifier bytes `[2..12]` concatenated as unsigned decimal strings.
    pub uuid: String,
    /// Normalised MAC address (bytes `[9..15]` reversed, upper-case colon-separated).
    pub mac: String,
}

/// Experimental / expert mode `0x52` reply status.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ExperimentalState {
    /// `frame[2]`: mode value (230 = 0xE6 when on).
    pub value: u8,
    /// `frame[3]`: fan value in hundreds (57 = 5700 RPM when on).
    pub wind_hundreds: u8,
    /// `value == 230 && wind_hundreds == 57` (APK's definition of "on").
    pub enabled: bool,
}

/// One `0x40` temperature-history page.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TempPage {
    pub page: u8,
    pub samples: [i8; TempHistory::SAMPLES_PER_PAGE],
}

/// Every notification the B9X can send, decoded by offset without trusting the
/// 20-byte tail residue.
#[derive(Debug, Clone, PartialEq)]
pub enum Notification {
    /// `0x13` status frame.
    Status(Status),
    /// `0x22 04 <L1..L9>` custom curve reply.
    Curve(CustomCurve),
    /// `0x24` MAC reply (normalised string).
    Mac(String),
    /// `0x51` LED reply frame (feed into [`LedReassembler`] or use the session).
    LedFrame(LedResponseFrame),
    /// Reassembled LED configuration (produced by the session, not by parser).
    LedConfig(LedConfig),
    /// `0x61` timed shutdown settings reply.
    TimedShutdown(TimedShutdown),
    /// `0x41` temperature-history sample count.
    TempHistoryLen(u16),
    /// `0x40 <page> <18 samples>` temperature-history page.
    TempHistoryPage(TempPage),
    /// `0x42` temperature-history transfer done.
    TempHistoryDone,
    /// `0xA5 A0` handshake / device identity reply.
    Handshake(Handshake),
    /// `0x52` experimental mode reply.
    Experimental(ExperimentalState),
    /// Unsolicited ASCII firmware version push (`"0.3.0"`).
    Firmware(String),
    /// Recognised or unrecognised notification that carries no protocol data.
    Unknown,
}

/// Decode one 20-byte notification from FFE4.
pub fn parse_notification(frame: &[u8]) -> Result<Notification, CodecError> {
    let Some(&opcode) = frame.first() else {
        return Err(CodecError::truncated(1, 0));
    };
    match opcode {
        0x13 => Ok(Notification::Status(Status::from_frame(frame)?)),
        0x22 => Ok(Notification::Curve(parse_curve_reply(frame)?)),
        0x24 => Ok(Notification::Mac(parse_mac_reply(frame)?)),
        0x40 => Ok(Notification::TempHistoryPage(parse_temp_page(frame)?)),
        0x41 => Ok(Notification::TempHistoryLen(parse_temp_len(frame)?)),
        0x42 => {
            parse_temp_done(frame)?;
            Ok(Notification::TempHistoryDone)
        }
        0x51 => Ok(Notification::LedFrame(parse_led_frame(frame)?)),
        0x52 => Ok(Notification::Experimental(parse_experimental_reply(frame)?)),
        0x61 => Ok(Notification::TimedShutdown(parse_timed_shutdown_reply(frame)?)),
        0xA5 => Ok(Notification::Handshake(parse_handshake_reply(frame)?)),
        _ => {
            if let Some(version) = parse_firmware_push(frame) {
                Ok(Notification::Firmware(version))
            } else {
                Ok(Notification::Unknown)
            }
        }
    }
}

/// Decode a `0x13` status frame.
pub fn parse_status(frame: &[u8]) -> Result<Status, CodecError> {
    Status::from_frame(frame)
}

/// Decode a `0x22 04` custom curve reply (at least 11 bytes, tail ignored).
pub fn parse_curve_reply(frame: &[u8]) -> Result<CustomCurve, CodecError> {
    if frame.len() < 11 {
        return Err(CodecError::truncated(11, frame.len()));
    }
    if frame[0] != 0x22 {
        return Err(CodecError::unexpected(frame[0], "0x22 curve reply"));
    }
    if frame[1] != 0x04 {
        return Err(CodecError::invalid(format!(
            "0x22 reply parameter must be 0x04, got 0x{:02X}",
            frame[1]
        )));
    }
    CustomCurve::from_slice(&frame[2..11])
}

/// Format a MAC address from its normal-order six bytes.
pub fn format_mac(bytes: &[u8]) -> String {
    bytes
        .iter()
        .map(|b| format!("{b:02X}"))
        .collect::<Vec<_>>()
        .join(":")
}

/// Format a MAC address stored in wire order (reverse of the display order).
pub fn format_mac_reversed(bytes: &[u8]) -> String {
    let mut normal: Vec<u8> = bytes.to_vec();
    normal.reverse();
    format_mac(&normal)
}

/// Decode a `0x24` MAC reply: `24 <mac5> <mac4> ... <mac0>` (reverse order).
pub fn parse_mac_reply(frame: &[u8]) -> Result<String, CodecError> {
    if frame.len() < 7 {
        return Err(CodecError::truncated(7, frame.len()));
    }
    if frame[0] != 0x24 {
        return Err(CodecError::unexpected(frame[0], "0x24 MAC reply"));
    }
    Ok(format_mac_reversed(&frame[1..7]))
}

/// Decode a `0x41` temperature-history length frame: total = `[1] * 100 + [2]`
/// (per the APK). For 180 samples the bytes are therefore `41 01 50` (1*100 + 80).
pub fn parse_temp_len(frame: &[u8]) -> Result<u16, CodecError> {
    if frame.len() < 3 {
        return Err(CodecError::truncated(3, frame.len()));
    }
    if frame[0] != 0x41 {
        return Err(CodecError::unexpected(frame[0], "0x41 history length"));
    }
    Ok((frame[1] as u16) * 100 + frame[2] as u16)
}

/// Decode a `0x40` temperature-history page: `40 <page> <18 signed samples>`.
pub fn parse_temp_page(frame: &[u8]) -> Result<TempPage, CodecError> {
    const NEEDED: usize = 2 + TempHistory::SAMPLES_PER_PAGE;
    if frame.len() < NEEDED {
        return Err(CodecError::truncated(NEEDED, frame.len()));
    }
    if frame[0] != 0x40 {
        return Err(CodecError::unexpected(frame[0], "0x40 history page"));
    }
    let mut samples = [0i8; TempHistory::SAMPLES_PER_PAGE];
    for (i, sample) in samples.iter_mut().enumerate() {
        *sample = frame[2 + i] as i8;
    }
    Ok(TempPage {
        page: frame[1],
        samples,
    })
}

/// Validate the `0x42` temperature-history completion frame.
pub fn parse_temp_done(frame: &[u8]) -> Result<(), CodecError> {
    let Some(&opcode) = frame.first() else {
        return Err(CodecError::truncated(1, 0));
    };
    if opcode != 0x42 {
        return Err(CodecError::unexpected(opcode, "0x42 history done"));
    }
    Ok(())
}

/// Decode a `0x61` timed shutdown reply: `61 <repeat> <enable> <min_hi> <min_lo>`.
pub fn parse_timed_shutdown_reply(frame: &[u8]) -> Result<TimedShutdown, CodecError> {
    if frame.len() < 5 {
        return Err(CodecError::truncated(5, frame.len()));
    }
    if frame[0] != 0x61 {
        return Err(CodecError::unexpected(frame[0], "0x61 timed shutdown reply"));
    }
    let minutes = ((frame[3] as u16) << 8) | frame[4] as u16;
    if minutes > TIMED_SHUTDOWN_MAX_MINUTES {
        return Err(CodecError::invalid(format!(
            "0x61 minutes {minutes} exceeds {TIMED_SHUTDOWN_MAX_MINUTES}"
        )));
    }
    Ok(TimedShutdown {
        repeat: frame[1] != 0,
        enabled: frame[2] != 0,
        minutes,
    })
}

/// Decode a `0x52` experimental mode reply.
pub fn parse_experimental_reply(frame: &[u8]) -> Result<ExperimentalState, CodecError> {
    if frame.len() < 4 {
        return Err(CodecError::truncated(4, frame.len()));
    }
    if frame[0] != 0x52 {
        return Err(CodecError::unexpected(frame[0], "0x52 experimental reply"));
    }
    let value = frame[2];
    let wind_hundreds = frame[3];
    Ok(ExperimentalState {
        value,
        wind_hundreds,
        enabled: value == 230 && wind_hundreds == 57,
    })
}

/// Decode the `A5 A0` handshake reply (device identity + MAC).
pub fn parse_handshake_reply(frame: &[u8]) -> Result<Handshake, CodecError> {
    if frame.len() < 15 {
        return Err(CodecError::truncated(15, frame.len()));
    }
    if frame[0] != 0xA5 || frame[1] != 0xA0 {
        return Err(CodecError::unexpected(
            frame[0],
            "A5 A0 handshake reply",
        ));
    }
    let mut product_id = [0u8; 7];
    product_id.copy_from_slice(&frame[2..9]);
    let mut uuid_bytes = [0u8; 10];
    uuid_bytes.copy_from_slice(&frame[2..12]);
    let mut uuid = String::with_capacity(32);
    for &b in &frame[2..12] {
        uuid.push_str(&b.to_string());
    }
    let mac = format_mac_reversed(&frame[9..15]);
    Ok(Handshake {
        product_id,
        uuid_bytes,
        uuid,
        mac,
    })
}

/// Decode the unsolicited ASCII firmware version push (`"0.3.0"` + NUL + residue).
///
/// Follows the APK rule: the notification starts with an unknown opcode and is
/// longer than 5 bytes; the first five characters are the firmware version.
pub fn parse_firmware_push(frame: &[u8]) -> Option<String> {
    if frame.len() <= 5 {
        return None;
    }
    let mut version = String::new();
    for &b in frame.iter().take(5) {
        if b == 0 {
            break;
        }
        if !(0x20..=0x7E).contains(&b) {
            return None;
        }
        version.push(b as char);
    }
    if version.is_empty() {
        None
    } else {
        Some(version)
    }
}
