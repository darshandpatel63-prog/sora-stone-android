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

// Carrom screen. Physics and rules live in Rust (core/src/games/table/carrom.rs); this file aims,
// sends one flick and replays the positions the engine sends back.

private const val C_SIZE = 1000f
private const val C_BASE = 855f
private const val S_LO = 220f
private const val S_HI = 780f
private const val FRAME_MS = 33L
private const val C_COIN = 25f
private const val C_STRIKER = 33f
private const val C_POCKET = 46f
private const val C_CORNER = 44f
private const val DROP_MS = 450L

/** A piece on its way down a pocket (looks only). */
internal class Drop(val x: Float, val y: Float, val piece: Int, val at: Long)

private fun cJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

/** Aim and replay state of the carrom screen. */
class CarromUi {
    var s = 500f
    var angle = -1.5708f
    var power = 0f
    var drag = 0 // 0 none, 1 sliding the striker, 2 aiming
    var startX = 0f
    var startY = 0f
    var frames: List<IntArray> = emptyList()
    var at = 0L
    /** quarter turns the board is drawn with; kept while a shot replays */
    var viewQ = 0
    var seenTurn = -2
    /** last replay frame whose sounds were played */
    var heard = 0
    var clackAt = 0L
    internal val drops = ArrayList<Drop>()
    // set every frame for the touch handlers
    var live = false
    val board = RectF()
    val slider = RectF()

    fun replaying(now: Long) = frames.isNotEmpty() && now < at + (frames.size - 1) * FRAME_MS

    fun reset() {
        s = 500f
        power = 0f
        drag = 0
        frames = emptyList()
        seenTurn = -2
        heard = 0
        drops.clear()
        live = false
    }
}

/** Called for the "shot" event; returns how long the replay lasts. */
fun GameView.carromShot(frames: JSONArray): Long {
    val ca = tbl.carrom
    ca.frames = (0 until frames.length()).mapNotNull { k -> frames.optJSONArray(k)?.let { a -> IntArray(a.length()) { a.optInt(it) } } }
    ca.at = t
    ca.drag = 0
    ca.power = 0f
    ca.heard = 0
    ca.drops.clear()
    sfx.play("cm_flick", 0, 0)
    return max(0, ca.frames.size - 1) * FRAME_MS
}

/** Plays the hits and pocket drops of the replay frames that have passed. */
private fun GameView.carromListen(upTo: Int) {
    val ca = tbl.carrom
    while (ca.heard < upTo) {
        val i = ++ca.heard
        val a = ca.frames.getOrNull(i - 1) ?: return
        val b = ca.frames.getOrNull(i) ?: return
        val z = ca.frames.getOrNull(i - 2)
        var hit = false
        for (p in 0 until min(a.size, b.size) / 2) {
            val x = 2 * p
            if (a[x] >= 0 && b[x] < 0) {
                val nx = if (a[x] < 500) C_CORNER else C_SIZE - C_CORNER
                val ny = if (a[x + 1] < 500) C_CORNER else C_SIZE - C_CORNER
                ca.drops.add(Drop(nx, ny, p, t))
                sfx.play("cm_pocket", 0, 0)
            } else if (z != null && a[x] >= 0 && z[x] == a[x] && z[x + 1] == a[x + 1] && (abs(b[x] - a[x]) + abs(b[x + 1] - a[x + 1])) > 3) hit = true
        }
        if (hit && t - ca.clackAt > 60L) {
            ca.clackAt = t
            sfx.play("cm_clack", 0, 0)
        }
    }
}

private fun GameView.carromX(local: Float) = tbl.carrom.board.left + local / C_SIZE * tbl.carrom.board.width()
private fun GameView.carromY(local: Float) = tbl.carrom.board.top + local / C_SIZE * tbl.carrom.board.width()

/** May the striker rest at s (according to the engine's list of free spots)? */
private fun GameView.carromFree(s: Float): Boolean {
    val spots = tbl.view?.optJSONArray("spots") ?: return false
    val k = ((s - S_LO) / 10f).toInt()
    return spots.optBoolean(k.coerceIn(0, 56)) && spots.optBoolean(min(56, k + 1))
}

fun GameView.carromDown(x: Float, y: Float): Boolean {
    val tb = tbl
    val ca = tb.carrom
    if (tb.game != "carrom" || tb.screen != "play" || !ca.live) return false
    // anything drawn on top (buttons, dialogs) keeps the touch
    if (hits.any { it.r.contains(x, y) }) return false
    val k = ca.board.width() / C_SIZE
    val dx = x - carromX(ca.s)
    val dy = y - carromY(C_BASE)
    ca.drag = when {
        ca.slider.contains(x, y) -> 1
        dx * dx + dy * dy < (75f * k) * (75f * k) -> 1
        ca.board.contains(x, y) -> 2
        else -> return false
    }
    ca.startX = x
    ca.startY = y
    ca.power = 0f
    carromMove(x, y)
    return true
}

