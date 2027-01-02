package com.sorastone.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Tiny procedural sound engine (no audio assets needed). Every effect is synthesized once
 * into PCM and played through a one-shot static AudioTrack.
 */
class Sfx {
    var enabled = true
    var volume = 0.8f
    private val rate = 22050
    private val cache = HashMap<String, ShortArray>()
    private var seed = 12345

    private fun noise(): Float {
        seed = seed * 1103515245 + 12345
        return ((seed shr 16) and 0x7fff) / 16384f - 1f
    }

    /** Per-theme sound pack: pitch offset (semitones) and waveform for the 2048 game. */
    private val packSemi = intArrayOf(0, -2, 3, 5, -4, 7)
    private fun semi(theme: Int): Float = 2f.pow(packSemi[theme.coerceIn(0, 5)] / 12f)
    private fun wv(theme: Int): Int = if (theme == 2 || theme == 3 || theme == 5) 2 else 0

    private fun add(buf: FloatArray, freq: Float, startMs: Int, durMs: Int, amp: Float, wave: Int = 0, decay: Float = 6f) {
        val start = startMs * rate / 1000
        val n = durMs * rate / 1000
        for (i in 0 until n) {
            val idx = start + i
            if (idx >= buf.size) break
            val t = i.toFloat() / rate
            val env = exp(-decay * t / (durMs / 1000f)) * (if (i < 80) i / 80f else 1f)
            val s = when (wave) {
                1 -> noise()
                2 -> (2f / PI.toFloat()) * kotlin.math.asin(sin(2f * PI.toFloat() * freq * t))
                else -> sin(2f * PI.toFloat() * freq * t)
            }
            buf[idx] += s * env * amp
        }
    }

