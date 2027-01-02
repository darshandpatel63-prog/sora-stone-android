package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Play screen shared parts + Ludo / ISTO / Snakes & Ladders boards.

private fun pJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

fun GameView.tbLine(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, wd: Float, color: Int) {
    strokeP.color = color
    strokeP.strokeWidth = wd
    strokeP.strokeCap = Paint.Cap.ROUND
    c.drawLine(x1, y1, x2, y2, strokeP)
    strokeP.strokeCap = Paint.Cap.BUTT
}

fun GameView.tbMyTurn(): Boolean {
    val tb = tbl
    if (tb.over || tb.spectator) return false
    val v = tb.view
    // in a race everybody plays at once, until they are out
    if (v?.optBoolean("race") == true) return !tbAb(v.optJSONArray("out"), tbViewSeat())
    return tb.turn >= 0 && tb.turn == tbViewSeat()
}

fun GameView.tbHas(v: JSONObject, key: String, s: String): Boolean {
    val a = v.optJSONArray(key) ?: return false
    for (i in 0 until a.length()) if (a.optString(i) == s) return true
    return false
}

fun GameView.drawTablePlay(c: Canvas) {
    val th = theme
    val tb = tbl
    val v = tb.view
    drawBackdrop(c)
    val back = RectF(10f * u, 8f * u, 50f * u, 48f * u)
    fillRR(c, back, 12f * u, th.surfaceBg)
    strokeRR(c, back, 12f * u, th.surfaceBorder, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, th.text, true)
    addHit(back) { tableBack() }
    textL(c, TB_NAMES[tb.game] ?: tb.game, 60f * u, 28f * u, 18f * u, th.text, true)
    if (v == null) {
        textC(c, "Loading…", w / 2f, h / 2f, 16f * u, th.muted)
        return
    }
    val seats = v.optInt("seats", 2)
    val who = if (v.optBoolean("race") && !tb.over) (if (tb.game == "hockey" || tb.game == "sumo") "Live" else if (seats > 1) "Race!" else "") else if (tb.over) "Game over" else if (tb.turn >= 0) (if (tbMyTurn() && !tb.pass) "Your turn" else tbName(tb.turn) + "'s turn") else ""
    textR(c, who, w - 12f * u, 28f * u, 14f * u, if (tbMyTurn()) th.accent else th.muted, true)
    tbPlayersRow(c, 54f * u, 46f * u, seats)
    if (tb.game in TB_GRID) {
        tbDrawGridGame(c, 108f * u)
    } else if (tb.game == "uno") {
        tbDrawUno(c, 106f * u)
    } else {
        val ptop = 108f * u
        val bottomH = 160f * u
        val avail = h - ptop - bottomH - 6f * u
        val side = max(180f * u, min(w - 12f * u, if (tb.game == "snl") avail / 1.09f else avail))
        val br = RectF((w - side) / 2f, ptop, (w + side) / 2f, ptop + side)
        when (tb.game) {
            "ludo" -> tbDrawLudo(c, br, v)
            "isto" -> tbDrawIsto(c, br, v)
            else -> tbDrawSnl(c, br, v)
        }
        val py = br.bottom + (if (tb.game == "snl") side * 0.09f else 0f) + 8f * u
        tbDrawPanel(c, py, v)
    }
    tbDrawOverlays(c, v)
}

private val TB_SEAT_MARK = arrayOf("●", "◆", "▲", "■", "★", "✚")

fun GameView.tbPlayersRow(c: Canvas, y: Float, hh: Float, n: Int) {
    val th = theme
    val tb = tbl
    val v = tb.view ?: return
    val vs = tbViewSeat()
    val gap = 4f * u
    val pw = (w - 12f * u - gap * (n - 1)) / n
    val pulse = 0.5f + 0.5f * sin(t / 220f)
    for (s in 0 until n) {
        val r = RectF(6f * u + s * (pw + gap), y, 6f * u + s * (pw + gap) + pw, y + hh)
        val turn = tb.turn == s && !tb.over && !v.optBoolean("race")
        val isOther = vs >= 0 && s != vs
        val seatCol = if (isOther) al(tbSeatColor(s), 0.72f) else tbSeatColor(s)
        fillRR(c, r, 12f * u, if (turn) al(tbSeatColor(s), if (isOther) 0.16f else 0.24f) else al(th.surfaceBg, if (isOther) 0.78f else 1f))
        strokeRR(c, r, 12f * u, if (turn) al(tbSeatColor(s), 0.6f + 0.4f * pulse) else if (!isOther && vs >= 0) al(tbSeatColor(s), 0.55f) else th.surfaceBorder, if (turn) 2.4f * u else if (!isOther && vs >= 0) 1.6f * u else 1.1f * u)
        val mark = TB_SEAT_MARK[s.coerceIn(0, TB_SEAT_MARK.lastIndex)]
        textC(c, mark, r.left + 11f * u, r.top + 14f * u, 11f * u, seatCol, true)
        val fs = if (n > 4) 10.5f * u else 12f * u
        textL(c, ellipsize(tbName(s), fs, pw - 26f * u), r.left + 20f * u, r.top + 14f * u, fs, th.text, !isOther || turn)
        var info = ""
        try {
            when (tb.game) {
                "ludo" -> { val p = v.getJSONArray("pos").getJSONArray(s); var hm = 0; for (i in 0 until p.length()) if (p.getInt(i) >= 56) hm++; info = "🏠 $hm/${p.length()}" }
                "isto" -> { val p = v.getJSONArray("pos").getJSONArray(s); var hm = 0; for (i in 0 until p.length()) if (p.getInt(i) >= 24) hm++; info = "🏠 $hm/${p.length()}" + (if (tbAb(v.optJSONArray("killed"), s)) " ⚔" else "") }
                "snl" -> info = "Sq ${v.getJSONArray("pos").getInt(s)}"
                in TB_GRID -> info = tbGridInfo(v, s)
                else -> { info = "🃏 ${v.getJSONArray("counts").getInt(s)}"; if (tbAb(v.optJSONArray("called"), s) && v.getJSONArray("counts").getInt(s) <= 2) info += " LAST!" }
            }
        } catch (e: Exception) {
        }
        textL(c, ellipsize(info, fs, pw - 12f * u), r.left + 10f * u, r.top + 33f * u, fs, th.muted)
    }
}

