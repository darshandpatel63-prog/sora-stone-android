package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Sumo Arena screen. The ring, the bots and the falls are in Rust (core/src/games/table/sumo.rs).
// Here: a floating stick and a DASH button per player, one engine step per frame, and drawing.

private const val SU_NET_MS = 33L
private const val SU_TRAIL = 6
val SUMO_COLORS = intArrayOf(0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt(), 0xFFFDD835.toInt(), 0xFF8E24AA.toInt(), 0xFFFB8C00.toInt(), 0xFF00ACC1.toInt(), 0xFFEC407A.toInt())

/** Sticks, dash buttons and looks of the Sumo Arena screen. */
class SumoUi {
    val arena = RectF()
    /** where player 1 (bottom) and player 2 (top, same phone) control */
    val pad = arrayOf(RectF(), RectF())
    val dash = arrayOf(RectF(), RectF())
    var live = false
    var gesture = false
    /** stick per seat, -1..1 */
    val stick = FloatArray(16)
    /** how often DASH has been pressed, per seat */
    val dashes = IntArray(8)
    /** pointer id → seat, and where that finger first touched */
    val finger = HashMap<Int, Int>()
    val anchor = FloatArray(4)
    val knob = FloatArray(4)
    var netAt = 0L
    var netEv = JSONArray()
    var outAt = 0L
    var outSeat = 0
    val trail = FloatArray(8 * SU_TRAIL * 2)

    fun reset() {
        stick.fill(0f)
        dashes.fill(0)
        finger.clear()
        gesture = false
        live = false
        netEv = JSONArray()
        netAt = 0L
        outAt = 0L
        trail.fill(0f)
    }
}

/** Which seat the controls of half `side` steer. */
private fun GameView.sumoSeat(side: Int): Int = if (tbl.room) tbl.mySeat else side

/** Handles every finger of a gesture that started on the controls. */
fun GameView.sumoTouch(e: MotionEvent): Boolean {
    val tb = tbl
    if (ui != "table" || tb.game != "sumo" || tb.screen != "play") return false
    val su = tb.sumo
    fun take(i: Int): Boolean {
        val x = e.getX(i)
        val y = e.getY(i)
        for (side in 0..(if (tb.pass) 1 else 0)) {
            val seat = sumoSeat(side)
            if (seat !in 0..7) continue
            if (su.dash[side].contains(x, y)) {
                su.dashes[seat]++
                sfx.play("su_dash", 0, 0)
                return true
            }
            if (su.pad[side].contains(x, y)) {
                su.finger.values.removeAll { it == side }
                su.finger[e.getPointerId(i)] = side
                su.anchor[side * 2] = x
                su.anchor[side * 2 + 1] = y
                su.knob[side * 2] = x
                su.knob[side * 2 + 1] = y
                return true
            }
        }
        return false
    }
    fun move(i: Int) {
        val side = su.finger[e.getPointerId(i)] ?: return
        val seat = sumoSeat(side)
        if (seat !in 0..7) return
        val reach = 46f * u
        var dx = (e.getX(i) - su.anchor[side * 2]) / reach
        var dy = (e.getY(i) - su.anchor[side * 2 + 1]) / reach
        val len = sqrt(dx * dx + dy * dy)
        if (len > 1f) {
            // the base follows a thumb that slides far
            su.anchor[side * 2] += dx / len * (len - 1f) * reach
            su.anchor[side * 2 + 1] += dy / len * (len - 1f) * reach
            dx /= len
            dy /= len
        }
        su.knob[side * 2] = su.anchor[side * 2] + dx * reach
        su.knob[side * 2 + 1] = su.anchor[side * 2 + 1] + dy * reach
        su.stick[seat * 2] = dx
        su.stick[seat * 2 + 1] = dy
    }
    fun lift(id: Int) {
        val side = su.finger.remove(id) ?: return
        val seat = sumoSeat(side)
        if (seat in 0..7) {
            su.stick[seat * 2] = 0f
            su.stick[seat * 2 + 1] = 0f
        }
    }
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            su.finger.clear()
            su.gesture = su.live && !overlayBlocking() && hits.none { it.r.contains(e.x, e.y) } && take(0)
            if (!su.gesture) return false
        }
        MotionEvent.ACTION_POINTER_DOWN -> {
            if (!su.gesture) return false
            take(e.actionIndex)
        }
        MotionEvent.ACTION_MOVE -> {
            if (!su.gesture) return false
            for (i in 0 until e.pointerCount) move(i)
        }
        MotionEvent.ACTION_POINTER_UP -> {
            if (!su.gesture) return false
            lift(e.getPointerId(e.actionIndex))
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (!su.gesture) return false
            for (id in su.finger.keys.toList()) lift(id)
            su.gesture = false
        }
        else -> return su.gesture
    }
    invalidate()
    return true
}

