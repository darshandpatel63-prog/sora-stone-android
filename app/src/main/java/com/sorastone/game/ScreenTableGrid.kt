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

val TB_GRID = setOf("gomoku", "dots", "memory", "checkers", "mancala", "sudoku", "wordsearch", "carrom", "hockey", "pool", "sumo", "sumocarrom", "golf")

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
    "mancala" -> listOf("kalah" to "Kalah", "pallanguzhi" to "Pallanguzhi")
    "sudoku" -> listOf("easy" to "Easy", "medium" to "Medium", "hard" to "Hard", "expert" to "Expert")
    "wordsearch" -> listOf("easy" to "Easy", "medium" to "Medium", "hard" to "Hard")
    "carrom" -> listOf("classic" to "Classic", "freestyle" to "Freestyle", "practice" to "Practice")
    "hockey" -> listOf("classic" to "Classic", "speed" to "Speed")
    "pool" -> listOf("eight" to "8-Ball", "nine" to "9-Ball", "snooker" to "Snooker", "sixred" to "Six-red")
    "sumo" -> listOf("circle" to "Ring", "square" to "Square")
    "sumocarrom" -> listOf("classic" to "Classic")
    "golf" -> listOf("classic" to "Classic")
    else -> emptyList()
}

fun tbDefaultMode(g: String): String = if (g == "isto") "ashta" else tbGridModes(g).firstOrNull()?.first ?: "classic"

fun tbDefaultSize(g: String): Int = when (g) { "golf" -> 9; "sumocarrom" -> 6; "carrom" -> 1; "pool" -> 1; "sumo" -> 4; "hockey" -> 7; "sudoku" -> 9; "wordsearch" -> 10; "gomoku" -> 15; "dots" -> 5; else -> 4 }

