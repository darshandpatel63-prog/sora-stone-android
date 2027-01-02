package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Orbit Golf screen. Rules and physics live in Rust (core/src/games/table/golf.rs); this file aims,
// sends one stroke and replays the path the engine sends back. The dotted preview repeats the
// engine's gravity for a short distance only.

private const val G_W = 1000f
private const val G_H = 1400f
private const val G_BALL = 14f
private const val G_CUP = 26f
private const val G_WELL = 2.6f
private const val G_FRICTION = 220f
private const val G_FRAME = 33L

private val GOLF_SEATS = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFD54F.toInt(), 0xFF4FC3F7.toInt(), 0xFFFF7043.toInt(), 0xFF81C784.toInt(), 0xFFBA68C8.toInt(), 0xFFF06292.toInt(), 0xFFA1887F.toInt())
private val GOLF_PLANETS = intArrayOf(0xFF7E57C2.toInt(), 0xFFEF6C4A.toInt(), 0xFF26A69A.toInt(), 0xFFD4A24C.toInt())

private fun gJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

class GolfUi {
    var frames: List<IntArray> = emptyList()
    var at = 0L
    /** the course the replay flies over: the view may already hold the next hole */
    var course: JSONObject? = null
    var seat = 0
    var hole = 0
    var holed = false
    var sunkAt = 0L
    var drag = false
    var startX = 0f
    var startY = 0f
    var angle = -1.5708f
    var power = 0f
    var live = false
    val board = RectF()

    fun replaying(now: Long) = frames.size > 1 && now < at + (frames.size - 1) * G_FRAME

    fun reset() {
        frames = emptyList()
        course = null
        drag = false
        power = 0f
        sunkAt = 0L
        live = false
    }
}

/** Called for the "putt" event; returns how long the flight lasts. */
fun GameView.golfPutt(e: JSONObject): Long {
    val g = tbl.golf
    val a = e.optJSONArray("frames") ?: return 0L
    g.frames = (0 until a.length()).mapNotNull { k -> a.optJSONArray(k)?.let { p -> intArrayOf(p.optInt(0), p.optInt(1)) } }
    g.course = e.optJSONObject("course")
    g.seat = e.optInt("seat")
    g.hole = e.optInt("hole")
    g.holed = e.optBoolean("holed")
    g.at = t
    g.drag = false
    g.power = 0f
    g.sunkAt = 0L
    sfx.play("cm_flick", 0, 0)
    return max(0, g.frames.size - 1) * G_FRAME
}

fun GameView.golfDown(x: Float, y: Float): Boolean {
    val g = tbl.golf
    if (tbl.game != "golf" || tbl.screen != "play" || !g.live) return false
    // anything drawn on top (buttons, dialogs) keeps the touch
    if (hits.any { it.r.contains(x, y) } || !g.board.contains(x, y)) return false
    g.drag = true
    g.startX = x
    g.startY = y
    g.power = 0f
    return true
}

fun GameView.golfMove(x: Float, y: Float) {
    val g = tbl.golf
    if (!g.drag) return
    // pull back: the ball goes the opposite way of the finger
    val dx = g.startX - x
    val dy = g.startY - y
    val len = sqrt(dx * dx + dy * dy)
    g.power = min(1f, len / (g.board.width() * 0.5f))
    if (len > 4f) g.angle = atan2(dy, dx)
    tbl.hint = null
    invalidate()
}

fun GameView.golfUp(x: Float, y: Float) {
    val g = tbl.golf
    golfMove(x, y)
    val power = g.power
    val aimed = g.drag
    g.drag = false
    g.power = 0f
    // a tiny pull means the player changed their mind
    if (aimed && g.live && power >= 0.05f) tbAct(gJo("t" to "shoot", "a" to g.angle.toDouble(), "p" to power.toDouble()))
}

fun GameView.golfCancel() {
    tbl.golf.drag = false
    tbl.golf.power = 0f
}