/** One frame: the host (or the only phone) steps the ring; a guest sends its stick. */
private fun GameView.sumoStep() {
    val tb = tbl
    val su = tb.sumo
    if (tb.over) return
    if (tb.room && !tb.host) {
        val s = tb.mySeat
        if (!tb.spectator && s in 0..7 && t - su.netAt >= SU_NET_MS) {
            su.netAt = t
            roomTableSendAct(JSONObject().put("t", "move").put("x", su.stick[s * 2].toDouble()).put("y", su.stick[s * 2 + 1].toDouble()).put("d", su.dashes[s]))
        }
        return
    }
    // alone, the match waits for a dialog or an ad
    if (!tb.room && (tb.confirm || adPurpose != null || interDue > 0L)) return
    val input = JSONArray()
    for (s in 0..7) input.put(JSONArray().put(s).put(su.stick[s * 2].toDouble()).put(su.stick[s * 2 + 1].toDouble()).put(su.dashes[s]))
    val arg = JSONObject().put("slot", tb.slot).put("a", input)
    if (tb.room) arg.put("gone", hockeyGone())
    val out = game.sim("sumo", tb.dt.toInt(), arg.toString())
    if (!out.has("f")) return
    tb.view = out
    val ev = out.optJSONArray("ev")
    if (ev != null && ev.length() > 0) {
        tbEvents(ev)
        if (tb.room) for (i in 0 until ev.length()) su.netEv.put(ev.opt(i))
    }
    val over = out.optBoolean("over")
    if (tb.room && !over && t - su.netAt >= SU_NET_MS) {
        su.netAt = t
        roomHockeySend(out, su.netEv)
        su.netEv = JSONArray()
    }
    if (over) {
        tb.turn = -1
        tb.winner = if (out.isNull("winner")) -1 else out.optInt("winner", -1)
        tbFinish()
        if (tb.room) roomTableChanged(su.netEv)
    }
}

private fun GameView.sumoColor(seat: Int, mine: Int): Int =
    if (seat == mine && tbEquipped("sumo", 0) != 0) tbCos(0)[0] else SUMO_COLORS[seat.coerceIn(0, 7)]

private fun GameView.sumoControls(c: Canvas, side: Int, ready: Int) {
    val th = theme
    val su = tbl.sumo
    val pad = su.pad[side]
    val seat = sumoSeat(side)
    val col = SUMO_COLORS[seat.coerceIn(0, 7)]
    fillRR(c, pad, 18f * u, al(col, 0.08f))
    val held = su.finger.containsValue(side)
    val ax = if (held) su.anchor[side * 2] else pad.left + pad.width() * 0.3f
    val ay = if (held) su.anchor[side * 2 + 1] else pad.centerY()
    circle(c, ax, ay, 46f * u, al(th.text, 0.10f))
    strokeP.color = al(col, 0.6f)
    strokeP.strokeWidth = 2f * u
    c.drawCircle(ax, ay, 46f * u, strokeP)
    circle(c, if (held) su.knob[side * 2] else ax, if (held) su.knob[side * 2 + 1] else ay, 22f * u, al(col, if (held) 0.95f else 0.55f))
    val d = su.dash[side]
    val r = d.width() / 2f
    circle(c, d.centerX(), d.centerY(), r, al(col, if (ready >= 100) 0.95f else 0.3f))
    strokeP.color = al(Color.WHITE, 0.9f)
    strokeP.strokeWidth = 4f * u
    c.drawArc(RectF(d.left + 5f * u, d.top + 5f * u, d.right - 5f * u, d.bottom - 5f * u), -90f, 3.6f * ready, false, strokeP)
    textC(c, "DASH", d.centerX(), d.centerY(), 15f * u, Color.WHITE, true)
}

