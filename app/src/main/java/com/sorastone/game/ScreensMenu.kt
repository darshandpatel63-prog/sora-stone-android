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
    n += gmClaimable()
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

    textC(c, "SORA", cx, h * 0.085f, fit("SORA", 58f * u, w - 40f * u, true), th.text, true)
    textC(c, "STONE", cx, h * 0.085f + 52f * u, fit("STONE", 44f * u, w - 40f * u, true), th.accent, true)
    textC(c, "block · 2048 · merge · chess · flight · board games", cx, h * 0.085f + 92f * u, 14f * u, th.muted)

    val bw = min(w - 48f * u, 320f * u)
    var y = h * 0.085f + 108f * u
    val bh = 35f * u

    val zen = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, zen, "▶  ZEN MODE", th.accent, th.accentText, true, 18f * u) { cmd("new_run", args("mode" to "zen")) }
    y += bh + 6f * u

    val gmDaily = game.state.optJSONObject("x")?.optJSONObject("gm")?.optJSONArray("daily")
    var dn = if (game.derived.getBoolean("dailyDone")) 1 else 0
    var dt = 1
    if (gmDaily != null) for (i in 0 until gmDaily.length()) { dt++; if (gmDaily.getJSONObject(i).optBoolean("done")) dn++ }
    val daily = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, daily, "🎯  DAILY CHALLENGES  $dn/$dt", th.surfaceBg, th.text, true, 15f * u) { dailyPick = true }
    strokeRR(c, daily, bh / 2.6f, th.accent, 2f * u)
    y += bh + 6f * u

    val g48 = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, g48, "🔢  2048 · endless", th.surfaceBg, th.text, true, 16f * u) { cmd("2048_open"); ui = "g2048" }
    strokeRR(c, g48, bh / 2.6f, th.surfaceBorder, 2f * u)
    y += bh + 6f * u

    val gnm = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, gnm, "🧩  Number Merge", th.surfaceBg, th.text, true, 16f * u) { cmd("nm_open"); ui = "nm" }
    strokeRR(c, gnm, bh / 2.6f, th.surfaceBorder, 2f * u)
    y += bh + 6f * u

    val gch = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, gch, "♟  Chess", th.surfaceBg, th.text, true, 16f * u) { chessOpen() }
    strokeRR(c, gch, bh / 2.6f, th.surfaceBorder, 2f * u)
    y += bh + 6f * u

    val gae = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, gae, "🐦  AeroFlock Arena", th.surfaceBg, th.text, true, 16f * u) { aeroOpen() }
    strokeRR(c, gae, bh / 2.6f, th.surfaceBorder, 2f * u)
    y += bh + 6f * u

    val grun = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, grun, "🏃  Sora Runner 3D", th.surfaceBg, th.text, true, 16f * u) { runnerOpen() }
    strokeRR(c, grun, bh / 2.6f, th.accent, 2f * u)
    y += bh + 6f * u

    val gcb = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, gcb, "⚔  Combat Arena · NEW", th.surfaceBg, th.text, true, 16f * u) { combatOpen() }
    strokeRR(c, gcb, bh / 2.6f, th.accent, 2f * u)
    y += bh + 6f * u

    val ghub = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    button(c, ghub, "🎲  More games · Ludo · Cards · Flip", th.surfaceBg, th.text, true, 15f * u) { ui = "hub" }
    strokeRR(c, ghub, bh / 2.6f, th.surfaceBorder, 2f * u)
    y += bh + 8f * u

    // icon row
    val names = arrayOf("🛍", "🎯", "👥", "⚙")
    val labels = arrayOf("Shop", "Missions", "Friends", "Settings")
    val targets = arrayOf("shop", "missions", "room", "settings")
    val gap = 8f * u
    val iw = (bw - 3f * gap) / 4f
    for (i in 0 until 4) {
        val r = RectF(cx - bw / 2f + i * (iw + gap), y, cx - bw / 2f + i * (iw + gap) + iw, y + 58f * u)
        fillRR(c, r, 16f * u, th.surfaceBg)
        strokeRR(c, r, 16f * u, th.surfaceBorder, 1.2f * u)
        textC(c, names[i], r.centerX(), r.top + 22f * u, 24f * u, th.text)
        textC(c, labels[i], r.centerX(), r.bottom - 12f * u, fit(labels[i], 10.5f * u, iw - 6f * u, true), th.muted, true)
        val tgt = targets[i]
        addHit(r) { if (tgt == "room") roomOpen() else ui = tgt }
        if (i == 1) badge(c, r.right - 8f * u, r.top + 8f * u, claimableCount())
    }
    y += 58f * u + 12f * u

    // rewarded diamond ladder strip
    val lad = game.derived.getJSONObject("ladder")
    val strip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 42f * u)
    if (lad.getBoolean("canWatch")) {
        button(c, strip, "▶ Watch ad  +${lad.getInt("nextReward")} 💎   (${lad.getInt("step") + 1}/3)", al(th.accent, 0.16f), th.text, true, 14f * u) {
            cmd("request_ad", args("purpose" to "watch_diamonds"))
        }
    } else {
        fillRR(c, strip, strip.height() / 2.6f, al(th.divider, 0.18f))
        textC(c, "💎 ladder resets in ${minutesText(lad.getLong("cooldownMs"))}", strip.centerX(), strip.centerY(), 13f * u, th.muted, true)
    }
    y += 50f * u
    val coinStrip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 36f * u)
    button(c, coinStrip, "▶ Watch ad  +40 🪙", al(th.accent, 0.10f), th.text, true, 13f * u) {
        cmd("request_ad", args("purpose" to "watch_coins"))
    }

    if (y + 36f * u < h - 24f * u) textC(c, "BEST  " + fmt(prof.getLong("bestZenScore")), cx, h - 12f * u, 12f * u, th.muted, true)
    if (dailyPick) drawDailyPicker(c)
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

    if (ads?.privacyOptionsRequired == true) {
        button(c, RectF(16f * u, y, w - 16f * u, y + 48f * u), "Ad privacy choices", al(th.divider, 0.25f), th.text, true, 14f * u) { ads?.showPrivacyOptions() }
        y += 60f * u
    }

    val adNote = if (BuildConfig.DEBUG) "Debug build: Google TEST ads only." else "Ads by Google AdMob."
    val note = "$adNote\nProgress is stored only on this device."
    var ly = y
    for (line in note.split("\n")) {
        textC(c, line, w / 2f, ly, fit(line, 11.5f * u, w - 32f * u), th.muted)
        ly += 18f * u
    }
    textC(c, "Sora Stone ${BuildConfig.VERSION_NAME} · Rust core · Kotlin UI", w / 2f, h - 22f * u, 11f * u, th.muted)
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
