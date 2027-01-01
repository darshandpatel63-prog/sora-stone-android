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

// Air Hockey screen. The puck, the bot and the goals are in Rust (core/src/games/table/hockey.rs).
// Here: fingers on the mallets (two at once on one phone), one engine step per frame, and drawing.

private const val HK_W = 600f
private const val HK_H = 1000f
private const val HK_PUCK = 32f
private const val HK_MALLET = 48f
private const val HK_GOAL = 250f
private const val NET_MS = 33L
private const val TRAIL = 7

/** Fingers, pacing and looks of the Air Hockey screen. */
class HockeyUi {
    val board = RectF()
    /** true while fingers may move a mallet */
    var live = false
    /** true while a touch gesture belongs to the rink */
    var gesture = false
    /** the guest sees the rink turned round, own goal at the bottom */
    var flip = false
    /** where each seat wants its mallet; NaN = not touched yet */
    val aim = FloatArray(4) { Float.NaN }
    val finger = HashMap<Int, Int>()
    var netAt = 0L
    var netEv = JSONArray()
    var goalAt = 0L
    var goalSeat = 0
    var puckX = -1f
    var puckY = -1f
    val trail = FloatArray(TRAIL * 2)

    fun reset() {
        aim.fill(Float.NaN)
        finger.clear()
        gesture = false
        live = false
        netEv = JSONArray()
        netAt = 0L
        goalAt = 0L
        puckX = -1f
    }
}

/** A finger on the rink, in engine units. The mallet sits a little ahead of it so it stays visible. */
private fun GameView.hockeyAim(seat: Int, x: Float, y: Float) {
    val hk = tbl.hockey
    val k = hk.board.width() / HK_W
    val lift = if (y >= hk.board.centerY()) -40f else 40f
    var gx = (x - hk.board.left) / k
    var gy = (y - hk.board.top) / k + lift
    if (hk.flip) {
        gx = HK_W - gx
        gy = HK_H - gy
    }
    // the same limits as the engine, so a guest can draw its own mallet at once
    hk.aim[seat * 2] = gx.coerceIn(HK_MALLET, HK_W - HK_MALLET)
    hk.aim[seat * 2 + 1] = if (seat == 0) gy.coerceIn(HK_H / 2f + HK_MALLET, HK_H - HK_MALLET) else gy.coerceIn(HK_MALLET, HK_H / 2f - HK_MALLET)
}

/** Handles every finger of a gesture that started on the rink. */
fun GameView.hockeyTouch(e: MotionEvent): Boolean {
    val tb = tbl
    if (ui != "table" || tb.game != "hockey" || tb.screen != "play") return false
    val hk = tb.hockey
    fun take(i: Int) {
        val x = e.getX(i)
        val y = e.getY(i)
        val seat = if (tb.pass) (if (y < hk.board.centerY()) 1 else 0) else if (tb.room) tb.mySeat else 0
        if (seat !in 0..1) return
        // one finger per mallet; the newest wins
        hk.finger.values.removeAll { it == seat }
        hk.finger[e.getPointerId(i)] = seat
        hockeyAim(seat, x, y)
    }
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            hk.finger.clear()
            hk.gesture = hk.live && !overlayBlocking() && hk.board.contains(e.x, e.y) && hits.none { it.r.contains(e.x, e.y) }
            if (!hk.gesture) return false
            take(0)
        }
        MotionEvent.ACTION_POINTER_DOWN -> {
            if (!hk.gesture) return false
            take(e.actionIndex)
        }
        MotionEvent.ACTION_MOVE -> {
            if (!hk.gesture) return false
            for (i in 0 until e.pointerCount) hk.finger[e.getPointerId(i)]?.let { if (hk.live) hockeyAim(it, e.getX(i), e.getY(i)) }
        }
        MotionEvent.ACTION_POINTER_UP -> {
            if (!hk.gesture) return false
            hk.finger.remove(e.getPointerId(e.actionIndex))
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (!hk.gesture) return false
            hk.finger.clear()
            hk.gesture = false
        }
        else -> return hk.gesture
    }
    invalidate()
    return true
}