/** Size / option chips of the menu; returns the y below them. */
fun GameView.tbGridMenu(c: Canvas, y0: Float, g: String, cf: TCfg): Float {
    var y = y0
    if (g == "sudoku") return tbSudokuMenu(c, y, cf)
    if (g == "wordsearch") return tbWordsMenu(c, y, cf)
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
    if (g == "mancala") {
        y = tbSection(c, y, "Seeds in each pit")
        y = tbChips(c, y, listOf("3", "4", "5", "6"), (cf.seeds - 3).coerceIn(0, 3)) { cf.seeds = it + 3 }
    }
    if (g == "pool") {
        y = tbSection(c, y, "Match")
        val best = listOf(1, 3, 5)
        y = tbChips(c, y, listOf("1 frame", "Best of 3", "Best of 5"), max(0, best.indexOf(cf.boards))) { cf.boards = best[it] }
        y = tbToggle(c, y, "Long aim guide", cf.guide) { cf.guide = !cf.guide }
    }
    if (g == "carrom" && cf.mode == "classic") {
        y = tbSection(c, y, "Match")
        val goals = listOf(1 to 0, 3 to 0, 5 to 0, 1 to 25)
        y = tbChips(c, y, listOf("1 board", "3 boards", "5 boards", "25 pts"), max(0, goals.indexOf(cf.boards to cf.points))) { cf.boards = goals[it].first; cf.points = goals[it].second }
        y = tbToggle(c, y, "Queen needs a cover", cf.queen) { cf.queen = !cf.queen }
    }
    if (g == "carrom") y = tbToggle(c, y, "Long aim guide", cf.guide) { cf.guide = !cf.guide }
    if (g == "sumocarrom") {
        y = tbSection(c, y, "Coins each")
        val each = listOf(4, 6, 9)
        y = tbChips(c, y, listOf("4", "6", "9"), max(0, each.indexOf(cf.perSeat))) { cf.perSeat = each[it] }
        y = tbSection(c, y, "Board shrinks")
        y = tbChips(c, y, listOf("Slow", "Normal", "Fast"), cf.shrinkStep - 1) { cf.shrinkStep = it + 1 }
        y = tbSection(c, y, "Shots in one turn (knock-off = go again)")
        y = tbChips(c, y, listOf("1", "2", "3"), cf.chain - 1) { cf.chain = it + 1 }
        y = tbToggle(c, y, "Long aim guide", cf.guide) { cf.guide = !cf.guide }
    }
    if (g == "golf") {
        y = tbSection(c, y, "Holes")
        val holes = if (cf.seats == 1) listOf(3, 9, 18, 0) else listOf(3, 9, 18)
        y = tbChips(c, y, holes.map { if (it == 0) "Endless" else "$it" }, max(0, holes.indexOf(cf.holes))) { cf.holes = holes[it] }
        y = tbSection(c, y, "Strokes allowed per hole")
        val limits = listOf(5, 8, 12)
        y = tbChips(c, y, listOf("5", "8", "12"), max(0, limits.indexOf(cf.strokeLimit))) { cf.strokeLimit = limits[it] }
        y = tbSection(c, y, "Gravity")
        y = tbChips(c, y, listOf("Low", "Normal", "High"), cf.pull - 1) { cf.pull = it + 1 }
        y = tbToggle(c, y, "Long path preview", cf.guide) { cf.guide = !cf.guide }
        y = tbToggle(c, y, "Daily course (same for everybody today)", cf.daily) { cf.daily = !cf.daily }
    }
    // Air Hockey is real time: a goal target instead of a turn timer
    if (g == "hockey") {
        y = tbSection(c, y, "Goals to win")
        val goals = listOf(5, 7, 11)
        return tbChips(c, y, listOf("5", "7", "11"), goals.indexOf(if (cf.points in goals) cf.points else 7)) { cf.points = goals[it] }
    }
    // real time too: lives, a match clock and the ring itself
    if (g == "sumo") {
        y = tbSection(c, y, "Lives")
        val lives = listOf(1, 3, 5)
        y = tbChips(c, y, listOf("1", "3", "5"), max(0, lives.indexOf(cf.lives))) { cf.lives = lives[it] }
        y = tbSection(c, y, "Match clock")
        val mins = listOf(1, 2, 3)
        y = tbChips(c, y, listOf("1 min", "2 min", "3 min"), mins.indexOf(if (cf.minutes in mins) cf.minutes else 2)) { cf.minutes = mins[it] }
        y = tbToggle(c, y, "Shrinking ring", cf.shrink) { cf.shrink = !cf.shrink }
        return tbToggle(c, y, "Power-ups", cf.power) { cf.power = !cf.power }
    }
    y = tbSection(c, y, "Turn timer")
    val secs = listOf(0, 10, 20, 30)
    y = tbChips(c, y, listOf("Off", "10 s", "20 s", "30 s"), max(0, secs.indexOf(cf.timer))) { cf.timer = secs[it] }
    if (g == "gomoku" || g == "checkers") y = tbToggle(c, y, "Allow undo (a win then pays only 1 🎲)", cf.undo) { cf.undo = !cf.undo }
    return y
}

fun tbGridOptions(g: String, cf: TCfg, op: JSONObject) {
    if (g == "mancala") op.put("seeds", cf.seeds)
    if (g == "golf") {
        op.put("holes", if (cf.seats > 1 && cf.holes == 0) 9 else cf.holes)
        op.put("limit", cf.strokeLimit)
        op.put("gravity", cf.pull)
        op.put("guide", cf.guide)
        op.put("daily", cf.daily)
    }
    if (g == "sumocarrom") {
        op.put("coins", cf.perSeat)
        op.put("shrink", cf.shrinkStep)
        op.put("shots", cf.chain)
        op.put("guide", cf.guide)
    }
    if (g == "carrom") {
        op.put("boards", cf.boards)
        op.put("points", cf.points)
        op.put("queen", cf.queen)
        op.put("guide", cf.guide)
    }
    if (g == "pool") {
        op.put("boards", cf.boards)
        op.put("guide", cf.guide)
    }
    if (g == "hockey") {
        op.put("points", if (cf.points in listOf(5, 7, 11)) cf.points else 7)
        op.put("bot", if (cf.pass) 0 else cf.level)
    }
    if (g == "sumo") {
        op.put("lives", cf.lives)
        op.put("time", if (cf.minutes in 1..3) cf.minutes * 60 else 120)
        op.put("shrink", cf.shrink)
        op.put("power", cf.power)
        op.put("humans", if (cf.pass) 2 else 1)
        op.put("bot", cf.level)
    }
    if (g == "sudoku") {
        op.put("size", cf.size)
        op.put("limit", cf.limit)
        op.put("check", cf.check)
        op.put("daily", cf.daily)
    }
    if (g == "wordsearch") {
        op.put("size", cf.size)
        op.put("theme", cf.theme)
        op.put("lang", cf.lang)
    }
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
    if (tbl.game == "sumo") return SUMO_COLORS[seat.coerceIn(0, 7)]
    return TB_SEAT6[seat.coerceIn(0, 5)]
}

