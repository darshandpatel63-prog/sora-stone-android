package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Sumo Carrom screen. Rules and physics live in Rust (core/src/games/table/sumocarrom.rs); this file
// aims, sends one flick and replays the positions the engine sends back.

private const val S_SIZE = 1000f
private const val S_MID = 500f
private const val S_COIN = 25f
private const val S_STRIKER = 33f
private const val S_FRAME = 33L
private const val S_FALL = 600L

/** Seat colours of the coins; the equipped "Coins" cosmetic replaces the first two. */
private val SC_COLORS = intArrayOf(0xFFF6EDDC.toInt(), 0xFF2D2522.toInt(), 0xFFD32F2F.toInt(), 0xFF1E88E5.toInt())

private fun scJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

/** Called for the "shot" event; returns how long the replay lasts. */
fun GameView.sumoCShot(frames: JSONArray, half: Float): Long {
    val ca = tbl.sumoC
    ca.frames = (0 until frames.length()).mapNotNull { k -> frames.optJSONArray(k)?.let { a -> IntArray(a.length()) { a.optInt(it) } } }
    ca.at = t
    ca.drag = 0
    ca.power = 0f
    ca.heard = 0
    ca.drops.clear()
    // the shot ran on the board as it was, even if it shrinks right after
    tbl.scHalf = half
    sfx.play("cm_flick", 0, 0)
    return max(0, ca.frames.size - 1) * S_FRAME
}

/** Sounds and falling pieces of the replay frames that have passed. */
private fun GameView.sumoCListen(upTo: Int) {
    val ca = tbl.sumoC
    while (ca.heard < upTo) {
        val i = ++ca.heard
        val a = ca.frames.getOrNull(i - 1) ?: return
        val b = ca.frames.getOrNull(i) ?: return
        val z = ca.frames.getOrNull(i - 2)
        var hit = false
        for (p in 0 until min(a.size, b.size) / 2) {
            val x = 2 * p
            if (a[x] >= 0 && b[x] < 0) {
                ca.drops.add(Drop(a[x].toFloat(), a[x + 1].toFloat(), p, t))
                sfx.play("cm_pocket", 0, 0)
            } else if (z != null && a[x] >= 0 && z[x] == a[x] && z[x + 1] == a[x + 1] && (abs(b[x] - a[x]) + abs(b[x + 1] - a[x + 1])) > 3) hit = true
        }
        if (hit && t - ca.clackAt > 60L) {
            ca.clackAt = t
            sfx.play("cm_clack", 0, 0)
        }
    }
}

private fun GameView.scX(local: Float) = tbl.sumoC.board.left + local / S_SIZE * tbl.sumoC.board.width()
private fun GameView.scY(local: Float) = tbl.sumoC.board.top + local / S_SIZE * tbl.sumoC.board.width()
private fun GameView.scBase() = tbl.view?.optDouble("base", 892.0)?.toFloat() ?: 892f
private fun GameView.scLo() = tbl.view?.optDouble("lo", 150.0)?.toFloat() ?: 150f
private fun GameView.scHi() = tbl.view?.optDouble("hi", 850.0)?.toFloat() ?: 850f

/** May the striker rest at s (according to the engine's list of free spots)? */
private fun GameView.scFree(s: Float): Boolean {
    val spots = tbl.view?.optJSONArray("spots") ?: return false
    val k = ((s - scLo()) / (scHi() - scLo()) * 56f).toInt().coerceIn(0, 56)
    return spots.optBoolean(k) && spots.optBoolean(min(56, k + 1))
}

fun GameView.sumoCDown(x: Float, y: Float): Boolean {
    val tb = tbl
    val ca = tb.sumoC
    if (tb.game != "sumocarrom" || tb.screen != "play" || !ca.live) return false
    // anything drawn on top (buttons, dialogs) keeps the touch
    if (hits.any { it.r.contains(x, y) }) return false
    val k = ca.board.width() / S_SIZE
    val dx = x - scX(ca.s)
    val dy = y - scY(scBase())
    ca.drag = when {
        ca.slider.contains(x, y) -> 1
        dx * dx + dy * dy < (75f * k) * (75f * k) -> 1
        ca.board.contains(x, y) -> 2
        else -> return false
    }
    ca.startX = x
    ca.startY = y
    ca.power = 0f
    sumoCMove(x, y)
    return true
}