/** One frame: the host (or the only phone) steps the table; a guest sends its finger. */
private fun GameView.hockeyStep() {
    val tb = tbl
    val hk = tb.hockey
    if (tb.over) return
    if (tb.room && !tb.host) {
        val s = tb.mySeat
        if (!tb.spectator && s in 0..1 && !hk.aim[s * 2].isNaN() && t - hk.netAt >= NET_MS) {
            hk.netAt = t
            roomTableSendAct(JSONObject().put("t", "move").put("x", hk.aim[s * 2].toDouble()).put("y", hk.aim[s * 2 + 1].toDouble()))
        }
        return
    }
    // alone, the match waits for a dialog or an ad
    if (!tb.room && (tb.confirm || adPurpose != null || interDue > 0L)) return
    val aims = JSONArray()
    for (s in 0..1) if (!hk.aim[s * 2].isNaN()) aims.put(JSONArray().put(s).put(hk.aim[s * 2].toDouble()).put(hk.aim[s * 2 + 1].toDouble()))
    val arg = JSONObject().put("slot", tb.slot).put("a", aims)
    if (tb.room) arg.put("gone", hockeyGone())
    val out = game.sim("hockey", tb.dt.toInt(), arg.toString())
    if (!out.has("puck")) return
    tb.view = out
    val ev = out.optJSONArray("ev")
    if (ev != null && ev.length() > 0) {
        tbEvents(ev)
        if (tb.room) for (i in 0 until ev.length()) hk.netEv.put(ev.opt(i))
    }
    val over = out.optBoolean("over")
    if (tb.room && !over && t - hk.netAt >= NET_MS) {
        hk.netAt = t
        roomHockeySend(out, hk.netEv)
        hk.netEv = JSONArray()
    }
    if (over) {
        tb.turn = -1
        tb.winner = out.optInt("winner", -1)
        tbFinish()
        if (tb.room) roomTableChanged(hk.netEv)
    }
}

