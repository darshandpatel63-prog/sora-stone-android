package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Board games added on the shared table engine (Rust: core/src/games/table/).
// This file only draws the Rust view and forwards taps; every rule is checked in Rust.

val TB_GRID = setOf("gomoku", "dots", "memory", "checkers")

private fun gJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

fun tbGridModes(g: String): List<Pair<String, String>> = when (g) {
    "gomoku" -> listOf("free" to "Free", "renju" to "Renju-lite", "swap" to "Swap")
    "dots" -> listOf("classic" to "Classic")
    "memory" -> listOf("emoji" to "Emoji", "shapes" to "Shapes", "numbers" to "Numbers")
    "checkers" -> listOf("american" to "American 8×8", "international" to "Intl 10×10")
    else -> emptyList()
}

fun tbDefaultMode(g: String): String = if (g == "isto") "ashta" else tbGridModes(g).firstOrNull()?.first ?: "classic"

fun tbDefaultSize(g: String): Int = when (g) { "gomoku" -> 15; "dots" -> 5; else -> 4 }

/** Size / option chips of the menu; returns the y below them. */
fun GameView.tbGridMenu(c: Canvas, y0: Float, g: String, cf: TCfg): Float {
    var y = y0
    if (g == "gomoku") {
        y = tbSection(c, y, "Board")
        val sizes = listOf(9, 13, 15)
        y = tbChips(c, y, sizes.map { "${it}×$it" }, max(0, sizes.indexOf(cf.size))) { cf.size = sizes[it] }
    }
    if (g == "dots") {
        y = tbSection(c, y, "Dots")
        y = tbChips(c, y, listOf("4×4", "5×5", "6×6", "7×7"), (cf.size - 4).coerceIn(0, 3)) { cf.size = it + 4 }
        y = tbSection(c, y, "Handicap for you (free boxes)")
        y = tbChips(c, y, listOf("None", "1", "2"), cf.handicap) { cf.handicap = it }
    }
    if (g == "memory") {
        y = tbSection(c, y, "Cards")
        y = tbChips(c, y, listOf("4×4", "6×6", "8×8"), max(0, listOf(4, 6, 8).indexOf(cf.size))) { cf.size = listOf(4, 6, 8)[it] }
        y = tbSection(c, y, "Study time at the start")
        val peeks = listOf(0, 3, 5, 10)
        y = tbChips(c, y, listOf("None", "3 s", "5 s", "10 s"), max(0, peeks.indexOf(cf.peek))) { cf.peek = peeks[it] }
    }
    if (g == "checkers") {
        y = tbToggle(c, y, "Forced capture", cf.forced) { cf.forced = !cf.forced }
        if (cf.mode == "american") y = tbToggle(c, y, "Flying kings", cf.flying) { cf.flying = !cf.flying }
    }
    y = tbSection(c, y, "Turn timer")
    val secs = listOf(0, 10, 20, 30)
    y = tbChips(c, y, listOf("Off", "10 s", "20 s", "30 s"), max(0, secs.indexOf(cf.timer))) { cf.timer = secs[it] }
    if (g == "gomoku" || g == "checkers") y = tbToggle(c, y, "Allow undo (a win then pays only 1 🎲)", cf.undo) { cf.undo = !cf.undo }
    return y
}

fun tbGridOptions(g: String, cf: TCfg, op: JSONObject) {
    if (g == "checkers") {
        op.put("forced", cf.forced)
        op.put("flying", cf.flying)
        op.put("undo", cf.undo)
    }
    if (g == "memory") {
        op.put("size", cf.size)
        op.put("peek", cf.peek)
    }
    if (g == "dots") {
        op.put("size", cf.size)
        op.put("handicap", cf.handicap)
    }
    if (g == "gomoku") {
        op.put("size", cf.size)
        op.put("undo", cf.undo)
    }
}

fun GameView.tbGridSeatColor(seat: Int): Int {
    val v = tbl.view
    if (tbl.game == "gomoku") return tbStoneColor(tbAi(v?.optJSONArray("colour"), seat, seat + 1))
    if (tbl.game == "checkers") return tbPieceColor(seat)
    return TB_SEAT6[seat.coerceIn(0, 5)]
}

