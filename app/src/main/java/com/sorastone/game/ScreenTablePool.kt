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

// Pool and snooker screen. Physics and rules live in Rust (core/src/games/table/pool.rs); this file
// aims, sends one stroke and replays the positions the engine sends back.

private const val P_W = 1000f
private const val P_H = 2000f
private const val P_FRAME_MS = 33L
private const val P_HEAD = 1500f
private const val P_BAULK = 1587f
private const val P_D = 164f
private const val P_DROP_MS = 420L
private val POCKETS = arrayOf(0f to 0f, 1000f to 0f, 0f to 1000f, 1000f to 1000f, 0f to 2000f, 1000f to 2000f)
private val BALL_COLORS = intArrayOf(0xFFF9C613.toInt(), 0xFF1E58C8.toInt(), 0xFFD6332B.toInt(), 0xFF6A2FA0.toInt(), 0xFFF2721C.toInt(), 0xFF1D8A4A.toInt(), 0xFF8E1F2F.toInt(), 0xFF141414.toInt())
private val COLOURS = intArrayOf(0xFFF7D21A.toInt(), 0xFF15803D.toInt(), 0xFF8B4A1F.toInt(), 0xFF1D4ED8.toInt(), 0xFFF48FB1.toInt(), 0xFF151515.toInt())

/** Aim, spin and replay state of the pool screen. */
class PoolUi {
    var angle = -1.5708f
    var power = 0f
    var spinX = 0f // side: + right
    var spinY = 0f // follow: + top
    var call = -1
    var push = false
    var placeX = -1f
    var placeY = -1f
    var drag = 0 // 0 none, 1 aiming, 2 power, 3 spin, 4 moving the cue ball
    var startY = 0f
    var seenShot = -1
    var appliedHint: JSONObject? = null
    var frames: List<IntArray> = emptyList()
    var at = 0L
    var heard = 0
    var clackAt = 0L
    internal val drops = ArrayList<Drop>()
    // set every frame for the touch handlers
    var live = false
    var inHand = "no"
    var needCall = false
    var radius = 22f
    var balls = IntArray(0)
    val board = RectF()
    val bar = RectF()
    val spin = RectF()

    fun replaying(now: Long) = frames.isNotEmpty() && now < at + (frames.size - 1) * P_FRAME_MS

    fun reset() {
        angle = -1.5708f
        power = 0f
        spinX = 0f
        spinY = 0f
        call = -1
        push = false
        placeX = -1f
        drag = 0
        seenShot = -1
        appliedHint = null
        frames = emptyList()
        heard = 0
        drops.clear()
        live = false
    }
}

/** Called for the "shot" event; returns how long the replay lasts. */
fun GameView.poolShot(frames: JSONArray): Long {
    val p = tbl.pool
    p.frames = (0 until frames.length()).mapNotNull { k -> frames.optJSONArray(k)?.let { a -> IntArray(a.length()) { a.optInt(it) } } }
    p.at = t
    p.drag = 0
    p.power = 0f
    p.heard = 0
    p.drops.clear()
    sfx.play("cm_flick", 0, 0)
    return max(0, p.frames.size - 1) * P_FRAME_MS
}

private fun GameView.poolListen(upTo: Int) {
    val p = tbl.pool
    while (p.heard < upTo) {
        val i = ++p.heard
        val a = p.frames.getOrNull(i - 1) ?: return
        val b = p.frames.getOrNull(i) ?: return
        val z = p.frames.getOrNull(i - 2)
        var hit = false
        for (n in 0 until min(a.size, b.size) / 2) {
            val x = 2 * n
            if (a[x] >= 0 && b[x] < 0) {
                val near = POCKETS.minByOrNull { (px, py) -> (px - a[x]) * (px - a[x]) + (py - a[x + 1]) * (py - a[x + 1]) }!!
                p.drops.add(Drop(near.first, near.second, n, t))
                sfx.play("cm_pocket", 0, 0)
            } else if (z != null && a[x] >= 0 && z[x] == a[x] && z[x + 1] == a[x + 1] && (abs(b[x] - a[x]) + abs(b[x + 1] - a[x + 1])) > 3) hit = true
        }
        if (hit && t - p.clackAt > 60L) {
            p.clackAt = t
            sfx.play("cm_clack", 0, 0)
        }
    }
}

