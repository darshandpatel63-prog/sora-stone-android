package com.sorastone.game

import android.content.Context
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Thin Kotlin wrapper around the Rust session. All rules live in Rust; this class only
 * adds persistence (SharedPreferences) and the wall clock.
 */
class Game(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("sora_stone", Context.MODE_PRIVATE)
    /** 2048 has its own versioned save namespace so it can never corrupt the block-puzzle profile. */
    /** Number Merge: its own versioned save namespace as well. */
    private val prefsNm = ctx.getSharedPreferences("sora_stone_numbermerge_v1", Context.MODE_PRIVATE)
    private val prefsChess = ctx.getSharedPreferences("sora_stone_chess_v1", Context.MODE_PRIVATE)
    private val prefs2048 = ctx.getSharedPreferences("sora_stone_2048_v1", Context.MODE_PRIVATE)
    private val prefsAero = ctx.getSharedPreferences("sora_stone_aeroflock_v1", Context.MODE_PRIVATE)
    private var handle: Long
    val catalog: Catalog
    var state: JSONObject

    init {
        handle = NativeCore.nativeCreate(prefs.getString(KEY, "") ?: "", now(), dateKey())
        NativeCore.nativeLoad2048(handle, prefs2048.getString(KEY_2048, "") ?: "", now())
        NativeCore.nativeLoadNm(handle, prefsNm.getString(KEY_2048, "") ?: "", now())
        NativeCore.nativeLoadChess(handle, prefsChess.getString(KEY_2048, "") ?: "", now())
        NativeCore.nativeLoadAero(handle, prefsAero.getString(KEY_2048, "") ?: "")
        catalog = Catalog(JSONObject(NativeCore.nativeCatalog()))
        state = JSONObject(NativeCore.nativeCall(handle, "state", "{}", now(), dateKey()))
    }

    fun now(): Long = System.currentTimeMillis()

    fun dateKey(): String {
        val c = Calendar.getInstance()
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /** Runs a command, stores + returns the new view model. */
    fun call(cmd: String, args: JSONObject = JSONObject()): JSONObject {
        val out = JSONObject(NativeCore.nativeCall(handle, cmd, args.toString(), now(), dateKey()))
        if (out.has("screen")) {
            state = out
            save()
        }
        return state
    }

    /** Per-frame AeroFlock flight step (light JNI path: small JSON, no profile). */
    fun aeroStep(dtMs: Int, flap: Boolean, active: Boolean, target: Float): JSONObject =
        try { JSONObject(NativeCore.nativeAeroStep(handle, dtMs, flap, active, target)) } catch (e: Exception) { JSONObject() }

    /** Side-effect free query (drag preview). */
    fun preview(args: JSONObject): JSONObject =
        JSONObject(NativeCore.nativeCall(handle, "preview", args.toString(), now(), dateKey()))

    fun save() {
        prefs.edit().putString(KEY, NativeCore.nativeSave(handle)).apply()
        prefsNm.edit().putString(KEY_2048, NativeCore.nativeSaveNm(handle)).apply()
        prefs2048.edit().putString(KEY_2048, NativeCore.nativeSave2048(handle)).apply()
        prefsChess.edit().putString(KEY_2048, NativeCore.nativeSaveChess(handle)).apply()
        prefsAero.edit().putString(KEY_2048, NativeCore.nativeSaveAero(handle)).apply()
    }

    fun destroy() {
        save()
        NativeCore.nativeDestroy(handle)
        handle = 0
    }

    val profile: JSONObject get() = state.getJSONObject("profile")
    val derived: JSONObject get() = state.getJSONObject("derived")
    val run: JSONObject? get() = state.optJSONObject("run")
    val snapshot: JSONObject? get() = state.optJSONObject("snapshot")

    companion object {
        private const val KEY = "profile_v4"
        private const val KEY_2048 = "game"
    }
}

fun args(vararg pairs: Pair<String, Any>): JSONObject {
    val o = JSONObject()
    for ((k, v) in pairs) o.put(k, v)
    return o
}