// ---------------------------------------------------------------------------------------- dice / cowries

fun GameView.tbDie(c: Canvas, cx: Float, cy: Float, sz: Float, value: Int, face: Int, rolling: Boolean) {
    val r = RectF(cx - sz / 2f, cy - sz / 2f, cx + sz / 2f, cy + sz / 2f)
    fillRR(c, RectF(r.left + 2f * u, r.top + 3f * u, r.right + 2f * u, r.bottom + 3f * u), sz * 0.2f, Color.argb(60, 0, 0, 0))
    fillRR(c, r, sz * 0.2f, face)
    strokeRR(c, r, sz * 0.2f, Color.argb(90, 0, 0, 0), 1.2f * u)
    val pip = if (tbLum(face) > 0.55f) 0xFF222222.toInt() else 0xFFFFFFFF.toInt()
    if (value !in 1..6) {
        textC(c, "?", cx, cy, sz * 0.5f, pip, true)
        return
    }
    val o = sz * 0.25f
    val pr = sz * 0.075f
    val pts = when (value) {
        1 -> listOf(0 to 0)
        2 -> listOf(-1 to -1, 1 to 1)
        3 -> listOf(-1 to -1, 0 to 0, 1 to 1)
        4 -> listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)
        5 -> listOf(-1 to -1, 1 to -1, 0 to 0, -1 to 1, 1 to 1)
        else -> listOf(-1 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 1 to 1)
    }
    for ((a, b) in pts) circle(c, cx + a * o, cy + b * o, pr, pip)
    if (rolling) strokeRR(c, r, sz * 0.2f, al(theme.accent, 0.8f), 2f * u)
}

fun GameView.tbCowries(c: Canvas, cx: Float, cy: Float, wd: Float, ups: List<Boolean>, face: Int, rolling: Boolean) {
    val n = 4
    val cw = wd / n
    val rr = RectF()
    for (i in 0 until n) {
        val up = ups.getOrElse(i) { false }
        val x = cx - wd / 2f + cw * (i + 0.5f)
        rr.set(x - cw * 0.36f, cy - cw * 0.5f, x + cw * 0.36f, cy + cw * 0.5f)
        fillP.shader = null
        fillP.color = if (up) face else al(face, 0.45f)
        c.drawOval(rr, fillP)
        strokeP.color = Color.argb(120, 0, 0, 0)
        strokeP.strokeWidth = 1.2f * u
        c.drawOval(rr, strokeP)
        if (up) tbLine(c, x, cy - cw * 0.32f, x, cy + cw * 0.32f, 2f * u, Color.argb(160, 60, 30, 10))
    }
    if (rolling) strokeRR(c, RectF(cx - wd / 2f - 4f * u, cy - cw * 0.6f, cx + wd / 2f + 4f * u, cy + cw * 0.6f), 12f * u, al(theme.accent, 0.7f), 2f * u)
}

// ---------------------------------------------------------------------------------------- bottom panel