fun GameView.tbDrawHockey(c: Canvas, top: Float) {
    val th = theme
    val tb = tbl
    val hk = tb.hockey
    val avail = h - top - 34f * u
    val bw = min(w - 16f * u, avail * HK_W / HK_H)
    val bh = bw * HK_H / HK_W
    hk.board.set((w - bw) / 2f, top, (w + bw) / 2f, top + bh)
    hk.flip = tb.room && !tb.spectator && tb.mySeat == 1
    hk.live = !tb.over && !tb.confirm && !tb.spectator && !room.dash
    hockeyStep()
    val v = tb.view ?: return
    val br = hk.board
    val k = bw / HK_W
    fun px(x: Float) = br.left + (if (hk.flip) HK_W - x else x) * k
    fun py(y: Float) = br.top + (if (hk.flip) HK_H - y else y) * k

    // rink
    val ice = if (tbEquipped("hockey", 1) != 0) tbCos(1)[0] else 0xFFEAF4FF.toInt()
    val rail = if (tbEquipped("hockey", 1) != 0) tbCos(1)[1] else 0xFF1E3A8A.toInt()
    fillRR(c, RectF(br.left - 6f * u, br.top - 6f * u, br.right + 6f * u, br.bottom + 6f * u), 22f * u, rail)
    fillRR(c, br, 18f * u, ice)
    val mark = if (tbLum(ice) > 0.5f) 0xFF1565C0.toInt() else Color.WHITE
    tbLine(c, br.left, br.centerY(), br.right, br.centerY(), 4f * k + 1f, al(0xFFE53935.toInt(), 0.75f))
    strokeP.color = al(mark, 0.45f)
    strokeP.strokeWidth = 3f * k + 1f
    c.drawCircle(br.centerX(), br.centerY(), 110f * k, strokeP)
    c.drawCircle(br.centerX(), br.top, 150f * k, strokeP)
    c.drawCircle(br.centerX(), br.bottom, 150f * k, strokeP)
    for (end in floatArrayOf(br.top, br.bottom)) {
        val slot = RectF(br.centerX() - HK_GOAL / 2f * k, end - 7f * u, br.centerX() + HK_GOAL / 2f * k, end + 7f * u)
        fillRR(c, slot, 7f * u, 0xFF0B0F1A.toInt())
        strokeRR(c, slot, 7f * u, al(0xFFFFD54F.toInt(), 0.8f), 1.5f * u)
    }

    // scores either side of the centre line
    val score = tbInts(v.optJSONArray("score"))
    for (s in 0..1) {
        val y = py(if (s == 0) HK_H / 2f + 70f else HK_H / 2f - 70f)
        textC(c, "${score.getOrElse(s) { 0 }}", br.right - 42f * k, y, 58f * k, al(tbSeatColor(s), 0.85f), true)
    }

    val puck = tbInts(v.optJSONArray("puck"))
    val mallets = v.optJSONArray("m") ?: return
    if (puck.size < 2) return
    // a guest eases towards the latest position so the puck does not jump between messages
    val tx = puck[0].toFloat()
    val ty = puck[1].toFloat()
    if (hk.puckX < 0f || !(tb.room && !tb.host) || abs(tx - hk.puckX) + abs(ty - hk.puckY) > 220f) {
        hk.puckX = tx
        hk.puckY = ty
    } else {
        val f = min(1f, tb.dt / 40f)
        hk.puckX += (tx - hk.puckX) * f
        hk.puckY += (ty - hk.puckY) * f
    }
    val puckColor = if (tbEquipped("hockey", 2) != 0) tbCos(2)[0] else 0xFF1B1B22.toInt()
    if (!reduced) {
        for (i in TRAIL - 1 downTo 1) {
            hk.trail[2 * i] = hk.trail[2 * i - 2]
            hk.trail[2 * i + 1] = hk.trail[2 * i - 1]
        }
        hk.trail[0] = hk.puckX
        hk.trail[1] = hk.puckY
        for (i in 1 until TRAIL) if (abs(hk.trail[2 * i] - hk.puckX) + abs(hk.trail[2 * i + 1] - hk.puckY) in 6f..260f)
            circle(c, px(hk.trail[2 * i]), py(hk.trail[2 * i + 1]), HK_PUCK * k * (1f - i * 0.09f), al(puckColor, 0.22f - i * 0.028f))
    }

    // mallets
    for (s in 0..1) {
        val m = mallets.optJSONArray(s) ?: continue
        var mx = m.optInt(0).toFloat()
        var my = m.optInt(1).toFloat()
        if (tb.room && !tb.host && s == tb.mySeat && !hk.aim[s * 2].isNaN()) {
            mx = hk.aim[s * 2]
            my = hk.aim[s * 2 + 1]
        }
        val mine = s == (if (tb.room) max(0, tb.mySeat) else 0)
        val color = if (mine && tbEquipped("hockey", 0) != 0) tbCos(0)[0] else if (s == 0) 0xFFE53935.toInt() else 0xFF1E88E5.toInt()
        val x = px(mx)
        val y = py(my)
        circle(c, x + 4f * k, y + 7f * k, HK_MALLET * k, al(Color.BLACK, 0.25f))
        tbStone(c, x, y, HK_MALLET * k, color)
        circle(c, x, y, HK_MALLET * 0.56f * k, al(Color.BLACK, 0.18f))
        tbStone(c, x, y - 3f * k, HK_MALLET * 0.44f * k, color)
    }
    if (!tb.over) {
        tbStone(c, px(hk.puckX), py(hk.puckY), HK_PUCK * k, puckColor)
        strokeP.color = al(Color.WHITE, 0.35f)
        strokeP.strokeWidth = 2f * k + 0.5f
        c.drawCircle(px(hk.puckX), py(hk.puckY), HK_PUCK * 0.6f * k, strokeP)
    }

    // goal flash, serve countdown and the 7 second warning
    val since = t - hk.goalAt
    if (hk.goalAt > 0L && since < 1200L && !tb.over) {
        val q = since / 1200f
        strokeRR(c, br, 18f * u, al(tbSeatColor(hk.goalSeat), 1f - q), 8f * u)
        textC(c, "GOAL!", br.centerX(), br.centerY(), (70f + 40f * min(1f, q * 3f)) * k, al(tbSeatColor(hk.goalSeat), 1f - q * q), true)
    } else if (v.optInt("wait") > 0 && !tb.over) {
        textC(c, "Ready… ${ceil(v.optInt("wait") / 500f).toInt()}", br.centerX(), br.centerY(), 46f * k, mark, true)
    }
    val hold = tbInts(v.optJSONArray("hold"))
    if (!tb.over && v.optInt("wait") == 0 && hold.size == 2 && hold[1] in 1..3) {
        val y = py(if (hold[0] == 0) HK_H * 0.75f else HK_H * 0.25f)
        textC(c, "${hold[1]}", br.left + 40f * k, y, 44f * k, al(0xFFE53935.toInt(), 0.9f), true)
    }
    val info = when {
        tb.spectator -> "Watching…"
        tb.pass -> "Each player drags the mallet on their own side"
        else -> "First to ${v.optInt("target")}  ·  drag your mallet"
    }
    textC(c, info, w / 2f, br.bottom + 20f * u, fit(info, 12.5f * u, w - 16f * u), th.muted)
}
