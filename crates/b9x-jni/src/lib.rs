//! Pure-Rust native core library (`libb9x_core.so`) for the Android app.
//!
//! * [`core`] contains the complete business logic (session manager, demo
//!   closed loop, JSON contract). It is pure Rust, has no Android dependency,
//!   and is covered by the host test-suite.
//! * `jni_android` (only compiled for `target_os = "android"`) exports the
//!   eleven `Java_com_cooler_overclock_core_B9xNativeCore_*` JNI functions.

pub mod core;

#[cfg(target_os = "android")]
pub mod jni_android;
