package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Gravity Flip UI state. All rules/physics live in Rust (`core/.../games/gravity`); this file draws and forwards input. */
class GravityUi {
    var screen = "menu" // menu | play
    var mode = "endless"
    var tab = 0 // 0 characters, 1 trails
    var sel = ""
    var room = false
    var v: JSONObject? = null
    var last: JSONObject? = null
    var done = false
    var doneAt = 0L
    var offer = false // revive offer visible
    var overAt = 0L
    var paused = false
    var confirmLeave = false
    var hold = true // waiting for the first tap
    var lastT = 0L
    var drag = 0
    var pendTap = false
    var pendSkill = false
    var ty = 5f
    var reportAt = 0L
    var menuH = 0f
    var coinSndAt = 0L
    val trail = ArrayList<FloatArray>() // x, y (world), time
    val path = Path()
    var s = 20f
    var floorY = 0f
    var camX = 0.0
    var hx = 0f
    var flipAt = 0L
}

private fun GameView.gsave(): JSONObject? = game.state.optJSONObject("x")?.optJSONObject("gsave")
private fun GameView.gcat(): JSONObject? = game.xcat.optJSONObject("gravity")

private val GF_MODES = arrayOf("endless", "daily", "coin_rush", "time", "practice")
private val GF_MODE_NAMES = mapOf("endless" to "Endless", "daily" to "Daily", "coin_rush" to "Coin Rush", "time" to "Time 90s", "practice" to "Practice")
private val GF_MODE_DESC = mapOf(
    "endless" to "Tap to flip gravity and dodge the hazards. A Coin Rush bonus appears at score milestones.",
    "daily" to "Same course for everyone today. Endless rules.",
    "coin_rush" to "Coin waves again and again: drag up and down to steer, tap to flip between rushes.",
    "time" to "90 seconds: get the highest score. No Coin Rush.",
    "practice" to "Learn the course with no pressure. Pays no coins and does not change your best."
)
private val GF_TRAIL_NAMES = arrayOf("Plain", "Soft glow", "Bubbles", "Sparks", "Comet", "Rainbow", "Lightning", "Stardust", "Aurora")

// ============================================================================ entry points

fun GameView.gravOpen() {
    val g = gf
    ui = "gravity"
    g.screen = "menu"
    g.room = false
    g.paused = false
    g.confirmLeave = false
    g.drag = 0
    g.tab = 0
    g.sel = gsave()?.optString("character").orEmpty()
}

/** Ranked room race: same seed for everybody, endless rules, Nova without abilities, no revive, no payout. */
fun GameView.gravRoomStart(seed: Long) {
    ui = "gravity"
    gf.room = true
    gravStart("endless", true, seed)
}

private fun GameView.gravStart(mode: String, ranked: Boolean, seed: Long) {
    val g = gf
    val cfg = JSONObject().put("mode", mode).put("seed", seed).put("ranked", ranked)
    val out = xcmd("gf_new", JSONObject().put("cfg", cfg))
    val o = out.optJSONObject("gf")
    if (o == null || !o.optBoolean("ok")) {
        notice = o?.optString("err").orEmpty().ifEmpty { "Could not start" }
        noticeAt = t
        if (g.room) roomLeaveFromGame()
        return
    }
    g.v = o.optJSONObject("view")
    g.last = null
    g.done = false; g.doneAt = 0L; g.offer = false; g.overAt = 0L
    g.paused = false; g.confirmLeave = false
    g.hold = !g.room
    g.drag = 0; g.pendTap = false; g.pendSkill = false; g.ty = 5f
    g.trail.clear()
    g.reportAt = 0L
    g.lastT = t
    g.screen = "play"
    ui = "gravity"
}

private fun GameView.gravRestart() {
    val g = gf
    if (g.room) return
    val seed = if (g.mode == "daily") game.dateKey().replace("-", "").toLongOrNull() ?: 1L else java.util.Random().nextInt(Int.MAX_VALUE).toLong()
    gravStart(g.mode, false, seed)
}

private fun GameView.gravFinish() {
    val g = gf
    if (g.done) return
    g.done = true
    g.doneAt = t
    g.offer = false
    val out = xcmd("gf_finish")
    g.last = out.optJSONObject("gf")?.optJSONObject("last")
    if (g.room) roomScoreReport(g.v?.optLong("score") ?: 0L, true)
}

fun GameView.gravBack(): Boolean {
    val g = gf
    if (g.screen == "play") {
        if (g.room) {
            if (g.done) roomLeaveFromGame() else g.confirmLeave = !g.confirmLeave
            return true
        }
        if (g.done) { g.screen = "menu"; return true }
        if (g.offer) { gravFinish(); return true }
        g.paused = !g.paused
        return true
    }
    goHome()
    return true
}