fun GameView.tbDrawPanel(c: Canvas, y0: Float, v: JSONObject) {
    val th = theme
    val tb = tbl
    val g = tb.game
    val myTurn = tbMyTurn()
    val rolling = !reduced && t - tb.rollAt < 600L
    val face = tbCos(2)[0]
    val phase = v.optString("phase")
    // dice display
    val dcx = 16f * u + 34f * u
    val dcy = y0 + 30f * u
    when (g) {
        "isto" -> {
            val th2 = v.optJSONObject("throw")
            val ups = ArrayList<Boolean>()
            if (rolling) { val k = (t / 90L).toInt(); for (i in 0 until 4) ups.add(((k * 7 + i * 13) % 3) != 0) }
            else th2?.optJSONArray("ups")?.let { a -> for (i in 0 until a.length()) ups.add(tbAb(a, i)) }
            tbCowries(c, dcx, dcy - 6f * u, 72f * u, ups, face, rolling)
            val vv = th2?.optInt("value", 0) ?: 0
            val lab = if (rolling || th2 == null) "" else (if (vv == 8) "ASHTA 8" else if (vv == 4) "CHAMMA 4" else "= $vv")
            textC(c, lab, dcx, dcy + 24f * u, 11.5f * u, th.text, true)
        }
        else -> {
            var d = v.optInt("dice", 0)
            if (g == "snl" && !v.isNull("pending")) d = v.optInt("pending", d)
            if (rolling) d = 1 + ((t / 70L) % 6L).toInt()
            tbDie(c, dcx, dcy, 54f * u, d, face, rolling)
        }
    }
    // primary action
    val bx = 100f * u
    val pr = RectF(bx, y0, w - 16f * u, y0 + 54f * u)
    var label = "Waiting…"
    var act: JSONObject? = null
    if (myTurn && !rolling) {
        when (g) {
            "ludo" -> if (phase == "roll") { label = "🎲  Roll dice"; act = pJo("t" to "roll") } else label = "Tap a glowing token"
            "isto" -> if (phase == "throw") { label = "🐚  Throw cowries"; act = pJo("t" to "throw") } else label = "Tap a glowing token"
            else -> if (phase == "roll") { label = "🎲  Roll dice"; act = pJo("t" to "roll") } else if (phase == "decide") { label = "▶  Go"; act = pJo("t" to "go") }
        }
    } else if (!tb.over) {
        label = if (tb.spectator) "Watching…" else if (tb.turn >= 0) tbName(tb.turn) + " is playing…" else ""
    }
    val a = act
    if (a != null) button(c, pr, label, th.accent, th.accentText, true, 16f * u) { tbAct(a) }
    else {
        fillRR(c, pr, pr.height() / 2.6f, al(th.surfaceBg, 0.9f))
        strokeRR(c, pr, pr.height() / 2.6f, th.surfaceBorder, 1.1f * u)
        textC(c, label, pr.centerX(), pr.centerY(), fit(label, 14f * u, pr.width() - 12f * u, true), th.muted, true)
    }
    // extra buttons
    var y = y0 + 62f * u
    val bw = (w - 32f * u - 8f * u) / 2f
    val vs = tbViewSeat()
    if (myTurn && !rolling) {
        if (g == "ludo" && v.optString("mode") == "power") {
            val pw = v.optJSONArray("powers")?.optJSONObject(vs)
            val sh = pw?.optInt("shield", 0) ?: 0
            val bo = pw?.optInt("bonus", 0) ?: 0
            val canSh = tbHas(v, "acts", "power:shield")
            val canBo = tbHas(v, "acts", "power:bonus")
            val r1 = RectF(16f * u, y, 16f * u + bw, y + 40f * u)
            val r2 = RectF(24f * u + bw, y, w - 16f * u, y + 40f * u)
            button(c, r1, (if (tb.shieldMode) "Pick a token…" else "🛡 Shield ×$sh"), if (tb.shieldMode) th.accent else th.surfaceBg, if (tb.shieldMode) th.accentText else th.text, canSh, 13f * u) { tb.shieldMode = !tb.shieldMode }
            button(c, r2, "➕ Bonus roll ×$bo", th.surfaceBg, th.text, canBo, 13f * u) { tbAct(pJo("t" to "power", "k" to "bonus")) }
            y += 46f * u
        }
        if (g == "snl" && phase == "decide") {
            val pw = v.optJSONArray("powers")?.optJSONObject(vs)
            val rr = pw?.optInt("reroll", 0) ?: 0
            val sh = pw?.optInt("shield", 0) ?: 0
            val r1 = RectF(16f * u, y, 16f * u + bw, y + 40f * u)
            val r2 = RectF(24f * u + bw, y, w - 16f * u, y + 40f * u)
            button(c, r1, "🍀 Lucky roll ×$rr", th.surfaceBg, th.text, tbHas(v, "legal", "reroll"), 13f * u) { tbAct(pJo("t" to "reroll")) }
            button(c, r2, if (v.optBoolean("armed")) "🛡 Armed" else "🛡 Safe step ×$sh", th.surfaceBg, th.text, tbHas(v, "legal", "shield"), 13f * u) { tbAct(pJo("t" to "shield")) }
            y += 46f * u
        }
    }
    // status / log
    var line = ""
    if (g == "snl" && phase == "decide") {
        val pv = v.optJSONObject("preview")
        if (pv != null) {
            line = "Rolled ${v.optInt("pending")} → square ${pv.optInt("to")}"
            val via = pv.optString("via")
            if (via == "ladder") line += " 🪜" else if (via == "snake") line += if (pv.optBoolean("shielded")) " 🐍 (shield!)" else " 🐍"
            if (pv.optBoolean("blocked")) line = "Rolled ${v.optInt("pending")} — needs an exact roll"
        }
    }
    if (line.isEmpty()) {
        val log = v.optJSONArray("log")
        if (log != null && log.length() > 0) line = log.optString(log.length() - 1)
    }
    if (line.isNotEmpty()) textC(c, ellipsize(line, 12f * u, w - 32f * u), w / 2f, y + 10f * u, 12f * u, th.muted)
}

// ---------------------------------------------------------------------------------------- overlays

