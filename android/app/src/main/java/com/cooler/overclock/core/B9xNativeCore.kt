package com.cooler.overclock.core

/**
 * JNI bridge to the pure-Rust core (`libb9x_core.so`, crate `b9x-jni`).
 *
 * The 11 native entry points and their exact signatures are defined by
 * `crates/b9x-jni/JNI_CONTRACT.md`. All protocol framing, safety whitelists,
 * capability gating and the demo closed-loop simulator live in Rust — Kotlin
 * never builds or mutates protocol frames.
 *
 * Loading is guarded: in a debug environment where the `.so` has not been
 * dropped into `jniLibs` yet, the class still loads and [loadError] explains
 * why; callers go through [safe] wrappers and degrade gracefully.
 */
object B9xNativeCore {

    @Volatile
    var loadError: String? = null
        private set

    val isAvailable: Boolean
        get() = loadError == null

    init {
        try {
            System.loadLibrary("b9x_core")
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    @JvmStatic
    external fun listAllModelsJson(): String

    @JvmStatic
    external fun matchDeviceJson(btName: String, rssi: Int): String

    @JvmStatic
    external fun createSession(modelCode: String, demoMode: Boolean): Long

    @JvmStatic
    external fun destroySession(handle: Long)

    @JvmStatic
    external fun setDemoModel(handle: Long, modelCode: String, powerTier: Int)

    @JvmStatic
    external fun onConnected(handle: Long)

    @JvmStatic
    external fun onDisconnected(handle: Long)

    @JvmStatic
    external fun onNotify(handle: Long, bytes: ByteArray)

    @JvmStatic
    external fun onWriteDone(handle: Long, status: Int)

    @JvmStatic
    external fun sendActionJson(handle: Long, actionJson: String): String

    @JvmStatic
    external fun tickJson(handle: Long, nowMs: Long): String

    /** Safe wrappers: never throw (including [UnsatisfiedLinkError]). */
    object Safe {
        fun listAllModelsJson(): String =
            if (!isAvailable) "" else runCatching { B9xNativeCore.listAllModelsJson() }.getOrElse { "" }

        fun matchDeviceJson(btName: String, rssi: Int): String =
            if (!isAvailable) "" else runCatching { B9xNativeCore.matchDeviceJson(btName, rssi) }.getOrElse { "" }

        fun createSession(modelCode: String, demoMode: Boolean): Long =
            if (!isAvailable) 0L else runCatching { B9xNativeCore.createSession(modelCode, demoMode) }.getOrElse { 0L }

        fun destroySession(handle: Long) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.destroySession(handle)
            } catch (_: Throwable) {
            }
        }

        fun setDemoModel(handle: Long, modelCode: String, powerTier: Int) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.setDemoModel(handle, modelCode, powerTier)
            } catch (_: Throwable) {
            }
        }

        fun onConnected(handle: Long) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.onConnected(handle)
            } catch (_: Throwable) {
            }
        }

        fun onDisconnected(handle: Long) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.onDisconnected(handle)
            } catch (_: Throwable) {
            }
        }

        fun onNotify(handle: Long, bytes: ByteArray) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.onNotify(handle, bytes)
            } catch (_: Throwable) {
            }
        }

        fun onWriteDone(handle: Long, status: Int) {
            if (isAvailable && handle > 0L) try {
                B9xNativeCore.onWriteDone(handle, status)
            } catch (_: Throwable) {
            }
        }

        fun sendActionJson(handle: Long, actionJson: String): String =
            if (!isAvailable) "原生核心未加载" else runCatching { B9xNativeCore.sendActionJson(handle, actionJson) }
                .getOrElse { "原生核心调用失败：${it.message ?: it.javaClass.simpleName}" }

        fun tickJson(handle: Long, nowMs: Long): String =
            if (!isAvailable || handle <= 0L) """{"outboundHex":[],"snapshot":null}"""
            else runCatching { B9xNativeCore.tickJson(handle, nowMs) }
                .getOrElse { """{"outboundHex":[],"snapshot":null}""" }
    }
}