fun GameView.gravPause() {
    val g = gf
    if (ui == "gravity" && g.screen == "play" && !g.room && !g.done && !g.offer) g.paused = true
}

fun GameView.gravCancel() {
    gf.drag = 0
    gf.pendTap = false
}

private fun GameView.gfOverlay(): Boolean {
    val g = gf
    return g.paused || g.confirmLeave || g.offer || (g.done && t - g.doneAt > 600L)
}

fun GameView.gravDown(x: Float, y: Float): Boolean {
    val g = gf
    if (g.screen != "play" || g.done || gfOverlay() || hits.any { it.r.contains(x, y) }) return false
    if (g.hold) { g.hold = false; g.lastT = t; return true }
    g.pendTap = true
    g.drag = 1
    g.ty = ((g.floorY - y) / max(1f, g.s)).coerceIn(0f, 10f)
    return true
}

fun GameView.gravMove(x: Float, y: Float) {
    val g = gf
    if (g.drag != 1) return
    g.ty = ((g.floorY - y) / max(1f, g.s)).coerceIn(0f, 10f)
}

fun GameView.gravUp(x: Float, y: Float) {
    gf.drag = 0
}

// ============================================================================ drawing

fun GameView.drawGravity(c: Canvas) {
    if (gf.screen == "play") gravPlay(c) else gravMenu(c)
}

private fun GameView.abilityName(id: String): String =
    (gcat()?.optJSONArray("abilities")).bgObjs().firstOrNull { it.optString("id") == id }?.optString("name") ?: id

private fun GameView.abilityDesc(id: String): String =
    (gcat()?.optJSONArray("abilities")).bgObjs().firstOrNull { it.optString("id") == id }?.optString("desc").orEmpty()