private fun GameView.poolK() = tbl.pool.board.width() / P_W
private fun GameView.poolX(x: Float) = tbl.pool.board.left + x * poolK()
private fun GameView.poolY(y: Float) = tbl.pool.board.top + y * poolK()

/** Where the cue ball is (or is about to be put). */
private fun GameView.poolCue(): Pair<Float, Float> {
    val p = tbl.pool
    if (p.placeX >= 0f) return p.placeX to p.placeY
    if (p.balls.size < 2 || p.balls[0] < 0) return P_W / 2f to P_BAULK + 60f
    return p.balls[0].toFloat() to p.balls[1].toFloat()
}

/** Same test as the engine's, so the ball only rests where a stroke will be accepted. */
private fun GameView.poolCanPlace(x: Float, y: Float): Boolean {
    val p = tbl.pool
    val r = p.radius
    if (x < r || x > P_W - r || y < r || y > P_H - r) return false
    val region = when (p.inHand) {
        "kitchen" -> y >= P_HEAD
        "d" -> y >= P_BAULK && (x - P_W / 2f) * (x - P_W / 2f) + (y - P_BAULK) * (y - P_BAULK) <= P_D * P_D
        "anywhere" -> true
        else -> false
    }
    if (!region) return false
    for (i in 1 until p.balls.size / 2) {
        if (p.balls[2 * i] < 0) continue
        val dx = p.balls[2 * i] - x
        val dy = p.balls[2 * i + 1] - y
        if (dx * dx + dy * dy < 4f * r * r + 2f) return false
    }
    return true
}

fun GameView.poolDown(x: Float, y: Float): Boolean {
    val tb = tbl
    val p = tb.pool
    if (tb.game != "pool" || tb.screen != "play" || !p.live) return false
    if (hits.any { it.r.contains(x, y) }) return false
    val (cx, cy) = poolCue()
    val dx = x - poolX(cx)
    val dy = y - poolY(cy)
    val grab = max(20f * u, p.radius * 2.2f * poolK())
    p.drag = when {
        p.bar.contains(x, y) -> 2
        p.spin.contains(x, y) -> 3
        p.inHand != "no" && dx * dx + dy * dy < grab * grab -> 4
        p.board.contains(x, y) -> 1
        else -> return false
    }
    p.startY = y
    p.power = 0f
    // tapping a pocket calls it for the 8
    if (p.drag == 1 && p.needCall) {
        for ((i, at) in POCKETS.withIndex()) {
            val px = x - poolX(at.first)
            val py = y - poolY(at.second)
            if (px * px + py * py < (30f * u) * (30f * u)) {
                p.call = i
                p.drag = 0
                invalidate()
                return true
            }
        }
    }
    poolMove(x, y)
    return true
}

fun GameView.poolMove(x: Float, y: Float) {
    val p = tbl.pool
    when (p.drag) {
        1 -> {
            val (cx, cy) = poolCue()
            val dx = x - poolX(cx)
            val dy = y - poolY(cy)
            if (dx * dx + dy * dy > 64f) p.angle = atan2(dy, dx)
            tbl.hint = null
        }
        2 -> p.power = ((y - p.startY) / (p.bar.height() * 0.8f)).coerceIn(0f, 1f)
        3 -> {
            var sx = (x - p.spin.centerX()) / (p.spin.width() * 0.38f)
            var sy = (p.spin.centerY() - y) / (p.spin.height() * 0.38f)
            val len = sqrt(sx * sx + sy * sy)
            if (len > 1f) {
                sx /= len
                sy /= len
            }
            if (len < 0.18f) {
                sx = 0f
                sy = 0f
            }
            p.spinX = sx
            p.spinY = sy
        }
        4 -> {
            val k = poolK()
            val nx = (x - p.board.left) / k
            val ny = (y - p.board.top) / k
            if (poolCanPlace(nx, ny)) {
                p.placeX = nx
                p.placeY = ny
                tbl.hint = null
            }
        }
    }
    invalidate()
}