fun GameView.tbDrawOverlays(c: Canvas, v: JSONObject) {
    val th = theme
    val tb = tbl
    // hand-over cover (UNO pass & play)
    if (tb.pass && tb.game == "uno" && !tb.over && tb.turn >= 0 && tb.coverOk != tb.turn) {
        fillRR(c, RectF(0f, 0f, w, h), 0f, th.pageBg)
        addHit(RectF(0f, 0f, w, h)) { }
        textC(c, "🤝", w / 2f, h * 0.30f, 54f * u, th.text)
        textC(c, "Hand the phone to", w / 2f, h * 0.42f, 16f * u, th.muted)
        textC(c, tbName(tb.turn), w / 2f, h * 0.48f, 28f * u, tbSeatColor(tb.turn), true)
        button(c, RectF(w / 2f - 120f * u, h * 0.56f, w / 2f + 120f * u, h * 0.56f + 56f * u), "Tap to show cards", th.accent, th.accentText, true, 16f * u) { tb.coverOk = tb.turn }
        return
    }
    // result
    if (tb.over && t >= max(tb.overAt + 700L, tb.lastEnd + 300L)) {
        fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(170, 0, 0, 0))
        addHit(RectF(0f, 0f, w, h)) { }
        val cw = min(w - 40f * u, 340f * u)
        val card = RectF(w / 2f - cw / 2f, h * 0.2f, w / 2f + cw / 2f, h * 0.2f + 330f * u)
        fillRR(c, card, 22f * u, th.surfaceBg)
        strokeRR(c, card, 22f * u, th.accent, 2f * u)
        val wn = tb.winner
        // in carrom doubles the winner is a colour, shared by partners
        val teams = v.optBoolean("teams")
        val mine = if (tb.pass) true else !tb.spectator && (if (teams) tbViewSeat() >= 0 && tbViewSeat() % 2 == wn else wn == tbViewSeat())
        val age = t - max(tb.overAt + 700L, tb.lastEnd + 300L)
        val party = mine && wn >= 0 && !v.optBoolean("draw")
        // the trophy pops in for a winner
        val pop = if (party && !reduced && age < 600L) sin(age / 600f * 3.1416f) * 0.6f + age / 600f else 1f
        textC(c, if (mine) "🏆" else "🎯", card.centerX(), card.top + 46f * u, 44f * u * pop.coerceAtLeast(0.1f), th.text)
        val sudoku = tb.game == "sudoku" || tb.game == "wordsearch" // solve puzzles, not turn games
        val title = if (teams && wn >= 0) (if (wn == 0) "White team wins!" else "Black team wins!") else if (sudoku && wn < 0) "Not solved this time" else if (sudoku && v.optInt("seats") == 1) "Solved!" else if (tb.game == "golf" && v.optInt("seats") == 1) (if (wn >= 0) "Course complete!" else "Round over") else if (v.optInt("seats") == 1) "All pairs found!" else if (v.optBoolean("draw")) "Draw!" else if (wn < 0) "Game over" else if (tb.pass) "${tbName(wn)} wins!" else if (mine) "You won!" else "${tbName(wn)} won"
        textC(c, ellipsize(title, 24f * u, card.width() - 24f * u), card.centerX(), card.top + 94f * u, 24f * u, th.text, true)
        var yy = card.top + 128f * u
        if (tb.game == "uno" && v.optInt("points", 0) > 0) {
            textC(c, "Round points: ${v.optInt("points")}", card.centerX(), yy, 13.5f * u, th.muted)
            yy += 24f * u
        }
        val st = tbStats(tb.game)
        textC(c, "Played ${st[0]}  ·  Won ${st[1]}", card.centerX(), yy, 13.5f * u, th.muted)
        yy += 26f * u
        val dr = tb.doneRes
        val rew = dr?.optInt("reward", 0) ?: 0
        val msg = if (sudoku && v.optInt("seats") == 1) (if (wn >= 0) "Time ${tbClock(tb.overAt - tb.startAt)}" else "Try again") else if (tb.game == "golf" && v.optInt("seats") == 1) "${v.optJSONArray("total")?.optInt(0)} strokes · ${v.optJSONArray("sunk")?.optInt(0)} holes sunk" else if (v.optInt("seats") == 1) "Finished in ${v.optInt("moves")} tries" else if (tb.room) "Room match — no coins" else if (tb.pass) "Pass & play — no coins" else if (rew > 0) "+$rew 🎲" else "Daily 🎲 limit reached"
        textC(c, msg, card.centerX(), yy, 17f * u, if (rew > 0) th.accent else th.muted, true)
        val by = card.bottom - 74f * u
        if (tb.room) {
            button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 50f * u), "Leave table", th.accent, th.accentText, true, 15f * u) { tbLeave() }
        } else {
            val hw = (card.width() - 48f * u) / 2f
            button(c, RectF(card.left + 20f * u, by, card.left + 20f * u + hw, by + 50f * u), "Menu", th.surfaceBg, th.text, true, 15f * u) { tbLeave() }
            strokeRR(c, RectF(card.left + 20f * u, by, card.left + 20f * u + hw, by + 50f * u), 19f * u, th.surfaceBorder, 1.2f * u)
            button(c, RectF(card.right - 20f * u - hw, by, card.right - 20f * u, by + 50f * u), "Rematch", th.accent, th.accentText, true, 15f * u) {
                tbCall("tb_drop", "slot" to tb.slot)
                tbStart()
            }
        }
        if (party) tbCelebrate(c, age)
        return
    }
    // leave confirm
    if (tb.confirm) {
        fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(150, 0, 0, 0))
        addHit(RectF(0f, 0f, w, h)) { tb.confirm = false }
        val cw = min(w - 48f * u, 320f * u)
        val card = RectF(w / 2f - cw / 2f, h * 0.34f, w / 2f + cw / 2f, h * 0.34f + 170f * u)
        fillRR(c, card, 20f * u, th.surfaceBg)
        strokeRR(c, card, 20f * u, th.surfaceBorder, 1.4f * u)
        addHit(card) { }
        textC(c, "Leave match?", card.centerX(), card.top + 40f * u, 20f * u, th.text, true)
        textC(c, if (tb.room) "You will leave the table." else "Progress will be lost.", card.centerX(), card.top + 72f * u, 13f * u, th.muted)
        val hw = (card.width() - 48f * u) / 2f
        val by = card.bottom - 66f * u
        val r1 = RectF(card.left + 20f * u, by, card.left + 20f * u + hw, by + 48f * u)
        button(c, r1, "Stay", th.surfaceBg, th.text, true, 15f * u) { tb.confirm = false }
        strokeRR(c, r1, 18f * u, th.surfaceBorder, 1.2f * u)
        button(c, RectF(card.right - 20f * u - hw, by, card.right - 20f * u, by + 48f * u), "Leave", 0xFFD32F2F.toInt(), 0xFFFFFFFF.toInt(), true, 15f * u) { tb.confirm = false; tbLeave() }
    }
}