private fun GameView.gravMenu(c: Canvas) {
    val th = theme
    val g = gf
    val top = drawHeader(c, "Gravity Flip")
    addHit(RectF(10f * u, 10f * u, 54f * u, 54f * u)) { gravBack() }
    val pad = 14f * u
    val cw = w - pad * 2f
    val barH = 66f * u
    val vp = RectF(0f, top, w, h - barH)
    val gs = gsave()
    val cat = gcat()
    beginScroll(c, "gf_menu", vp, g.menuH)
    var y = top + 2f * u
    textL(c, "MODE", pad, y + 8f * u, 11f * u, th.muted, true)
    y += 20f * u
    val gap = 8f * u
    val chw = (cw - gap * 2f) / 3f
    for ((i, m) in GF_MODES.withIndex()) {
        val r = RectF(pad + (i % 3) * (chw + gap), y + (i / 3) * 46f * u, pad + (i % 3) * (chw + gap) + chw, y + (i / 3) * 46f * u + 40f * u)
        val on = g.mode == m
        button(c, r, GF_MODE_NAMES[m] ?: m, if (on) th.accent else th.surfaceBg, if (on) th.accentText else th.text, true, 13f * u) { g.mode = m }
        if (!on) strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
    }
    y += 2 * 46f * u + 2f * u
    val dl = bgWrap(GF_MODE_DESC[g.mode] ?: "", 12f * u, cw - 28f * u)
    val dr = RectF(pad, y, pad + cw, y + 22f * u + dl.size * 16f * u)
    bgCard(c, dr)
    for ((i, l) in dl.withIndex()) textL(c, l, pad + 14f * u, dr.top + 18f * u + i * 16f * u, 12f * u, th.text)
    y = dr.bottom + 10f * u

    val sr = RectF(pad, y, pad + cw, y + 84f * u)
    bgCard(c, sr)
    textC(c, fmt(gs?.optLong("best_score") ?: 0L), pad + cw * 0.25f, sr.top + 22f * u, 20f * u, th.text, true)
    textC(c, "Best score", pad + cw * 0.25f, sr.top + 42f * u, 11f * u, th.muted)
    textC(c, fmt(gs?.optLong("best_dist") ?: 0L) + " m", pad + cw * 0.75f, sr.top + 22f * u, 20f * u, th.text, true)
    textC(c, "Best distance", pad + cw * 0.75f, sr.top + 42f * u, 11f * u, th.muted)
    val runCap = cat?.optInt("runCap", 30) ?: 30
    val dayCap = cat?.optInt("dailyCap", 120) ?: 120
    val paid = if (gs != null && gs.optString("paid_date") == game.dateKey()) gs.optInt("paid_today") else 0
    val hint = if (g.mode == "practice") "Practice pays no coins." else "🪙 Pays up to $runCap per run · $dayCap per day (${max(0, dayCap - paid)} left today)"
    textC(c, hint, sr.centerX(), sr.bottom - 20f * u, fit(hint, 12f * u, cw - 20f * u), th.muted)
    y = sr.bottom + 12f * u

    textL(c, "CUSTOMISE", pad, y + 8f * u, 11f * u, th.muted, true)
    y += 20f * u
    val tabs = arrayOf("Characters", "Trails")
    for (i in 0..1) {
        val r = RectF(pad + i * (cw / 2f) + (if (i == 1) 4f * u else 0f), y, pad + (i + 1) * cw / 2f - (if (i == 0) 4f * u else 0f), y + 38f * u)
        val on = g.tab == i
        button(c, r, tabs[i], if (on) th.accent else th.surfaceBg, if (on) th.accentText else th.text, true, 13f * u) { g.tab = i; g.sel = "" }
        if (!on) strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
    }
    y += 48f * u
    val kind = if (g.tab == 0) "char" else "trail"
    val items = (cat?.optJSONArray(if (g.tab == 0) "characters" else "trails")).bgObjs()
    val owned = (gs?.optJSONArray(if (g.tab == 0) "chars" else "trails")).bgStrs().toSet()
    val eq = gs?.optString(if (g.tab == 0) "character" else "trail").orEmpty()
    val sel = if (g.sel.isEmpty()) eq else g.sel
    y += bgShop(
        c, pad, y, cw, items, owned, eq, sel,
        {
            if (g.tab == 0) "Always on: " + abilityName(it.optString("sig")) + " — " + abilityDesc(it.optString("sig")) + ". Can be lent to others: " + abilityName(it.optString("borrow")) + "."
            else "Trail effect: " + (GF_TRAIL_NAMES.getOrNull(it.optInt("style")) ?: "Special") + ". Cosmetic only."
        },
        { g.sel = it },
        { id -> xcmd("gf_buy", args("kind" to kind, "id" to id)); g.sel = id },
        { id -> xcmd("gf_equip", args("kind" to kind, "id" to id)); cmd("state"); g.sel = id }
    )
    y += 14f * u

    if (g.tab == 0) {
        textL(c, "EXTRA ABILITY (borrowed from an owned character)", pad, y + 8f * u, 11f * u, th.muted, true)
        y += 20f * u
        val chars = (cat?.optJSONArray("characters")).bgObjs()
        val curSig = chars.firstOrNull { it.optString("id") == eq }?.optString("sig").orEmpty()
        val opts = ArrayList<String>()
        opts.add("")
        for (ch in chars) if (owned.contains(ch.optString("id"))) {
            val b = ch.optString("borrow")
            if (b.isNotEmpty() && b != curSig && !opts.contains(b)) opts.add(b)
        }
        val cur = gs?.optString("extra").orEmpty()
        for (id in opts) {
            val on = cur == id
            val desc = if (id.isEmpty()) "No extra ability" else abilityName(id) + " — " + abilityDesc(id)
            val lines = bgWrap(desc, 12f * u, cw - 60f * u)
            val rh = 20f * u + lines.size * 16f * u
            val r = RectF(pad, y, pad + cw, y + rh)
            fillRR(c, r, 12f * u, th.surfaceBg)
            strokeRR(c, r, 12f * u, if (on) th.accent else th.surfaceBorder, if (on) 2.4f * u else 1.2f * u)
            circle(c, r.left + 20f * u, r.centerY(), 7f * u, if (on) th.accent else al(th.divider, 0.6f))
            for ((i, l) in lines.withIndex()) textL(c, l, r.left + 38f * u, r.top + 16f * u + i * 16f * u, 12f * u, th.text)
            addHit(r) { xcmd("gf_extra", args("id" to id)); cmd("state") }
            y += rh + 8f * u
        }
        textL(c, "Ranked races: Nova without abilities.", pad, y + 6f * u, 11f * u, th.muted)
        y += 22f * u
    }
    y += 8f * u
    g.menuH = y - top
    endScroll(c)

    fillRR(c, RectF(0f, h - barH, w, h + 4f * u), 0f, th.surfaceBg)
    fillP.color = al(th.divider, 0.6f); c.drawRect(0f, h - barH, w, h - barH + 1.2f * u, fillP)
    button(c, RectF(pad, h - barH + 10f * u, w - pad, h - 10f * u), "Start · " + (GF_MODE_NAMES[g.mode] ?: ""), th.accent, th.accentText, true, 16f * u) { gravRestart() }
}