fun GameView.sumoCMove(x: Float, y: Float) {
    val ca = tbl.sumoC
    if (ca.drag == 1) {
        // the slider spans exactly the striker's line
        ca.s = (scLo() + (x - ca.slider.left) / max(1f, ca.slider.width()) * (scHi() - scLo())).coerceIn(scLo(), scHi())
        tbl.hint = null
    } else if (ca.drag == 2) {
        // pull back: the shot goes the opposite way of the finger
        val dx = ca.startX - x
        val dy = ca.startY - y
        val len = sqrt(dx * dx + dy * dy)
        ca.power = min(1f, len / (ca.board.width() * 0.4f))
        if (len > 4f) ca.angle = atan2(dy, dx)
    }
    invalidate()
}

fun GameView.sumoCUp(x: Float, y: Float) {
    val ca = tbl.sumoC
    sumoCMove(x, y)
    val aimed = ca.drag == 2
    ca.drag = 0
    if (!aimed || !ca.live || ca.power < 0.06f) {
        ca.power = 0f
        return
    }
    val power = ca.power
    ca.power = 0f
    when {
        sin(ca.angle) >= -0.08f -> tbToast("Aim up the board")
        !scFree(ca.s) -> tbToast("Move the striker off the coin")
        else -> tbAct(scJo("t" to "shoot", "s" to ca.s.toDouble(), "a" to ca.angle.toDouble(), "p" to power.toDouble()))
    }
}

fun GameView.sumoCCancel() {
    tbl.sumoC.drag = 0
    tbl.sumoC.power = 0f
}

/** Board position to the viewer's frame (own line at the bottom). */
private fun scView(x: Float, y: Float, q: Int): Pair<Float, Float> {
    var a = x
    var b = y
    for (i in 0 until (4 - q) % 4) {
        val n = b
        b = S_SIZE - a
        a = n
    }
    return a to b
}

