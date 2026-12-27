package com.sorastone.game

import android.graphics.Canvas
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/** Per-game missions ("x.gm" from Rust) + the Daily Challenges picker. All numbers come from Rust. */

private val GM_ICON = mapOf(
    "2048" to "🔢", "nm" to "🧩", "chess" to "♟", "aero" to "🐦", "ludo" to "🎲",
    "isto" to "🐚", "snl" to "🐍", "uno" to "🃏", "bottle" to "🍼", "gravity" to "🌀", "runner" to "🏃", "combat" to "⚔"
)

private fun GameView.gmView(): JSONObject? = game.state.optJSONObject("x")?.optJSONObject("gm")

fun GameView.gmClaimable(): Int = gmView()?.optInt("claimableAll", 0) ?: 0

private fun JSONArray.objs(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** Opens a game in its normal mode (used by the daily picker). */
fun GameView.launchGame(id: String) {
    when (id) {
        "block" -> cmd("new_run", args("mode" to "daily"))
        "2048" -> { cmd("2048_open"); ui = "g2048" }
        "nm" -> { cmd("nm_open"); ui = "nm" }
        "chess" -> chessOpen()
        "aero" -> aeroOpen()
        "ludo", "isto", "snl", "uno" -> tableOpen(id)
        "bottle" -> bottleOpen()
        "gravity" -> gravOpen()
        "runner" -> runnerOpen()
        "combat" -> combatOpen()
    }
}

// ---------------------------------------------------------------- missions tab "Games"
fun GameView.drawGameMissions(c: Canvas, viewport: RectF) {
    val th = theme
    val gm = gmView()
    if (gm == null) { textC(c, "Missions unavailable", w / 2f, viewport.top + 40f * u, 14f * u, th.muted); return }
    val games = gm.getJSONArray("games").objs()
    val tasks = gm.getJSONArray("tasks").objs()
    val sel = games.getOrNull(gmSel.coerceIn(0, games.size - 1)) ?: return
    val selId = sel.getString("id")

    // chip rows (5 per row)
    val per = 5
    val gap = 5f * u
    val cw = (w - 24f * u - gap * (per - 1)) / per
    val rows = (games.size + per - 1) / per
    for ((i, g) in games.withIndex()) {
        val r = RectF(12f * u + (i % per) * (cw + gap), viewport.top + (i / per) * 44f * u, 12f * u + (i % per) * (cw + gap) + cw, viewport.top + (i / per) * 44f * u + 38f * u)
        val on = i == gmSel
        fillRR(c, r, 12f * u, if (on) th.accent else th.surfaceBg)
        strokeRR(c, r, 12f * u, if (on) th.accent else th.surfaceBorder, 1.2f * u)
        textC(c, GM_ICON[g.getString("id")] ?: "🎮", r.centerX(), r.top + 15f * u, 17f * u, th.text)
        textC(c, ellipsize(g.getString("name"), 8.5f * u, cw - 4f * u), r.centerX(), r.bottom - 8f * u, 8.5f * u, if (on) th.accentText else th.muted, true)
        if (g.optInt("claimable") > 0) badge(c, r.right - 6f * u, r.top + 6f * u, g.optInt("claimable"))
        addHit(r) { gmSel = i }
    }
    var y = viewport.top + rows * 44f * u + 4f * u

    // collect-all buttons
    val bw = (w - 24f * u - 8f * u) / 2f
    val b1 = RectF(12f * u, y, 12f * u + bw, y + 38f * u)
    val nSel = sel.optInt("claimable")
    button(c, b1, "Collect all · ${sel.getString("name")}" + if (nSel > 0) " ($nSel)" else "", th.accent, th.accentText, nSel > 0, 12f * u) {
        xcmd("gm_claim", args("game" to selId))
    }
    val b2 = RectF(b1.right + 8f * u, y, w - 12f * u, y + 38f * u)
    val nAll = gm.optInt("claimableAll")
    button(c, b2, "Collect ALL games" + if (nAll > 0) " ($nAll)" else "", al(th.accent, 0.2f), th.text, nAll > 0, 12f * u) {
        xcmd("gm_claim", args("game" to "all"))
    }
    y += 46f * u

    val list = tasks.filter { it.getString("game") == selId }
    val vp = RectF(0f, y, w, viewport.bottom)
    val rowH = 96f * u
    val heads = arrayOf("Daily", "Weekly", "Monthly")
    beginScroll(c, "gm$selId", vp, list.size * rowH + 3 * 28f * u + 16f * u)
    var yy = vp.top
    for (p in 0..2) {
        val ps = list.filter { it.optInt("period") == p }
        if (ps.isEmpty()) continue
        textL(c, heads[p].uppercase(), 16f * u, yy + 12f * u, 11.5f * u, th.muted, true)
        yy += 28f * u
        for (tk in ps) {
            val r = RectF(12f * u, yy, w - 12f * u, yy + rowH - 8f * u)
            fillRR(c, r, 14f * u, th.surfaceBg); strokeRR(c, r, 14f * u, th.surfaceBorder, 1.2f * u)
            val prog = tk.getLong("progress"); val target = tk.getLong("target")
            val claimed = tk.optBoolean("claimed")
            textL(c, ellipsize(tk.getString("title"), 13f * u, r.width() - 24f * u), r.left + 12f * u, r.top + 16f * u, 13f * u, th.text, true)
            progressBar(c, RectF(r.left + 12f * u, r.top + 28f * u, r.right - 12f * u, r.top + 37f * u), if (target > 0) prog.toFloat() / target else 0f, th.accent)
            val rw = "+${tk.getInt("coins")} 🪙" + (if (tk.optInt("dia") > 0) " +${tk.getInt("dia")} 💎" else "")
            textL(c, "${fmt(min(prog, target))} / ${fmt(target)}  ·  $rw", r.left + 12f * u, r.top + 51f * u, 11f * u, th.muted)
            val b = RectF(r.right - 108f * u, r.bottom - 34f * u, r.right - 10f * u, r.bottom - 8f * u)
            if (claimed) {
                textR(c, "✓ Claimed", r.right - 12f * u, b.centerY(), 12f * u, th.muted, true)
            } else {
                val id = tk.getString("id")
                button(c, b, "Claim", th.accent, th.accentText, prog >= target, 12f * u) {
                    xcmd("gm_claim", args("game" to selId, "period" to p, "id" to id))
                }
            }
            yy += rowH
        }
    }
    endScroll(c)
}

// ---------------------------------------------------------------- daily challenges picker
fun GameView.drawDailyPicker(c: Canvas) {
    val th = theme
    fillRR(c, RectF(0f, 0f, w, h), 0f, al(android.graphics.Color.BLACK, 0.55f))
    addHit(RectF(0f, 0f, w, h)) { dailyPick = false }
    val card = RectF(14f * u, 40f * u, w - 14f * u, h - 24f * u)
    fillRR(c, card, 22f * u, th.surfaceBg); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    addHit(card) { }
    textC(c, tr("Daily challenges", "ડેઇલી ચેલેન્જીસ"), card.centerX(), card.top + 26f * u, 20f * u, th.text, true)
    val gm = gmView()
    val streak = gm?.optInt("streak", 0) ?: 0
    val subTxt = tr("Pick a game · each daily pays +12 🪙 once · streak $streak", "ગેમ પસંદ કરો · દરેક ડેઇલી +12 🪙 · સ્ટ્રીક $streak")
    textC(c, subTxt, card.centerX(), card.top + 48f * u, fit(subTxt, 11f * u, card.width() - 24f * u), th.muted)
    val x = card.left + 10f * u
    val vp = RectF(card.left, card.top + 62f * u, card.right, card.bottom - 56f * u)
    val rowH = 62f * u
    val daily = gm?.getJSONArray("daily")?.objs() ?: emptyList()
    val blockDone = game.derived.getBoolean("dailyDone")
    beginScroll(c, "dailyPick", vp, (daily.size + 1) * rowH + 6f * u)
    var y = vp.top
    // Block daily calm
    run {
        val r = RectF(x, y, card.right - 10f * u, y + rowH - 6f * u)
        fillRR(c, r, 14f * u, al(th.accent, 0.1f)); strokeRR(c, r, 14f * u, th.surfaceBorder, 1.2f * u)
        textL(c, tr("🌸 Block · Daily Calm", "🌸 બ્લોક · ડેઇલી કામ"), r.left + 12f * u, r.top + 18f * u, 14f * u, th.text, true)
        textL(c, if (blockDone) tr("✓ Done today", "✓ આજે પૂર્ણ") else tr("Streak ${prof.getInt("dailyStreak")} · one calm board", "સ્ટ્રીક ${prof.getInt("dailyStreak")} · એક શાંત બોર્ડ"), r.left + 12f * u, r.top + 40f * u, 11f * u, th.muted)
        addHit(r) { dailyPick = false; returnToSpace = null; launchGame("block") }
        y += rowH
    }
    for (d in daily) {
        val id = d.getString("game")
        val r = RectF(x, y, card.right - 10f * u, y + rowH - 6f * u)
        val done = d.optBoolean("done")
        fillRR(c, r, 14f * u, th.surfaceBg); strokeRR(c, r, 14f * u, if (done) th.accent else th.surfaceBorder, 1.2f * u)
        val name = (game.state.optJSONObject("x")?.optJSONObject("gm")?.getJSONArray("games")?.objs()?.firstOrNull { it.getString("id") == id })?.getString("name") ?: id
        textL(c, (GM_ICON[id] ?: "🎮") + " " + name, r.left + 12f * u, r.top + 16f * u, 13.5f * u, th.text, true)
        textL(c, ellipsize(d.getString("text"), 11f * u, r.width() - 80f * u), r.left + 12f * u, r.top + 34f * u, 11f * u, th.muted)
        val t = d.getLong("target")
        progressBar(c, RectF(r.left + 12f * u, r.bottom - 12f * u, r.right - 70f * u, r.bottom - 6f * u), if (t > 0) d.getLong("progress").toFloat() / t else 0f, th.accent)
        textR(c, if (done) "✓" else tr("Play ▶", "રમો ▶"), r.right - 12f * u, r.centerY(), 13f * u, if (done) th.accent else th.text, true)
        addHit(r) { dailyPick = false; returnToSpace = null; launchGame(id) }
        y += rowH
    }
    endScroll(c)
    val close = RectF(card.centerX() - 70f * u, card.bottom - 46f * u, card.centerX() + 70f * u, card.bottom - 10f * u)
    button(c, close, tr("Close", "બંધ કરો"), al(th.text, 0.12f), th.text, true, 14f * u) { dailyPick = false }
}