fun GameView.tbGridInfo(v: JSONObject, seat: Int): String = when (tbl.game) {
    "gomoku" -> if (tbAi(v.optJSONArray("colour"), seat, seat + 1) == 1) "Black" else "White"
    "dots" -> "🔲 ${tbAi(v.optJSONArray("scores"), seat, 0)}"
    "memory" -> "🃏 ${tbAi(v.optJSONArray("scores"), seat, 0)}"
    "checkers" -> "⚫ ${tbAi(v.optJSONArray("counts"), seat, 0)} left"
    "sudoku" -> "✔ ${tbAi(v.optJSONArray("filled"), seat, 0)}/${v.optInt("total")}" + (if (tbAb(v.optJSONArray("out"), seat)) " · out" else "")
    "wordsearch" -> "✔ ${tbAi(v.optJSONArray("filled"), seat, 0)}/${v.optInt("total")}" + (if (tbAb(v.optJSONArray("out"), seat)) " · out" else "")
    "carrom" -> if (v.optString("mode") == "classic") {
        val side = seat % 2
        (if (side == 0) "⚪" else "⚫") + " ${tbAi(v.optJSONArray("left"), side, 0)} left" + (if (v.optInt("need") > 1 && v.optInt("target") == 0) " · 🏆${tbAi(v.optJSONArray("boards"), side, 0)}" else "")
    } else "${tbAi(v.optJSONArray("points"), seat, 0)} pts"
    "pool" -> {
        val side = seat % 2
        val frames = if (v.optInt("best") > 1) " · 🏆${tbAi(v.optJSONArray("frames"), side, 0)}" else ""
        when (v.optString("mode")) {
            "snooker", "sixred" -> "${tbAi(v.optJSONArray("score"), side, 0)} pts$frames"
            "eight" -> (if (v.isNull("solids")) "open" else if (v.optInt("solids") == side) "solids" else "stripes") + frames
            else -> "9-Ball$frames"
        }
    }
    "sumocarrom" -> "🔴 ${tbAi(v.optJSONArray("left"), seat, 0)} · 💥${tbAi(v.optJSONArray("knocked"), seat, 0)}"
    "golf" -> "⛳ ${tbAi(v.optJSONArray("total"), seat, 0)}" + (if (tbAb(v.optJSONArray("out"), seat)) " ✔" else if (v.optBoolean("race")) " · H${(v.optJSONArray("balls")?.optJSONArray(seat)?.optInt(2) ?: 0) + 1}" else "")
    "sumo" -> {
        val f = v.optJSONArray("f")?.optJSONArray(seat)
        if (f == null) "" else "♥${f.optInt(2)} 💥${f.optInt(5)}"
    }
    "hockey" -> "🥅 ${tbAi(v.optJSONArray("score"), seat, 0)}"
    "mancala" -> "🌰 ${tbAi(v.optJSONArray("pits"), v.optInt("m") + seat * (v.optInt("m") + 1), 0)}"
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

fun GameView.tbStone(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
    circle(c, x + r * 0.1f, y + r * 0.16f, r, Color.argb(80, 0, 0, 0))
    circle(c, x, y, r, mix(color, Color.BLACK, 0.3f))
    circle(c, x - r * 0.05f, y - r * 0.06f, r * 0.9f, color)
    circle(c, x - r * 0.3f, y - r * 0.34f, r * 0.24f, al(Color.WHITE, 0.45f))
}

fun GameView.tbDrawGridGame(c: Canvas, top: Float) {
    val v = tbl.view ?: return
    if (tbl.game == "sudoku") {
        tbDrawSudoku(c, top, v)
        return
    }
    if (tbl.game == "hockey") {
        tbDrawHockey(c, top)
        return
    }
    if (tbl.game == "sumo") {
        tbDrawSumo(c, top)
        return
    }
    if (tbl.game == "carrom") {
        tbDrawCarrom(c, top, v)
        return
    }
    if (tbl.game == "sumocarrom") {
        tbDrawSumoCarrom(c, top, v)
        return
    }
    if (tbl.game == "golf") {
        tbDrawGolf(c, top, v)
        return
    }
    if (tbl.game == "pool") {
        tbDrawPool(c, top, v)
        return
    }
    if (tbl.game == "wordsearch") {
        tbDrawWords(c, top, v)
        return
    }
    val bottomH = 118f * u
    val side = max(180f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    val br = RectF((w - side) / 2f, top, (w + side) / 2f, top + side)
    val below = br.bottom
    when (tbl.game) {
        "gomoku" -> tbDrawGomoku(c, br, v)
        "dots" -> tbDrawDots(c, br, v)
        "mancala" -> tbDrawMancala(c, br, v)
        "checkers" -> tbDrawCheckers(c, br, v)
        "memory" -> tbDrawMemory(c, br, v)
    }
    tbDrawGridPanel(c, below + 8f * u, v)
}

private fun GameView.tbDrawGomoku(c: Canvas, br: RectF, v: JSONObject) {
    val tb = tbl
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
            val born = tbFx(i, FX_BORN)?.second
            tbStone(c, x, y, cell * 0.43f * (born?.let { fxDrop(it) } ?: 1f), tbStoneColor(s))
            if (i == last) circle(c, x, y, cell * 0.12f, hi)
        } else if (mine) {
            addHit(RectF(x - cell / 2f, y - cell / 2f, x + cell / 2f, y + cell / 2f)) { tbAct(gJo("t" to "place", "i" to i)) }
        }
    }
    for (f in tb.fx.toList()) {
        val x = br.left + (f.cell % n + 0.5f) * cell
        val y = br.top + (f.cell / n + 0.5f) * cell
        tbFx(f.cell, FX_BORN)?.let { if (f.kind == FX_BORN) tbBurst(c, x, y, cell * 0.7f, hi, it.second, f.cell) }
        tbFx(f.cell, FX_GONE)?.let { if (f.kind == FX_GONE) { tbStone(c, x, y, cell * 0.43f * (1f - it.second), tbStoneColor(f.piece)); tbBurst(c, x, y, cell, hi, it.second, f.cell) } }
    }
    tb.hint?.let { a -> if (a.optString("t") == "place") tbHintRing(c, br.left + (a.optInt("i") % n + 0.5f) * cell, br.top + (a.optInt("i") / n + 0.5f) * cell, cell * 0.46f) }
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
        val grow = tbFx(b, FX_BOX)?.second?.let { min(1f, it * 2.5f) } ?: 1f
        val inset = 4f * u + (1f - grow) * cell * 0.4f
        fillRR(c, RectF(px(col) + inset, py(r) + inset, px(col + 1) - inset, py(r + 1) - inset), 6f * u, al(colour, 0.55f))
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
            // a new line grows out from its middle
            val k = tbFx(i, FX_LINE)?.second ?: 1f
            val mx = (x1 + x2) / 2f
            val my = (y1 + y2) / 2f
            if (i == last) tbLine(c, mx + (x1 - mx) * k, my + (y1 - my) * k, mx + (x2 - mx) * k, my + (y2 - my) * k, 11f * u, al(hi, 0.6f))
            tbLine(c, mx + (x1 - mx) * k, my + (y1 - my) * k, mx + (x2 - mx) * k, my + (y2 - my) * k, 6f * u, tbSeatColor(o - 1))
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
    for (b in 0 until (n - 1) * (n - 1)) tbFx(b, FX_BOX)?.let { tbBurst(c, px(b % (n - 1)) + cell / 2f, py(b / (n - 1)) + cell / 2f, cell * 0.55f, tbSeatColor(boxes.optInt(b) - 1), it.second, b) }
    tbl.hint?.let { a ->
        if (a.optString("t") == "line") {
            val i = a.optInt("i")
            val flat = i < h
            val r = if (flat) i / (n - 1) else (i - h) / n
            val col = if (flat) i % (n - 1) else (i - h) % n
            val x2 = if (flat) px(col + 1) else px(col)
            val y2 = if (flat) py(r) else py(r + 1)
            tbLine(c, px(col), py(r), x2, y2, 8f * u, al(0xFFFFD54F.toInt(), 0.55f + 0.45f * sin(t / 140f)))
        }
    }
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
        val flip = tbFx(i, FX_FLIP)?.second
        if (flip != null) {
            c.save()
            c.scale(0.12f + 0.88f * flip, 1f, r.centerX(), r.centerY())
        }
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
        if (flip != null) c.restore()
        // a card from the last miss may be picked again
        if (canFlip && own == 0 && (face < 0 || i in missed)) addHit(r) { tbAct(gJo("t" to "flip", "i" to i)) }
    }
    for (i in 0 until n * n) tbFx(i, FX_MATCH)?.let { tbBurst(c, br.left + (i % n + 0.5f) * cell, br.top + (i / n + 0.5f) * cell, cell * 0.55f, hi, it.second, i) }
    tbl.hint?.let { a ->
        val i = a.optInt("i", -1)
        if (a.optString("t") == "flip" && i >= 0) tbHintRing(c, br.left + (i % n + 0.5f) * cell, br.top + (i / n + 0.5f) * cell, cell * 0.42f)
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
    // screen centre of a board square (seat 1 sees the board turned round)
    fun cx(i: Int) = br.left + ((if (flip) n - 1 - i % n else i % n) + 0.5f) * cell
    fun cy(i: Int) = br.top + ((if (flip) n - 1 - i / n else i / n) + 0.5f) * cell
    fun piece(p: Int, x: Float, y: Float, size: Float) {
        tbStone(c, x, y, cell * 0.39f * size, tbPieceColor(if (p <= 2) 0 else 1))
        circle(c, x, y, cell * 0.22f * size, al(Color.WHITE, 0.16f))
        if (p == 2 || p == 4) textC(c, "♛", x, y, cell * 0.46f * size, 0xFFFFD54F.toInt(), true)
    }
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
            // a moving piece is drawn after all squares, so nothing covers it
            if (tbFx(i, FX_SLIDE) == null) piece(p, x, y, tbFx(i, FX_BORN)?.second?.let { fxDrop(it) } ?: 1f)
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
    for (f in tb.fx.toList()) {
        if (f.cell >= n * n) continue
        if (f.kind == FX_GONE) tbFx(f.cell, FX_GONE)?.let {
            piece(f.piece, cx(f.cell), cy(f.cell), 1f - it.second)
            tbBurst(c, cx(f.cell), cy(f.cell), cell * 0.75f, tbPieceColor(if (f.piece <= 2) 0 else 1), it.second, f.cell)
        }
        if (f.kind == FX_SLIDE) tbFx(f.cell, FX_SLIDE)?.let {
            val k = it.second * it.second * (3f - 2f * it.second)
            val lift = sin(k * Math.PI.toFloat()) * cell * 0.45f
            piece(board.optInt(f.cell), cx(f.from) + (cx(f.cell) - cx(f.from)) * k, cy(f.from) + (cy(f.cell) - cy(f.from)) * k - lift, 1f + lift / cell * 0.3f)
        }
    }
    tb.hint?.let { a ->
        if (a.optString("t") == "move") {
            tbHintRing(c, cx(a.optInt("from")), cy(a.optInt("from")), cell * 0.44f)
            tbHintRing(c, cx(a.optInt("to")), cy(a.optInt("to")), cell * 0.3f)
        }
    }
}

