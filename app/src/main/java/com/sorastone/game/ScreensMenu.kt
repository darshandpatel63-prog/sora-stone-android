package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ============================================================================ helpers

fun GameView.claimableCount(): Int {
    var n = 0
    for (key in arrayOf("tasks", "weeklyTasks", "monthlyTasks")) {
        val a = prof.getJSONArray(key)
        for (i in 0 until a.length()) {
            val tk = a.getJSONObject(i)
            if (!tk.getBoolean("claimed") && tk.getLong("progress") >= tk.getLong("target")) n++
        }
    }
    val l = prof.getJSONArray("milestoneLadders")
    for (i in 0 until l.length()) {
        val x = l.getJSONObject(i)
        if (x.getLong("lifetimeProgress") >= x.getLong("nextMilestone")) n++
    }
    if (game.derived.getBoolean("loginCanClaim")) n++
    return n
}

fun GameView.badge(c: Canvas, x: Float, y: Float, n: Int) {
    if (n <= 0) return
    val r = 9f * u
    circle(c, x, y, r, Color.parseColor("#E5484D"))
    textC(c, if (n > 9) "9+" else n.toString(), x, y, 10f * u, Color.WHITE, true)
}

fun GameView.minutesText(ms: Long): String {
    val m = (ms + 59999L) / 60000L
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

private val floaterX = floatArrayOf(0.1f, 0.85f, 0.3f, 0.7f, 0.5f, 0.93f, 0.05f, 0.62f, 0.2f, 0.78f)
private val floaterY = floatArrayOf(0.1f, 0.25f, 0.4f, 0.55f, 0.7f, 0.85f, 0.65f, 0.05f, 0.9f, 0.45f)

// ============================================================================ title

fun GameView.drawTitle(c: Canvas) {
    val th = theme
    drawBackdrop(c)

    // drifting stones
    val tl = tiles()
    for (i in floaterX.indices) {
        val s = (30f + (i % 4) * 12f) * u
        val yy = ((floaterY[i] * h + t * (0.012f + i * 0.002f)) % (h + 2f * s)) - s
        val xx = floaterX[i] * w + sin((t / 1800.0 + i) * 1.0).toFloat() * 14f * u
        c.save()
        c.rotate(((t / 40.0 + i * 37) % 360).toFloat(), xx, yy)
        drawTile(c, xx - s / 2f, yy - s / 2f, s, tl[i % tl.size], 0.22f, false)
        c.restore()
    }

    val cx = w / 2f
    drawWalletAt(c, w - 12f * u, 26f * u)

    textC(c, "SORA", cx, h * 0.15f, fit("SORA", 58f * u, w - 40f * u, true), th.text, true)
    textC(c, "STONE", cx, h * 0.15f + 52f * u, fit("STONE", 44f * u, w - 40f * u, true), th.accent, true)
    textC(c, "a zen block puzzle", cx, h * 0.15f + 92f * u, 14f * u, th.muted)

    val bw = min(w - 48f * u, 320f * u)
    var y = h * 0.15f + 130f * u
    val bh = 56f * u

    val zen = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, zen, "▶  ZEN MODE", th.accent, th.accentText, true, 18f * u) { cmd("new_run", args("mode" to "zen")) }
    y += bh + 12f * u

    val done = game.derived.getBoolean("dailyDone")
    val daily = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    val streak = prof.getInt("dailyStreak")
    val label = if (done) "🌸  DAILY CALM  ✓ done" else "🌸  DAILY CALM · streak $streak"
    button(c, daily, label, th.surfaceBg, th.text, true, 16f * u) { cmd("new_run", args("mode" to "daily")) }
    strokeRR(c, daily, bh / 2.6f, th.accent, 2f * u)
    y += bh + 18f * u

    // icon row
    val names = arrayOf("🛍", "🎯", "🏡", "⚙")
    val labels = arrayOf("Shop", "Missions", "Village", "Settings")
    val targets = arrayOf("shop", "missions", "village", "settings")
    val gap = 10f * u
    val iw = (bw - 3f * gap) / 4f
    for (i in 0 until 4) {
        val r = RectF(cx - bw / 2f + i * (iw + gap), y, cx - bw / 2f + i * (iw + gap) + iw, y + iw + 18f * u)
        fillRR(c, r, 16f * u, th.surfaceBg)
        strokeRR(c, r, 16f * u, th.surfaceBorder, 1.2f * u)
        textC(c, names[i], r.centerX(), r.top + iw * 0.45f, 26f * u, th.text)
        textC(c, labels[i], r.centerX(), r.bottom - 14f * u, fit(labels[i], 10.5f * u, iw - 6f * u, true), th.muted, true)
        val tgt = targets[i]
        addHit(r) { ui = tgt }
        if (i == 1) badge(c, r.right - 8f * u, r.top + 8f * u, claimableCount())
    }
    y += iw + 18f * u + 16f * u

    // rewarded diamond ladder strip
    val lad = game.derived.getJSONObject("ladder")
    val strip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 46f * u)
    if (lad.getBoolean("canWatch")) {
        button(c, strip, "▶ Watch ad  +${lad.getInt("nextReward")} 💎   (${lad.getInt("step") + 1}/3)", al(th.accent, 0.16f), th.text, true, 14f * u) {
            cmd("request_ad", args("purpose" to "watch_diamonds"))
        }
    } else {
        fillRR(c, strip, strip.height() / 2.6f, al(th.divider, 0.18f))
        textC(c, "💎 ladder resets in ${minutesText(lad.getLong("cooldownMs"))}", strip.centerX(), strip.centerY(), 13f * u, th.muted, true)
    }
    y += 56f * u
    val coinStrip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 40f * u)
    button(c, coinStrip, "▶ Watch ad  +150 🪙", al(th.accent, 0.10f), th.text, true, 13f * u) {
        cmd("request_ad", args("purpose" to "watch_coins"))
    }

    textC(c, "BEST  " + fmt(prof.getLong("bestZenScore")), cx, h - 26f * u, 13f * u, th.muted, true)
}