private fun GameView.gravStep() {
    val g = gf
    val dt = (t - g.lastT).coerceIn(0L, 50L)
    g.lastT = t
    if (g.paused || g.confirmLeave || g.done || g.hold || overlayBlocking()) return
    val tap = g.pendTap
    val sk = g.pendSkill
    g.pendTap = false; g.pendSkill = false
    val arg = String.format(Locale.US, "{\"tap\":%b,\"target_y\":%.2f,\"skill\":%b}", tap, g.ty.toDouble(), sk)
    val nv = game.sim("gravity", dt.toInt(), arg)
    if (nv.optString("state").isNotEmpty()) g.v = nv
    val v = g.v ?: return
    val hero = v.optJSONObject("hero")
    if (hero != null) {
        val x = hero.optDouble("x").toFloat(); val y = hero.optDouble("y").toFloat()
        val l = g.trail.lastOrNull()
        if (l == null || abs(l[0] - x) > 0.1f || abs(l[1] - y) > 0.05f) g.trail.add(floatArrayOf(x, y, t.toFloat()))
    }
    while (g.trail.isNotEmpty() && t - g.trail[0][2] > 600f) g.trail.removeAt(0)
    val evs = v.optJSONArray("ev")
    if (evs != null) for (i in 0 until evs.length()) when (evs.optString(i)) {
        "flip" -> sfx.play("gf_flip")
        "die" -> sfx.play("gf_hit")
        "shield_break" -> sfx.play("gf_hit")
        "coin" -> if (t - g.coinSndAt > 120L) { g.coinSndAt = t; sfx.play("coins") }
        "rush_start" -> sfx.play("celebrate")
    }
    if (g.room && t - g.reportAt >= 500L) { g.reportAt = t; roomScoreReport(v.optLong("score"), false) }
    if (v.optBoolean("over")) {
        if (!g.offer && g.overAt == 0L) {
            g.overAt = t
            val canRevive = !g.room && !v.optBoolean("ranked") && !v.optBoolean("revived") && v.optString("mode") != "practice"
            if (canRevive) g.offer = true else g.doneAt = 0L
        }
        if (!g.offer && !g.done && t - g.overAt > 700L) gravFinish()
    } else if (g.overAt != 0L) {
        // revived (ad finished)
        g.overAt = 0L; g.offer = false
    }
}

private fun GameView.gx(x: Double): Float = ((x - gf.camX) * gf.s).toFloat()
private fun GameView.gy(y: Double): Float = gf.floorY - (y * gf.s).toFloat()

