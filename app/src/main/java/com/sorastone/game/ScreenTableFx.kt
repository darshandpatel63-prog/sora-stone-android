package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Looks only: piece drop, capture burst and win celebration. Nothing here touches the rules.
// Every particle is computed from the clock, so no particle state is stored or allocated per frame.

const val FX_BORN = 0
const val FX_GONE = 1
const val FX_SLIDE = 2
const val FX_LINE = 3
const val FX_BOX = 4
const val FX_FLIP = 5
const val FX_MATCH = 6

private const val FX_MAX_MS = 700L

class TFx(val cell: Int, val kind: Int, val at: Long, val from: Int = -1, val piece: Int = 0) {
    val dur: Long = when (kind) { FX_BORN, FX_SLIDE -> 260L; FX_LINE, FX_FLIP -> 220L; else -> 600L }
}

/** Progress 0..1 of the running effect on a cell, or null. */
fun GameView.tbFx(cell: Int, kind: Int): Pair<TFx, Float>? {
    for (f in tbl.fx) if (f.cell == cell && f.kind == kind && t >= f.at && t < f.at + f.dur) return f to (t - f.at).toFloat() / f.dur
    return null
}

private fun GameView.tbFxAdd(f: TFx) {
    if (!reduced && tbl.fx.size < 140) tbl.fx.add(f)
}

private fun GameView.tbFxPrune() {
    tbl.fx.removeAll { t - it.at > FX_MAX_MS }
}

/** Compares the previous and the new view and starts the matching effects. */
fun GameView.tbFxDiff(old: JSONObject?, new: JSONObject) {
    tbFxPrune()
    if (old == null || reduced) return
    fun arr(o: JSONObject, k: String) = tbInts(o.optJSONArray(k))
    fun changed(k: String, f: (Int, Int, Int) -> Unit) {
        val a = arr(old, k)
        val b = arr(new, k)
        if (a.size != b.size) return
        for (i in a.indices) if (a[i] != b[i]) f(i, a[i], b[i])
    }
    when (tbl.game) {
        "gomoku" -> changed("cells") { i, a, b ->
            if (a == 0) tbFxAdd(TFx(i, FX_BORN, t)) else if (b == 0) tbFxAdd(TFx(i, FX_GONE, t, piece = a))
        }
        "sudoku" -> changed("cells") { i, _, b -> if (b != 0) tbFxAdd(TFx(i, FX_BORN, t)) }
        "wordsearch" -> {
            val a = old.optJSONArray("words") ?: return
            val b = new.optJSONArray("words") ?: return
            for (i in 0 until min(a.length(), b.length()))
                if (a.optJSONObject(i)?.optBoolean("found") == false && b.optJSONObject(i)?.optBoolean("found") == true) tbFxAdd(TFx(i, FX_MATCH, t))
        }
        "dots" -> {
            changed("lines") { i, a, _ -> if (a == 0) tbFxAdd(TFx(i, FX_LINE, t)) }
            changed("boxes") { i, a, b -> if (a == 0 && b != 0) tbFxAdd(TFx(i, FX_BOX, t)) }
        }
        "memory" -> {
            changed("cards") { i, a, b -> if ((a < 0) != (b < 0)) tbFxAdd(TFx(i, FX_FLIP, t)) }
            changed("owner") { i, a, b -> if (a == 0 && b != 0) tbFxAdd(TFx(i, FX_MATCH, t)) }
        }
        "checkers" -> {
            val added = ArrayList<Pair<Int, Int>>()
            val gone = ArrayList<Pair<Int, Int>>()
            changed("board") { i, a, b -> if (a == 0) added.add(i to b) else if (b == 0) gone.add(i to a) }
            fun side(p: Int) = if (p <= 2) 0 else 1
            for ((i, p) in added) {
                val src = gone.firstOrNull { side(it.second) == side(p) }
                if (src != null) {
                    gone.remove(src)
                    tbFxAdd(TFx(i, FX_SLIDE, t, from = src.first))
                } else tbFxAdd(TFx(i, FX_BORN, t))
            }
            for ((i, p) in gone) tbFxAdd(TFx(i, FX_GONE, t, piece = p))
        }
    }
}

