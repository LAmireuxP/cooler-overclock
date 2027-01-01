//! Build script for the Android `libb9x_core.so`.
//!
//! Keeps the eleven `Java_com_cooler_overclock_core_B9xNativeCore_*` JNI entry points
//! alive through release LTO / section GC (by passing `-Wl,--undefined=<sym>`
//! for every one of them) and enforces 16 KiB page alignment on Android so the
//! library loads on Android 15+ devices with 16 KiB pages.

const JNI_SYMBOLS: [&str; 11] = [
    "Java_com_cooler_overclock_core_B9xNativeCore_listAllModelsJson",
    "Java_com_cooler_overclock_core_B9xNativeCore_matchDeviceJson",
    "Java_com_cooler_overclock_core_B9xNativeCore_createSession",
    "Java_com_cooler_overclock_core_B9xNativeCore_destroySession",
    "Java_com_cooler_overclock_core_B9xNativeCore_setDemoModel",
    "Java_com_cooler_overclock_core_B9xNativeCore_onConnected",
    "Java_com_cooler_overclock_core_B9xNativeCore_onDisconnected",
    "Java_com_cooler_overclock_core_B9xNativeCore_onNotify",
    "Java_com_cooler_overclock_core_B9xNativeCore_onWriteDone",
    "Java_com_cooler_overclock_core_B9xNativeCore_sendActionJson",
    "Java_com_cooler_overclock_core_B9xNativeCore_tickJson",
];

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=src/jni_android.rs");

    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "android" {
        // 16 KiB page-size compatible ELF (Android 15+ / targetSdk 35+).
        println!("cargo:rustc-link-arg=-Wl,-z,max-page-size=16384");
        // Force every JNI entry point to be retained by LTO / --gc-sections.
        for symbol in JNI_SYMBOLS {
            println!("cargo:rustc-link-arg=-Wl,--undefined={symbol}");
        }
    }
}