private fun GameView.gfObstacle(c: Canvas, o: JSONObject) {
    val g = gf
    val s = g.s
    val k = o.optString("k")
    val ph = o.optString("ph")
    val top = o.optBoolean("top")
    val x = o.optDouble("x"); val y = o.optDouble("y"); val ow = o.optDouble("w"); val oh = o.optDouble("h")
    val l = gx(x); val r = gx(x + ow)
    if (r < -20f || l > w + 20f) return
    val tY = gy(y + oh); val bY = gy(y)
    val fade = if (ph == "fade") 0.4f else 1f
    val hot = 0xFFFF4D5E.toInt()
    when (k) {
        "spike" -> {
            val n = max(1, Math.round(ow / 0.8).toInt())
            val tw = (r - l) / n
            for (i in 0 until n) {
                g.path.reset()
                if (top) { g.path.moveTo(l + i * tw, tY); g.path.lineTo(l + (i + 1) * tw, tY); g.path.lineTo(l + (i + 0.5f) * tw, bY) }
                else { g.path.moveTo(l + i * tw, bY); g.path.lineTo(l + (i + 1) * tw, bY); g.path.lineTo(l + (i + 0.5f) * tw, tY) }
                g.path.close()
                fillP.shader = null; fillP.color = al(0xFFDDE3EE.toInt(), fade); c.drawPath(g.path, fillP)
            }
        }
        "gap" -> {
            val band = 14f * u
            if (top) fillRR(c, RectF(l, tY - band, r, bY), 0f, al(0xFF0A0614.toInt(), 0.95f))
            else fillRR(c, RectF(l, tY, r, bY + band), 0f, al(0xFF0A0614.toInt(), 0.95f))
            fillRR(c, RectF(l, tY, r, bY), 0f, al(hot, 0.22f * fade))
        }
        "blade" -> {
            val cx = (l + r) / 2f; val cy = (tY + bY) / 2f; val rad = 0.9f * s
            val ang = o.optDouble("ang").toFloat()
            for (i in 0 until 8) {
                val a = ang + i * 0.7854f
                val a2 = a + 0.3f
                g.path.reset()
                g.path.moveTo(cx + cos(a) * rad * 0.7f, cy + sin(a) * rad * 0.7f)
                g.path.lineTo(cx + cos(a + 0.15f) * rad * 1.1f, cy + sin(a + 0.15f) * rad * 1.1f)
                g.path.lineTo(cx + cos(a2) * rad * 0.7f, cy + sin(a2) * rad * 0.7f)
                g.path.close()
                fillP.shader = null; fillP.color = al(0xFFC9D2E0.toInt(), fade); c.drawPath(g.path, fillP)
            }
            circle(c, cx, cy, rad * 0.72f, al(0xFF8E9AB0.toInt(), fade))
            circle(c, cx, cy, rad * 0.2f, al(0xFF2B3140.toInt(), fade))
        }
        "barrier" -> {
            val rr = RectF(l, tY, r, bY)
            fillRR(c, rr, 4f * u, al(0xFFE8873A.toInt(), 0.9f * fade))
            strokeRR(c, rr, 4f * u, al(0xFFFFE0B0.toInt(), fade), 2f * u)
            var yy = tY + 6f * u
            while (yy < bY - 4f * u) { fillRR(c, RectF(l + 3f * u, yy, r - 3f * u, yy + 3f * u), 1f * u, al(0xFF7A3A10.toInt(), 0.7f * fade)); yy += 10f * u }
        }
        "laser" -> {
            val on = ph == "on"
            val warn = ph == "warn"
            fillRR(c, RectF(l - 4f * u, tY, l + 3f * u, bY), 2f * u, al(0xFF9AA4B8.toInt(), fade))
            fillRR(c, RectF(r - 3f * u, tY, r + 4f * u, bY), 2f * u, al(0xFF9AA4B8.toInt(), fade))
            val cy = (tY + bY) / 2f
            if (on) {
                fillRR(c, RectF(l, cy - 0.38f * s, r, cy + 0.38f * s), 4f * u, al(hot, 0.35f))
                fillRR(c, RectF(l, cy - 0.16f * s, r, cy + 0.16f * s), 3f * u, 0xFFFFD0D5.toInt())
            } else if (warn) {
                val a = 0.35f + 0.35f * sin(t / 60f)
                fillRR(c, RectF(l, cy - 0.05f * s, r, cy + 0.05f * s), 1f * u, al(hot, a))
            }
        }
        "crusher" -> {
            val ext = o.optJSONObject("ext")
            val f = ext?.optDouble("floor") ?: 0.0
            val ce = ext?.optDouble("ceil") ?: 0.0
            val col = if (ph == "warn") 0xFFFFB84D.toInt() else 0xFF8A93A8.toInt()
            if (f > 0.0) fillRR(c, RectF(l, gy(f), r, gy(0.0)), 3f * u, al(col, fade))
            if (ce > 0.0) fillRR(c, RectF(l, gy(10.0), r, gy(10.0 - ce)), 3f * u, al(col, fade))
            if (ph == "warn") {
                val a = 0.2f + 0.2f * sin(t / 70f)
                fillRR(c, RectF(l, gy(10.0), r, gy(0.0)), 0f, al(hot, a))
            }
        }
    }
}

