package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Color Cards table: draw pile + discard, own hand fan, action buttons, colour / swap pickers.

fun tbUnoColor(ch: String): Int = when (ch) {
    "R" -> 0xFFD32F2F.toInt()
    "Y" -> 0xFFF9A825.toInt()
    "G" -> 0xFF2E9D4E.toInt()
    "B" -> 0xFF1E6FD9.toInt()
    else -> 0xFF222222.toInt()
}

fun tbUnoLabel(v: String): String = when (v) {
    "skip" -> "⊘"
    "rev" -> "⇄"
    "d2" -> "+2"
    "d4" -> "+4"
    "wild" -> ""
    else -> v
}

fun GameView.tbUnoCard(c: Canvas, r: RectF, card: JSONObject?, back: Boolean, glow: Boolean, dim: Boolean) {
    val th = theme
    val rad = r.width() * 0.14f
    fillRR(c, RectF(r.left + 1.5f * u, r.top + 2.5f * u, r.right + 1.5f * u, r.bottom + 2.5f * u), rad, Color.argb(60, 0, 0, 0))
    if (back || card == null) {
        val cos = tbCos(0)
        fillRR(c, r, rad, 0xFFFFFFFF.toInt())
        val inn = RectF(r)
        inn.inset(r.width() * 0.07f, r.width() * 0.07f)
        fillRR(c, inn, rad * 0.8f, cos[0])
        fillP.shader = null
        fillP.color = cos[1]
        rect.set(inn.left + inn.width() * 0.12f, inn.centerY() - inn.height() * 0.22f, inn.right - inn.width() * 0.12f, inn.centerY() + inn.height() * 0.22f)
        c.drawOval(rect, fillP)
        textC(c, "CARDS", r.centerX(), r.centerY(), r.width() * 0.22f, if (tbLum(cos[1]) > 0.55f) 0xFF222222.toInt() else 0xFFFFFFFF.toInt(), true)
        return
    }
    val col = tbUnoColor(card.optString("c"))
    val v = card.optString("v")
    fillRR(c, r, rad, 0xFFFFFFFF.toInt())
    val inn = RectF(r)
    inn.inset(r.width() * 0.06f, r.width() * 0.06f)
    fillRR(c, inn, rad * 0.8f, col)
    fillP.shader = null
    fillP.color = if (card.optString("c") == "W") 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    rect.set(inn.left + inn.width() * 0.08f, inn.centerY() - inn.height() * 0.3f, inn.right - inn.width() * 0.08f, inn.centerY() + inn.height() * 0.3f)
    c.drawOval(rect, fillP)
    val lab = tbUnoLabel(v)
    if (card.optString("c") == "W") {
        if (v == "d4") textC(c, "+4", r.centerX(), r.centerY(), r.width() * 0.34f, 0xFFFFFFFF.toInt(), true)
        else {
            val d = r.width() * 0.12f
            val cc = arrayOf("R", "Y", "G", "B")
            for (i in 0 until 4) circle(c, r.centerX() + (if (i % 2 == 0) -d else d), r.centerY() + (if (i < 2) -d else d), d * 0.9f, tbUnoColor(cc[i]))
        }
    } else {
        textC(c, lab, r.centerX(), r.centerY(), fit(lab, r.width() * 0.46f, r.width() * 0.6f, true), col, true)
    }
    val cs = if (card.optString("c") == "W") (if (v == "d4") "+4" else "★") else lab
    textL(c, cs, r.left + r.width() * 0.12f, r.top + r.width() * 0.2f, r.width() * 0.2f, 0xFFFFFFFF.toInt(), true)
    val cMark = when (card.optString("c")) { "R" -> "●"; "Y" -> "▲"; "G" -> "■"; "B" -> "◆"; else -> "" }
    if (cMark.isNotEmpty()) textR(c, cMark, r.right - r.width() * 0.12f, r.bottom - r.width() * 0.16f, r.width() * 0.2f, al(0xFFFFFFFF.toInt(), 0.92f), true)
    if (dim) fillRR(c, r, rad, Color.argb(95, 0, 0, 0))
    if (glow) strokeRR(c, r, rad, 0xFFFFFFFF.toInt(), 2.6f * u)
    @Suppress("UNUSED_VARIABLE") val unused = th
}