// ============================================================================ settings

fun GameView.toggleRow(c: Canvas, y: Float, label: String, on: Boolean, onTap: () -> Unit) {
    val th = theme
    val r = RectF(16f * u, y, w - 16f * u, y + 52f * u)
    fillRR(c, r, 14f * u, th.surfaceBg)
    strokeRR(c, r, 14f * u, th.surfaceBorder, 1.2f * u)
    textL(c, label, r.left + 16f * u, r.centerY(), 15f * u, th.text, true)
    val sw = RectF(r.right - 64f * u, r.centerY() - 15f * u, r.right - 14f * u, r.centerY() + 15f * u)
    fillRR(c, sw, 15f * u, if (on) th.accent else al(th.divider, 0.4f))
    circle(c, if (on) sw.right - 15f * u else sw.left + 15f * u, sw.centerY(), 11f * u, Color.WHITE)
    addHit(r, onTap)
}

fun GameView.patch(key: String, value: Any) {
    cmd("settings", args("patch" to JSONObject().put(key, value)))
}

fun GameView.drawSettings(c: Canvas) {
    val th = theme
    val top = drawHeader(c, "Settings")
    val s = prof.getJSONObject("settings")
    var y = top + 8f * u
    toggleRow(c, y, "Sound effects", prof.optBoolean("soundEnabled", true)) { patch("soundEnabled", !prof.optBoolean("soundEnabled", true)) }
    y += 62f * u
    toggleRow(c, y, "Haptic feedback", s.optBoolean("hapticsEnabled", true)) { patch("hapticsEnabled", !s.optBoolean("hapticsEnabled", true)) }
    y += 62f * u
    toggleRow(c, y, "Reduced motion", s.optBoolean("reducedMotion", false)) { patch("reducedMotion", !s.optBoolean("reducedMotion", false)) }
    y += 62f * u
    toggleRow(c, y, "Text callouts", s.optBoolean("textCalloutsEnabled", true)) { patch("textCalloutsEnabled", !s.optBoolean("textCalloutsEnabled", true)) }
    y += 62f * u

    // presentation style cycle
    val styles = arrayOf("calm", "balanced", "arcade")
    val cur = s.optString("presentationStyle", "balanced")
    val r = RectF(16f * u, y, w - 16f * u, y + 52f * u)
    fillRR(c, r, 14f * u, th.surfaceBg); strokeRR(c, r, 14f * u, th.surfaceBorder, 1.2f * u)
    textL(c, "Presentation style", r.left + 16f * u, r.centerY(), 15f * u, th.text, true)
    textR(c, cur.uppercase() + "  ›", r.right - 16f * u, r.centerY(), 14f * u, th.accent, true)
    addHit(r) { patch("presentationStyle", styles[(styles.indexOf(cur) + 1) % styles.size]) }
    y += 62f * u

    // master volume
    val vr = RectF(16f * u, y, w - 16f * u, y + 52f * u)
    fillRR(c, vr, 14f * u, th.surfaceBg); strokeRR(c, vr, 14f * u, th.surfaceBorder, 1.2f * u)
    val vol = s.optDouble("masterVolume", 0.85)
    textL(c, "Volume  ${(vol * 100).toInt()}%", vr.left + 16f * u, vr.centerY(), 15f * u, th.text, true)
    val minus = RectF(vr.right - 104f * u, vr.top + 8f * u, vr.right - 58f * u, vr.bottom - 8f * u)
    val plus = RectF(vr.right - 52f * u, vr.top + 8f * u, vr.right - 8f * u, vr.bottom - 8f * u)
    button(c, minus, "–", th.accent, th.accentText, true, 20f * u) { patch("masterVolume", max(0.0, vol - 0.1)) }
    button(c, plus, "+", th.accent, th.accentText, true, 20f * u) { patch("masterVolume", min(1.0, vol + 0.1)) }
    y += 70f * u

    val note = "Ads in this build are SIMULATED test placeholders (no real ads, no tracking).\nProgress is stored only on this device."
    var ly = y
    for (line in note.split("\n")) {
        textC(c, line, w / 2f, ly, fit(line, 11.5f * u, w - 32f * u), th.muted)
        ly += 18f * u
    }
    textC(c, "Sora Stone 1.0 · Rust core · Kotlin UI", w / 2f, h - 22f * u, 11f * u, th.muted)
}