/** Dotted path of the first moments of a stroke. */
private fun GameView.golfPreview(c: Canvas, course: JSONObject, fromX: Float, fromY: Float, angle: Float, power: Float, pull: Float, long: Boolean, color: Int) {
    val g = tbl.golf
    val k = g.board.width() / G_W
    val planets = course.optJSONArray("planets") ?: return
    val speed = 120f + power * 1100f
    var x = fromX
    var y = fromY
    var vx = cos(angle) * speed
    var vy = sin(angle) * speed
    val dt = 1f / 240f
    val ticks = if (long) 360 else 108
    for (tick in 1..ticks) {
        for (i in 0 until planets.length()) {
            val p = planets.optJSONArray(i) ?: continue
            val px = p.optDouble(0).toFloat()
            val py = p.optDouble(1).toFloat()
            val r = p.optDouble(2).toFloat()
            val d = max(r, sqrt((x - px) * (x - px) + (y - py) * (y - py)))
            if (d < r * G_WELL) {
                val a = pull * (r / d) * (r / d)
                vx += (px - x) / d * a * dt
                vy += (py - y) / d * a * dt
            }
            // stop the dots at a planet
            if ((x - px) * (x - px) + (y - py) * (y - py) < (r + G_BALL - 2f) * (r + G_BALL - 2f) && tick > 12) return
        }
        val v = sqrt(vx * vx + vy * vy)
        if (v > 0f) {
            val f = max(0f, v - G_FRICTION * dt) / v
            vx *= f
            vy *= f
        }
        x += vx * dt
        y += vy * dt
        if (x < G_BALL || x > G_W - G_BALL || y < G_BALL || y > G_H - G_BALL) return
        if (tick % 12 == 0) circle(c, g.board.left + x * k, g.board.top + y * k, 2.4f * u, al(color, 1f - tick.toFloat() / (ticks + 40)))
    }
}