// ---------------------------------------------------------------------------------------- tokens

class TTok(val seat: Int, val tok: Int, var x: Float, var y: Float, val legal: Boolean, val shield: Boolean, val pos: Int)

fun GameView.tbDrawToken(
    c: Canvas,
    cx: Float,
    cy: Float,
    r: Float,
    color: Int,
    cos: IntArray,
    glow: Boolean,
    shield: Boolean,
    dim: Boolean = false,
    seat: Int = -1,
) {
    val bodyAlpha = if (dim) 0.72f else 1f
    val ringCol = if (dim) al(0xFF222222.toInt(), 0.72f) else 0xFF222222.toInt()
    circle(c, cx + r * 0.08f, cy + r * 0.14f, r, Color.argb(if (dim) 45 else 75, 0, 0, 0))
    circle(c, cx, cy, r, ringCol)
    circle(c, cx, cy, r * 0.88f, al(color, bodyAlpha))
    circle(c, cx, cy, r * 0.58f, al(cos[0], bodyAlpha))
    circle(c, cx, cy, r * 0.28f, al(cos[1], bodyAlpha))
    if (seat >= 0) {
        val mark = TB_SEAT_MARK[seat.coerceIn(0, TB_SEAT_MARK.lastIndex)]
        val mkCol = if (tbLum(color) > 0.55f) 0xFF1A1A1A.toInt() else 0xFFFFFFFF.toInt()
        textC(c, mark, cx, cy + r * 0.02f, r * 0.62f, al(mkCol, if (dim) 0.68f else 0.92f), true)
    }
    if (dim) {
        circle(c, cx, cy, r * 0.98f, Color.argb(48, 0, 0, 0))
    } else if (seat >= 0) {
        strokeP.color = Color.argb(175, 255, 255, 255)
        strokeP.strokeWidth = max(1.2f * u, r * 0.1f)
        c.drawCircle(cx, cy, r * 0.96f, strokeP)
    }
    if (shield) {
        strokeP.color = 0xFF40C4FF.toInt(); strokeP.strokeWidth = 2.4f * u
        c.drawCircle(cx, cy, r * 1.12f, strokeP)
    }
    if (glow) {
        val p = 0.5f + 0.5f * sin(t / 150f)
        strokeP.color = Color.argb((150 + 100 * p).toInt(), 255, 255, 255); strokeP.strokeWidth = 2.6f * u
        c.drawCircle(cx, cy, r * (1.18f + 0.14f * p), strokeP)
    }
}

/** Spreads tokens that share one cell so they stay visible. */
fun tbSpread(list: List<TTok>) {
    val groups = HashMap<String, ArrayList<TTok>>()
    for (k in list) groups.getOrPut("${Math.round(k.x * 2f)},${Math.round(k.y * 2f)}") { ArrayList() }.add(k)
    for (g in groups.values) {
        if (g.size < 2) continue
        val n = g.size
        for ((i, k) in g.withIndex()) {
            val a = (i.toFloat() / n) * 6.2832f
            k.x += kotlin.math.cos(a) * 0.17f
            k.y += sin(a) * 0.17f
        }
    }
}

// ---------------------------------------------------------------------------------------- LUDO

