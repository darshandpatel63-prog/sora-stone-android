package com.sorastone.game

/** JNI bridge to the Rust game core (`core/`, built as libsora_core.so). */
object NativeCore {
    init {
        System.loadLibrary("sora_core")
    }

    @JvmStatic external fun nativeCreate(saved: String, nowMs: Long, dateKey: String): Long
    @JvmStatic external fun nativeCall(handle: Long, cmd: String, args: String, nowMs: Long, dateKey: String): String
    @JvmStatic external fun nativeSave(handle: Long): String
    @JvmStatic external fun nativeDestroy(handle: Long)
    @JvmStatic external fun nativeCatalog(): String
}
