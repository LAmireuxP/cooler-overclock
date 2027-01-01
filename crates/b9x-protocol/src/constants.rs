//! Protocol constants for the Flydigi B9X (飞智 B9X) cooler.
//!
//! Every value here is taken verbatim from `docs/protocol.md` and
//! `docs/capabilities.md`.

/// Complete advertised name of the B9X (found in the scan response).
pub const DEVICE_NAME_B9X: &str = "Flydigi B9X";

/// App device code for the B9X.
pub const DEVICE_CODE_B9X: &str = "b9x";

/// Names accepted by the official scanner (`BluetoothName.java`).
pub const SUPPORTED_DEVICE_NAMES: [&str; 10] = [
    "Flydigi B9X",
    "Flydigi B8X",
    "Flydigi B7X",
    "Flydigi B7",
    "Flydigi B6X",
    "Flydigi B6",
    "Flydigi B5X",
    "Flydigi B5Pro",
    "Flydigi B5",
    "Flydigi Waspwing2 Pro",
];

/// Minimum RSSI (dBm) accepted by the official scanner.
pub const MIN_RSSI_DBM: i8 = -90;

/// Primary GATT service UUID (16-bit short form `0xFFE0`).
pub const SERVICE_UUID: &str = "0000ffe0-0000-1000-8000-00805f9b34fb";
/// Write characteristic UUID (16-bit short form `0xFFE1`).
pub const WRITE_CHAR_UUID: &str = "0000ffe1-0000-1000-8000-00805f9b34fb";
/// Read / Notify characteristic UUID (16-bit short form `0xFFE4`).
pub const NOTIFY_CHAR_UUID: &str = "0000ffe4-0000-1000-8000-00805f9b34fb";
/// Client Characteristic Configuration Descriptor UUID (`0x2902`).
pub const CCCD_UUID: &str = "00002902-0000-1000-8000-00805f9b34fb";

/// 16-bit form of [`SERVICE_UUID`].
pub const SERVICE_UUID_16: u16 = 0xFFE0;
/// 16-bit form of [`WRITE_CHAR_UUID`].
pub const WRITE_CHAR_UUID_16: u16 = 0xFFE1;
/// 16-bit form of [`NOTIFY_CHAR_UUID`].
pub const NOTIFY_CHAR_UUID_16: u16 = 0xFFE4;
/// 16-bit form of [`CCCD_UUID`].
pub const CCCD_UUID_16: u16 = 0x2902;

/// Written to the CCCD to enable notifications.
pub const CCCD_NOTIFY_ENABLE: [u8; 2] = [0x01, 0x00];

/// Every notification from the device is exactly 20 bytes long; bytes after the
/// valid payload are residue from the previous notification buffer.
pub const NOTIFICATION_LEN: usize = 20;

/// Minimum spacing between two writes on FFE1 (the APK pads 30 ms to 35 ms).
pub const MIN_WRITE_INTERVAL_MS: u64 = 35;

/// Time after which a command without a write callback is considered done and
/// the queue advances to the next frame.
pub const COMMAND_TIMEOUT_MS: u64 = 100;

/// Length of a `0x50` / `0x51` LED configuration frame.
pub const LED_FRAME_LEN: usize = 20;

/// Maximum number of RGB colours carried by one `0x50` / `0x51` frame.
pub const LED_COLORS_PER_FRAME: usize = 4;

/// Minimum brightness accepted by the LED API (0x14).
pub const LED_BRIGHTNESS_MIN: u8 = 20;
/// Maximum brightness accepted by the LED API (0x64 = 100 %).
pub const LED_BRIGHTNESS_MAX: u8 = 100;

/// Number of temperature points in a custom cooling curve.
pub const CUSTOM_CURVE_POINTS: usize = 9;
/// Temperature points of the custom curve (-12, -9, ..., +12 °C).
pub const CUSTOM_CURVE_TEMPS_C: [i8; CUSTOM_CURVE_POINTS] = [-12, -9, -6, -3, 0, 3, 6, 9, 12];
/// Lowest cooling level accepted in a curve frame.
pub const CUSTOM_CURVE_MIN_LEVEL: u8 = 1;
/// Highest cooling level accepted in a curve frame (captured app range is 1-8).
pub const CUSTOM_CURVE_MAX_LEVEL: u8 = 8;

/// Highest timed-shutdown duration the APK supports (23:59).
pub const TIMED_SHUTDOWN_MAX_MINUTES: u16 = 1439;

/// Cold output values used by the official presets.
pub const COLD_LEVEL_SAVING: u8 = 145;
pub const COLD_LEVEL_STRONG: u8 = 155;
pub const COLD_LEVEL_MAX: u8 = 175;
/// Cold output used by the legacy Expert mode and by Anti-freeze ("OC Experience").
pub const COLD_LEVEL_FULL: u8 = 184;
/// Status frame cold setpoint reported in Custom mode.
pub const COLD_LEVEL_CUSTOM: u8 = 160;