fun GameView.poolUp(x: Float, y: Float) {
    val p = tbl.pool
    poolMove(x, y)
    val shooting = p.drag == 2
    p.drag = 0
    if (!shooting || !p.live || p.power < 0.04f) {
        p.power = 0f
        return
    }
    val power = p.power
    p.power = 0f
    if (p.needCall && p.call < 0) {
        tbToast("Tap a pocket to call the 8")
        return
    }
    val a = JSONObject().put("t", "shoot").put("a", p.angle.toDouble()).put("p", power.toDouble())
        .put("f", p.spinY.toDouble()).put("e", p.spinX.toDouble())
    if (p.inHand != "no") {
        val (cx, cy) = poolCue()
        if (!poolCanPlace(cx, cy)) {
            tbToast("Drag the cue ball to a free spot")
            return
        }
        a.put("x", cx.toDouble()).put("y", cy.toDouble())
    }
    if (p.needCall) a.put("call", p.call)
    if (p.push) a.put("push", true)
    tbAct(a)
}

fun GameView.poolCancel() {
    tbl.pool.drag = 0
    tbl.pool.power = 0f
}

private fun GameView.poolBall(c: Canvas, x: Float, y: Float, r: Float, i: Int, mode: String, reds: Int) {
    circle(c, x + r * 0.18f, y + r * 0.25f, r, al(Color.BLACK, 0.28f))
    val cueColor = if (tbEquipped("pool", 2) != 0) tbCos(2)[0] else 0xFFFDFBF3.toInt()
    val snooker = mode == "snooker" || mode == "sixred"
    val color = when {
        i == 0 -> cueColor
        snooker -> if (i <= reds) 0xFFC62828.toInt() else COLOURS[(i - reds - 1).coerceIn(0, 5)]
        i == 8 -> BALL_COLORS[7]
        else -> BALL_COLORS[(i - 1) % 8]
    }
    val stripe = !snooker && i > 8
    circle(c, x, y, r, if (stripe) 0xFFF7F3E8.toInt() else color)
    if (stripe) tbLine(c, x - r * 0.62f, y, x + r * 0.62f, y, r * 1.2f, color)
    if (!snooker && i > 0) {
        circle(c, x, y, r * 0.5f, 0xFFFDFBF3.toInt())
        textC(c, "$i", x, y, r * (if (i > 9) 0.68f else 0.8f), 0xFF141414.toInt(), true)
    }
    circle(c, x - r * 0.34f, y - r * 0.38f, r * 0.22f, al(Color.WHITE, 0.55f))
}

/** Aim line up to the first ball or cushion, with where both balls would head. */
private fun GameView.poolGuide(c: Canvas, cx: Float, cy: Float, angle: Float, color: Int, long: Boolean) {
    val p = tbl.pool
    val r = p.radius
    val dx = cos(angle)
    val dy = sin(angle)
    var reach = 3000f
    if (dx > 0.001f) reach = min(reach, (P_W - r - cx) / dx) else if (dx < -0.001f) reach = min(reach, (r - cx) / dx)
    if (dy > 0.001f) reach = min(reach, (P_H - r - cy) / dy) else if (dy < -0.001f) reach = min(reach, (r - cy) / dy)
    var hx = -1f
    var hy = -1f
    val touch = 2f * r
    for (i in 1 until p.balls.size / 2) {
        if (p.balls[2 * i] < 0) continue
        val rx = p.balls[2 * i] - cx
        val ry = p.balls[2 * i + 1] - cy
        val along = rx * dx + ry * dy
        val off = rx * rx + ry * ry - along * along
        if (along > 0f && off < touch * touch) {
            val d = along - sqrt(touch * touch - off)
            if (d < reach) {
                reach = d
                hx = p.balls[2 * i].toFloat()
                hy = p.balls[2 * i + 1].toFloat()
            }
        }
    }
    val shown = if (long) reach else min(reach, 220f)
    var d = r * 1.8f
    while (d < shown) {
        circle(c, poolX(cx + dx * d), poolY(cy + dy * d), 1.7f * u, al(color, 0.9f))
        d += 30f
    }
    if (!long) return
    val gx = cx + dx * reach
    val gy = cy + dy * reach
    strokeP.color = al(color, 0.85f)
    strokeP.strokeWidth = 1.4f * u
    c.drawCircle(poolX(gx), poolY(gy), r * poolK(), strokeP)
    if (hx >= 0f) {
        val nx = (hx - gx) / touch
        val ny = (hy - gy) / touch
        val cut = (dx * nx + dy * ny).coerceIn(0f, 1f)
        val len = 60f + 220f * cut
        tbLine(c, poolX(hx), poolY(hy), poolX(hx + nx * len), poolY(hy + ny * len), 2.4f * u, al(0xFFFFD54F.toInt(), 0.95f))
        tbLine(c, poolX(gx), poolY(gy), poolX(gx + (dx - nx * cut) * 130f), poolY(gy + (dy - ny * cut) * 130f), 1.6f * u, al(color, 0.65f))
    }
}