fun GameView.tbDrawSumo(c: Canvas, top: Float) {
    val th = theme
    val tb = tbl
    val su = tb.sumo
    val padH = 128f * u
    val avail = h - top - padH - (if (tb.pass) padH else 0f) - 30f * u
    val size = max(160f * u, min(w - 12f * u, avail))
    val arenaTop = top + (if (tb.pass) padH else 0f)
    su.arena.set((w - size) / 2f, arenaTop, (w + size) / 2f, arenaTop + size)
    val below = su.arena.bottom + 26f * u
    su.pad[0].set(8f * u, below, w - 8f * u, min(h - 6f * u, below + padH - 6f * u))
    su.dash[0].set(w - 104f * u, su.pad[0].centerY() - 42f * u, w - 20f * u, su.pad[0].centerY() + 42f * u)
    // the second player sits across the phone: their controls are at the top, the other way round
    su.pad[1].set(8f * u, top, w - 8f * u, top + padH - 6f * u)
    su.dash[1].set(20f * u, su.pad[1].centerY() - 42f * u, 104f * u, su.pad[1].centerY() + 42f * u)
    su.live = !tb.over && !tb.confirm && !tb.spectator && !room.dash
    sumoStep()
    val v = tb.view ?: return
    val list = v.optJSONArray("f") ?: return
    val a = su.arena
    val k = size / 1000f
    fun px(x: Float) = a.left + x * k
    fun py(y: Float) = a.top + y * k

    // the drop around the ring, then the ring itself
    val cs = tbCos(1)
    val custom = tbEquipped("sumo", 1) != 0
    val clay = if (custom) cs[0] else 0xFFD9B382.toInt()
    val edge = if (custom) cs[1] else 0xFF8B4A1F.toInt()
    fillRR(c, a, 20f * u, 0xFF101322.toInt())
    val r = v.optDouble("r", 450.0).toFloat() * k
    val square = v.optBoolean("square")
    val cx = a.centerX()
    val cy = a.centerY()
    fun ring(rad: Float, color: Int) {
        if (square) fillRR(c, RectF(cx - rad, cy - rad, cx + rad, cy + rad), 16f * k, color) else circle(c, cx, cy, rad, color)
    }
    ring(r + 22f * k, al(Color.BLACK, 0.5f))
    ring(r + 12f * k, edge)
    ring(r, clay)
    ring(r * 0.92f, al(Color.WHITE, 0.07f))
    strokeP.color = al(Color.WHITE, 0.55f)
    strokeP.strokeWidth = 7f * k
    c.drawCircle(cx, cy, min(r, 120f * k), strokeP)
    for (s in intArrayOf(-1, 1)) tbLine(c, cx + s * 45f * k, cy - 30f * k, cx + s * 45f * k, cy + 30f * k, 12f * k, al(Color.WHITE, 0.6f))

    val pickup = tbInts(v.optJSONArray("p"))
    if (pickup.size == 3) {
        val bob = if (reduced) 0f else 4f * sin(t / 160f)
        val x = px(pickup[0].toFloat())
        val y = py(pickup[1].toFloat())
        circle(c, x, y, (36f + bob) * k, al(0xFFFFD54F.toInt(), 0.35f))
        circle(c, x, y, 26f * k, 0xFF1B1B22.toInt())
        textC(c, listOf("⬆", "⚡", "⟳")[pickup[2].coerceIn(0, 2)], x, y, 30f * k, 0xFFFFD54F.toInt(), true)
    }

    // wrestlers
    val mine = if (tb.room) tb.mySeat else 0
    var myReady = 100
    var secondReady = 100
    for (s in 0 until list.length()) {
        val f = tbInts(list.optJSONArray(s))
        if (f.size < 8) continue
        val lives = f[2]
        val flags = f[3]
        if (s == mine) myReady = f[4]
        if (s == 1) secondReady = f[4]
        if (lives <= 0 || flags and 16 != 0) continue
        val x = px(f[0].toFloat())
        val y = py(f[1].toFloat())
        val rad = (if (flags and 4 != 0) 60f else 42f) * k
        val col = sumoColor(s, mine)
        if (!reduced) {
            val o = s * SU_TRAIL * 2
            for (i in SU_TRAIL - 1 downTo 1) {
                su.trail[o + 2 * i] = su.trail[o + 2 * i - 2]
                su.trail[o + 2 * i + 1] = su.trail[o + 2 * i - 1]
            }
            su.trail[o] = x
            su.trail[o + 1] = y
            if (flags and 1 != 0 || flags and 8 != 0) {
                val glow = if (tbEquipped("sumo", 2) != 0) tbCos(2)[0] else col
                for (i in 1 until SU_TRAIL) if (abs(su.trail[o + 2 * i] - x) + abs(su.trail[o + 2 * i + 1] - y) < 200f * k)
                    circle(c, su.trail[o + 2 * i], su.trail[o + 2 * i + 1], rad * (1f - i * 0.12f), al(glow, 0.35f - i * 0.05f))
            }
        }
        circle(c, x + 5f * k, y + 9f * k, rad, al(Color.BLACK, 0.3f))
        tbStone(c, x, y, rad, col)
        // belt, face and topknot, turned the way the wrestler is going
        val fx = f[6] / 100f
        val fy = f[7] / 100f
        strokeP.color = al(Color.WHITE, 0.85f)
        strokeP.strokeWidth = rad * 0.16f
        c.drawCircle(x, y, rad * 0.66f, strokeP)
        for (side in intArrayOf(-1, 1)) {
            val ex = x + fx * rad * 0.34f - fy * side * rad * 0.24f
            val ey = y + fy * rad * 0.34f + fx * side * rad * 0.24f
            circle(c, ex, ey, rad * 0.14f, Color.WHITE)
            circle(c, ex + fx * rad * 0.05f, ey + fy * rad * 0.05f, rad * 0.07f, Color.BLACK)
        }
        circle(c, x - fx * rad * 0.62f, y - fy * rad * 0.62f, rad * 0.22f, 0xFF161616.toInt())
        if (flags and 2 != 0) {
            strokeP.color = al(0xFF80DEEA.toInt(), 0.6f + 0.4f * sin(t / 90f))
            strokeP.strokeWidth = 6f * k
            c.drawCircle(x, y, rad + 9f * k, strokeP)
        }
        if (s == mine && !tb.spectator) textC(c, "▼", x, y - rad - 20f * k, 30f * k, Color.WHITE, true)
        textC(c, "♥".repeat(lives.coerceIn(0, 5)), x, y + rad + 18f * k, 22f * k, col, true)
    }

    // falls, countdown and clock
    val since = t - su.outAt
    if (su.outAt > 0L && since < 900L && !tb.over) {
        val q = since / 900f
        strokeRR(c, a, 20f * u, al(SUMO_COLORS[su.outSeat.coerceIn(0, 7)], 1f - q), 8f * u)
        textC(c, "OUT!", cx, cy - 120f * k, (60f + 40f * min(1f, q * 3f)) * k, al(SUMO_COLORS[su.outSeat.coerceIn(0, 7)], 1f - q * q), true)
    }
    val wait = v.optInt("wait")
    if (wait > 0 && !tb.over) textC(c, "${ceil(wait / 1000f).toInt()}", cx, cy, 150f * k, Color.WHITE, true)
    val left = v.optInt("time")
    val clock = "⏱ ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
    val info = when {
        tb.spectator -> "$clock  ·  watching"
        tb.pass -> "$clock  ·  one player at each end"
        else -> "$clock  ·  drag to move, tap DASH"
    }
    textC(c, info, w / 2f, a.bottom + 13f * u, fit(info, 13f * u, w - 16f * u, true), th.text, true)
    if (!tb.spectator && !tb.over) {
        sumoControls(c, 0, myReady)
        if (tb.pass) {
            c.save()
            c.rotate(180f, su.pad[1].centerX(), su.pad[1].centerY())
            // drawn turned round: swap the button to the mirrored place while drawing
            val real = RectF(su.dash[1])
            val kx = floatArrayOf(su.anchor[2], su.anchor[3], su.knob[2], su.knob[3])
            fun mx(x: Float) = 2f * su.pad[1].centerX() - x
            fun my(y: Float) = 2f * su.pad[1].centerY() - y
            su.dash[1].set(mx(real.right), my(real.bottom), mx(real.left), my(real.top))
            su.anchor[2] = mx(kx[0]); su.anchor[3] = my(kx[1]); su.knob[2] = mx(kx[2]); su.knob[3] = my(kx[3])
            sumoControls(c, 1, secondReady)
            su.dash[1].set(real)
            su.anchor[2] = kx[0]; su.anchor[3] = kx[1]; su.knob[2] = kx[2]; su.knob[3] = kx[3]
            c.restore()
        }
    }
}