// ============================================================================ village

fun GameView.drawHouse(c: Canvas, x: Float, y: Float, s: Float, b: BuildingData, level: Int) {
    val a = if (level > 0) 1f else 0.35f
    rect.set(x + s * 0.12f, y + s * 0.42f, x + s * 0.88f, y + s * 0.92f)
    fillRR(c, rect, s * 0.08f, al(b.wall, a))
    // roof
    val p = android.graphics.Path()
    p.moveTo(x + s * 0.04f, y + s * 0.46f)
    p.lineTo(x + s * 0.5f, y + s * 0.08f)
    p.lineTo(x + s * 0.96f, y + s * 0.46f)
    p.close()
    fillP.shader = null
    fillP.color = al(b.roof, a)
    c.drawPath(p, fillP)
    rect.set(x + s * 0.42f, y + s * 0.62f, x + s * 0.58f, y + s * 0.92f)
    fillRR(c, rect, s * 0.04f, al(b.roof, a))
}

fun GameView.drawVillage(c: Canvas) {
    val th = theme
    val top = drawHeader(c, "Sora Village")
    val levels = prof.getJSONObject("townLevels")
    val bank = prof.getLong("townBankCoins")

    // treasury card
    val card = RectF(14f * u, top, w - 14f * u, top + 92f * u)
    fillRR(c, card, 18f * u, th.surfaceBg); strokeRR(c, card, 18f * u, th.surfaceBorder, 1.2f * u)
    textL(c, game.derived.getString("townTitle"), card.left + 14f * u, card.top + 20f * u, 15f * u, th.text, true)
    textL(c, "Treasury  🪙 ${fmt(bank)}   ·   +${game.derived.getLong("villageIncome")} per run", card.left + 14f * u, card.top + 42f * u, fit("Treasury  🪙 ${fmt(bank)}   ·   +${game.derived.getLong("villageIncome")} per run", 12f * u, card.width() - 28f * u), th.muted)
    val bw = (card.width() - 14f * u * 3f) / 2f
    val b1 = RectF(card.left + 14f * u, card.bottom - 36f * u, card.left + 14f * u + bw, card.bottom - 8f * u)
    val b2 = RectF(b1.right + 14f * u, b1.top, b1.right + 14f * u + bw, b1.bottom)
    button(c, b1, "Collect", th.accent, th.accentText, bank > 0, 13f * u) { cmd("town_collect") }
    button(c, b2, "2× ▶ ad", al(th.accent, 0.18f), th.text, bank > 0, 13f * u) { cmd("request_ad", args("purpose" to "double_town_income")) }

    val viewport = RectF(0f, top + 104f * u, w, h)
    val rowH = 108f * u
    val buildings = game.catalog.town
    beginScroll(c, "village", viewport, buildings.size * rowH + 16f * u)
    var y = viewport.top
    for (b in buildings) {
        val lv = levels.optInt(b.id, 0)
        val r = RectF(14f * u, y, w - 14f * u, y + rowH - 10f * u)
        fillRR(c, r, 16f * u, th.surfaceBg); strokeRR(c, r, 16f * u, th.surfaceBorder, 1.2f * u)
        drawHouse(c, r.left + 8f * u, r.top + 10f * u, 64f * u, b, lv)
        val tx = r.left + 82f * u
        val tw = r.width() - 92f * u
        textL(c, b.name, tx, r.top + 20f * u, fit(b.name, 15f * u, tw, true), th.text, true)
        textL(c, ellipsize(b.tagline, 11f * u, tw), tx, r.top + 40f * u, 11f * u, th.muted)
        textL(c, "Lv $lv/${b.maxLevel}   ·   +${lv * b.coinsPerLevel} 🪙/run", tx, r.top + 58f * u, fit("Lv $lv/${b.maxLevel}   ·   +${lv * b.coinsPerLevel} 🪙/run", 12f * u, tw, true), th.text, true)
        val btn = RectF(tx, r.bottom - 34f * u, r.right - 10f * u, r.bottom - 8f * u)
        if (lv >= b.maxLevel) {
            fillRR(c, btn, btn.height() / 2.6f, al(th.divider, 0.2f))
            textC(c, "MAX LEVEL ★", btn.centerX(), btn.centerY(), 12f * u, th.muted, true)
        } else {
            val cost = b.costs[lv]
            val dia = if (lv == 0) b.diamondCost else 0
            val label = (if (lv == 0) "Build  " else "Upgrade  ") + "🪙 $cost" + (if (dia > 0) "  💎 $dia" else "")
            val can = prof.getLong("coins") >= cost && prof.getLong("diamonds") >= dia
            val id = b.id
            button(c, btn, label, th.accent, th.accentText, can, 12.5f * u) { cmd("town_upgrade", args("id" to id)) }
        }
        y += rowH
    }
    endScroll(c)
}