private fun GameView.poolCueStick(c: Canvas, cx: Float, cy: Float, angle: Float, pull: Float) {
    val dx = cos(angle)
    val dy = sin(angle)
    val tip = tbl.pool.radius + 14f + pull
    val wood = if (tbEquipped("pool", 0) != 0) tbCos(0)[0] else 0xFFD7A86E.toInt()
    val butt = if (tbEquipped("pool", 0) != 0) tbCos(0)[1] else 0xFF5D3718.toInt()
    fun seg(a: Float, b: Float, wd: Float, col: Int) =
        tbLine(c, poolX(cx - dx * (tip + a)), poolY(cy - dy * (tip + a)), poolX(cx - dx * (tip + b)), poolY(cy - dy * (tip + b)), wd * poolK(), col)
    seg(0f, 16f, 11f, 0xFF3B82C4.toInt())
    seg(16f, 40f, 12f, 0xFFF5F0E0.toInt())
    seg(40f, 420f, 14f, wood)
    seg(420f, 640f, 19f, butt)
}

fun GameView.tbDrawPool(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val p = tb.pool
    val balls = tbInts(v.optJSONArray("balls")).toIntArray()
    if (balls.size < 2) return
    val mode = v.optString("mode")
    val reds = v.optInt("reds")
    val snooker = mode == "snooker" || mode == "sixred"
    val bottomH = 172f * u
    val barW = 38f * u
    val height = max(240f * u, h - top - bottomH)
    val width = min(height / 2f, w - barW - 30f * u)
    val left = (w - barW - 8f * u - width) / 2f
    p.board.set(left, top + 6f * u, left + width, top + 6f * u + width * 2f)
    val br = p.board
    val k = width / P_W
    p.radius = v.optDouble("r", 22.0).toFloat()
    p.inHand = v.optString("hand", "no")
    p.needCall = v.optBoolean("need_call")
    val replay = p.replaying(t)
    if (!replay && p.frames.size > 1) poolListen(p.frames.size - 1)
    p.live = tbMyTurn() && !replay && t >= tb.lastEnd && !tb.confirm && !room.dash
    p.balls = balls
    // a fresh stroke: forget the last aim choices
    if (p.live && p.seenShot != v.optInt("shots")) {
        p.seenShot = v.optInt("shots")
        p.spinX = 0f
        p.spinY = 0f
        p.call = -1
        p.push = false
        p.placeX = -1f
        if (balls[0] < 0 && p.inHand != "no") {
            // find a free spot to offer
            val rows = if (p.inHand == "anywhere") floatArrayOf(1500f, 1000f, 500f, 1750f) else floatArrayOf(P_BAULK + 60f, P_BAULK + 120f, P_BAULK + 20f)
            for (yy in rows) for (dx in intArrayOf(0, 60, -60, 120, -120, 200, -200)) {
                if (p.placeX < 0f && poolCanPlace(500f + dx, yy)) {
                    p.placeX = 500f + dx
                    p.placeY = yy
                }
            }
        }
        // point at the first legal ball
        val targets = tbInts(v.optJSONArray("targets"))
        val first = targets.firstOrNull { 2 * it + 1 < balls.size && balls[2 * it] >= 0 }
        if (first != null) {
            val (cx, cy) = poolCue()
            p.angle = atan2(balls[2 * first + 1] - cy, balls[2 * first] - cx)
        }
    }
    if (!v.optBoolean("can_push")) p.push = false
    // a hint sets the stroke up; the player still chooses when to play it
    val hint = tb.hint?.takeIf { it.optString("t") == "shoot" }
    if (p.live && hint != null && hint !== p.appliedHint) {
        p.appliedHint = hint
        p.angle = hint.optDouble("a").toFloat()
        p.spinX = hint.optDouble("e", 0.0).toFloat()
        p.spinY = hint.optDouble("f", 0.0).toFloat()
        if (hint.has("x")) {
            p.placeX = hint.optDouble("x").toFloat()
            p.placeY = hint.optDouble("y").toFloat()
        }
        if (hint.has("call")) p.call = hint.optInt("call")
    }

    // cushions, cloth, pockets and markings
    val cos1 = tbCos(1)
    val custom = tbEquipped("pool", 1) != 0
    val cloth = if (custom) cos1[1] else if (snooker) 0xFF11733B.toInt() else 0xFF0F6E8C.toInt()
    val rail = if (custom) al(cos1[0], 1f) else 0xFF5B3418.toInt()
    val rim = 30f * k
    fillRR(c, RectF(br.left - rim, br.top - rim, br.right + rim, br.bottom + rim), 46f * k, rail)
    fillRR(c, br, 6f * k, cloth)
    strokeRR(c, br, 6f * k, al(Color.BLACK, 0.3f), 12f * k)
    val mark = al(Color.WHITE, 0.35f)
    if (snooker) {
        tbLine(c, br.left, poolY(P_BAULK), br.right, poolY(P_BAULK), 1.2f * u, mark)
        strokeP.color = mark
        strokeP.strokeWidth = 1.2f * u
        c.drawArc(RectF(poolX(500f - P_D), poolY(P_BAULK - P_D), poolX(500f + P_D), poolY(P_BAULK + P_D)), 0f, 180f, false, strokeP)
    } else {
        tbLine(c, br.left, poolY(P_HEAD), br.right, poolY(P_HEAD), 1.2f * u, mark)
        circle(c, poolX(500f), poolY(500f), 2f * u, mark)
    }
    val pr = if (snooker) 40f else 52f
    for ((i, at) in POCKETS.withIndex()) {
        circle(c, poolX(at.first), poolY(at.second), (pr + 8f) * k, al(Color.BLACK, 0.35f))
        circle(c, poolX(at.first), poolY(at.second), pr * k, 0xFF07070A.toInt())
        if (p.needCall && !replay) {
            strokeP.color = if (p.call == i) 0xFFFFD54F.toInt() else al(Color.WHITE, 0.45f)
            strokeP.strokeWidth = if (p.call == i) 3f * u else 1.2f * u
            c.drawCircle(poolX(at.first), poolY(at.second), (pr + 18f) * k, strokeP)
        }
    }

    // balls: the running replay, else the current view
    var now = balls
    if (replay) {
        val f = (t - p.at).toFloat() / P_FRAME_MS
        val i = f.toInt().coerceIn(0, p.frames.size - 2)
        val a = p.frames[i]
        val b = p.frames[i + 1]
        val part = (f - i).coerceIn(0f, 1f)
        poolListen(i + 1)
        now = IntArray(a.size) { if (a[it] < 0 || b[it] < 0) b[it] else (a[it] + (b[it] - a[it]) * part).toInt() }
    }
    val (cx, cy) = poolCue()
    val rr = p.radius * k
    if (!replay && p.live && p.inHand != "no") {
        strokeP.color = al(0xFFFFD54F.toInt(), 0.9f)
        strokeP.strokeWidth = 2f * u
        c.drawCircle(poolX(cx), poolY(cy), rr + (5f + if (reduced) 0f else 2.5f * sin(t / 180f)) * u, strokeP)
    }
    for (i in 1 until now.size / 2) if (now[2 * i] >= 0) poolBall(c, poolX(now[2 * i].toFloat()), poolY(now[2 * i + 1].toFloat()), rr, i, mode, reds)
    if (replay) {
        if (now[0] >= 0) poolBall(c, poolX(now[0].toFloat()), poolY(now[1].toFloat()), rr, 0, mode, reds)
    } else if (!tb.over && (now[0] >= 0 || p.placeX >= 0f)) {
        poolBall(c, poolX(cx), poolY(cy), rr, 0, mode, reds)
    }
    p.drops.removeAll { t - it.at > P_DROP_MS }
    for (d in p.drops) {
        val q = (t - d.at).toFloat() / P_DROP_MS
        circle(c, poolX(d.x), poolY(d.y), rr * (1f - q), al(Color.WHITE, 0.7f * (1f - q)))
        strokeP.color = al(if (d.piece == 0) 0xFFFF5252.toInt() else 0xFFFFD54F.toInt(), 1f - q)
        strokeP.strokeWidth = 5f * k * (1f - q) + 1f
        c.drawCircle(poolX(d.x), poolY(d.y), (pr + 50f * q) * k, strokeP)
    }
    if (!replay && p.live) {
        val long = v.optBoolean("guide")
        poolGuide(c, cx, cy, p.angle, if (hint != null) 0xFFFFD54F.toInt() else Color.WHITE, long)
        poolCueStick(c, cx, cy, p.angle, p.power * 220f)
    }

    // power bar: pull down and let go
    p.bar.set(w - barW - 6f * u, br.top + br.height() * 0.18f, w - 6f * u, br.top + br.height() * 0.82f)
    fillRR(c, p.bar, barW / 2f, al(th.text, if (p.live) 0.14f else 0.06f))
    strokeRR(c, p.bar, barW / 2f, al(th.text, 0.35f), 1.2f * u)
    if (p.power > 0f) {
        val col = if (p.power > 0.75f) 0xFFE53935.toInt() else if (p.power > 0.45f) 0xFFFFB300.toInt() else 0xFF43A047.toInt()
        fillRR(c, RectF(p.bar.left + 5f * u, p.bar.top + 5f * u, p.bar.right - 5f * u, p.bar.top + 5f * u + (p.bar.height() - 10f * u) * p.power), 10f * u, col)
    }
    val knobY = p.bar.top + 20f * u + (p.bar.height() - 40f * u) * p.power
    circle(c, p.bar.centerX(), knobY, 14f * u, if (p.live) th.accent else al(th.text, 0.3f))
    textC(c, "▼", p.bar.centerX(), knobY, 11f * u, Color.WHITE, true)
    textC(c, if (p.power > 0f) "${(p.power * 100).toInt()}%" else "PULL", p.bar.centerX(), p.bar.bottom + 12f * u, 10f * u, th.muted, true)

    // spin pad, buttons and score
    var y = br.bottom + rim + 8f * u
    val limit = tbTimerLimit()
    if (limit > 0 && !tb.over) {
        val part = (1f - (t - tb.turnAt).coerceAtLeast(0L) / (limit * 1000f)).coerceIn(0f, 1f)
        val line = RectF(12f * u, y, w - 12f * u, y + 5f * u)
        fillRR(c, line, 3f * u, al(th.surfaceBg, 0.8f))
        fillRR(c, RectF(line.left, line.top, line.left + line.width() * part, line.bottom), 3f * u, if (part < 0.25f) 0xFFE53935.toInt() else th.accent)
        y += 10f * u
    }
    val pad = 70f * u
    p.spin.set(14f * u, y, 14f * u + pad, y + pad)
    circle(c, p.spin.centerX(), p.spin.centerY(), pad / 2f, 0xFFF7F3E8.toInt())
    tbLine(c, p.spin.left + 6f * u, p.spin.centerY(), p.spin.right - 6f * u, p.spin.centerY(), 1f * u, al(Color.BLACK, 0.18f))
    tbLine(c, p.spin.centerX(), p.spin.top + 6f * u, p.spin.centerX(), p.spin.bottom - 6f * u, 1f * u, al(Color.BLACK, 0.18f))
    circle(c, p.spin.centerX() + p.spinX * pad * 0.38f, p.spin.centerY() - p.spinY * pad * 0.38f, 8f * u, 0xFFD32F2F.toInt())
    textC(c, "SPIN", p.spin.centerX(), p.spin.bottom + 9f * u, 9.5f * u, th.muted, true)

    val bx = p.spin.right + 12f * u
    val bw = w - bx - 12f * u
    // fine aim: a quarter of a degree per tap
    if (p.live) {
        val step = 0.0045f
        val half = (bw - 6f * u) / 2f
        button(c, RectF(bx, y, bx + half, y + 32f * u), "◀ Fine aim", th.surfaceBg, th.text, true, 11.5f * u) { p.angle -= step; tb.hint = null; invalidate() }
        button(c, RectF(bx + half + 6f * u, y, bx + bw, y + 32f * u), "Fine aim ▶", th.surfaceBg, th.text, true, 11.5f * u) { p.angle += step; tb.hint = null; invalidate() }
        val row = y + 38f * u
        val extras = ArrayList<Pair<String, () -> Unit>>()
        if (v.optBoolean("can_push")) extras.add((if (p.push) "✔ Push out" else "Push out") to { p.push = !p.push })
        if (v.optBoolean("can_pass")) extras.add("↩ Hand back" to { tbAct(JSONObject().put("t", "pass")) })
        if (!tb.room) extras.add(tbHintLabel(!tb.pass && !tb.hinted) to { tbHint() })
        if (extras.isNotEmpty()) {
            val each = (bw - 6f * u * (extras.size - 1)) / extras.size
            for ((i, e) in extras.withIndex()) {
                val r = RectF(bx + i * (each + 6f * u), row, bx + i * (each + 6f * u) + each, row + 34f * u)
                button(c, r, e.first, th.surfaceBg, th.text, true, fit(e.first, 12f * u, each - 8f * u, true)) { e.second() }
                strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
            }
        }
    }
    y += pad + 22f * u

    val frames = tbInts(v.optJSONArray("frames"))
    val best = v.optInt("best", 1)
    val frameText = if (best > 1) "Frames ${frames.getOrElse(0) { 0 }}–${frames.getOrElse(1) { 0 }} (best of $best)" else ""
    val score = tbInts(v.optJSONArray("score"))
    val onText = when {
        snooker -> "${score.getOrElse(0) { 0 }} – ${score.getOrElse(1) { 0 }}  ·  On: ${v.optString("on")}"
        mode == "nine" -> "Lowest ball first: ${tbInts(v.optJSONArray("targets")).firstOrNull() ?: 9}"
        v.isNull("solids") -> "Table open"
        else -> {
            val side = (if (tbViewSeat() < 0) 0 else tbViewSeat()) % 2
            val mine = if (v.optInt("solids") == side) "Solids" else "Stripes"
            if (p.needCall) "$mine cleared: call a pocket for the 8" else "${if (tb.pass || tb.spectator) "Shooting" else "You"}: $mine"
        }
    }
    val head = listOf(onText, frameText).filter { it.isNotEmpty() }.joinToString("  ·  ")
    val note = v.optString("note")
    val info = when {
        replay -> "Rolling…"
        note.isNotEmpty() -> note
        p.live && p.inHand != "no" -> "Drag the cue ball, aim, then pull the bar"
        p.live -> "Aim on the table, set spin, pull the bar down"
        tb.over -> ""
        else -> "Opponent is aiming…"
    }
    textC(c, head, w / 2f, y + 6f * u, fit(head, 13.5f * u, w - 16f * u, true), th.text, true)
    textC(c, info, w / 2f, y + 25f * u, fit(info, 12f * u, w - 16f * u), th.muted)
}
