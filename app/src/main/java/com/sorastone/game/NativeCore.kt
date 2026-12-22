package com.sorastone.game

/** JNI bridge to the Rust game core (`core/`, built as libsora_core.so). */
object NativeCore {
    init {
        System.loadLibrary("sora_core")
    }

    @JvmStatic external fun nativeCreate(saved: String, nowMs: Long, dateKey: String): Long
    @JvmStatic external fun nativeCall(handle: Long, cmd: String, args: String, nowMs: Long, dateKey: String): String
    @JvmStatic external fun nativeSave(handle: Long): String
    @JvmStatic external fun nativeLoad2048(handle: Long, saved: String, nowMs: Long)
    @JvmStatic external fun nativeSave2048(handle: Long): String
    @JvmStatic external fun nativeLoadNm(handle: Long, saved: String, nowMs: Long)
    @JvmStatic external fun nativeSaveNm(handle: Long): String
    @JvmStatic external fun nativeLoadChess(handle: Long, saved: String, nowMs: Long)
    @JvmStatic external fun nativeSaveChess(handle: Long): String
    @JvmStatic external fun nativeLoadAero(handle: Long, saved: String)
    @JvmStatic external fun nativeSaveAero(handle: Long): String
    @JvmStatic external fun nativeLoadX(handle: Long, name: String, saved: String)
    @JvmStatic external fun nativeSaveX(handle: Long, name: String): String
    @JvmStatic external fun nativeSim(handle: Long, game: String, dtMs: Int, arg: String): String
    @JvmStatic external fun nativeAeroStep(handle: Long, dtMs: Int, flap: Boolean, active: Boolean, target: Float): String
    @JvmStatic external fun nativeChessBot(fen: String, level: Int, seed: Long): String
    @JvmStatic external fun nativeDestroy(handle: Long)
    @JvmStatic external fun nativeCatalog(): String
}
