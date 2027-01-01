//! Pure-Rust, zero-dependency core implementation of the Flydigi B9X BLE
//! protocol (飞智 B9X 吸风散热器).
//!
//! Modules:
//! * [`constants`] — GATT UUIDs, device name, preset constants, sample identity.
//! * [`types`] — decoded protocol types (`Status`, `LedEffect`, `LedConfig`,
//!   `CustomCurve`, `TimedShutdown`, `DeviceIdentity`, `TempHistory`, …).
//! * [`codec`] — strict safe-command whitelist (`Frame`), encoders for every
//!   safe command, and offset-strict parsers for every notification.
//! * [`session`] — single-writer serial command queue (35 ms spacing, 100 ms
//!   timeout, atomic multi-frame groups) and aggregated [`session::B9xState`].
//! * [`simulator`] — toggleable offline B9X simulator for UI demos and tests.
//!
//! All byte offsets, checksums, enums and constants follow `docs/protocol.md`
//! and `docs/capabilities.md`.

#![forbid(unsafe_code)]
#![deny(missing_debug_implementations)]

pub mod codec;
pub mod constants;
pub mod models;
pub mod session;
pub mod simulator;
pub mod types;

pub use codec::*;
pub use constants::*;
pub use models::*;
pub use session::*;
pub use simulator::*;
pub use types::*;