const val SOW_STEP_MS = 130L

private fun GameView.tbDrawMancala(c: Canvas, br: RectF, v: JSONObject) {
    val tb = tbl
    val m = v.optInt("m", 6)
    val now = v.optJSONArray("pits") ?: return
    val wood = tbCos(1)
    val seedCol = tbCos(0)
    val hi = if (tbEquipped("mancala", 2) == 0) theme.accent else tbCos(2)[0]
    // replay the last move seed by seed
    var pits = tbInts(now)
    var hot = -1
    val start = tb.sowStart
    val ops = tb.sowOps
    if (start != null && ops != null && t < tb.sowAt + ops.length() * SOW_STEP_MS) {
        val shown = start.toIntArray()
        val k = ((t - tb.sowAt) / SOW_STEP_MS).toInt().coerceIn(0, ops.length() - 1)
        for (i in 0..k) {
            val op = ops.optJSONArray(i) ?: continue
            val at = op.optInt(0)
            if (at in shown.indices) { shown[at] += op.optInt(1); hot = at }
        }
        pits = shown.toList()
    }
    val animating = hot >= 0
    val me = if (tbViewSeat() == 1) 1 else 0
    // portrait board: my pits on the right going up, my store on top
    fillRR(c, br, 30f * u, if (tbEquipped("mancala", 1) == 0) 0xFFA9743F.toInt() else wood[0])
    strokeRR(c, br, 30f * u, if (tbEquipped("mancala", 1) == 0) 0xFF6B4320.toInt() else wood[1], 4f * u)
    val storeH = br.height() * 0.12f
    val rowH = (br.height() - storeH * 2f - 16f * u) / m
    val colW = br.width() * 0.34f
    fun seeds(x: Float, y: Float, rad: Float, count: Int) {
        val shown = min(count, 14)
        for (s in 0 until shown) {
            val a = s * 2.39996f
            val d = rad * 0.7f * kotlin.math.sqrt((s + 0.5f) / 14f)
            val col = if (tbEquipped("mancala", 0) == 0) (if (s % 2 == 0) 0xFFFFE0A3.toInt() else 0xFFE76F51.toInt()) else seedCol[s % 2]
            circle(c, x + kotlin.math.cos(a) * d, y + kotlin.math.sin(a) * d, rad * 0.17f, col)
        }
    }
    fun pit(index: Int, x: Float, y: Float, rad: Float) {
        circle(c, x, y, rad, Color.argb(120, 40, 20, 5))
        if (index == hot) circle(c, x, y, rad, al(hi, 0.55f))
        val count = pits.getOrElse(index) { 0 }
        seeds(x, y, rad, count)
        textC(c, "$count", x, y, rad * 0.62f, Color.WHITE, true)
        if (index == hot) tbBurst(c, x, y, rad * 0.55f, hi, ((t - tb.sowAt) % SOW_STEP_MS).toFloat() / SOW_STEP_MS, index)
        tbFx(index, FX_GONE)?.let { tbBurst(c, x, y, rad * 1.3f, 0xFFFF7043.toInt(), it.second, index) }
        val h = tb.hint
        if (h != null && h.optString("t") == "sow" && index == me * (m + 1) + h.optInt("pit")) tbHintRing(c, x, y, rad * 1.05f)
    }
    val rad = min(rowH * 0.44f, colW * 0.42f)
    val mine = tbMyTurn() && !animating
    for (k in 0 until m) {
        // my pit k (bottom to top) and the opponent's pit facing it
        val y = br.bottom - storeH - 8f * u - rowH * (k + 0.5f)
        val own = me * (m + 1) + k
        val xr = br.centerX() + colW * 0.6f
        pit(own, xr, y, rad)
        val across = (1 - me) * (m + 1) + (m - 1 - k)
        pit(across, br.centerX() - colW * 0.6f, y, rad)
        if (mine && pits.getOrElse(own) { 0 } > 0) {
            strokeP.color = al(hi, 0.6f + 0.4f * sin(t / 200f))
            strokeP.strokeWidth = 2.5f * u
            c.drawCircle(xr, y, rad, strokeP)
            addHit(RectF(xr - rad, y - rowH / 2f, xr + rad, y + rowH / 2f)) { tbAct(gJo("t" to "sow", "pit" to k)) }
        }
    }
    for ((seat, top) in listOf(me to br.top + 6f * u, (1 - me) to br.bottom - storeH - 2f * u)) {
        val index = m + seat * (m + 1)
        val r = RectF(br.left + br.width() * 0.2f, top, br.right - br.width() * 0.2f, top + storeH - 4f * u)
        fillRR(c, r, r.height() / 2f, if (index == hot) al(hi, 0.7f) else Color.argb(130, 40, 20, 5))
        textC(c, "${tbName(seat)}: ${pits.getOrElse(index) { 0 }}", r.centerX(), r.centerY(), 14f * u, Color.WHITE, true)
    }
}