private fun GameView.gravPlay(c: Canvas) {
    val th = theme
    val g = gf
    gravStep()
    val v = g.v
    val cat = gcat()
    val gs = gsave()
    val playTop = 64f * u
    val playBot = h - 8f * u
    g.s = min(w / 14f, (playBot - playTop) / 10.6f)
    val s = g.s
    g.floorY = playTop + ((playBot - playTop) - 10f * s) / 2f + 10f * s
    if (v == null) {
        drawBackdrop(c)
        textC(c, "Loading…", w / 2f, h / 2f, 16f * u, th.muted)
        button(c, RectF(w / 2f - 80f * u, h / 2f + 30f * u, w / 2f + 80f * u, h / 2f + 74f * u), "Menu", th.accent, th.accentText) { g.screen = "menu" }
        return
    }
    val hero = v.optJSONObject("hero")
    val hxw = hero?.optDouble("x") ?: 0.0
    g.camX = hxw - 0.26 * w / s
    // sky
    val wd = (cat?.optJSONArray("worlds")).bgObjs().getOrNull(v.optInt("world_idx"))
    val s1 = parseColor(wd?.optString("sky1"), th.pageBg)
    val s2 = parseColor(wd?.optString("sky2"), th.surfaceBg)
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, 0f, 0f, h, bgMix(s1, Color.BLACK, 0.2f), bgMix(s1, s2, 0.55f), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null
    val ceilY = g.floorY - 10f * s
    // corridor bands
    fillRR(c, RectF(0f, g.floorY, w, g.floorY + 14f * u), 0f, al(Color.BLACK, 0.6f))
    fillRR(c, RectF(0f, ceilY - 14f * u, w, ceilY), 0f, al(Color.BLACK, 0.6f))
    fillRR(c, RectF(0f, g.floorY - 1.5f * u, w, g.floorY + 1.5f * u), 0f, al(Color.WHITE, 0.55f))
    fillRR(c, RectF(0f, ceilY - 1.5f * u, w, ceilY + 1.5f * u), 0f, al(Color.WHITE, 0.55f))
    // speed lines
    val off = ((hxw * s) % (60f * u)).toFloat()
    var lx = -off
    while (lx < w) { fillRR(c, RectF(lx, g.floorY + 6f * u, lx + 22f * u, g.floorY + 8f * u), 1f * u, al(Color.WHITE, 0.18f)); fillRR(c, RectF(lx + 30f * u, ceilY - 8f * u, lx + 52f * u, ceilY - 6f * u), 1f * u, al(Color.WHITE, 0.18f)); lx += 60f * u }

    // ghost path (flip hints, drawn a bit early)
    val ghost = v.optJSONArray("ghost")
    if (ghost != null) for (i in 0 until ghost.length()) {
        val x = gx(ghost.optDouble(i) - 0.6)
        if (x < 0f || x > w) continue
        var yy = ceilY
        while (yy < g.floorY) { fillRR(c, RectF(x - 1f * u, yy, x + 1f * u, min(yy + 6f * u, g.floorY)), 0f, al(0xFF9BFFD0.toInt(), 0.75f)); yy += 12f * u }
        textC(c, "FLIP", x, ceilY + 12f * u, 10f * u, 0xFF9BFFD0.toInt(), true)
    }
    // coins
    val coins = v.optJSONArray("coins")
    if (coins != null) for (i in 0 until coins.length()) {
        val q = coins.optJSONArray(i) ?: continue
        val px = gx(q.optDouble(0)); val py = gy(q.optDouble(1))
        if (px < -10f || px > w + 10f) continue
        circle(c, px, py, 0.35f * s, 0xFFFFC94D.toInt())
        circle(c, px, py, 0.2f * s, 0xFFFFE9A0.toInt())
    }
    // obstacles
    val obs = v.optJSONArray("obstacles")
    if (obs != null) for (i in 0 until obs.length()) { val o = obs.optJSONObject(i); if (o != null) gfObstacle(c, o) }
    // hazard-sense markers
    val warn = v.optJSONArray("warn")
    if (warn != null) for (i in 0 until warn.length()) {
        val q = warn.optJSONObject(i) ?: continue
        val px = gx(q.optDouble("x"))
        if (px < 0f || px > w) continue
        val py = if (q.optBoolean("top")) ceilY + 22f * u else g.floorY - 22f * u
        val a = 0.6f + 0.4f * sin(t / 70f)
        textC(c, "⚠", px, py, 16f * u, al(0xFFFFE04D.toInt(), a), true)
    }
    // character colours
    val ch = (cat?.optJSONArray("characters")).bgObjs().firstOrNull { it.optString("id") == v.optString("character") }
    val c1 = parseColor(ch?.optString("c1"), 0xFF7AD8FF.toInt())
    val c2 = parseColor(ch?.optString("c2"), 0xFF3D7BE8.toInt())
    // trail
    val eqT = gs?.optString("trail").orEmpty()
    val tItem = (cat?.optJSONArray("trails")).bgObjs().firstOrNull { it.optString("id") == eqT }
    if (tItem != null && !v.optBoolean("ranked") && g.trail.size > 1) {
        val sp = ArrayList<FloatArray>(g.trail.size)
        for (i in g.trail.indices.reversed()) {
            val q = g.trail[i]
            sp.add(floatArrayOf(gx(q[0].toDouble()), gy(q[1].toDouble()), ((t - q[2]) / 600f).coerceIn(0f, 1f)))
        }
        bgTrail(c, sp, tItem.optInt("style"), parseColor(tItem.optString("c1"), Color.WHITE), parseColor(tItem.optString("c2"), Color.WHITE), 0.4f * s)
    }
    // hero
    if (hero != null) {
        val px = gx(hero.optDouble("x")); val py = gy(hero.optDouble("y"))
        val sz = hero.optDouble("w", 0.8).toFloat() * s
        val blink = v.optBoolean("inv") && ((t / 90L) % 2L == 0L)
        if (!blink && !(v.optBoolean("over"))) {
            val hr = RectF(px - sz / 2f, py - sz / 2f, px + sz / 2f, py + sz / 2f)
            fillRR(c, hr, sz * 0.28f, c2)
            hr.inset(sz * 0.1f, sz * 0.1f)
            fillRR(c, hr, sz * 0.22f, c1)
            val dir = if (hero.optInt("g", 1) >= 0) -1f else 1f
            circle(c, px - sz * 0.16f, py + dir * sz * 0.12f, sz * 0.09f, Color.BLACK)
            circle(c, px + sz * 0.16f, py + dir * sz * 0.12f, sz * 0.09f, Color.BLACK)
            if (v.optBoolean("shield")) { strokeP.color = al(0xFF7AD8FF.toInt(), 0.9f); strokeP.strokeWidth = 2.5f * u; c.drawCircle(px, py, sz * 0.85f, strokeP) }
        } else if (v.optBoolean("over")) {
            circle(c, px, py, sz * 0.7f, al(0xFFFF4D5E.toInt(), 0.6f))
        }
    }
    if (v.optBoolean("slow")) { fillP.color = al(0xFF4D7BFF.toInt(), 0.12f); c.drawRect(0f, 0f, w, h, fillP) }

    // HUD
    textC(c, v.optLong("score").toString(), w / 2f, 28f * u, 28f * u, Color.WHITE, true)
    textC(c, "${v.optLong("dist")} m · 🪙 ${v.optInt("coins_got")}", w / 2f, 52f * u, 12f * u, al(Color.WHITE, 0.85f), true)
    if (!v.isNull("time_left")) textR(c, "⏱ ${v.optDouble("time_left").toInt()}s", w - 12f * u, 26f * u, 15f * u, Color.WHITE, true)
    if (v.optBoolean("ranked")) textR(c, "Ranked", w - 12f * u, 26f * u, 13f * u, Color.WHITE, true)
    val phase = v.optString("phase")
    if (phase != "normal") {
        val msg = when (phase) { "rush_in" -> "COIN RUSH incoming!"; "rush" -> "COIN RUSH! Drag up & down"; else -> "Rush ending…" }
        textC(c, msg, w / 2f, ceilY - 26f * u, 15f * u, 0xFFFFD34D.toInt(), true)
        if (phase == "rush") progressBar(c, RectF(w * 0.25f, ceilY - 16f * u, w * 0.75f, ceilY - 11f * u), (v.optDouble("left") / 7.0).toFloat(), 0xFFFFD34D.toInt())
    }
    if (v.optBoolean("shield")) textL(c, "🛡", 62f * u, 26f * u, 16f * u, Color.WHITE)
    else if (v.optDouble("shield_cd") > 0.0) textL(c, "🛡 ${v.optDouble("shield_cd").toInt()}s", 62f * u, 26f * u, 12f * u, al(Color.WHITE, 0.7f), true)

    val overlay = gfOverlay()
    if (!overlay) {
        val pb = RectF(10f * u, 10f * u, 54f * u, 54f * u)
        button(c, pb, if (g.room) "✕" else "II", al(Color.BLACK, 0.45f), Color.WHITE, true, 18f * u) { gravBack() }
        val abil = v.optJSONArray("abilities").bgStrs()
        if (abil.contains("time_focus")) {
            val cd = v.optDouble("skill_cd")
            val r = RectF(w - 74f * u, playBot - 64f * u, w - 14f * u, playBot - 4f * u)
            val ready = cd <= 0.0 && !v.optBoolean("slow") && !g.hold
            fillRR(c, r, 30f * u, if (ready) al(th.accent, 0.95f) else al(Color.BLACK, 0.5f))
            textC(c, if (cd > 0.0) cd.toInt().toString() else "⏳", r.centerX(), r.centerY(), 20f * u, if (ready) th.accentText else Color.WHITE, true)
            if (ready) addHit(r) { g.pendSkill = true }
        }
    }
    if (g.hold && !overlay) {
        fillRR(c, RectF(w / 2f - 130f * u, g.floorY - 5f * s - 28f * u, w / 2f + 130f * u, g.floorY - 5f * s + 28f * u), 14f * u, al(Color.BLACK, 0.55f))
        textC(c, "Tap to start · tap = flip gravity", w / 2f, g.floorY - 5f * s, 13f * u, Color.WHITE, true)
    }

    // overlays
    if (g.confirmLeave) {
        bgDialog(c, "Leave the race?", "Your current score stays on the board, but you can't rejoin this run.", "Leave", "Stay", { roomLeaveFromGame() }, { g.confirmLeave = false })
    } else if (g.paused) {
        bgDim(c)
        addHit(RectF(0f, 0f, w, h)) {}
        val r = RectF(28f * u, h / 2f - 110f * u, w - 28f * u, h / 2f + 110f * u)
        bgCard(c, r)
        textC(c, "Paused", w / 2f, r.top + 32f * u, 22f * u, th.text, true)
        button(c, RectF(r.left + 20f * u, r.top + 62f * u, r.right - 20f * u, r.top + 108f * u), "Resume", th.accent, th.accentText, true, 16f * u) { g.paused = false }
        button(c, RectF(r.left + 20f * u, r.top + 120f * u, r.right - 20f * u, r.top + 166f * u), "End run", th.surfaceBg, th.text, true, 15f * u) { g.paused = false; gravFinish() }
    } else if (g.offer && t - g.overAt > 450L) {
        bgDim(c)
        addHit(RectF(0f, 0f, w, h)) {}
        val r = RectF(28f * u, h / 2f - 120f * u, w - 28f * u, h / 2f + 120f * u)
        bgCard(c, r)
        textC(c, "Crashed!", w / 2f, r.top + 30f * u, 22f * u, th.text, true)
        textC(c, "Score ${fmt(v.optLong("score"))} · ${v.optLong("dist")} m", w / 2f, r.top + 60f * u, 14f * u, th.muted, true)
        button(c, RectF(r.left + 20f * u, r.top + 84f * u, r.right - 20f * u, r.top + 130f * u), "▶ Watch ad to revive", th.accent, th.accentText, true, 15f * u) { xcmd("gf_revive") }
        button(c, RectF(r.left + 20f * u, r.top + 142f * u, r.right - 20f * u, r.top + 188f * u), "No thanks", th.surfaceBg, th.text, true, 15f * u) { gravFinish() }
        textC(c, "One revive per run", w / 2f, r.bottom - 14f * u, 11f * u, th.muted)
    } else if (g.done && t - g.doneAt > 600L) {
        gravResultCard(c, v)
    }
}