fun GameView.tbDrawLudo(c: Canvas, br: RectF, v: JSONObject) {
    val th = theme
    val tb = tbl
    val geo = tb.geo["ludo"] ?: return
    val cell = br.width() / 15f
    val cosB = tbCos(1)
    val cosT = tbCos(0)
    fillRR(c, br, 10f * u, cosB[1])
    val inner = RectF(br)
    inner.inset(2f * u, 2f * u)
    fillRR(c, inner, 8f * u, cosB[0])
    val corner = tbInts(v.optJSONArray("corner"))
    val seats = v.optInt("seats", 2)
    val used = HashSet<Int>()
    for (s in 0 until seats) used.add(corner.getOrElse(s) { s })
    val quad = arrayOf(0 to 0, 0 to 9, 9 to 9, 9 to 0) // (row, col)
    val rr = RectF()
    for (k in 0 until 4) {
        val (r0, c0) = quad[k]
        rr.set(br.left + c0 * cell, br.top + r0 * cell, br.left + (c0 + 6) * cell, br.top + (r0 + 6) * cell)
        fillRR(c, RectF(rr), 6f * u, al(TB_CORNER[k], if (k in used) 0.9f else 0.3f))
        rr.inset(cell * 0.7f, cell * 0.7f)
        fillRR(c, RectF(rr), 10f * u, al(0xFFFFFFFF.toInt(), 0.82f))
        for (tk in 0 until 4) {
            val b = geo.base.getOrNull(k)?.getOrNull(tk) ?: continue
            circle(c, br.left + b[0] * cell, br.top + b[1] * cell, cell * 0.36f, al(TB_CORNER[k], if (k in used) 0.35f else 0.12f))
        }
    }
    fun cellRect(p: FloatArray): RectF {
        rr.set(br.left + (p[0] - 0.5f) * cell + 1f, br.top + (p[1] - 0.5f) * cell + 1f, br.left + (p[0] + 0.5f) * cell - 1f, br.top + (p[1] + 0.5f) * cell - 1f)
        return rr
    }
    for (i in geo.ring.indices) {
        val r = cellRect(geo.ring[i])
        fillP.shader = null
        fillP.color = al(0xFFFFFFFF.toInt(), 0.92f)
        c.drawRect(r, fillP)
        strokeP.color = Color.argb(70, 0, 0, 0); strokeP.strokeWidth = 1f
        c.drawRect(r, strokeP)
    }
    for (k in 0 until 4) {
        val si = geo.starts.getOrNull(k) ?: continue
        val sp = geo.ring.getOrNull(si) ?: continue
        fillP.color = al(TB_CORNER[k], 0.95f)
        c.drawRect(cellRect(sp), fillP)
        for (lc in geo.lanes.getOrNull(k) ?: emptyList()) {
            fillP.color = al(TB_CORNER[k], 0.8f)
            c.drawRect(cellRect(lc), fillP)
        }
    }
    for (si in geo.stars) geo.ring.getOrNull(si)?.let { textC(c, "★", br.left + it[0] * cell, br.top + it[1] * cell, cell * 0.7f, 0xFF8A6D00.toInt(), true) }
    // centre
    val x0 = br.left + 6f * cell
    val y0 = br.top + 6f * cell
    val cx = br.left + 7.5f * cell
    val cy = br.top + 7.5f * cell
    val tri = arrayOf(
        floatArrayOf(x0, y0, x0, y0 + 3 * cell), floatArrayOf(x0, y0, x0 + 3 * cell, y0),
        floatArrayOf(x0 + 3 * cell, y0, x0 + 3 * cell, y0 + 3 * cell), floatArrayOf(x0, y0 + 3 * cell, x0 + 3 * cell, y0 + 3 * cell)
    )
    for (k in 0 until 4) {
        val p = Path()
        p.moveTo(tri[k][0], tri[k][1]); p.lineTo(tri[k][2], tri[k][3]); p.lineTo(cx, cy); p.close()
        fillP.shader = null
        fillP.color = TB_CORNER[k]
        c.drawPath(p, fillP)
    }
    // tokens
    val ntok = v.optInt("tokens", 4)
    val legal = tbInts(v.optJSONArray("legal"))
    val myTurn = tbMyTurn()
    val list = ArrayList<TTok>()
    try {
        val xy = v.getJSONArray("xy")
        val pos = v.getJSONArray("pos")
        val sh = v.optJSONArray("shielded")
        for (s in 0 until seats) for (tk in 0 until ntok) {
            val a = xy.getJSONArray(s).getJSONArray(tk)
            val tx = a.getDouble(1).toFloat() + 0.5f
            val ty = a.getDouble(0).toFloat() + 0.5f
            val d = tbPos(s * 8 + tk, tx, ty)
            val p = pos.getJSONArray(s).getInt(tk)
            list.add(TTok(s, tk, d[0], d[1], myTurn && s == tbViewSeat() && v.optString("phase") == "move" && tk in legal, tbAb(sh?.optJSONArray(s), tk), p))
        }
    } catch (e: Exception) {
    }
    tbSpread(list)
    val vs = tbViewSeat()
    for (k in list.sortedBy { if (it.legal) 1 else 0 }) {
        val col = TB_CORNER[corner.getOrElse(k.seat) { k.seat }.coerceIn(0, 3)]
        val sx = br.left + k.x * cell
        val sy = br.top + k.y * cell
        val shieldTarget = tb.shieldMode && myTurn && k.seat == vs && k.pos in 0..50 && !k.shield
        val isOther = vs >= 0 && k.seat != vs
        tbDrawToken(c, sx, sy, cell * 0.36f, col, cosT, k.legal || shieldTarget, k.shield, isOther, k.seat)
        if (k.legal && !tb.shieldMode) addHit(RectF(sx - cell * 0.6f, sy - cell * 0.6f, sx + cell * 0.6f, sy + cell * 0.6f)) { tbAct(pJo("t" to "move", "tok" to k.tok)) }
        if (shieldTarget) addHit(RectF(sx - cell * 0.6f, sy - cell * 0.6f, sx + cell * 0.6f, sy + cell * 0.6f)) { tbAct(pJo("t" to "power", "k" to "shield", "tok" to k.tok)) }
    }
}