    private fun build(name: String, a: Int, b: Int): ShortArray {
        val total = when (name) {
            "clear" -> 900
            "celebrate", "g_win" -> 1300
            "nm_merge", "nm_target" -> 800
            "nm_sel" -> 150
            "ch_end" -> 900
            "g_over" -> 900
            "diamonds", "coins" -> 700
            "bomb", "lightning", "prism", "af_rush", "af_world" -> 800
            else -> 400
        }
        val buf = FloatArray(total * rate / 1000)
        when (name) {
            "place" -> { add(buf, 160f - a * 6f, 0, 110, 0.5f, 0, 9f); add(buf, 0f, 0, 25, 0.12f, 1, 12f) }
            "soft" -> add(buf, 110f, 0, 160, 0.4f, 0, 8f)
            "tap" -> add(buf, 720f, 0, 60, 0.3f, 0, 10f)
            "start" -> { add(buf, 392f, 0, 150, 0.3f); add(buf, 523f, 90, 160, 0.3f); add(buf, 659f, 180, 220, 0.3f) }
            "undo" -> { add(buf, 520f, 0, 100, 0.3f); add(buf, 390f, 80, 140, 0.3f) }
            "hint" -> { add(buf, 880f, 0, 120, 0.25f, 2); add(buf, 1175f, 110, 180, 0.25f, 2) }
            "refresh" -> { add(buf, 330f, 0, 90, 0.3f); add(buf, 440f, 70, 90, 0.3f); add(buf, 587f, 140, 140, 0.3f) }
            "clear" -> {
                val notes = 3 + a.coerceIn(1, 4) + (b.coerceIn(0, 4))
                val pent = floatArrayOf(0f, 2f, 4f, 7f, 9f, 12f, 14f, 16f, 19f, 21f)
                for (i in 0 until notes.coerceAtMost(10)) {
                    val f = 440f * 2f.pow((pent[i] + b.coerceIn(0, 6)) / 12f)
                    add(buf, f, i * 70, 260, 0.28f, 0, 5f)
                }
            }
            "bomb" -> { add(buf, 70f, 0, 520, 0.7f, 0, 5f); add(buf, 0f, 0, 380, 0.5f, 1, 6f) }
            "lightning" -> { add(buf, 0f, 0, 300, 0.45f, 1, 7f); add(buf, 1500f, 0, 200, 0.25f, 2, 6f); add(buf, 220f, 60, 400, 0.4f, 0, 5f) }
            "prism" -> { for (i in 0 until 6) add(buf, 520f * 2f.pow(i * 2f / 12f), i * 70, 340, 0.2f, 2, 4f) }
            "af_flap" -> { add(buf, 0f, 0, 55, 0.09f, 1, 14f); add(buf, 240f, 0, 70, 0.08f, 0, 12f) }
            "af_call" -> { val base = 900f + a * 110f; val dir = if (a % 2 == 0) 1f else -1f; for (i in 0 until 2 + a % 3) add(buf, base * (1f + 0.12f * i * dir), i * 70, 110, 0.2f, 2, 7f) }
            "af_rush" -> { for (i in 0 until 7) add(buf, 523f * 2f.pow(i * 2f / 12f), i * 70, 300, 0.22f, 2, 5f) }
            "af_world" -> { add(buf, 0f, 0, 500, 0.18f, 1, 4f); add(buf, 300f, 0, 500, 0.1f, 0, 4f) }
            "hammer" -> { add(buf, 0f, 0, 90, 0.6f, 1, 12f); add(buf, 120f, 0, 220, 0.5f, 0, 8f) }
            "coins" -> { add(buf, 1318f, 0, 120, 0.25f); add(buf, 1760f, 90, 300, 0.25f) }
            "diamonds" -> { add(buf, 1047f, 0, 140, 0.25f, 2); add(buf, 1319f, 90, 140, 0.25f, 2); add(buf, 1568f, 180, 360, 0.25f, 2) }
            "ch_move" -> { add(buf, 220f, 0, 70, 0.4f, 0, 14f); add(buf, 0f, 0, 20, 0.2f, 1, 20f) }
            "ch_capture" -> { add(buf, 180f, 0, 110, 0.5f, 0, 9f); add(buf, 0f, 0, 45, 0.35f, 1, 12f) }
            "ch_check" -> { add(buf, 180f, 0, 90, 0.4f, 0, 10f); add(buf, 880f, 70, 220, 0.25f, 2, 6f) }
            "ch_end" -> { val seq = floatArrayOf(392f, 330f, 262f); for (i in seq.indices) add(buf, seq[i], i * 170, 420, 0.28f, 0, 4f) }
            "nm_sel" -> add(buf, 392f * 2f.pow(a.coerceIn(1, 12) / 12f), 0, 80, 0.2f, 0, 9f)
            "nm_merge" -> { val pent = floatArrayOf(0f, 2f, 4f, 7f, 9f, 12f, 14f, 16f); for (i in 0 until a.coerceIn(2, 8)) add(buf, 330f * 2f.pow(pent[i] / 12f), i * 55, 240, 0.26f, 0, 5f) }
            "nm_target" -> { val seq = floatArrayOf(523f, 659f, 784f, 1047f); for (i in seq.indices) add(buf, seq[i], i * 110, 360, 0.25f, 2, 4f) }
            "g_move" -> add(buf, 300f * semi(a), 0, 70, 0.18f, wv(a), 10f)
            "g_merge" -> { add(buf, 440f * semi(a), 0, 130, 0.3f, wv(a), 7f); add(buf, 660f * semi(a), 60, 160, 0.25f, wv(a), 7f) }
            "g_big" -> { for (i in 0 until 4) add(buf, 440f * semi(a) * 2f.pow(i * 4f / 12f), i * 60, 260, 0.26f, 2, 5f) }
            "g_undo" -> { add(buf, 500f * semi(a), 0, 90, 0.25f, 0, 9f); add(buf, 380f * semi(a), 70, 130, 0.25f, 0, 9f) }
            "g_win" -> { val seq = floatArrayOf(523f, 659f, 784f, 1047f, 1319f, 1568f); for (i in seq.indices) add(buf, seq[i] * semi(a), i * 120, 380, 0.25f, 2, 4f) }
            "g_over" -> { add(buf, 330f * semi(a), 0, 220, 0.3f, 0, 5f); add(buf, 247f * semi(a), 200, 260, 0.3f, 0, 5f); add(buf, 165f * semi(a), 420, 420, 0.3f, 0, 4f) }
            "tb_dice" -> { add(buf, 0f, 0, 60, 0.3f, 1, 12f); add(buf, 0f, 90, 60, 0.3f, 1, 12f); add(buf, 260f, 170, 90, 0.3f, 0, 9f) }
            "tb_move" -> add(buf, 300f + a * 25f, 0, 70, 0.3f, 0, 10f)
            "tb_capture" -> { add(buf, 200f, 0, 110, 0.45f, 0, 9f); add(buf, 0f, 0, 40, 0.3f, 1, 12f) }
            "cm_flick" -> { add(buf, 0f, 0, 45, 0.4f, 1, 14f); add(buf, 210f, 0, 90, 0.35f, 0, 11f) }
            "cm_clack" -> { add(buf, 0f, 0, 18, 0.35f, 1, 18f); add(buf, 1350f, 0, 55, 0.25f, 2, 14f) }
            "cm_pocket" -> { add(buf, 150f, 0, 150, 0.55f, 0, 7f); add(buf, 0f, 0, 60, 0.25f, 1, 12f); add(buf, 620f, 110, 170, 0.2f, 2, 8f) }
            "su_dash" -> { add(buf, 0f, 0, 140, 0.25f, 1, 10f); add(buf, 240f, 0, 110, 0.15f, 0, 9f) }
            "su_bump" -> { add(buf, 110f, 0, 130, 0.55f, 0, 9f); add(buf, 0f, 0, 40, 0.3f, 1, 14f) }
            "su_pow" -> { add(buf, 523f, 0, 80, 0.25f, 2, 7f); add(buf, 784f, 60, 80, 0.25f, 2, 7f); add(buf, 1046f, 120, 140, 0.25f, 2, 7f) }
            "su_out" -> { add(buf, 330f, 0, 160, 0.3f, 2, 6f); add(buf, 220f, 110, 180, 0.3f, 2, 6f); add(buf, 110f, 230, 260, 0.35f, 0, 5f) }
            "hk_hit" -> { add(buf, 0f, 0, 16, 0.4f, 1, 18f); add(buf, 760f, 0, 60, 0.35f, 2, 13f) }
            "hk_wall" -> { add(buf, 0f, 0, 14, 0.2f, 1, 18f); add(buf, 430f, 0, 50, 0.25f, 0, 12f) }
            "hk_goal" -> { add(buf, 392f, 0, 120, 0.3f, 2, 5f); add(buf, 523f, 90, 120, 0.3f, 2, 5f); add(buf, 784f, 180, 220, 0.3f, 2, 5f) }
            "tb_card" -> add(buf, 0f, 0, 70, 0.25f, 1, 14f)
            "bf_flip" -> { add(buf, 400f, 0, 120, 0.2f, 0, 8f); add(buf, 600f, 60, 120, 0.2f, 0, 8f) }
            "bf_land" -> { add(buf, 140f, 0, 120, 0.5f, 0, 8f); add(buf, 0f, 0, 30, 0.2f, 1, 12f) }
            "rn_jump" -> { add(buf, 330f, 0, 90, 0.2f, 0, 9f); add(buf, 495f, 50, 100, 0.2f, 0, 9f) }
            "rn_slide" -> add(buf, 0f, 0, 180, 0.18f, 1, 9f)
            "rn_lane" -> add(buf, 420f, 0, 50, 0.12f, 0, 14f)
            "rn_grab" -> { add(buf, 150f, 0, 90, 0.4f, 0, 10f); add(buf, 0f, 0, 60, 0.2f, 1, 14f) }
            "rn_turn" -> { add(buf, 523f, 0, 110, 0.22f, 2, 7f); add(buf, 784f, 80, 180, 0.22f, 2, 6f) }
            "rn_power" -> { add(buf, 660f, 0, 100, 0.25f, 2, 7f); add(buf, 880f, 70, 100, 0.25f, 2, 7f); add(buf, 1320f, 140, 220, 0.22f, 2, 6f) }
            "gf_flip" -> add(buf, 480f, 0, 70, 0.2f, 2, 9f)
            "gf_hit" -> { add(buf, 0f, 0, 250, 0.5f, 1, 6f); add(buf, 90f, 0, 300, 0.5f, 0, 6f) }
            // Combat Arena: a = weapon index, b = 1 for the player's own shot
            "cb_shot" -> {
                val loud = if (b == 1) 1f else 0.5f
                val base = floatArrayOf(520f, 640f, 300f, 150f, 110f, 230f, 90f)[a.coerceIn(0, 6)]
                val dur = intArrayOf(80, 55, 90, 190, 300, 80, 280)[a.coerceIn(0, 6)]
                add(buf, 0f, 0, dur, 0.34f * loud, 1, 11f); add(buf, base, 0, dur, 0.3f * loud, 0, 10f); add(buf, base * 0.5f, 8, dur, 0.18f * loud, 2, 9f)
            }
            "cb_boom" -> { add(buf, 58f, 0, 390, 0.75f, 0, 4f); add(buf, 0f, 0, 340, 0.55f, 1, 5f); add(buf, 130f, 30, 200, 0.3f, 2, 8f) }
            "cb_thud" -> { add(buf, 130f, 0, 110, 0.55f, 0, 9f); add(buf, 0f, 0, 45, 0.3f, 1, 14f) }
            "cb_swing" -> add(buf, 0f, 0, 90, 0.1f, 1, 8f)
            "cb_block" -> { add(buf, 420f, 0, 90, 0.3f, 2, 12f); add(buf, 0f, 0, 30, 0.25f, 1, 16f) }
            "cb_reload" -> { add(buf, 0f, 0, 35, 0.3f, 1, 14f); add(buf, 320f, 130, 50, 0.3f, 2, 14f) }
            "cb_hit" -> add(buf, 980f, 0, 45, 0.22f, 2, 12f)
            "cb_head" -> { add(buf, 1500f, 0, 90, 0.28f, 2, 8f); add(buf, 2100f, 40, 120, 0.18f, 0, 8f) }
            "cb_kill" -> { add(buf, 523f, 0, 100, 0.28f, 2, 7f); add(buf, 784f, 80, 100, 0.28f, 2, 7f); add(buf, 1047f, 160, 220, 0.26f, 2, 6f) }
            "cb_zone" -> { add(buf, 440f, 0, 160, 0.3f, 2, 4f); add(buf, 330f, 200, 180, 0.3f, 2, 4f) }
            "celebrate" -> {
                val seq = floatArrayOf(523f, 659f, 784f, 1047f, 784f, 1047f, 1319f)
                for (i in seq.indices) add(buf, seq[i], i * 130, 360, 0.25f, 2, 4f)
            }
            else -> add(buf, 600f, 0, 80, 0.2f)
        }
        val out = ShortArray(buf.size)
        for (i in buf.indices) out[i] = (buf[i].coerceIn(-1f, 1f) * 30000f).toInt().toShort()
        return out
    }

    // All synthesis + AudioTrack work runs on this worker thread, so a flap or coin never blocks
    // the UI thread (this was the AeroFlock touch lag). The cache is touched only from here.
    private val worker = HandlerThread("sfx").apply { start() }
    private val bg = Handler(worker.looper)
    private var active = 0

    fun play(name: String, a: Int = 0, b: Int = 0) {
        if (!enabled || volume <= 0.01f) return
        val vol = volume
        bg.post { playNow(name, a, b, vol) }
    }

    private fun playNow(name: String, a: Int, b: Int, vol: Float) {
        if (active >= 6) return
        try {
            val key = "$name:$a:$b"
            val data = cache.getOrPut(key) { build(name, a, b) }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(data.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(data, 0, data.size)
            track.setVolume(vol)
            track.play()
            active++
            bg.postDelayed({
                try { track.release() } catch (e: Exception) { }
                active--
            }, (data.size * 1000L / rate) + 250L)
        } catch (e: Exception) {
            // Audio is optional – never crash the game because of it.
        }
    }
}
