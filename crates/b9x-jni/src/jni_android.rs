//! Android JNI export layer (`#[cfg(target_os = "android")]`).
//!
//! Class: `com.cooler.overclock.core.B9xNativeCore`.
//! All eleven short-name JNI entry points are `#[no_mangle] extern "system"`
//! and are additionally pinned by `build.rs` (`-Wl,--undefined=...`) so that
//! release LTO / section GC never strips them.
//!
//! The functions only marshal JNI values and delegate to [`crate::core`]; no
//! protocol logic lives here. Panics/errors raised inside the JNI crate are
//! converted to Java `RuntimeException` by the `ThrowRuntimeExAndDefault`
//! error policy instead of unwinding across FFI.

use jni::errors::{Result as JniResult, ThrowRuntimeExAndDefault};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jlong};
use jni::EnvUnowned;

use crate::core;

/// `listAllModelsJson(): String`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_listAllModelsJson<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> JniResult<JString<'caller>> {
            JString::from_str(env, core::list_all_models_json())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `matchDeviceJson(btName: String, rssi: Int): String`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_matchDeviceJson<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    bt_name: JString<'caller>,
    rssi: jint,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> JniResult<JString<'caller>> {
            let name = bt_name.try_to_string(env)?;
            let matched = core::match_device_json(&name, rssi);
            JString::from_str(env, matched)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `createSession(modelCode: String, demoMode: Boolean): Long`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_createSession<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    model_code: JString<'caller>,
    demo_mode: jboolean,
) -> jlong {
    unowned_env
        .with_env(|env| -> JniResult<jlong> {
            let code = model_code.try_to_string(env)?;
            Ok(core::create_session(&code, demo_mode))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `destroySession(handle: Long)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_destroySession<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
) {
    unowned_env
        .with_env(|_env| -> JniResult<()> {
            core::destroy_session(handle);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `setDemoModel(handle: Long, modelCode: String, powerTier: Int)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_setDemoModel<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    model_code: JString<'caller>,
    power_tier: jint,
) {
    unowned_env
        .with_env(|env| -> JniResult<()> {
            let code = model_code.try_to_string(env)?;
            core::set_demo_model(handle, &code, power_tier);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `onConnected(handle: Long)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_onConnected<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
) {
    unowned_env
        .with_env(|_env| -> JniResult<()> {
            core::on_connected(handle);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `onDisconnected(handle: Long)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_onDisconnected<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
) {
    unowned_env
        .with_env(|_env| -> JniResult<()> {
            core::on_disconnected(handle);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `onNotify(handle: Long, bytes: ByteArray)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_onNotify<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    bytes: JByteArray<'caller>,
) {
    unowned_env
        .with_env(|env| -> JniResult<()> {
            let data = env.convert_byte_array(&bytes)?;
            core::on_notify(handle, &data);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `onWriteDone(handle: Long, status: Int)`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_onWriteDone<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    status: jint,
) {
    unowned_env
        .with_env(|_env| -> JniResult<()> {
            core::on_write_done(handle, status);
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `sendActionJson(handle: Long, actionJson: String): String`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_sendActionJson<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    action_json: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> JniResult<JString<'caller>> {
            let json = action_json.try_to_string(env)?;
            let result = core::send_action_json(handle, &json);
            JString::from_str(env, result)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `tickJson(handle: Long, nowMs: Long): String`
#[no_mangle]
pub extern "system" fn Java_com_cooler_overclock_core_B9xNativeCore_tickJson<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    now_ms: jlong,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> JniResult<JString<'caller>> {
            let result = core::tick_json(handle, now_ms);
            JString::from_str(env, result)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}