// ---------------------------------------------------------------------------------------- ISTO

fun GameView.tbDrawIsto(c: Canvas, br: RectF, v: JSONObject) {
    val tb = tbl
    val geo = tb.geo["isto"] ?: return
    val cell = br.width() / 7f
    val cosB = tbCos(1)
    val cosT = tbCos(0)
    fillRR(c, br, 14f * u, cosB[1])
    fun X(gx: Float) = br.left + (gx + 1f) * cell
    fun Y(gy: Float) = br.top + (gy + 1f) * cell
    val corner = tbInts(v.optJSONArray("corner"))
    val seats = v.optInt("seats", 2)
    val used = HashSet<Int>()
    for (s in 0 until seats) used.add(corner.getOrElse(s) { s })
    // base pads
    for (k in 0 until 4) {
        val b = tbIstoBase(geo, k, 0, 0f)
        val b2 = tbIstoBase(geo, k, 3, 0f)
        val mx = (b[0] + b2[0]) / 2f
        val my = (b[1] + b2[1]) / 2f
        circle(c, X(mx), Y(my), cell * 0.78f, al(TB_CORNER[k], if (k in used) 0.35f else 0.1f))
    }
    val rr = RectF()
    fun cr(p: FloatArray): RectF {
        rr.set(X(p[0] - 0.5f) + 1.5f, Y(p[1] - 0.5f) + 1.5f, X(p[0] + 0.5f) - 1.5f, Y(p[1] + 0.5f) - 1.5f)
        return rr
    }
    for (p in geo.outer) { fillRR(c, RectF(cr(p)), 5f * u, cosB[0]) }
    for (p in geo.inner) { fillRR(c, RectF(cr(p)), 5f * u, al(cosB[0], 0.8f)) }
    for (k in 0 until 4) geo.corners.getOrNull(k)?.let { fillRR(c, RectF(cr(it)), 5f * u, al(TB_CORNER[k], 0.55f)) }
    for (p in geo.isoSafe) {
        val r = cr(p)
        tbLine(c, r.left + cell * 0.2f, r.top + cell * 0.2f, r.right - cell * 0.2f, r.bottom - cell * 0.2f, 1.6f * u, Color.argb(120, 0, 0, 0))
        tbLine(c, r.right - cell * 0.2f, r.top + cell * 0.2f, r.left + cell * 0.2f, r.bottom - cell * 0.2f, 1.6f * u, Color.argb(120, 0, 0, 0))
    }
    fillRR(c, RectF(cr(floatArrayOf(2.5f, 2.5f))), 6f * u, 0xFFE8B923.toInt())
    textC(c, "★", X(2.5f), Y(2.5f), cell * 0.6f, 0xFF6B4E00.toInt(), true)
    // tokens
    val ntok = v.optInt("tokens", 4)
    val legal = tbInts(v.optJSONArray("legal"))
    val myTurn = tbMyTurn()
    val list = ArrayList<TTok>()
    try {
        val cells = v.getJSONArray("cell")
        val pos = v.getJSONArray("pos")
        for (s in 0 until seats) for (tk in 0 until ntok) {
            val k = corner.getOrElse(s) { s }
            val ca = cells.getJSONArray(s).optJSONArray(tk)
            val tgt = if (ca == null) tbIstoBase(geo, k, tk, 0f) else tbCell(ca)
            val d = tbPos(s * 8 + tk, tgt[0], tgt[1])
            list.add(TTok(s, tk, d[0], d[1], myTurn && s == tbViewSeat() && v.optString("phase") == "move" && tk in legal, false, pos.getJSONArray(s).getInt(tk)))
        }
    } catch (e: Exception) {
    }
    tbSpread(list)
    val vs = tbViewSeat()
    for (k in list.sortedBy { if (it.legal) 1 else 0 }) {
        val col = TB_CORNER[corner.getOrElse(k.seat) { k.seat }.coerceIn(0, 3)]
        val sx = X(k.x)
        val sy = Y(k.y)
        val isOther = vs >= 0 && k.seat != vs
        tbDrawToken(c, sx, sy, cell * 0.3f, col, cosT, k.legal, false, isOther, k.seat)
        if (k.legal) addHit(RectF(sx - cell * 0.5f, sy - cell * 0.5f, sx + cell * 0.5f, sy + cell * 0.5f)) { tbAct(pJo("t" to "move", "tok" to k.tok)) }
    }
}