/** Mancala: a burst on every pit whose seeds are captured, timed with the seed-by-seed replay. */
fun GameView.tbFxSow(ops: JSONArray) {
    tbFxPrune()
    for (k in 1 until ops.length()) {
        val op = ops.optJSONArray(k) ?: continue
        if (op.optInt(1) < 0) tbFxAdd(TFx(op.optInt(0), FX_GONE, t + k * SOW_STEP_MS))
    }
}

/** Ring + sparks flying out of (x, y); p runs 0..1. */
fun GameView.tbBurst(c: Canvas, x: Float, y: Float, size: Float, color: Int, p: Float, seed: Int) {
    val out = 1f - (1f - p) * (1f - p)
    val fade = 1f - p
    strokeP.color = al(color, fade * 0.8f)
    strokeP.strokeWidth = size * 0.1f * fade + 1f
    c.drawCircle(x, y, size * (0.25f + 0.7f * out), strokeP)
    for (i in 0 until 10) {
        val a = i * (2f * PI.toFloat() / 10f) + seed * 0.7f
        val d = size * (0.2f + 0.95f * out) * (0.75f + 0.08f * ((i * 7 + seed) % 5))
        circle(c, x + cos(a) * d, y + sin(a) * d + size * 0.35f * p * p, size * 0.11f * fade + 1f, al(if (i % 2 == 0) color else 0xFFFFD54F.toInt(), fade))
    }
}

/** Size factor of a piece that is just being put down (falls in from larger to 1). */
fun fxDrop(p: Float): Float = 1f + 0.6f * (1f - p) * (1f - p)

/** Pulsing ring that marks the suggested move. */
fun GameView.tbHintRing(c: Canvas, x: Float, y: Float, r: Float) {
    val pulse = 0.5f + 0.5f * sin(t / 140f)
    strokeP.color = al(0xFFFFD54F.toInt(), 0.55f + 0.45f * pulse)
    strokeP.strokeWidth = 3.5f * u
    c.drawCircle(x, y, r * (0.9f + 0.18f * pulse), strokeP)
}

private val PARTY = intArrayOf(0xFFFF5252.toInt(), 0xFFFFD740.toInt(), 0xFF69F0AE.toInt(), 0xFF40C4FF.toInt(), 0xFFE040FB.toInt(), 0xFFFF9100.toInt())

/** Confetti rain and fireworks over the result card of the winner. */
fun GameView.tbCelebrate(c: Canvas, age: Long) {
    if (reduced || age < 0L || age > 6000L) return
    for (k in 0 until 6) {
        val a = age - k * 420L
        if (a < 0L || a > 700L) continue
        val x = w * (0.18f + 0.64f * ((k * 0.618f) % 1f))
        val y = h * (0.12f + 0.22f * ((k * 0.383f) % 1f))
        tbBurst(c, x, y, 62f * u, PARTY[k % PARTY.size], a / 700f, k + 3)
    }
    val bit = RectF()
    for (i in 0 until 90) {
        val a = age - (i % 18) * 110L
        if (a < 0L) continue
        val y = -16f * u + a * u * (0.19f + 0.012f * (i * 7 % 10))
        if (y > h) continue
        val x = w * ((i * 0.618f) % 1f) + sin(a / 190f + i) * 16f * u
        c.save()
        c.rotate((a / 4f + i * 37) % 360f, x, y)
        bit.set(x - 4f * u, y - 2.5f * u, x + 4f * u, y + 2.5f * u)
        fillRR(c, bit, 1.5f * u, PARTY[i % PARTY.size])
        c.restore()
    }
}