/// Fan setpoints used by the official presets.
pub const WIND_LEVEL_MIN_B9X: u16 = 4000;
pub const WIND_LEVEL_MAX_B9X: u16 = 4500;
pub const WIND_LEVEL_MAX_SMART: u16 = 5500;
pub const WIND_LEVEL_MAX_OVERCLOCK_B9X: u16 = 5700;
/// Status frame wind setpoint reported in Custom mode.
pub const WIND_LEVEL_CUSTOM: u16 = 4500;

/// Cold output thresholds for the app's "cooling intensity" buckets:
/// `<145` weak, `<155` medium, `<175` strong, `>=175` extreme.
pub const COLD_INTENSITY_WEAK_MAX: u8 = 145;
pub const COLD_INTENSITY_MEDIUM_MAX: u8 = 155;
pub const COLD_INTENSITY_STRONG_MAX: u8 = 175;

/// Smart sub-preset byte written in `0x20`[5] and reported in status `[6]`.
pub const SMART_TARGET_MAX: u8 = 0x00;
pub const SMART_TARGET_SILENT: u8 = 0x06;

/// Expert mode temperature target range.
pub const EXPERT_TARGET_MIN: u8 = 0;
pub const EXPERT_TARGET_MAX: u8 = 20;
/// Expert mode fan limit range (old UI slider).
pub const EXPERT_WIND_MIN: u16 = 4000;
pub const EXPERT_WIND_MAX: u16 = 5500;

/// `0x26` must always be written as four bytes.
pub const OVERCLOCK_FRAME_LEN: usize = 4;

/// `IpVariant`: product / colour-variant number reported in status frame `[1]`.
///
/// The variant only affects the display name and artwork; the protocol is
/// identical for all variants.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum IpVariant {
    /// Standard B9X.
    Standard = 0,
    /// B9X Xilian (昔涟) collaboration edition.
    Xilian = 10,
    /// B9X EVA collaboration edition.
    Eva = 11,
}

impl IpVariant {
    /// All known variants.
    pub const ALL: [IpVariant; 3] = [IpVariant::Standard, IpVariant::Xilian, IpVariant::Eva];

    /// Numeric variant code stored in status `[1]`.
    pub const fn code(self) -> u8 {
        self as u8
    }

    /// Decode a raw `ipType` byte. Unknown values return `None`.
    pub const fn from_code(code: u8) -> Option<IpVariant> {
        match code {
            0 => Some(IpVariant::Standard),
            10 => Some(IpVariant::Xilian),
            11 => Some(IpVariant::Eva),
            _ => None,
        }
    }

    /// Display name for the variant (`device_name_b9x_10/11` in the APK).
    pub const fn display_name(self) -> &'static str {
        match self {
            IpVariant::Standard => "飞智 B9X 吸风散热器",
            IpVariant::Xilian => "B9X 昔涟定制款 吸风散热器",
            IpVariant::Eva => "B9X EVA 联名款",
        }
    }

    /// Short English label.
    pub const fn name_en(self) -> &'static str {
        match self {
            IpVariant::Standard => "Flydigi B9X",
            IpVariant::Xilian => "B9X Xilian Edition",
            IpVariant::Eva => "B9X EVA Edition",
        }
    }
}

/// Default RGB palette used by the old UI "Reset" button (8 colours).
pub const DEFAULT_PALETTE_8: [[u8; 3]; 8] = [
    [0xFF, 0x00, 0x00], // red
    [0xFF, 0x6A, 0x00], // orange
    [0xFF, 0xFF, 0x00], // yellow
    [0x00, 0xFF, 0x00], // green
    [0x00, 0xFF, 0xFF], // cyan
    [0x00, 0x00, 0xFF], // blue
    [0x9A, 0x00, 0xFF], // purple
    [0xFF, 0x00, 0x80], // pink
];

/// Default 3-colour palette used by Multi-color Rotation.
pub const DEFAULT_PALETTE_3: [[u8; 3]; 3] = [
    [0xFF, 0x00, 0x00],
    [0xFF, 0x6A, 0x00],
    [0xFF, 0xFF, 0x00],
];

/// Default Always-on colour.
pub const DEFAULT_ALWAYS_ON_RGB: [u8; 3] = [0xFF, 0xFF, 0xFF];

/// Firmware version string pushed by the device after notifications are enabled.
pub const EXPECTED_FIRMWARE: &str = "0.3.0";

/// Handshake reply for a B9X running firmware 0.3.0 (sample identity).
///
/// `A5 A0` + 7-byte product id (`19 30 F0 F1 F2 F3 F4`) + reversed locally
/// administered MAC (`55 44 33 22 11 02` → `02:11:22:33:44:55`) + padding.
pub const SAMPLE_HANDSHAKE_REPLY: [u8; 20] = [
    0xA5, 0xA0, 0x19, 0x30, 0xF0, 0xF1, 0xF2, 0xF3, 0xF4, 0x55, 0x44, 0x33, 0x22, 0x11, 0x02, 0x00,
    0x00, 0x00, 0x00, 0x03,
];

/// Device identifier derived from [`SAMPLE_HANDSHAKE_REPLY`] (decimal concatenation).
pub const SAMPLE_UUID: &str = "2548240241242243244856851";
/// Locally administered sample MAC address (not a real device).
pub const SAMPLE_MAC: &str = "02:11:22:33:44:55";