// ---------------------------------------------------------------------------------------- SNAKES & LADDERS

fun GameView.tbDrawSnl(c: Canvas, br: RectF, v: JSONObject) {
    val th = theme
    val tb = tbl
    val geo = tb.geo["snl"] ?: return
    val cell = br.width() / 10f
    val cosB = tbCos(1)
    val cosT = tbCos(0)
    fillRR(c, br, 8f * u, cosB[1])
    fun X(gx: Float) = br.left + gx * cell
    fun Y(gy: Float) = br.top + gy * cell
    val rr = RectF()
    for (sq in 1..100) {
        val p = geo.sqXY.getOrNull(sq - 1) ?: continue
        rr.set(X(p[0] - 0.5f) + 0.5f, Y(p[1] - 0.5f) + 0.5f, X(p[0] + 0.5f) - 0.5f, Y(p[1] + 0.5f) - 0.5f)
        val col = if (sq == 100) 0xFFE8B923.toInt() else if (((sq - 1) % 10 + (sq - 1) / 10) % 2 == 0) cosB[0] else al(cosB[0], 0.78f)
        fillP.shader = null
        fillP.color = col
        c.drawRect(rr, fillP)
        textL(c, "$sq", rr.left + 2f * u, rr.top + cell * 0.2f, cell * 0.25f, Color.argb(150, 0, 0, 0))
    }
    for (l in geo.ladders) {
        val a = tbSnlCell(geo, l[0]); val b = tbSnlCell(geo, l[1])
        val ax = X(a[0]); val ay = Y(a[1]); val bx = X(b[0]); val by = Y(b[1])
        val dx = bx - ax; val dy = by - ay
        val len = sqrt(dx * dx + dy * dy)
        if (len < 1f) continue
        val nx = -dy / len * cell * 0.15f; val ny = dx / len * cell * 0.15f
        tbLine(c, ax + nx, ay + ny, bx + nx, by + ny, cell * 0.07f, 0xFF8D5A2B.toInt())
        tbLine(c, ax - nx, ay - ny, bx - nx, by - ny, cell * 0.07f, 0xFF8D5A2B.toInt())
        val steps = max(2, (len / (cell * 0.45f)).toInt())
        for (i in 1 until steps) {
            val f = i.toFloat() / steps
            tbLine(c, ax + dx * f + nx, ay + dy * f + ny, ax + dx * f - nx, ay + dy * f - ny, cell * 0.05f, 0xFFB9824A.toInt())
        }
    }
    for ((i, s) in geo.snakes.withIndex()) {
        val a = tbSnlCell(geo, s[0]); val b = tbSnlCell(geo, s[1])
        val ax = X(a[0]); val ay = Y(a[1]); val bx = X(b[0]); val by = Y(b[1])
        val mx = (ax + bx) / 2f; val my = (ay + by) / 2f
        val dx = bx - ax; val dy = by - ay
        val len = max(1f, sqrt(dx * dx + dy * dy))
        val sg = if (i % 2 == 0) 1f else -1f
        val qx = mx - dy / len * len * 0.28f * sg
        val qy = my + dx / len * len * 0.28f * sg
        val col = listOf(0xFF2E9E4F, 0xFFD84315, 0xFF6A1B9A, 0xFF00838F)[i % 4].toInt()
        val p = Path()
        p.moveTo(ax, ay); p.quadTo(qx, qy, bx, by)
        strokeP.color = col; strokeP.strokeWidth = cell * 0.2f; strokeP.strokeCap = Paint.Cap.ROUND
        c.drawPath(p, strokeP)
        strokeP.color = al(0xFFFFFFFF.toInt(), 0.35f); strokeP.strokeWidth = cell * 0.06f
        c.drawPath(p, strokeP)
        strokeP.strokeCap = Paint.Cap.BUTT
        circle(c, ax, ay, cell * 0.17f, col)
        circle(c, ax - cell * 0.06f, ay - cell * 0.04f, cell * 0.04f, 0xFFFFFFFF.toInt())
        circle(c, ax + cell * 0.06f, ay - cell * 0.04f, cell * 0.04f, 0xFFFFFFFF.toInt())
    }
    textL(c, "START ▸", X(0.9f), Y(10.55f), cell * 0.3f, th.muted, true)
    val list = ArrayList<TTok>()
    val seats = v.optInt("seats", 2)
    try {
        val pos = v.getJSONArray("pos")
        for (s in 0 until seats) {
            val p = pos.getInt(s)
            val tg = tbSnlCell(geo, p)
            val d = tbPos(s, tg[0], tg[1])
            list.add(TTok(s, 0, d[0], d[1], false, false, p))
        }
    } catch (e: Exception) {
    }
    tbSpread(list)
    val vs = tbViewSeat()
    for (k in list) {
        val a = TB_SEAT6[k.seat.coerceIn(0, 5)]
        val isOther = vs >= 0 && k.seat != vs
        tbDrawToken(c, X(k.x), Y(k.y), cell * 0.28f, a, cosT, tb.turn == k.seat && !tb.over, false, isOther, k.seat)
    }
}