fun GameView.tbDrawGolf(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val g = tb.golf
    val bottomH = 118f * u
    val width = max(160f * u, min(w - 12f * u, (h - top - bottomH - 6f * u) * G_W / G_H))
    val br = g.board
    br.set((w - width) / 2f, top, (w + width) / 2f, top + width * G_H / G_W)
    val k = width / G_W
    val replay = g.replaying(t)
    val course = (if (replay) g.course else null) ?: v.optJSONObject("course") ?: return
    // the last frame of a flight: remember a sunk ball for the burst
    if (!replay && g.frames.isNotEmpty()) {
        if (g.holed) {
            g.sunkAt = t
            sfx.play("cm_pocket", 0, 0)
        }
        g.frames = emptyList()
    }
    val seats = v.optInt("seats", 1)
    val race = v.optBoolean("race")
    val me = if (race) max(0, tbViewSeat()) else max(0, tb.turn)
    g.live = tbMyTurn() && !replay && t >= tb.lastEnd && !tb.confirm && !room.dash
    val cosmeticSky = tbEquipped("golf", 1) != 0
    fillRR(c, br, 16f * u, if (cosmeticSky) mixDark(tbCos(1)[1]) else 0xFF070B1C.toInt())
    strokeRR(c, br, 16f * u, th.surfaceBorder, 1.4f * u)
    // stars that stay put from frame to frame
    for (i in 0 until 70) {
        val sx = br.left + ((i * 137 + 29) % 997) / 997f * br.width()
        val sy = br.top + ((i * 263 + 71) % 991) / 991f * br.height()
        val tw = if (reduced) 0.5f else 0.35f + 0.3f * sin(t / 700.0 + i).toFloat()
        circle(c, sx, sy, (if (i % 9 == 0) 1.8f else 1f) * u, al(Color.WHITE, tw))
    }
    fun bx(x: Float) = br.left + x * k
    fun by(y: Float) = br.top + y * k

    val planets = course.optJSONArray("planets")
    if (planets != null) for (i in 0 until planets.length()) {
        val p = planets.optJSONArray(i) ?: continue
        val x = bx(p.optDouble(0).toFloat())
        val y = by(p.optDouble(1).toFloat())
        val r = p.optDouble(2).toFloat() * k
        val color = GOLF_PLANETS[p.optInt(3).coerceIn(0, 3)]
        // the gravity well
        circle(c, x, y, r * G_WELL, al(color, 0.06f))
        circle(c, x, y, r * 1.8f, al(color, 0.09f))
        strokeP.color = al(color, 0.35f)
        strokeP.strokeWidth = 1f * u
        c.drawCircle(x, y, r * G_WELL, strokeP)
        if (!reduced) {
            // a ring drifting inwards shows the pull
            val q = (t % 2200L) / 2200f
            strokeP.color = al(color, 0.35f * q)
            c.drawCircle(x, y, r * (G_WELL - (G_WELL - 1.1f) * q), strokeP)
        }
        tbStone(c, x, y, r, color)
        circle(c, x + r * 0.25f, y + r * 0.2f, r * 0.18f, al(Color.BLACK, 0.18f))
    }

    // cup and flag
    val cup = course.optJSONArray("cup")
    val cx = bx(cup?.optDouble(0)?.toFloat() ?: 500f)
    val cy = by(cup?.optDouble(1)?.toFloat() ?: 200f)
    circle(c, cx, cy, (G_CUP + 8f) * k, al(0xFF80DEEA.toInt(), 0.35f))
    circle(c, cx, cy, G_CUP * k, 0xFF000000.toInt())
    tbLine(c, cx, cy, cx, cy - 70f * k, 3f * k + 1f, Color.WHITE)
    val wave = if (reduced) 0f else sin(t / 260.0).toFloat() * 4f * k
    tbLine(c, cx, cy - 66f * k, cx + 38f * k, cy - 55f * k + wave, 13f * k + 1f, 0xFFE53935.toInt())
    val since = t - g.sunkAt
    if (g.sunkAt > 0L && since < 900L) {
        val q = since / 900f
        strokeP.color = al(0xFFFFD54F.toInt(), 1f - q)
        strokeP.strokeWidth = 4f * u * (1f - q) + 1f
        c.drawCircle(cx, cy, (G_CUP + 110f * q) * k, strokeP)
        for (i in 0 until 10) circle(c, cx + cos(i * 0.628f) * 100f * q * k, cy + sin(i * 0.628f) * 100f * q * k, 3f * u * (1f - q), 0xFFFFD54F.toInt())
        invalidate()
    }

    fun ball(x: Float, y: Float, seat: Int, faint: Boolean) {
        val own = seat == 0 && tbEquipped("golf", 0) != 0
        val color = if (own) tbCos(0)[0] else GOLF_SEATS[seat % GOLF_SEATS.size]
        if (faint) circle(c, x, y, G_BALL * k, al(color, 0.35f)) else {
            circle(c, x, y, (G_BALL + 7f) * k, al(color, 0.25f))
            tbStone(c, x, y, max(G_BALL * k, 4f * u), color)
        }
    }
    // the others on the same hole
    val balls = v.optJSONArray("balls")
    val hole = v.optInt("hole")
    if (balls != null && seats > 1) for (s in 0 until balls.length()) {
        val b = balls.optJSONArray(s) ?: continue
        if (s != (if (replay) g.seat else me) && b.optInt(2) == hole && b.optInt(3) == 0) ball(bx(b.optInt(0).toFloat()), by(b.optInt(1).toFloat()), s, true)
    }
    if (replay) {
        val f = (t - g.at).toFloat() / G_FRAME
        val i = f.toInt().coerceIn(0, g.frames.size - 2)
        val part = (f - i).coerceIn(0f, 1f)
        val a = g.frames[i]
        val b = g.frames[i + 1]
        // a short comet tail
        val trail = if (tbEquipped("golf", 2) != 0) tbCos(2)[0] else 0xFF80DEEA.toInt()
        for (j in max(0, i - 10) until i) circle(c, bx(g.frames[j][0].toFloat()), by(g.frames[j][1].toFloat()), (G_BALL * k) * (1f - (i - j) / 12f), al(trail, 0.5f * (1f - (i - j) / 11f)))
        ball(bx(a[0] + (b[0] - a[0]) * part), by(a[1] + (b[1] - a[1]) * part), g.seat, false)
    } else if (!tb.over && !tbAb(v.optJSONArray("out"), me)) {
        val at = v.optJSONArray("ball")
        val x = at?.optDouble(0)?.toFloat() ?: 500f
        val y = at?.optDouble(1)?.toFloat() ?: 1250f
        val pull = v.optDouble("pull", 520.0).toFloat()
        val hint = tb.hint?.takeIf { it.optString("t") == "shoot" }
        if (g.live && hint != null && !g.drag) golfPreview(c, course, x, y, hint.optDouble("a").toFloat(), hint.optDouble("p").toFloat(), pull, true, 0xFFFFD54F.toInt())
        if (g.live && g.drag && g.power >= 0.05f) {
            golfPreview(c, course, x, y, g.angle, g.power, pull, v.optBoolean("guide"), Color.WHITE)
            tbLine(c, bx(x), by(y), bx(x - cos(g.angle) * g.power * 150f), by(y - sin(g.angle) * g.power * 150f), 5f * u, al(0xFFFF7043.toInt(), 0.8f))
        }
        ball(bx(x), by(y), me, false)
    }

    // hole and strokes
    val holes = v.optInt("holes")
    val head = "Hole ${(if (replay) g.hole else hole) + 1}" + (if (holes > 0) "/$holes" else "") + (if (v.optBoolean("daily")) " · Daily" else "")
    textL(c, head, br.left + 10f * u, br.top + 16f * u, 12.5f * u, Color.WHITE, true)
    val strokes = "Stroke ${tbAi(v.optJSONArray("strokes"), me, 0)}/${v.optInt("limit", 8)}"
    textR(c, strokes, br.right - 10f * u, br.top + 16f * u, 12.5f * u, Color.WHITE, true)

    var y = br.bottom + 10f * u
    val limit = tbTimerLimit()
    if (limit > 0 && !tb.over) {
        val left = (1f - (t - tb.turnAt).coerceAtLeast(0L) / (limit * 1000f)).coerceIn(0f, 1f)
        val bar = RectF(12f * u, y, w - 12f * u, y + 6f * u)
        fillRR(c, bar, 3f * u, al(th.surfaceBg, 0.8f))
        fillRR(c, RectF(bar.left, bar.top, bar.left + bar.width() * left, bar.bottom), 3f * u, if (left < 0.25f) 0xFFE53935.toInt() else th.accent)
        y += 12f * u
    }
    if (!tb.room && g.live) {
        val label = tbHintLabel(!tb.pass && !tb.hinted && seats > 1)
        val r = RectF(w / 2f - 90f * u, y, w / 2f + 90f * u, y + 38f * u)
        button(c, r, label, th.surfaceBg, th.text, true, 13f * u) { tbHint() }
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
    }
    y += 52f * u
    val note = v.optString("note")
    val info = when {
        replay -> "Flying…"
        g.live && g.drag -> "Power ${(g.power * 100).toInt()}% — let go to hit"
        race && tbAb(v.optJSONArray("out"), me) && !tb.over -> "Finished! Waiting for the others…"
        note.isNotEmpty() -> note
        g.live -> "Pull back anywhere to aim"
        tb.over -> ""
        else -> "Opponent is aiming…"
    }
    textC(c, info, w / 2f, y + 8f * u, fit(info, 13f * u, w - 16f * u), th.muted)
    // the flag waves and the wells breathe while it is my stroke
    if (!reduced) invalidate()
}

private fun mixDark(c: Int): Int = Color.rgb(Color.red(c) / 5, Color.green(c) / 5, Color.blue(c) / 5)