fun GameView.tbDrawUno(c: Canvas, top: Float) {
    val th = theme
    val tb = tbl
    val v = tb.view ?: return
    val vs = tbViewSeat()
    val myTurn = tbMyTurn()
    val phase = v.optString("phase")
    val cw = 56f * u
    val ch = 82f * u
    val handY = h - 10f * u - ch
    val actY = handY - 14f * u - 8f * u - 44f * u
    // table felt
    val tcol = tbCos(1)
    val felt = RectF(8f * u, top, w - 8f * u, actY - 6f * u)
    fillRR(c, felt, 20f * u, al(tcol[1], 0.55f))
    strokeRR(c, felt, 20f * u, al(tcol[0], 0.6f), 2f * u)

    val cx = felt.centerX()
    val cy = felt.centerY() - 8f * u
    val scale = min(1f, (felt.height() - 40f * u) / (ch * 1.15f))
    val pw = cw * 1.15f * scale
    val ph = ch * 1.15f * scale
    // colour ring
    val colCh = v.optString("color")
    circle(c, cx + 56f * u, cy, ph * 0.62f, al(tbUnoColor(colCh), 0.35f))
    // draw pile
    val pile = RectF(cx - 56f * u - pw, cy - ph / 2f, cx - 56f * u, cy + ph / 2f)
    for (i in 2 downTo 0) tbUnoCard(c, RectF(pile.left - i * 2f * u, pile.top - i * 2f * u, pile.right - i * 2f * u, pile.bottom - i * 2f * u), null, true, false, false)
    val pend = v.optInt("pending_draw", 0)
    val canDraw = myTurn && tbHas(v, "legal", "draw") && phase == "play"
    if (pend > 0) {
        circle(c, pile.right - 6f * u, pile.top + 6f * u, 15f * u, 0xFFD32F2F.toInt())
        textC(c, "+$pend", pile.right - 6f * u, pile.top + 6f * u, 12f * u, 0xFFFFFFFF.toInt(), true)
    }
    if (canDraw) {
        strokeRR(c, pile, 10f * u, al(th.accent, 0.6f + 0.4f * (0.5f + 0.5f * sin(t / 200f))), 3f * u)
        addHit(pile) { tbAct(JSONObject().put("t", "draw")) }
    }
    textC(c, "Draw ${v.optInt("draw_left", 0)}", pile.centerX(), pile.bottom + 12f * u, 10.5f * u, th.muted)
    // discard
    val disc = RectF(cx + 56f * u, cy - ph / 2f, cx + 56f * u + pw, cy + ph / 2f)
    tbUnoCard(c, disc, v.optJSONObject("top"), false, false, false)
    val dir = if (v.optInt("dir", 1) >= 0) "↻" else "↺"
    textC(c, dir, cx, cy - ph * 0.12f, 30f * u, th.text, true)
    textC(c, ellipsize("Colour: " + (mapOf("R" to "Red", "Y" to "Yellow", "G" to "Green", "B" to "Blue")[colCh] ?: ""), 11.5f * u, 120f * u), disc.centerX(), disc.bottom + 12f * u, 11.5f * u, th.text, true)
    // log
    val log = v.optJSONArray("log")
    if (log != null && log.length() > 0) textC(c, ellipsize(log.optString(log.length() - 1), 12f * u, felt.width() - 16f * u), felt.centerX(), felt.bottom - 12f * u, 12f * u, th.muted)

    // action row
    class Act(val label: String, val bg: Int, val fg: Int, val tap: () -> Unit)
    val acts = ArrayList<Act>()
    if (myTurn && phase == "challenge") {
        if (tbHas(v, "legal", "challenge")) acts.add(Act("Challenge", 0xFFD32F2F.toInt(), 0xFFFFFFFF.toInt()) { tbAct(JSONObject().put("t", "challenge")) })
        if (tbHas(v, "legal", "accept")) acts.add(Act("Accept +4", th.surfaceBg, th.text) { tbAct(JSONObject().put("t", "accept")) })
    }
    if (myTurn && phase == "drawn" && tbHas(v, "legal", "pass")) acts.add(Act("Keep card", th.surfaceBg, th.text) { tbAct(JSONObject().put("t", "pass")) })
    if (canDraw) acts.add(Act(if (pend > 0) "Take +$pend" else "Draw", th.surfaceBg, th.text) { tbAct(JSONObject().put("t", "draw")) })
    val called = v.optJSONArray("called")
    if (vs >= 0 && tbHas(v, "legal", "uno") && !tbAb(called, vs)) acts.add(Act("LAST CARD!", 0xFFFB8C00.toInt(), 0xFFFFFFFF.toInt()) { tbAct(JSONObject().put("t", "uno")) })
    if (vs >= 0 && tbHas(v, "legal", "catch")) {
        for (target in tbInts(v.optJSONArray("catchable"))) if (target != vs) acts.add(Act("Catch ${tbName(target)}", 0xFF8E24AA.toInt(), 0xFFFFFFFF.toInt()) { tbAct(JSONObject().put("t", "catch").put("target", target)) })
    }
    if (acts.isNotEmpty()) {
        val shown = acts.take(4)
        val gap = 6f * u
        val bw = (w - 20f * u - gap * (shown.size - 1)) / shown.size
        for ((i, a) in shown.withIndex()) {
            val r = RectF(10f * u + i * (bw + gap), actY, 10f * u + i * (bw + gap) + bw, actY + 44f * u)
            button(c, r, a.label, a.bg, a.fg, true, 14f * u) { a.tap() }
            if (a.bg == th.surfaceBg) strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
        }
    } else if (!tb.over) {
        val msg = if (tb.spectator) "Watching the table" else if (myTurn) "Your turn — play a highlighted card" else if (tb.turn >= 0) tbName(tb.turn) + " is playing…" else ""
        textC(c, msg, w / 2f, actY + 22f * u, 13f * u, th.muted, true)
    }

    // own hand
    val hand = v.optJSONArray("hand")
    val n = hand?.length() ?: 0
    val playable = tbInts(v.optJSONArray("playable"))
    if (hand != null && n > 0) {
        val avail = w - 20f * u
        val step = if (n * (cw + 4f * u) <= avail) cw + 4f * u else (avail - cw) / (n - 1)
        val total = step * (n - 1) + cw
        val x0 = (w - total) / 2f
        for (i in 0 until n) {
            val ok = myTurn && i in playable
            val r = RectF(x0 + i * step, handY - (if (ok) 14f * u else 0f), x0 + i * step + cw, handY - (if (ok) 14f * u else 0f) + ch)
            val card = hand.optJSONObject(i)
            tbUnoCard(c, r, card, false, ok, myTurn && !ok)
            if (ok && card != null) {
                val hr = RectF(r.left, r.top, if (i == n - 1) r.right else min(r.right, r.left + step), r.bottom + 14f * u)
                addHit(hr) { tbUnoPlay(i, card, v) }
            }
        }
    } else if (!tb.spectator) {
        textC(c, "No cards", w / 2f, handY + ch / 2f, 14f * u, th.muted)
    }

    // pickers
    if (tb.pickStage != 0) {
        fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(170, 0, 0, 0))
        addHit(RectF(0f, 0f, w, h)) { tb.pickStage = 0; tb.pickIdx = -1 }
        val card = RectF(24f * u, h * 0.3f, w - 24f * u, h * 0.3f + 230f * u)
        fillRR(c, card, 20f * u, th.surfaceBg)
        strokeRR(c, card, 20f * u, th.surfaceBorder, 1.4f * u)
        addHit(card) { }
        if (tb.pickStage == 1) {
            textC(c, "Choose a colour", card.centerX(), card.top + 34f * u, 18f * u, th.text, true)
            val cols = arrayOf("R", "Y", "G", "B")
            val names = arrayOf("Red", "Yellow", "Green", "Blue")
            val bw = (card.width() - 48f * u) / 2f
            for (i in 0 until 4) {
                val r = RectF(card.left + 16f * u + (i % 2) * (bw + 16f * u), card.top + 62f * u + (i / 2) * 68f * u, card.left + 16f * u + (i % 2) * (bw + 16f * u) + bw, card.top + 62f * u + (i / 2) * 68f * u + 56f * u)
                button(c, r, names[i], tbUnoColor(cols[i]), if (i == 1) 0xFF222222.toInt() else 0xFFFFFFFF.toInt(), true, 16f * u) {
                    val idx = tb.pickIdx
                    tb.pickStage = 0; tb.pickIdx = -1
                    tbAct(JSONObject().put("t", "play").put("i", idx).put("color", cols[i]))
                }
            }
        } else {
            textC(c, "Swap hands with…", card.centerX(), card.top + 34f * u, 18f * u, th.text, true)
            val counts = v.optJSONArray("counts")
            var row = 0
            for (s in 0 until v.optInt("seats", 2)) {
                if (s == vs) continue
                val r = RectF(card.left + 16f * u, card.top + 58f * u + row * 52f * u, card.right - 16f * u, card.top + 58f * u + row * 52f * u + 44f * u)
                row++
                if (r.bottom > card.bottom) break
                button(c, r, "${tbName(s)} · ${counts?.optInt(s) ?: 0} cards", th.surfaceBg, th.text, true, 14f * u) {
                    val idx = tb.pickIdx
                    tb.pickStage = 0; tb.pickIdx = -1
                    tbAct(JSONObject().put("t", "play").put("i", idx).put("swap", s))
                }
                strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
            }
        }
    }
}

fun GameView.tbUnoPlay(i: Int, card: JSONObject, v: JSONObject) {
    val tb = tbl
    val vs = tbViewSeat()
    if (card.optString("c") == "W") {
        tb.pickIdx = i
        tb.pickStage = 1
        return
    }
    val counts = v.optJSONArray("counts")
    if (v.optString("mode") == "house" && v.optBoolean("seven_zero") && card.optString("v") == "7" && (counts?.optInt(vs) ?: 1) > 1) {
        tb.pickIdx = i
        tb.pickStage = 2
        return
    }
    tbAct(JSONObject().put("t", "play").put("i", i))
}