/** Turn timer bar, undo / swap / hint buttons and a status line. */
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
    if (!tb.room && !tb.spectator && !tb.over && tbMyTurn() && !v.optBoolean("study")) {
        buttons.add(tbHintLabel(!tb.pass && !tb.hinted && v.optInt("seats") > 1) to gJo("t" to "hint"))
    }
    if (v.optBoolean("can_swap") && tbMyTurn()) buttons.add("⇄ Take black" to gJo("t" to "swap"))
    if (v.optBoolean("can_undo") && tbMyTurn()) buttons.add("↶ Undo" to gJo("t" to "undo"))
    if (buttons.isNotEmpty()) {
        val bw = (w - 32f * u - 8f * u * (buttons.size - 1)) / buttons.size
        for ((i, b) in buttons.withIndex()) {
            val r = RectF(16f * u + i * (bw + 8f * u), y, 16f * u + i * (bw + 8f * u) + bw, y + 42f * u)
            button(c, r, b.first, th.surfaceBg, th.text, true, fit(b.first, 14f * u, bw - 10f * u, true)) { if (b.second.optString("t") == "hint") tbHint() else tbAct(b.second) }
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
    val tries = if (tb.game == "memory" && v.optInt("seats") == 1 && !tb.over) "Tries: ${v.optInt("moves")}  ·  " else ""
    textC(c, tries + line, w / 2f, y + 14f * u, 13f * u, th.muted)
}

/** Offline matches only. Asks Rust for the expert move and marks it; the Rust side lowers the reward. */
fun GameView.tbHint() {
    val tb = tbl
    if (tb.room || tb.over || !tbMyTurn() || tb.hint != null) return
    if (tbHintsLeft() == 0) {
        cmd("request_ad", args("purpose" to "tb_hint"))
        return
    }
    val seat = tbViewSeat()
    val a = tbCall("tb_hint", "slot" to tb.slot, "seat" to seat, "vseat" to seat).optJSONObject("a")
    if (a == null) {
        tbToast("No hint right now")
        return
    }
    tb.hint = a
    tb.hinted = true
    if (a.optString("t") == "swap") tbToast("Hint: take black")
    if (a.optString("t") == "pass") tbToast("Hint: hand the turn back")
}

/** Hints still free in this match; at zero the button offers a rewarded ad. */
fun GameView.tbHintsLeft(): Int = tbl.hints

fun GameView.tbHintLabel(costsReward: Boolean): String {
    val n = tbHintsLeft()
    return when {
        n == 0 -> "💡 Hint ▶ ad"
        costsReward -> "💡 Hint $n (win 1🎲)"
        else -> "💡 Hint $n"
    }
}

/** Seconds per turn of the running local match (0 = no limit). */
fun GameView.tbTimerLimit(): Int {
    if (tbl.game !in TB_GRID || tbl.view?.optBoolean("race") == true || tbl.view?.optBoolean("study") == true || (tbl.view?.optInt("seats") ?: 2) <= 1) return 0
    return if (tbl.room) room.liveTimer else tbCfg(tbl.game).timer
}