fun GameView.tbGridInfo(v: JSONObject, seat: Int): String = when (tbl.game) {
    "gomoku" -> if (tbAi(v.optJSONArray("colour"), seat, seat + 1) == 1) "Black" else "White"
    "dots" -> "🔲 ${tbAi(v.optJSONArray("scores"), seat, 0)}"
    "memory" -> "🃏 ${tbAi(v.optJSONArray("scores"), seat, 0)}"
    "checkers" -> "⚫ ${tbAi(v.optJSONArray("counts"), seat, 0)} left"
    else -> ""
}

/** Stone colour 1 (dark) or 2 (light), from the equipped "Stones" cosmetic. */
private fun GameView.tbStoneColor(col: Int): Int {
    if (tbEquipped(tbl.game, 0) == 0) return if (col == 1) 0xFF2B2B33.toInt() else 0xFFF4F1E8.toInt()
    val cs = tbCos(0)
    return if (col == 1) mix(cs[1], Color.BLACK, 0.35f) else mix(cs[0], Color.WHITE, 0.5f)
}

private fun mix(a: Int, b: Int, f: Float): Int = Color.rgb(
    (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
    (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
    (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt(),
)

private fun GameView.tbStone(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
    circle(c, x + r * 0.1f, y + r * 0.16f, r, Color.argb(80, 0, 0, 0))
    circle(c, x, y, r, mix(color, Color.BLACK, 0.3f))
    circle(c, x - r * 0.05f, y - r * 0.06f, r * 0.9f, color)
    circle(c, x - r * 0.3f, y - r * 0.34f, r * 0.24f, al(Color.WHITE, 0.45f))
}

fun GameView.tbDrawGridGame(c: Canvas, top: Float) {
    val v = tbl.view ?: return
    val bottomH = 118f * u
    val side = max(180f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    val br = RectF((w - side) / 2f, top, (w + side) / 2f, top + side)
    val below = br.bottom
    when (tbl.game) {
        "gomoku" -> tbDrawGomoku(c, br, v)
        "dots" -> tbDrawDots(c, br, v)
        "checkers" -> tbDrawCheckers(c, br, v)
        "memory" -> tbDrawMemory(c, br, v)
    }
    tbDrawGridPanel(c, below + 8f * u, v)
}

private fun GameView.tbDrawGomoku(c: Canvas, br: RectF, v: JSONObject) {
    val n = v.optInt("n", 15)
    val cells = v.optJSONArray("cells") ?: return
    val board = tbCos(1)
    val hi = if (tbEquipped("gomoku", 2) == 0) theme.accent else tbCos(2)[0]
    fillRR(c, br, 10f * u, board[0])
    strokeRR(c, br, 10f * u, board[1], 3f * u)
    val cell = br.width() / n
    val ink = if (tbLum(board[0]) > 0.5f) Color.argb(150, 60, 40, 20) else Color.argb(150, 230, 230, 255)
    for (i in 0 until n) {
        val p = br.left + (i + 0.5f) * cell
        val q = br.top + (i + 0.5f) * cell
        tbLine(c, br.left + cell / 2f, q, br.right - cell / 2f, q, 1f * u, ink)
        tbLine(c, p, br.top + cell / 2f, p, br.bottom - cell / 2f, 1f * u, ink)
    }
    val mid = n / 2
    for (a in listOf(n / 5 + if (n == 15) 0 else 1, mid, n - 1 - (n / 5 + if (n == 15) 0 else 1)))
        for (b in listOf(n / 5 + if (n == 15) 0 else 1, mid, n - 1 - (n / 5 + if (n == 15) 0 else 1)))
            circle(c, br.left + (a + 0.5f) * cell, br.top + (b + 0.5f) * cell, 2.6f * u, ink)
    val last = if (v.isNull("last")) -1 else v.optInt("last")
    val win = tbInts(v.optJSONArray("win"))
    val mine = tbMyTurn()
    val pulse = 0.5f + 0.5f * sin(t / 180f)
    for (i in 0 until n * n) {
        val x = br.left + (i % n + 0.5f) * cell
        val y = br.top + (i / n + 0.5f) * cell
        val s = cells.optInt(i)
        if (s != 0) {
            tbStone(c, x, y, cell * 0.43f, tbStoneColor(s))
            if (i == last) circle(c, x, y, cell * 0.12f, hi)
        } else if (mine) {
            addHit(RectF(x - cell / 2f, y - cell / 2f, x + cell / 2f, y + cell / 2f)) { tbAct(gJo("t" to "place", "i" to i)) }
        }
    }
    if (win.isNotEmpty()) {
        val s = win.sorted()
        val a = s.first()
        val b = s.last()
        tbLine(c, br.left + (a % n + 0.5f) * cell, br.top + (a / n + 0.5f) * cell, br.left + (b % n + 0.5f) * cell, br.top + (b / n + 0.5f) * cell, cell * (0.18f + 0.1f * pulse), al(hi, 0.85f))
    }
}

private fun GameView.tbDrawDots(c: Canvas, br: RectF, v: JSONObject) {
    val n = v.optInt("n", 5)
    val lines = v.optJSONArray("lines") ?: return
    val boxes = v.optJSONArray("boxes") ?: return
    val board = tbCos(1)
    val hi = if (tbEquipped("dots", 2) == 0) theme.accent else tbCos(2)[0]
    fillRR(c, br, 14f * u, board[0])
    strokeRR(c, br, 14f * u, board[1], 3f * u)
    val pad = br.width() * 0.08f
    val cell = (br.width() - pad * 2f) / (n - 1)
    fun px(col: Int) = br.left + pad + col * cell
    fun py(row: Int) = br.top + pad + row * cell
    for (b in 0 until (n - 1) * (n - 1)) {
        val o = boxes.optInt(b)
        if (o == 0) continue
        val r = b / (n - 1)
        val col = b % (n - 1)
        val colour = tbSeatColor(o - 1)
        fillRR(c, RectF(px(col) + 4f * u, py(r) + 4f * u, px(col + 1) - 4f * u, py(r + 1) - 4f * u), 6f * u, al(colour, 0.55f))
        textC(c, if (tbl.room || o > 1 || tbl.pass) "$o" else "★", px(col) + cell / 2f, py(r) + cell / 2f, cell * 0.34f, if (tbLum(board[0]) > 0.5f) 0xFF202020.toInt() else 0xFFFFFFFF.toInt(), true)
    }
    val last = if (v.isNull("last")) -1 else v.optInt("last")
    val h = n * (n - 1)
    val mine = tbMyTurn()
    val idle = al(if (tbLum(board[0]) > 0.5f) 0xFF6D5A40.toInt() else 0xFFB8B8E0.toInt(), 0.25f)
    for (i in 0 until 2 * h) {
        val flat = i < h
        val r = if (flat) i / (n - 1) else (i - h) / n
        val col = if (flat) i % (n - 1) else (i - h) % n
        val x1 = px(col)
        val y1 = py(r)
        val x2 = if (flat) px(col + 1) else x1
        val y2 = if (flat) y1 else py(r + 1)
        val o = lines.optInt(i)
        if (o != 0) {
            if (i == last) tbLine(c, x1, y1, x2, y2, 11f * u, al(hi, 0.6f))
            tbLine(c, x1, y1, x2, y2, 6f * u, tbSeatColor(o - 1))
        } else {
            tbLine(c, x1, y1, x2, y2, 3f * u, idle)
            if (mine) {
                val mx = (x1 + x2) / 2f
                val my = (y1 + y2) / 2f
                val half = cell * 0.34f
                addHit(RectF(mx - half, my - half, mx + half, my + half)) { tbAct(gJo("t" to "line", "i" to i)) }
            }
        }
    }
    for (r in 0 until n) for (col in 0 until n) circle(c, px(col), py(r), 6f * u, board[1])
}

private val MEM_EMOJI = listOf(
    "🍎", "🍌", "🍇", "🍉", "🍓", "🥭", "🍍", "🥥", "🐶", "🐱", "🦁", "🐘", "🦚", "🐢", "🦋", "🐬",
    "🌻", "🌵", "🍄", "⭐", "🌙", "⚡", "🔥", "❄", "🚗", "🚀", "⛵", "🎈", "🎸", "⚽", "🔔", "🔑",
)
private val MEM_SHAPES = listOf("●", "■", "▲", "◆", "★", "♥", "♣", "✚")
private val MEM_COLORS = intArrayOf(0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF2E9D48.toInt(), 0xFF8E24AA.toInt())

private fun GameView.tbDrawMemory(c: Canvas, br: RectF, v: JSONObject) {
    val n = v.optInt("n", 4)
    val cards = v.optJSONArray("cards") ?: return
    val owner = v.optJSONArray("owner") ?: return
    val mode = v.optString("mode")
    val missed = tbInts(v.optJSONArray("missed"))
    val back = tbCos(0)
    val table = tbCos(1)
    val hi = if (tbEquipped("memory", 2) == 0) theme.accent else tbCos(2)[0]
    fillRR(c, br, 14f * u, table[1])
    val cell = br.width() / n
    val gap = cell * 0.06f
    val canFlip = tbMyTurn() && !v.optBoolean("study")
    for (i in 0 until n * n) {
        val x = br.left + (i % n) * cell
        val y = br.top + (i / n) * cell
        val r = RectF(x + gap, y + gap, x + cell - gap, y + cell - gap)
        val face = cards.optInt(i, -1)
        val own = owner.optInt(i)
        if (face < 0) {
            fillRR(c, r, cell * 0.14f, back[0])
            strokeRR(c, r, cell * 0.14f, back[1], 2f * u)
            circle(c, r.centerX(), r.centerY(), cell * 0.12f, back[1])
        } else {
            fillRR(c, r, cell * 0.14f, if (own != 0) 0xFFDDEFD9.toInt() else 0xFFFFFDF6.toInt())
            val size = cell * 0.5f
            when (mode) {
                "shapes" -> textC(c, MEM_SHAPES[face % 8], r.centerX(), r.centerY(), size, MEM_COLORS[(face / 8) % 4], true)
                "numbers" -> textC(c, "${face + 1}", r.centerX(), r.centerY(), size * 0.85f, 0xFF202030.toInt(), true)
                else -> textC(c, MEM_EMOJI[face % MEM_EMOJI.size], r.centerX(), r.centerY(), size, 0xFF202030.toInt())
            }
            if (own != 0 && v.optInt("seats") > 1) strokeRR(c, r, cell * 0.14f, tbSeatColor(own - 1), 3f * u)
            if (i in missed) strokeRR(c, r, cell * 0.14f, hi, 3f * u)
        }
        // a card from the last miss may be picked again
        if (canFlip && own == 0 && (face < 0 || i in missed)) addHit(r) { tbAct(gJo("t" to "flip", "i" to i)) }
    }
}

private fun GameView.tbPieceColor(seat: Int): Int {
    if (tbEquipped("checkers", 0) == 0) return if (seat == 0) 0xFFD84335.toInt() else 0xFF2B2B33.toInt()
    val cs = tbCos(0)
    return if (seat == 0) cs[0] else mix(cs[1], Color.BLACK, 0.45f)
}

private fun GameView.tbDrawCheckers(c: Canvas, br: RectF, v: JSONObject) {
    val tb = tbl
    val n = v.optInt("n", 8)
    val board = v.optJSONArray("board") ?: return
    val theme2 = tbCos(1)
    val light = theme2[0]
    val dark = if (tbEquipped("checkers", 1) == 0) 0xFF8A5A3C.toInt() else mix(theme2[1], Color.BLACK, 0.25f)
    val hi = if (tbEquipped("checkers", 2) == 0) theme.accent else tbCos(2)[0]
    val flip = tbViewSeat() == 1
    val cell = br.width() / n
    val mine = tbMyTurn()
    val movesA = v.optJSONArray("moves")
    val moves = ArrayList<IntArray>()
    if (movesA != null) for (i in 0 until movesA.length()) movesA.optJSONArray(i)?.let { moves.add(intArrayOf(it.optInt(0), it.optInt(1))) }
    if (!v.isNull("locked")) tb.pickIdx = v.optInt("locked")
    if (!mine || moves.none { it[0] == tb.pickIdx }) tb.pickIdx = -1
    val last = tbInts(v.optJSONArray("last"))
    val pulse = 0.5f + 0.5f * sin(t / 200f)
    for (i in 0 until n * n) {
        val row = i / n
        val col = i % n
        val vr = if (flip) n - 1 - row else row
        val vc = if (flip) n - 1 - col else col
        val r = RectF(br.left + vc * cell, br.top + vr * cell, br.left + (vc + 1) * cell, br.top + (vr + 1) * cell)
        fillRR(c, r, 0f, if ((row + col) % 2 == 1) dark else light)
        if (i in last) fillRR(c, r, 0f, al(hi, 0.3f))
        if (i == tb.pickIdx) fillRR(c, r, 0f, al(hi, 0.6f))
        val p = board.optInt(i)
        val x = r.centerX()
        val y = r.centerY()
        if (p != 0) {
            val seat = if (p <= 2) 0 else 1
            tbStone(c, x, y, cell * 0.39f, tbPieceColor(seat))
            circle(c, x, y, cell * 0.22f, al(Color.WHITE, 0.16f))
            if (p == 2 || p == 4) textC(c, "♛", x, y, cell * 0.46f, 0xFFFFD54F.toInt(), true)
            if (mine && moves.any { it[0] == i }) {
                circle(c, x, y + cell * 0.41f, cell * 0.06f, al(hi, 0.6f + 0.4f * pulse))
                addHit(r) { tb.pickIdx = i }
            }
        } else if (tb.pickIdx >= 0 && moves.any { it[0] == tb.pickIdx && it[1] == i }) {
            circle(c, x, y, cell * (0.16f + 0.05f * pulse), al(hi, 0.85f))
            val from = tb.pickIdx
            addHit(r) { tb.pickIdx = -1; tbAct(gJo("t" to "move", "from" to from, "to" to i)) }
        }
    }
    strokeRR(c, br, 3f * u, theme2[1], 3f * u)
}

/** Turn timer bar, undo / swap buttons and a status line. */
private fun GameView.tbDrawGridPanel(c: Canvas, y0: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    var y = y0
    val limit = tbTimerLimit()
    if (limit > 0 && !tb.over) {
        val left = (1f - (t - tb.turnAt) / (limit * 1000f)).coerceIn(0f, 1f)
        val bar = RectF(16f * u, y, w - 16f * u, y + 7f * u)
        fillRR(c, bar, 4f * u, al(th.divider, 0.4f))
        fillRR(c, RectF(bar.left, bar.top, bar.left + bar.width() * left, bar.bottom), 4f * u, if (left < 0.3f) 0xFFE53935.toInt() else th.accent)
        y += 14f * u
    }
    val buttons = ArrayList<Pair<String, JSONObject>>()
    if (v.optBoolean("study") && tbMyTurn()) {
        // study time ends by itself, or earlier with the button
        val peek = tbCfg("memory").peek
        if (peek > 0 && t - tb.turnAt > peek * 1000L) tbAct(gJo("t" to "hide"))
        buttons.add("▶  Start now" to gJo("t" to "hide"))
    }
    if (tb.game == "memory" && v.optInt("seats") == 1 && !tb.over) textC(c, "Tries: ${v.optInt("moves")}", w / 2f, y + 36f * u, 14f * u, th.text, true)
    if (v.optBoolean("can_swap") && tbMyTurn()) buttons.add("⇄ Take black" to gJo("t" to "swap"))
    if (v.optBoolean("can_undo") && tbMyTurn()) buttons.add("↶ Undo" to gJo("t" to "undo"))
    if (buttons.isNotEmpty()) {
        val bw = (w - 32f * u - 8f * u * (buttons.size - 1)) / buttons.size
        for ((i, b) in buttons.withIndex()) {
            val r = RectF(16f * u + i * (bw + 8f * u), y, 16f * u + i * (bw + 8f * u) + bw, y + 42f * u)
            button(c, r, b.first, th.surfaceBg, th.text, true, 14f * u) { tbAct(b.second) }
            strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
        }
        y += 50f * u
    }
    val line = when {
        tb.over -> ""
        tb.spectator -> "Watching…"
        tbMyTurn() -> "Your turn — tap the board"
        tb.turn >= 0 -> tbName(tb.turn) + " is thinking…"
        else -> ""
    }
    textC(c, line, w / 2f, y + 14f * u, 13f * u, th.muted)
}

/** Seconds per turn of the running local match (0 = no limit). */
fun GameView.tbTimerLimit(): Int = if (tbl.game in TB_GRID && !tbl.room && tbl.view?.optBoolean("study") != true && (tbl.view?.optInt("seats") ?: 2) > 1) tbCfg(tbl.game).timer else 0
