package com.sorastone.game

import android.graphics.Canvas
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

// Word-search screen. The grid and the word check live in Rust (core/src/games/table/wordsearch.rs).

private fun wJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

val WORD_THEMES = listOf("Animals", "Fruits", "Cities", "Tech")

/** Menu chips; returns the y below them. */
fun GameView.tbWordsMenu(c: Canvas, y0: Float, cf: TCfg): Float {
    var y = tbSection(c, y0, "Language")
    y = tbChips(c, y, listOf("ગુજરાતી", "English"), if (cf.lang == "en") 1 else 0) { cf.lang = if (it == 1) "en" else "gu" }
    y = tbSection(c, y, "Words about")
    y = tbChips(c, y, WORD_THEMES, cf.theme) { cf.theme = it }
    y = tbSection(c, y, "Grid")
    val sizes = listOf(8, 10, 12, 14)
    y = tbChips(c, y, sizes.map { "${it}×$it" }, max(0, sizes.indexOf(cf.size))) { cf.size = sizes[it] }
    y = tbSection(c, y, "Time limit")
    val mins = listOf(0, 5, 10, 20)
    y = tbChips(c, y, listOf("Off", "5 min", "10 min", "20 min"), max(0, mins.indexOf(cf.minutes))) { cf.minutes = mins[it] }
    y = tbSection(c, y, "Hints per puzzle")
    y = tbChips(c, y, listOf("None", "3", "No limit"), listOf(0, 3, 99).indexOf(cf.hints).coerceAtLeast(0)) { cf.hints = listOf(0, 3, 99)[it] }
    return y
}

private val FOUND_COLORS = intArrayOf(
    0xFFEF5350.toInt(), 0xFF42A5F5.toInt(), 0xFF66BB6A.toInt(), 0xFFFFA726.toInt(), 0xFFAB47BC.toInt(), 0xFF26C6DA.toInt(), 0xFFEC407A.toInt(),
)

fun GameView.tbDrawWords(c: Canvas, top: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val n = v.optInt("n", 10)
    val grid = v.optJSONArray("grid") ?: return
    val words = v.optJSONArray("words") ?: return
    if (grid.length() != n * n) return
    val rows = (words.length() + 2) / 3
    val bottomH = (rows * 20f + 74f) * u
    val side = max(180f * u, min(w - 12f * u, h - top - bottomH - 6f * u))
    val br = RectF((w - side) / 2f, top, (w + side) / 2f, top + side)
    val board = tbCos(1)
    val paper = if (tbEquipped("wordsearch", 1) == 0) 0xFFFDFBF5.toInt() else board[0]
    val ink = if (tbEquipped("wordsearch", 0) == 0) (if (tbLum(paper) > 0.5f) 0xFF1B1B26.toInt() else 0xFFF4F4FF.toInt()) else tbCos(0)[1]
    val hi = if (tbEquipped("wordsearch", 2) == 0) th.accent else tbCos(2)[0]
    val cell = br.width() / n
    val live = tbMyTurn()
    val first = tb.pickIdx.takeIf { it in 0 until n * n } ?: -1
    fun cx(i: Int) = br.left + (i % n + 0.5f) * cell
    fun cy(i: Int) = br.top + (i / n + 0.5f) * cell
    fillRR(c, br, 10f * u, paper)
    // found words: a coloured stroke under the letters
    for (k in 0 until words.length()) {
        val cells = tbInts(words.optJSONObject(k)?.optJSONArray("cells"))
        if (cells.isEmpty()) continue
        val a = cells.first()
        val b = cells.last()
        tbLine(c, cx(a), cy(a), cx(b), cy(b), cell * 0.74f, al(FOUND_COLORS[k % FOUND_COLORS.size], 0.45f))
    }
    for (i in tbInts(v.optJSONArray("hinted"))) tbHintRing(c, cx(i), cy(i), cell * 0.42f)
    if (first >= 0) circle(c, cx(first), cy(first), cell * 0.45f, al(hi, 0.6f))
    for (i in 0 until n * n) {
        // wide conjuncts shrink to stay inside their square
        val letter = grid.optString(i)
        textC(c, letter, cx(i), cy(i), fit(letter, cell * 0.52f, cell * 0.92f, true), ink, true)
        if (live) addHit(RectF(cx(i) - cell / 2f, cy(i) - cell / 2f, cx(i) + cell / 2f, cy(i) + cell / 2f)) {
            val from = tb.pickIdx
            val dr = kotlin.math.abs(i / n - from / n)
            val dc = kotlin.math.abs(i % n - from % n)
            if (from == i) tb.pickIdx = -1
            else if (from >= 0 && (dr == 0 || dc == 0 || dr == dc)) {
                tb.pickIdx = -1
                tbAct(wJo("t" to "find", "a" to from, "b" to i))
            } else tb.pickIdx = i
        }
    }
    // a burst along a word that was just found
    for (k in 0 until words.length()) tbFx(k, FX_MATCH)?.let { fx ->
        for (i in tbInts(words.optJSONObject(k)?.optJSONArray("cells"))) tbBurst(c, cx(i), cy(i), cell * 0.5f, FOUND_COLORS[k % FOUND_COLORS.size], fx.second, i)
    }

    val elapsed = (if (tb.over) tb.overAt else t) - tb.startAt
    val minutes = if (tb.room) 0 else tbCfg("wordsearch").minutes
    if (live && minutes > 0 && elapsed > minutes * 60_000L) {
        tbToast("Time is up")
        tbAct(wJo("t" to "giveup"))
    }

    var y = br.bottom + 10f * u
    val colW = (w - 16f * u) / 3f
    for (k in 0 until words.length()) {
        val o = words.optJSONObject(k) ?: continue
        val found = o.optBoolean("found")
        val word = o.optString("w")
        val x = 8f * u + (k % 3 + 0.5f) * colW
        val yy = y + (k / 3) * 20f * u + 8f * u
        val size = fit(word, 13f * u, colW - 8f * u, true)
        textC(c, if (found) "✔ $word" else word, x, yy, size, if (found) FOUND_COLORS[k % FOUND_COLORS.size] else th.text, true)
    }
    y += rows * 20f * u + 6f * u
    val hints = v.optInt("hints")
    if (!tb.room && !tb.over && tbCfg("wordsearch").hints > 0) {
        val r = RectF(w / 2f - 80f * u, y, w / 2f + 80f * u, y + 36f * u)
        button(c, r, if (hints > 9) "💡 Hint" else "💡 Hint ($hints)", th.surfaceBg, if (hints > 0) th.text else al(th.text, 0.35f), live && hints > 0, 13f * u) { tbAct(wJo("t" to "hint")) }
        strokeRR(c, r, 10f * u, th.surfaceBorder, 1.2f * u)
        y += 42f * u
    }
    val info = when {
        tb.spectator -> "Watching…"
        !live && !tb.over -> "You are out. Waiting for the others…"
        else -> "⏱ " + tbClock(elapsed) + "  ·  " + v.optString("theme") + (if (first >= 0) "  ·  now tap the last letter" else "")
    }
    textC(c, info, w / 2f, y + 9f * u, 12.5f * u, th.muted)
}