fun GameView.tbDrawSumoCarrom(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val ca = tb.sumoC
    val pieces = tbInts(v.optJSONArray("pieces"))
    if (pieces.size < 4) return
    val seats = v.optInt("seats", 2)
    val bottomH = 160f * u
    val side = max(200f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    ca.board.set((w - side) / 2f, top, (w + side) / 2f, top + side)
    val br = ca.board
    val k = side / S_SIZE
    val replay = ca.replaying(t)
    if (!replay && ca.frames.size > 1) {
        sumoCListen(ca.frames.size - 1)
        // coins the shrinking board dropped after the shot
        val last = ca.frames.last()
        for (p in 1 until min(last.size, pieces.size) / 2) {
            if (last[2 * p] >= 0 && pieces[2 * p] < 0) ca.drops.add(Drop(last[2 * p].toFloat(), last[2 * p + 1].toFloat(), p, t))
        }
        ca.frames = emptyList()
    }
    val target = v.optDouble("half", 440.0).toFloat()
    if (tb.scHalf <= 0f) tb.scHalf = target
    if (!replay && tb.scHalf != target) {
        tb.scHalf = if (reduced || abs(tb.scHalf - target) < 1f) target else tb.scHalf + (target - tb.scHalf) * 0.12f
        invalidate()
    }
    val half = tb.scHalf
    val seat = tbViewSeat()
    if (!replay) ca.viewQ = if (seat < 0) 0 else if (seats == 2) seat * 2 else seat
    ca.live = tbMyTurn() && !replay && t >= tb.lastEnd && !tb.confirm && !room.dash && tb.scHalf == target
    // a new turn: start with the striker on a free spot
    if (ca.live && ca.seenTurn != v.optInt("shots")) {
        ca.seenTurn = v.optInt("shots")
        ca.s = (0..56).map { scLo() + (scHi() - scLo()) * it / 56f }.filter { scFree(it) }.minByOrNull { abs(it - S_MID) } ?: S_MID
    }

    // the drop around the board, then the board itself
    val boardCos = tbCos(1)
    val wood = tbEquipped("sumocarrom", 1) != 0
    val surface = if (wood) boardCos[0] else 0xFFE9C893.toInt()
    val edge = if (wood) boardCos[1] else 0xFF8B4A1F.toInt()
    fillRR(c, br, 14f * u, 0xFF0D0716.toInt())
    val plat = RectF(scX(S_MID - half), scY(S_MID - half), scX(S_MID + half), scY(S_MID + half))
    fillRR(c, RectF(plat.left, plat.top + 10f * k, plat.right, plat.bottom + 14f * k), 6f * u, al(edge, 0.55f))
    fillRR(c, plat, 4f * u, surface)
    strokeRR(c, plat, 4f * u, edge, 2.5f * u)
    // what will be gone after the next shrink
    val next = v.optDouble("next", 440.0).toFloat()
    if (next < target && !tb.over) {
        val warn = al(0xFFE53935.toInt(), if (reduced) 0.7f else 0.5f + 0.3f * sin(t / 250.0).toFloat())
        var d = S_MID - next
        while (d < S_MID + next) {
            val e = min(d + 20f, S_MID + next)
            tbLine(c, scX(d), scY(S_MID - next), scX(e), scY(S_MID - next), 1.6f * u, warn)
            tbLine(c, scX(d), scY(S_MID + next), scX(e), scY(S_MID + next), 1.6f * u, warn)
            tbLine(c, scX(S_MID - next), scY(d), scX(S_MID - next), scY(e), 1.6f * u, warn)
            tbLine(c, scX(S_MID + next), scY(d), scX(S_MID + next), scY(e), 1.6f * u, warn)
            d += 36f
        }
    }
    strokeP.color = al(0xFF3A1F0C.toInt(), 0.5f)
    strokeP.strokeWidth = 2f * k + 1f
    c.drawCircle(br.centerX(), br.centerY(), 120f * k, strokeP)
    // my striker line
    if (ca.live) tbLine(c, scX(scLo()), scY(scBase()), scX(scHi()), scY(scBase()), 2f * k + 1f, al(0xFF3A1F0C.toInt(), 0.65f))

    var now = pieces.toIntArray()
    if (replay) {
        val f = (t - ca.at).toFloat() / S_FRAME
        val i = f.toInt().coerceIn(0, ca.frames.size - 2)
        val a = ca.frames[i]
        val b = ca.frames[i + 1]
        val part = (f - i).coerceIn(0f, 1f)
        sumoCListen(i + 1)
        now = IntArray(a.size) { if (a[it] < 0 || b[it] < 0) b[it] else (a[it] + (b[it] - a[it]) * part).toInt() }
    }
    val own = tbEquipped("sumocarrom", 2) != 0
    val coinCos = tbCos(2)
    fun seatColor(s: Int) = if (own && s < 2) coinCos[s] else SC_COLORS[s % 4]
    fun coin(x: Float, y: Float, r: Float, color: Int) {
        circle(c, x + 2f * k, y + 3f * k, r, al(Color.BLACK, 0.25f))
        tbStone(c, x, y, r, color)
        strokeP.color = al(if (tbLum(color) > 0.5f) Color.BLACK else Color.WHITE, 0.35f)
        strokeP.strokeWidth = 2f * k + 0.5f
        c.drawCircle(x, y, r * 0.6f, strokeP)
    }
    for (i in 1 until now.size / 2) {
        if (now[2 * i] < 0) continue
        val (x, y) = scView(now[2 * i].toFloat(), now[2 * i + 1].toFloat(), ca.viewQ)
        coin(scX(x), scY(y), S_COIN * k, seatColor((i - 1) % seats))
    }
    val strikerColor = if (tbEquipped("sumocarrom", 0) != 0) tbCos(0)[0] else 0xFF4FC3F7.toInt()
    if (replay && now[0] >= 0) {
        val (x, y) = scView(now[0].toFloat(), now[1].toFloat(), ca.viewQ)
        coin(scX(x), scY(y), S_STRIKER * k, strikerColor)
    }
    // fallen pieces tumble away into the dark
    ca.drops.removeAll { t - it.at > S_FALL }
    if (ca.drops.isNotEmpty()) invalidate()
    for (d in ca.drops) {
        val q = (t - d.at).toFloat() / S_FALL
        val (x, y) = scView(d.x, d.y, ca.viewQ)
        val color = if (d.piece == 0) strikerColor else seatColor((d.piece - 1) % seats)
        val r = (if (d.piece == 0) S_STRIKER else S_COIN) * k
        circle(c, scX(x), scY(y) + 50f * k * q * q, r * (1f - q), al(color, 1f - q))
        strokeP.color = al(0xFFFF7043.toInt(), 1f - q)
        strokeP.strokeWidth = 5f * k * (1f - q) + 1f
        c.drawCircle(scX(x), scY(y), r + 50f * k * q, strokeP)
    }

    // striker with the aim line
    if (!replay && !tb.over && tb.turn >= 0) {
        val mine = ca.live
        val q = if (seats == 2) tb.turn * 2 else tb.turn
        // somebody else's striker waits in the middle of their own side
        val (sx, sy) = if (mine) ca.s to scBase() else {
            var a = S_MID
            var b = scBase()
            for (i in 0 until q) { val n = b; b = S_SIZE - a; a = n }
            scView(a, b, ca.viewQ)
        }
        val free = !mine || scFree(ca.s)
        coin(scX(sx), scY(sy), S_STRIKER * k, if (free) strikerColor else 0xFFB3261E.toInt())
        val hint = tb.hint?.takeIf { it.optString("t") == "shoot" }
        if (mine && hint != null && ca.drag == 0) {
            ca.s = hint.optDouble("s").toFloat()
            scGuide(c, now, hint.optDouble("a").toFloat(), hint.optDouble("p").toFloat(), 0xFFFFD54F.toInt(), true)
        }
        if (mine && ca.drag == 2 && ca.power > 0.02f) {
            val ok = sin(ca.angle) < -0.08f && free
            scGuide(c, now, ca.angle, ca.power, if (ok) Color.WHITE else 0xFFFF5252.toInt(), v.optBoolean("guide"))
        }
    }

    // timer, slider, hint and score line
    var y = br.bottom + 12f * u
    val limit = tbTimerLimit()
    if (limit > 0 && !tb.over) {
        val left = (1f - (t - tb.turnAt).coerceAtLeast(0L) / (limit * 1000f)).coerceIn(0f, 1f)
        val bar = RectF(12f * u, y, w - 12f * u, y + 6f * u)
        fillRR(c, bar, 3f * u, al(th.surfaceBg, 0.8f))
        fillRR(c, RectF(bar.left, bar.top, bar.left + bar.width() * left, bar.bottom), 3f * u, if (left < 0.25f) 0xFFE53935.toInt() else th.accent)
        y += 14f * u
    }
    ca.slider.set(br.left + 16f * u, y, br.right - 16f * u, y + 34f * u)
    if (ca.live) {
        val track = RectF(ca.slider.left, y + 11f * u, ca.slider.right, y + 23f * u)
        fillRR(c, track, 6f * u, al(th.text, 0.18f))
        strokeRR(c, track, 6f * u, al(th.text, 0.45f), 1.2f * u)
        val knob = ca.slider.left + (ca.s - scLo()) / (scHi() - scLo()) * ca.slider.width()
        circle(c, knob, y + 17f * u, 15f * u, strikerColor)
        textC(c, "⇔", knob, y + 17f * u, 14f * u, Color.BLACK, true)
    }
    y += 40f * u
    if (!tb.room && ca.live) {
        val label = tbHintLabel(!tb.pass && !tb.hinted)
        val r = RectF(w / 2f - 90f * u, y, w / 2f + 90f * u, y + 38f * u)
        button(c, r, label, th.surfaceBg, th.text, true, 13f * u) { tbHint() }
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
    }
    y += 46f * u
    val left = tbInts(v.optJSONArray("left"))
    val cw = w / seats
    for (s in 0 until seats) {
        val cx = cw * s + cw / 2f
        circle(c, cx - 20f * u, y + 6f * u, 8f * u, seatColor(s))
        strokeP.color = al(th.text, 0.5f)
        strokeP.strokeWidth = 1.2f * u
        c.drawCircle(cx - 20f * u, y + 6f * u, 8f * u, strokeP)
        textL(c, "× ${left.getOrElse(s) { 0 }}", cx - 6f * u, y + 6f * u, 14f * u, th.text, true)
    }
    val note = v.optString("note")
    val info = when {
        replay -> "Rolling…"
        tb.over -> note
        ca.live && ca.drag == 2 -> "Power ${(ca.power * 100).toInt()}% — let go to flick"
        note.isNotEmpty() -> note
        ca.live -> "Slide the striker, then pull back on the board"
        else -> "Opponent is aiming…"
    }
    textC(c, info, w / 2f, y + 28f * u, fit(info, 12.5f * u, w - 16f * u), th.muted)
}

/** Dotted line from the striker to the first coin it would reach. */
private fun GameView.scGuide(c: Canvas, now: IntArray, angle: Float, power: Float, color: Int, long: Boolean) {
    val ca = tbl.sumoC
    val s = ca.s
    val base = scBase()
    val dx = cos(angle)
    val dy = sin(angle)
    val half = tbl.scHalf
    // no walls: the line ends at the edge of the board
    var reach = 2000f
    if (dx > 0.001f) reach = min(reach, (S_MID + half - s) / dx) else if (dx < -0.001f) reach = min(reach, (S_MID - half - s) / dx)
    if (dy < -0.001f) reach = min(reach, (S_MID - half - base) / dy)
    val touch = S_STRIKER + S_COIN
    var hitX = -1f
    var hitY = -1f
    for (i in 1 until now.size / 2) {
        if (now[2 * i] < 0) continue
        val (px, py) = scView(now[2 * i].toFloat(), now[2 * i + 1].toFloat(), ca.viewQ)
        val rx = px - s
        val ry = py - base
        val along = rx * dx + ry * dy
        val off = rx * rx + ry * ry - along * along
        if (along > 0f && off < touch * touch) {
            val d = along - sqrt(touch * touch - off)
            if (d < reach) {
                reach = d
                hitX = px
                hitY = py
            }
        }
    }
    val shown = if (long) reach else min(reach, 160f)
    var d = 40f
    while (d < shown) {
        circle(c, scX(s + dx * d), scY(base + dy * d), 2.2f * u, al(color, 0.85f))
        d += 28f
    }
    if (long && hitX >= 0f) {
        val gx = s + dx * reach
        val gy = base + dy * reach
        strokeP.color = al(color, 0.8f)
        strokeP.strokeWidth = 1.5f * u
        c.drawCircle(scX(gx), scY(gy), S_STRIKER * ca.board.width() / S_SIZE, strokeP)
        val nx = (hitX - gx) / touch
        val ny = (hitY - gy) / touch
        val cut = (dx * nx + dy * ny).coerceIn(0f, 1f)
        val len = 70f + 190f * cut * power
        tbLine(c, scX(hitX), scY(hitY), scX(hitX + nx * len), scY(hitY + ny * len), 3f * u, al(0xFFFFD54F.toInt(), 0.95f))
        circle(c, scX(hitX + nx * len), scY(hitY + ny * len), 3.5f * u, 0xFFFFD54F.toInt())
    }
    // power arrow behind the striker
    tbLine(c, scX(s), scY(base), scX(s - dx * power * 150f), scY(base - dy * power * 150f), 5f * u, al(color, 0.55f))
}
