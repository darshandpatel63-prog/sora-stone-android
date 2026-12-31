package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

// Sudoku screen. Rules, the solution and the mistake count live in Rust (core/src/games/table/sudoku.rs).

private fun sJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

fun tbClock(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** Menu chips; returns the y below them. */
fun GameView.tbSudokuMenu(c: Canvas, y0: Float, cf: TCfg): Float {
    var y = tbSection(c, y0, "Grid")
    val sizes = listOf(4, 6, 9)
    y = tbChips(c, y, listOf("4×4 Kids", "6×6", "9×9"), max(0, sizes.indexOf(cf.size))) { cf.size = sizes[it] }
    y = tbSection(c, y, "Wrong numbers allowed")
    y = tbChips(c, y, listOf("3", "5", "No limit"), listOf(3, 5, 0).indexOf(cf.limit).coerceAtLeast(0)) { cf.limit = listOf(3, 5, 0)[it] }
    y = tbSection(c, y, "Time limit")
    val mins = listOf(0, 5, 10, 20)
    y = tbChips(c, y, listOf("Off", "5 min", "10 min", "20 min"), max(0, mins.indexOf(cf.minutes))) { cf.minutes = mins[it] }
    y = tbSection(c, y, "Hints per puzzle")
    y = tbChips(c, y, listOf("None", "3", "No limit"), listOf(0, 3, 99).indexOf(cf.hints).coerceAtLeast(0)) { cf.hints = listOf(0, 3, 99)[it] }
    y = tbToggle(c, y, "Show wrong numbers in red", cf.check) { cf.check = !cf.check }
    y = tbToggle(c, y, "Daily puzzle (same for everybody today)", cf.daily) { cf.daily = !cf.daily }
    return y
}

fun GameView.tbDrawSudoku(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val n = v.optInt("n", 9)
    val boxR = v.optInt("br", 3)
    val boxC = v.optInt("bc", 3)
    val cells = tbInts(v.optJSONArray("cells"))
    val given = tbInts(v.optJSONArray("given"))
    if (cells.size != n * n || given.size != n * n) return
    val notes = tbInts(v.optJSONArray("notes"))
    val wrong = tbInts(v.optJSONArray("wrong")).toSet()
    val bottomH = 138f * u
    val side = max(180f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    val br = RectF((w - side) / 2f, top, (w + side) / 2f, top + side)
    val board = tbCos(1)
    val plain = tbEquipped("sudoku", 1) == 0
    val paper = if (plain) 0xFFFDFBF5.toInt() else board[0]
    val lightPaper = tbLum(paper) > 0.5f
    val ink = if (lightPaper) 0xFF1B1B26.toInt() else 0xFFF4F4FF.toInt()
    val mineInk = if (tbEquipped("sudoku", 0) == 0) (if (lightPaper) 0xFF1565C0.toInt() else 0xFF90CAF9.toInt()) else tbCos(0)[1]
    val hi = if (tbEquipped("sudoku", 2) == 0) th.accent else tbCos(2)[0]
    val cell = br.width() / n
    val live = tbMyTurn()
    val sel = tb.pickIdx.takeIf { it in cells.indices } ?: -1
    val selDigit = if (sel >= 0) cells[sel] else 0
    fillRR(c, br, 8f * u, paper)
    for (i in 0 until n * n) {
        val row = i / n
        val col = i % n
        val r = RectF(br.left + col * cell, br.top + row * cell, br.left + (col + 1) * cell, br.top + (row + 1) * cell)
        if (sel >= 0) {
            val sameBox = row / boxR == sel / n / boxR && col / boxC == sel % n / boxC
            if (i == sel) fillRR(c, r, 0f, al(hi, 0.55f))
            else if (selDigit != 0 && cells[i] == selDigit) fillRR(c, r, 0f, al(hi, 0.32f))
            else if (row == sel / n || col == sel % n || sameBox) fillRR(c, r, 0f, al(hi, 0.13f))
        }
        val d = cells[i]
        if (d != 0) {
            val pop = tbFx(i, FX_BORN)?.second?.let { fxDrop(it) } ?: 1f
            val colour = if (i in wrong) 0xFFD32F2F.toInt() else if (given[i] != 0) ink else mineInk
            textC(c, "$d", r.centerX(), r.centerY(), cell * 0.62f * pop, colour, given[i] != 0)
        } else {
            val m = notes.getOrElse(i) { 0 }
            for (k in 0 until n) {
                if (m and (1 shl k) == 0) continue
                val nx = r.left + (k % boxC + 0.5f) * cell / boxC
                val ny = r.top + (k / boxC + 0.5f) * cell / boxR
                textC(c, "${k + 1}", nx, ny, cell / max(boxR, boxC) * 0.72f, al(ink, 0.65f))
            }
        }
        if (live) addHit(r) { tb.pickIdx = i }
    }
    for (k in 0..n) {
        val thickV = k % boxC == 0
        val thickH = k % boxR == 0
        tbLine(c, br.left + k * cell, br.top, br.left + k * cell, br.bottom, if (thickV) 2.6f * u else 0.8f * u, al(ink, if (thickV) 0.9f else 0.3f))
        tbLine(c, br.left, br.top + k * cell, br.right, br.top + k * cell, if (thickH) 2.6f * u else 0.8f * u, al(ink, if (thickH) 0.9f else 0.3f))
    }
    for (i in 0 until n * n) tbFx(i, FX_BORN)?.let { if (i !in wrong) tbBurst(c, br.left + (i % n + 0.5f) * cell, br.top + (i / n + 0.5f) * cell, cell * 0.55f, hi, it.second, i) }

    // local time limit: the puzzle ends for this player
    val elapsed = (if (tb.over) tb.overAt else t) - tb.startAt
    val minutes = if (tb.room) 0 else tbCfg("sudoku").minutes
    if (live && minutes > 0 && elapsed > minutes * 60_000L) {
        tbToast("Time is up")
        tbAct(sJo("t" to "giveup"))
    }

    val editable = live && sel >= 0 && given[sel] == 0
    var y = br.bottom + 8f * u
    val gap = 4f * u
    val dw = (w - 16f * u - gap * (n - 1)) / n
    for (d in 1..n) {
        val x = 8f * u + (d - 1) * (dw + gap)
        val r = RectF(x, y, x + dw, y + 46f * u)
        val done = cells.indices.count { cells[it] == d && it !in wrong } >= n
        button(c, r, "$d", th.surfaceBg, if (done) al(th.text, 0.3f) else th.text, editable, 20f * u) {
            val s = tb.pickIdx
            if (tb.noteMode && cells[s] == 0) tbAct(sJo("t" to "note", "i" to s, "d" to d))
            else tbAct(sJo("t" to "set", "i" to s, "d" to if (cells[s] == d) 0 else d))
        }
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
    }
    y += 54f * u
    val hints = v.optInt("hints")
    val tools = ArrayList<Triple<String, Boolean, () -> Unit>>()
    tools.add(Triple(if (tb.noteMode) "✏ Notes ON" else "✏ Notes", live) { tb.noteMode = !tb.noteMode })
    tools.add(Triple("⌫ Erase", editable && (cells[sel] != 0 || notes.getOrElse(sel) { 0 } != 0)) {
        val s = tb.pickIdx
        if (cells[s] != 0) tbAct(sJo("t" to "set", "i" to s, "d" to 0))
        else for (k in 0 until n) if (notes[s] and (1 shl k) != 0) tbAct(sJo("t" to "note", "i" to s, "d" to k + 1))
    })
    tools.add(Triple("↶ Undo", live) { tbAct(sJo("t" to "undo")) })
    tools.add(Triple("⚡ Auto", live) { tbAct(sJo("t" to "auto")) })
    if (!tb.room && tbCfg("sudoku").hints > 0) tools.add(Triple(if (hints > 9) "💡 Hint" else "💡 Hint $hints", live && hints > 0) {
        tbAct(sJo("t" to "hint", "i" to tb.pickIdx.coerceAtLeast(0)))
    })
    val tw = (w - 16f * u - gap * (tools.size - 1)) / tools.size
    for ((k, tool) in tools.withIndex()) {
        val x = 8f * u + k * (tw + gap)
        val r = RectF(x, y, x + tw, y + 40f * u)
        val on = k == 0 && tb.noteMode
        button(c, r, tool.first, if (on) th.accent else th.surfaceBg, if (!tool.second) al(th.text, 0.35f) else if (on) th.accentText else th.text, tool.second, fit(tool.first, 12.5f * u, tw - 6f * u, true), tool.third)
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
    }
    y += 48f * u
    val seat = tbViewSeat()
    val mistakes = if (seat >= 0) tbAi(v.optJSONArray("mistakes"), seat, 0) else 0
    val limit = v.optInt("limit")
    val info = when {
        tb.spectator -> "Watching…"
        !live && !tb.over -> "You are out. Waiting for the others…"
        v.optBoolean("full") && !tb.over -> "Full, but something is wrong"
        else -> "⏱ " + tbClock(elapsed) + (if (limit > 0) "  ·  ✖ $mistakes/$limit" else if (v.optBoolean("check")) "  ·  ✖ $mistakes" else "") + (if (v.optBoolean("daily")) "  ·  Daily" else "")
    }
    textC(c, info, w / 2f, y + 9f * u, 13f * u, th.muted)
}