fun GameView.carromMove(x: Float, y: Float) {
    val ca = tbl.carrom
    if (ca.drag == 1) {
        ca.s = ((x - ca.board.left) / ca.board.width() * C_SIZE).coerceIn(S_LO, S_HI)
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

fun GameView.carromUp(x: Float, y: Float) {
    val ca = tbl.carrom
    carromMove(x, y)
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
        !carromFree(ca.s) -> tbToast("Move the striker off the coin")
        else -> tbAct(cJo("t" to "shoot", "s" to ca.s.toDouble(), "a" to ca.angle.toDouble(), "p" to power.toDouble()))
    }
}

fun GameView.carromCancel() {
    tbl.carrom.drag = 0
    tbl.carrom.power = 0f
}

/** Board position to the viewer's frame (own baseline at the bottom). */
private fun toView(x: Float, y: Float, q: Int): Pair<Float, Float> {
    var a = x
    var b = y
    for (i in 0 until (4 - q) % 4) {
        val n = b
        b = C_SIZE - a
        a = n
    }
    return a to b
}

fun GameView.tbDrawCarrom(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val ca = tb.carrom
    val pieces = tbInts(v.optJSONArray("pieces"))
    if (pieces.size != 40) return
    val bottomH = 160f * u
    val side = max(200f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    ca.board.set((w - side) / 2f, top, (w + side) / 2f, top + side)
    val br = ca.board
    val k = side / C_SIZE
    val replay = ca.replaying(t)
    if (!replay && ca.frames.size > 1) carromListen(ca.frames.size - 1)
    val seats = v.optInt("seats", 2)
    val seat = tbViewSeat()
    if (!replay) ca.viewQ = if (seat < 0) 0 else if (seats == 2) seat * 2 else seat
    ca.live = tbMyTurn() && !replay && t >= tb.lastEnd && !tb.confirm && !room.dash
    // a new turn: start with the striker on a free spot
    if (ca.live && ca.seenTurn != v.optInt("shots")) {
        ca.seenTurn = v.optInt("shots")
        ca.s = (0..56).map { S_LO + it * 10f }.filter { carromFree(it) }.minByOrNull { abs(it - 500f) } ?: 500f
    }

    // board: wooden frame, playing surface, pockets and lines
    val boardCos = tbCos(1)
    val wood = tbEquipped("carrom", 1) != 0
    val surface = if (wood) boardCos[0] else 0xFFE9C893.toInt()
    val frame = if (wood) boardCos[1] else 0xFF5B3418.toInt()
    fillRR(c, RectF(br.left - 5f * u, br.top - 5f * u, br.right + 5f * u, br.bottom + 5f * u), 14f * u, frame)
    fillRR(c, br, 8f * u, surface)
    for (px in floatArrayOf(C_CORNER, C_SIZE - C_CORNER)) for (py in floatArrayOf(C_CORNER, C_SIZE - C_CORNER)) {
        circle(c, carromX(px), carromY(py), (C_POCKET + 6f) * k, frame)
        circle(c, carromX(px), carromY(py), C_POCKET * k, 0xFF120A05.toInt())
    }
    val line = al(0xFF3A1F0C.toInt(), 0.65f)
    for (q in 0 until 4) {
        c.save()
        c.rotate(90f * q, br.centerX(), br.centerY())
        tbLine(c, carromX(S_LO), carromY(C_BASE - C_STRIKER), carromX(S_HI), carromY(C_BASE - C_STRIKER), 2f * k + 1f, line)
        tbLine(c, carromX(S_LO), carromY(C_BASE + C_STRIKER), carromX(S_HI), carromY(C_BASE + C_STRIKER), 4f * k + 1f, line)
        circle(c, carromX(S_LO), carromY(C_BASE), C_STRIKER * k, al(0xFFB3261E.toInt(), 0.85f))
        circle(c, carromX(S_HI), carromY(C_BASE), C_STRIKER * k, al(0xFFB3261E.toInt(), 0.85f))
        c.restore()
    }
    strokeP.color = line
    strokeP.strokeWidth = 2.5f * k + 1f
    c.drawCircle(br.centerX(), br.centerY(), 130f * k, strokeP)
    c.drawCircle(br.centerX(), br.centerY(), 26f * k, strokeP)

    // positions: the running replay, else the current view
    var now = pieces.toIntArray()
    if (replay) {
        val f = (t - ca.at).toFloat() / FRAME_MS
        val i = f.toInt().coerceIn(0, ca.frames.size - 2)
        val a = ca.frames[i]
        val b = ca.frames[i + 1]
        val part = (f - i).coerceIn(0f, 1f)
        carromListen(i + 1)
        now = IntArray(a.size) { if (a[it] < 0 || b[it] < 0) b[it] else (a[it] + (b[it] - a[it]) * part).toInt() }
    }
    val coinCos = tbCos(2)
    val coins = tbEquipped("carrom", 2) != 0
    val white = if (coins) coinCos[0] else 0xFFF6EDDC.toInt()
    val black = if (coins) coinCos[1] else 0xFF2D2522.toInt()
    fun coin(x: Float, y: Float, r: Float, color: Int) {
        circle(c, x + 2f * k, y + 3f * k, r, al(Color.BLACK, 0.25f))
        tbStone(c, x, y, r, color)
        strokeP.color = al(if (tbLum(color) > 0.5f) Color.BLACK else Color.WHITE, 0.35f)
        strokeP.strokeWidth = 2f * k + 0.5f
        c.drawCircle(x, y, r * 0.6f, strokeP)
    }
    for (i in 1 until now.size / 2) {
        if (now[2 * i] < 0) continue
        val (x, y) = toView(now[2 * i].toFloat(), now[2 * i + 1].toFloat(), ca.viewQ)
        coin(carromX(x), carromY(y), C_COIN * k, if (i == 1) 0xFFD32F2F.toInt() else if (i < 11) white else black)
    }
    val strikerColor = if (tbEquipped("carrom", 0) != 0) tbCos(0)[0] else 0xFF4FC3F7.toInt()
    if (replay && now[0] >= 0) {
        val (x, y) = toView(now[0].toFloat(), now[1].toFloat(), ca.viewQ)
        coin(carromX(x), carromY(y), C_STRIKER * k, strikerColor)
    }
    // pocketed pieces sink into the hole with a ring of light
    ca.drops.removeAll { t - it.at > DROP_MS }
    for (d in ca.drops) {
        val q = (t - d.at).toFloat() / DROP_MS
        val (x, y) = toView(d.x, d.y, ca.viewQ)
        val color = if (d.piece == 0) strikerColor else if (d.piece == 1) 0xFFD32F2F.toInt() else if (d.piece < 11) white else black
        val r = (if (d.piece == 0) C_STRIKER else C_COIN) * k
        circle(c, carromX(x), carromY(y), r * (1f - q), al(color, 1f - q * 0.6f))
        strokeP.color = al(if (d.piece == 0) 0xFFFF5252.toInt() else 0xFFFFD54F.toInt(), 1f - q)
        strokeP.strokeWidth = 6f * k * (1f - q) + 1f
        c.drawCircle(carromX(x), carromY(y), (C_POCKET + 45f * q) * k, strokeP)
    }

    // striker on the baseline with the aim line
    if (!replay && !tb.over && tb.turn >= 0) {
        val mineNow = ca.live
        val q = if (seats == 2) tb.turn * 2 else tb.turn
        // somebody else's striker waits in the middle of their own line
        val (sx, sy) = if (mineNow) ca.s to C_BASE else {
            var a = 500f
            var b = C_BASE
            for (i in 0 until q) { val n = b; b = C_SIZE - a; a = n }
            toView(a, b, ca.viewQ)
        }
        val free = !mineNow || carromFree(ca.s)
        coin(carromX(sx), carromY(sy), C_STRIKER * k, if (free) strikerColor else 0xFFB3261E.toInt())
        val hint = tb.hint?.takeIf { it.optString("t") == "shoot" }
        if (mineNow && hint != null && ca.drag == 0) {
            ca.s = hint.optDouble("s").toFloat()
            carromGuide(c, now, ca.s, hint.optDouble("a").toFloat(), hint.optDouble("p").toFloat(), 0xFFFFD54F.toInt(), true)
        }
        if (mineNow && ca.drag == 2 && ca.power > 0.02f) {
            val ok = sin(ca.angle) < -0.08f && free
            carromGuide(c, now, ca.s, ca.angle, ca.power, if (ok) Color.WHITE else 0xFFFF5252.toInt(), v.optBoolean("guide"))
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
    ca.slider.set(br.left, y, br.right, y + 34f * u)
    if (ca.live) {
        val track = RectF(br.left, y + 11f * u, br.right, y + 23f * u)
        fillRR(c, track, 6f * u, al(th.text, 0.18f))
        strokeRR(c, track, 6f * u, al(th.text, 0.45f), 1.2f * u)
        circle(c, carromX(ca.s), y + 17f * u, 15f * u, strikerColor)
        textC(c, "⇔", carromX(ca.s), y + 17f * u, 14f * u, Color.BLACK, true)
    }
    y += 40f * u
    if (!tb.room && ca.live) {
        val label = tbHintLabel(!tb.pass && !tb.hinted && seats > 1)
        val r = RectF(w / 2f - 90f * u, y, w / 2f + 90f * u, y + 38f * u)
        button(c, r, label, th.surfaceBg, th.text, true, 13f * u) { tbHint() }
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
    }
    y += 46f * u
    val mode = v.optString("mode")
    val points = tbInts(v.optJSONArray("points"))
    val left = tbInts(v.optJSONArray("left"))
    val score = when (mode) {
        "classic" -> "⚪ ${left.getOrElse(0) { 0 }}  ⚫ ${left.getOrElse(1) { 0 }} left" +
            if (v.optInt("target") > 0 || v.optInt("need") > 1) "  ·  pts ${points.getOrElse(0) { 0 }}–${points.getOrElse(1) { 0 }}" else ""
        "freestyle" -> "pts " + points.joinToString("–")
        else -> "${left.getOrElse(0) { 0 } + left.getOrElse(1) { 0 }} coins left"
    }
    val note = v.optString("note")
    val info = when {
        replay -> "Rolling…"
        note.isNotEmpty() -> note
        ca.live && ca.drag == 2 -> "Power ${(ca.power * 100).toInt()}% — let go to flick"
        ca.live -> "Slide the striker, then pull back on the board"
        tb.over -> ""
        else -> "Opponent is aiming…"
    }
    textC(c, score, w / 2f, y + 6f * u, fit(score, 14f * u, w - 16f * u, true), th.text, true)
    textC(c, info, w / 2f, y + 26f * u, fit(info, 12.5f * u, w - 16f * u), th.muted)
}

/** Dotted line from the striker to the first coin or wall it would reach. */
private fun GameView.carromGuide(c: Canvas, now: IntArray, s: Float, angle: Float, power: Float, color: Int, long: Boolean) {
    val ca = tbl.carrom
    val dx = cos(angle)
    val dy = sin(angle)
    var reach = 2000f
    // walls
    if (dx > 0.001f) reach = min(reach, (C_SIZE - C_STRIKER - s) / dx) else if (dx < -0.001f) reach = min(reach, (C_STRIKER - s) / dx)
    if (dy > 0.001f) reach = min(reach, (C_SIZE - C_STRIKER - C_BASE) / dy) else if (dy < -0.001f) reach = min(reach, (C_STRIKER - C_BASE) / dy)
    val touch = C_STRIKER + C_COIN
    var hitX = -1f
    var hitY = -1f
    for (i in 1 until now.size / 2) {
        if (now[2 * i] < 0) continue
        val (px, py) = toView(now[2 * i].toFloat(), now[2 * i + 1].toFloat(), ca.viewQ)
        val rx = px - s
        val ry = py - C_BASE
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
        circle(c, carromX(s + dx * d), carromY(C_BASE + dy * d), 2.2f * u, al(color, 0.85f))
        d += 28f
    }
    if (long && reach < 1900f) {
        val gx = s + dx * reach
        val gy = C_BASE + dy * reach
        strokeP.color = al(color, 0.8f)
        strokeP.strokeWidth = 1.5f * u
        c.drawCircle(carromX(gx), carromY(gy), C_STRIKER * ca.board.width() / C_SIZE, strokeP)
        if (hitX >= 0f) {
            val nx = (hitX - gx) / touch
            val ny = (hitY - gy) / touch
            val cut = (dx * nx + dy * ny).coerceIn(0f, 1f)
            // the coin leaves along the line between the centres
            val len = 70f + 190f * cut * power
            tbLine(c, carromX(hitX), carromY(hitY), carromX(hitX + nx * len), carromY(hitY + ny * len), 3f * u, al(0xFFFFD54F.toInt(), 0.95f))
            circle(c, carromX(hitX + nx * len), carromY(hitY + ny * len), 3.5f * u, 0xFFFFD54F.toInt())
            // and the striker glances off at a right angle to it
            tbLine(c, carromX(gx), carromY(gy), carromX(gx + (dx - nx * cut) * 110f), carromY(gy + (dy - ny * cut) * 110f), 2f * u, al(color, 0.6f))
        }
    }
    // power arrow behind the striker
    tbLine(c, carromX(s), carromY(C_BASE), carromX(s - dx * power * 150f), carromY(C_BASE - dy * power * 150f), 5f * u, al(color, 0.55f))
}