private fun GameView.gravResultCard(c: Canvas, v: JSONObject) {
    val th = theme
    val g = gf
    bgDim(c)
    addHit(RectF(0f, 0f, w, h)) {}
    val r = RectF(24f * u, h / 2f - 150f * u, w - 24f * u, h / 2f + 150f * u)
    bgCard(c, r)
    val mode = v.optString("mode")
    textC(c, if (mode == "time") "Time's up!" else "Run over", w / 2f, r.top + 30f * u, 22f * u, th.text, true)
    val score = v.optLong("score")
    textC(c, fmt(score), w / 2f, r.top + 70f * u, 38f * u, th.accent, true)
    val gs = gsave()
    val best = gs?.optLong("best_score") ?: 0L
    val casual = !g.room && mode != "practice" && !v.optBoolean("ranked")
    if (casual && score > 0 && score >= best) textC(c, "★ New best!", w / 2f, r.top + 98f * u, 14f * u, 0xFFFFC94D.toInt(), true)
    else if (casual) textC(c, "Best: " + fmt(best), w / 2f, r.top + 98f * u, 13f * u, th.muted)
    val line = "${v.optLong("dist")} m · ${v.optInt("coins_got")} coins collected"
    textC(c, line, w / 2f, r.top + 128f * u, fit(line, 13f * u, r.width() - 24f * u), th.text)
    val paid = g.last?.optLong("coins") ?: 0L
    val coinTxt = when {
        g.room || v.optBoolean("ranked") -> "Ranked race: no coins"
        mode == "practice" -> "Practice pays no coins"
        paid > 0 -> "🪙 +$paid"
        else -> "No coins this time (cap reached or too short)"
    }
    textC(c, coinTxt, w / 2f, r.top + 156f * u, fit(coinTxt, 15f * u, r.width() - 24f * u, true), th.text, true)
    if (g.room) {
        button(c, RectF(r.left + 20f * u, r.bottom - 64f * u, r.right - 20f * u, r.bottom - 18f * u), "Back to room", th.accent, th.accentText, true, 16f * u) { roomLeaveFromGame() }
    } else {
        val bw = (r.width() - 52f * u) / 2f
        button(c, RectF(r.left + 20f * u, r.bottom - 64f * u, r.left + 20f * u + bw, r.bottom - 18f * u), "Menu", th.surfaceBg, th.text, true, 15f * u) { g.screen = "menu" }
        button(c, RectF(r.right - 20f * u - bw, r.bottom - 64f * u, r.right - 20f * u, r.bottom - 18f * u), "Retry", th.accent, th.accentText, true, 15f * u) { gravRestart() }
    }
}