// ============================================================================ tile drawing (shared)

fun GameView.drawTile(c: Canvas, x: Float, y: Float, s: Float, tile: Tile, alpha: Float, blossom: Boolean) {
    val pad = s * 0.07f
    val rad = s * 0.22f
    rect.set(x + pad, y + pad + s * 0.05f, x + s - pad, y + s - pad + s * 0.05f)
    fillRR(c, rect, rad, al(tile.shadow, alpha))
    rect.set(x + pad, y + pad, x + s - pad, y + s - pad)
    fillRR(c, rect, rad, al(tile.base, alpha))
    rect.set(x + pad + s * 0.05f, y + pad + s * 0.04f, x + s - pad - s * 0.05f, y + pad + (s - 2f * pad) * 0.52f)
    fillRR(c, rect, rad * 0.8f, al(tile.top, alpha * 0.85f))
    rect.set(x + pad, y + pad, x + s - pad, y + s - pad)
    strokeRR(c, rect, rad, al(tile.rim, alpha * 0.55f), max(1f, s * 0.04f))
    if (blossom) {
        val cx = x + s / 2f
        val cy = y + s / 2f
        val th = theme
        for (i in 0 until 5) {
            val a = i * 2f * PI.toFloat() / 5f - PI.toFloat() / 2f
            circle(c, cx + kotlin.math.cos(a) * s * 0.17f, cy + kotlin.math.sin(a) * s * 0.17f, s * 0.12f, al(th.blossomPetal, alpha))
        }
        circle(c, cx, cy, s * 0.1f, al(th.blossomCore, alpha))
    }
}
