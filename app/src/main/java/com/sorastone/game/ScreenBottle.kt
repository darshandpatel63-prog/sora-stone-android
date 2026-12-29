package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Bottle Flip UI state. All rules/physics live in Rust (`core/.../games/bottle`); this file draws and forwards input. */
class BottleUi {
    var screen = "menu" // menu | play
    var mode = "endless"
    var tab = 0 // 0 bottles, 1 trails
    var sel = ""
    var room = false
    var v: JSONObject? = null
    var last: JSONObject? = null
    var done = false
    var doneAt = 0L
    var paused = false
    var confirmLeave = false
    var lastT = 0L
    var drag = 0 // 0 none, 1 aim, 2 spin slider
    var sx = 0f
    var sy = 0f
    var cx = 0f
    var cy = 0f
    var spin = 0.6f
    var prevState = ""
    var popText = ""
    var popAt = 0L
    var popGood = true
    var pts: List<FloatArray> = emptyList()
    var pvAt = 0L
    var pvKey = ""
    val trail = ArrayList<FloatArray>() // x, y (world), time
    var reportAt = 0L
    var menuH = 0f
    val sliderR = RectF()
    val path = Path()
    var s = 38f
    var gy = 0f
    var cam = 0.0
}

// ============================================================================ shared helpers (also used by ScreenGravity.kt)

internal fun JSONArray?.bgStrs(): List<String> {
    if (this == null) return emptyList()
    val o = ArrayList<String>()
    for (i in 0 until length()) o.add(optString(i))
    return o
}

internal fun JSONArray?.bgObjs(): List<JSONObject> {
    if (this == null) return emptyList()
    val o = ArrayList<JSONObject>()
    for (i in 0 until length()) { val x = optJSONObject(i); if (x != null) o.add(x) }
    return o
}

internal fun bgMix(a: Int, b: Int, f: Float): Int {
    val g = f.coerceIn(0f, 1f)
    fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * g).toInt()
    return Color.argb(255, ch(16), ch(8), ch(0))
}

internal val BG_RARITY_NAMES = arrayOf("Common", "Rare", "Epic", "Legendary")
internal val BG_RARITY_COLORS = intArrayOf(0xFF8A94A6.toInt(), 0xFF3D8BD9.toInt(), 0xFF9B5DE5.toInt(), 0xFFF2B01E.toInt())
private val BG_TRAIL_NAMES = arrayOf("Plain", "Soft glow", "Bubbles", "Sparks", "Comet", "Rainbow", "Lightning", "Stardust", "Aurora")
private val BG_RAINBOW = intArrayOf(0xFFFF5A5A.toInt(), 0xFFFFC94D.toInt(), 0xFF6BDB6B.toInt(), 0xFF4DA6FF.toInt(), 0xFFB07CFF.toInt())

internal fun GameView.bgWrap(s: String, size: Float, maxW: Float): List<String> {
    val out = ArrayList<String>()
    var line = ""
    for (word in s.split(" ")) {
        val tryL = if (line.isEmpty()) word else "$line $word"
        if (line.isNotEmpty() && measure(tryL, size) > maxW) { out.add(line); line = word } else line = tryL
    }
    if (line.isNotEmpty()) out.add(line)
    return out
}

internal fun GameView.bgPrice(it: JSONObject, wallet: String): String = when {
    it.optInt("diamonds") > 0 -> "💎 " + it.optInt("diamonds")
    it.optInt("coins") > 0 -> walletIcon(wallet) + " " + it.optInt("coins") * walletRate(wallet)
    else -> "Free"
}

internal fun GameView.bgDim(c: Canvas, a: Float = 0.62f) {
    fillP.shader = null
    fillP.color = al(Color.BLACK, a)
    c.drawRect(0f, 0f, w, h, fillP)
}

internal fun GameView.bgCard(c: Canvas, r: RectF) {
    fillRR(c, r, 14f * u, theme.surfaceBg)
    strokeRR(c, r, 14f * u, theme.surfaceBorder, 1.2f * u)
}

/** Modal with a title, wrapped text and two buttons. Registers a full-screen hit so nothing below is tappable. */
internal fun GameView.bgDialog(c: Canvas, title: String, text: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) {
    val th = theme
    bgDim(c)
    addHit(RectF(0f, 0f, w, h)) {}
    val cw = w - 56f * u
    val lines = bgWrap(text, 13f * u, cw - 32f * u)
    val ch = 120f * u + lines.size * 18f * u
    val r = RectF(28f * u, (h - ch) / 2f, 28f * u + cw, (h + ch) / 2f)
    bgCard(c, r)
    textC(c, title, r.centerX(), r.top + 28f * u, 19f * u, th.text, true)
    for ((i, l) in lines.withIndex()) textC(c, l, r.centerX(), r.top + 56f * u + i * 18f * u, 13f * u, th.muted)
    val by = r.bottom - 58f * u
    val bw = (cw - 44f * u) / 2f
    button(c, RectF(r.left + 16f * u, by, r.left + 16f * u + bw, by + 44f * u), no, th.surfaceBg, th.text, true, 14f * u) { onNo() }
    button(c, RectF(r.right - 16f * u - bw, by, r.right - 16f * u, by + 44f * u), yes, th.accent, th.accentText, true, 14f * u) { onYes() }
}

/** Trail effect behind a moving hero. pts = screen points [x, y, age 0 (fresh)..1 (old)]. */
internal fun GameView.bgTrail(c: Canvas, pts: List<FloatArray>, style: Int, c1: Int, c2: Int, r: Float) {
    if (style <= 0 || pts.size < 2) return
    for (i in pts.indices) {
        val p = pts[i]
        val a = (1f - p[2]).coerceIn(0f, 1f)
        val jx = sin(i * 12.9898f) * r
        val jy = sin(i * 78.233f + 1f) * r
        when (style) {
            1 -> circle(c, p[0], p[1], r * 0.8f * a, al(c1, 0.45f * a))
            2 -> if (i % 2 == 0) {
                strokeP.color = al(c2, a); strokeP.strokeWidth = 1.5f * u
                c.drawCircle(p[0] + jx * 0.4f, p[1] + jy * 0.4f, r * (0.3f + 0.5f * (1f - a)), strokeP)
            }
            3 -> if (i % 2 == 0) circle(c, p[0] + jx, p[1] + jy, r * 0.28f * a + 1f, bgMix(c1, c2, i % 5 / 4f))
            4 -> { circle(c, p[0], p[1], r * a * 1.2f, al(c2, 0.35f * a)); circle(c, p[0], p[1], r * a * 0.6f, al(c1, a)) }
            5 -> for (k in -1..1) circle(c, p[0], p[1] + k * r * 0.55f, r * 0.35f * a + 0.5f, al(BG_RAINBOW[(i / 2 + k + 1 + 5) % 5], a))
            6 -> circle(c, p[0] + jx * 0.9f, p[1] + jy * 0.9f, r * 0.3f * a + 1f, if (i % 2 == 0) c1 else c2)
            7 -> if (i % 2 == 0) { circle(c, p[0] + jx, p[1] + jy, r * 0.22f * a + 1f, c1); circle(c, p[0] + jx * 1.5f, p[1] - jy, r * 0.12f * a + 0.5f, c2) }
            else -> { circle(c, p[0], p[1], r * a, al(bgMix(c1, c2, i / pts.size.toFloat()), 0.5f * a)) }
        }
    }
}

/**
 * Grid of cosmetic cards + a detail panel for the selected one. Draws in the current (possibly scrolled) coordinate
 * space; returns its total height.
 */
internal fun GameView.bgShop(
    c: Canvas, x0: Float, y0: Float, wd: Float, items: List<JSONObject>, owned: Set<String>, eq: String, sel: String,
    describe: (JSONObject) -> String, pick: (String) -> Unit, buy: (String) -> Unit, equip: (String) -> Unit,
    wallet: String
): Float {
    val th = theme
    val cols = 3
    val gap = 8f * u
    val cw = (wd - gap * (cols - 1)) / cols
    val chh = 78f * u
    val selId = if (items.any { it.optString("id") == sel }) sel else eq
    for ((i, it) in items.withIndex()) {
        val id = it.optString("id")
        val col = i % cols
        val row = i / cols
        val r = RectF(x0 + col * (cw + gap), y0 + row * (chh + gap), x0 + col * (cw + gap) + cw, y0 + row * (chh + gap) + chh)
        val rar = it.optInt("rarity").coerceIn(0, 3)
        fillRR(c, r, 12f * u, th.surfaceBg)
        if (id == selId) strokeRR(c, r, 12f * u, th.accent, 2.6f * u) else strokeRR(c, r, 12f * u, al(BG_RARITY_COLORS[rar], 0.7f), 1.3f * u)
        val c1 = parseColor(it.optString("c1"), Color.WHITE)
        val c2 = parseColor(it.optString("c2"), Color.GRAY)
        circle(c, r.centerX(), r.top + 24f * u, 16f * u, c2)
        circle(c, r.centerX(), r.top + 24f * u, 10.5f * u, c1)
        val nm = it.optString("name")
        textC(c, nm, r.centerX(), r.top + 50f * u, fit(nm, 11.5f * u, cw - 8f * u, true), th.text, true)
        val st = when {
            id == eq -> "✓ Equipped"
            owned.contains(id) -> "Owned"
            else -> bgPrice(it, wallet)
        }
        textC(c, st, r.centerX(), r.top + 66f * u, fit(st, 10.5f * u, cw - 8f * u, true), if (id == eq) th.accent else th.muted, true)
        addHit(r) { pick(id) }
    }
    val rows = (items.size + cols - 1) / cols
    var y = y0 + rows * (chh + gap) + 2f * u
    val cur = items.firstOrNull { it.optString("id") == selId }
    if (cur != null) {
        val lines = bgWrap(describe(cur), 12f * u, wd - 28f * u)
        val ph = 62f * u + lines.size * 16f * u + 52f * u
        val r = RectF(x0, y, x0 + wd, y + ph)
        bgCard(c, r)
        val rar = cur.optInt("rarity").coerceIn(0, 3)
        textL(c, cur.optString("name"), r.left + 14f * u, r.top + 22f * u, 16f * u, th.text, true)
        textR(c, BG_RARITY_NAMES[rar], r.right - 14f * u, r.top + 22f * u, 12f * u, BG_RARITY_COLORS[rar], true)
        for ((i, l) in lines.withIndex()) textL(c, l, r.left + 14f * u, r.top + 48f * u + i * 16f * u, 12f * u, th.muted)
        val id = cur.optString("id")
        val br = RectF(r.left + 14f * u, r.bottom - 54f * u, r.right - 14f * u, r.bottom - 10f * u)
        val dia = cur.optInt("diamonds")
        val coin = cur.optInt("coins")
        when {
            id == eq -> button(c, br, "Equipped", th.accent, th.accentText, false) {}
            owned.contains(id) -> button(c, br, "Equip", th.accent, th.accentText) { equip(id) }
            else -> {
                val coinPrice = gamePrice(wallet, coin)
                val have = if (dia > 0) prof.optLong("diamonds") >= dia else coinPrice.second
                val label = (if (have) "Buy  " else "Need  ") + (if (dia > 0 || coin == 0) bgPrice(cur, wallet) else coinPrice.first)
                button(c, br, label, th.accent, th.accentText, have) { buy(id) }
            }
        }
        y += ph
    }
    return y - y0
}

// ============================================================================ state access

private fun GameView.bsave(): JSONObject? = game.state.optJSONObject("x")?.optJSONObject("bsave")
private fun GameView.bcat(): JSONObject? = game.xcat.optJSONObject("bottle")

private val BF_MODES = arrayOf("endless", "target", "time", "practice", "daily")
private val BF_MODE_NAMES = mapOf("endless" to "Endless", "target" to "Target", "time" to "Time attack", "practice" to "Practice", "daily" to "Daily")
private val BF_MODE_DESC = mapOf(
    "endless" to "Land on every platform. The first fail ends the run.",
    "target" to "Land close to the mark: up to 10 points per throw. The first fail ends the run.",
    "time" to "60 seconds. Land as many as you can; fails do not end the run.",
    "practice" to "The aim guide is always on and powers are almost unlimited. Pays no coins and does not change your best.",
    "daily" to "Same platforms for everyone today. Endless rules."
)

// ============================================================================ entry points

fun GameView.bottleOpen() {
    val b = bf
    ui = "bottle"
    b.screen = "menu"
    b.room = false
    b.paused = false
    b.confirmLeave = false
    b.drag = 0
    b.sel = bsave()?.optString("bottle").orEmpty()
    b.tab = 0
}

/** Ranked room race: same seed for everybody, endless rules, no powers, no payout. */
fun GameView.bottleRoomStart(seed: Long) {
    ui = "bottle"
    bf.room = true
    bottleStart("endless", true, seed)
}

private fun GameView.bottleStart(mode: String, ranked: Boolean, seed: Long) {
    val b = bf
    val bs = bsave()
    val cfg = JSONObject().put("mode", mode).put("seed", seed).put("ranked", ranked)
    cfg.put("bottle", bs?.optString("bottle", "water") ?: "water")
    if (!ranked) {
        val pw = bs?.optJSONArray("powers")
        if (pw != null) cfg.put("powers", pw)
    }
    val out = xcmd("bf_new", JSONObject().put("cfg", cfg))
    val o = out.optJSONObject("bf")
    if (o == null || !o.optBoolean("ok")) {
        notice = o?.optString("err").orEmpty().ifEmpty { "Could not start" }
        noticeAt = t
        if (b.room) roomLeaveFromGame()
        return
    }
    b.v = o.optJSONObject("view")
    b.last = null
    b.done = false
    b.doneAt = 0L
    b.paused = false
    b.confirmLeave = false
    b.drag = 0
    b.pts = emptyList()
    b.trail.clear()
    b.prevState = ""
    b.popAt = 0L
    b.lastT = t
    b.reportAt = 0L
    b.screen = "play"
    ui = "bottle"
}

private fun GameView.bottleRestart() {
    val b = bf
    if (b.room) return
    val mode = b.mode
    val seed = if (mode == "daily") game.dateKey().replace("-", "").toLongOrNull() ?: 1L else java.util.Random().nextInt(Int.MAX_VALUE).toLong()
    bottleStart(mode, false, seed)
}

private fun GameView.bottleFinish() {
    val b = bf
    if (b.done) return
    b.done = true
    b.doneAt = t
    val out = xcmd("bf_finish")
    b.last = out.optJSONObject("bf")?.optJSONObject("last")
    if (b.room) roomScoreReport(b.v?.optLong("score") ?: 0L, true)
}

fun GameView.bottleBack(): Boolean {
    val b = bf
    if (b.screen == "play") {
        if (b.room) {
            if (b.done) roomLeaveFromGame() else b.confirmLeave = !b.confirmLeave
            return true
        }
        if (b.done) { b.screen = "menu"; return true }
        b.paused = !b.paused
        return true
    }
    goHome()
    return true
}

fun GameView.bottlePause() {
    val b = bf
    if (ui == "bottle" && b.screen == "play" && !b.room && !b.done) b.paused = true
}

fun GameView.bottleCancel() {
    bf.drag = 0
    bf.pts = emptyList()
}

private fun GameView.bfOverlay(): Boolean {
    val b = bf
    return b.paused || b.confirmLeave || (b.done && t - b.doneAt > 800L)
}

fun GameView.bottleDown(x: Float, y: Float): Boolean {
    val b = bf
    if (b.screen != "play" || b.done || bfOverlay() || hits.any { it.r.contains(x, y) }) return false
    val v = b.v ?: return false
    if (v.optString("state") != "aim") return false
    val sr = b.sliderR
    if (y >= sr.top - 10f * u && y <= sr.bottom + 10f * u && x >= sr.left - 14f * u && x <= sr.right + 14f * u) {
        b.drag = 2
        bfSetSpin(x)
        return true
    }
    if (y > sr.top - 70f * u) return false
    b.drag = 1
    b.sx = x; b.sy = y; b.cx = x; b.cy = y
    return true
}

private fun GameView.bfSetSpin(x: Float) {
    val sr = bf.sliderR
    var s = ((x - sr.left) / max(1f, sr.width()) * 2f - 1f).coerceIn(-1f, 1f)
    if (abs(s) < 0.06f) s = 0f
    bf.spin = s
}

fun GameView.bottleMove(x: Float, y: Float) {
    val b = bf
    if (b.drag == 2) { bfSetSpin(x); bfPreview(); return }
    if (b.drag != 1) return
    b.cx = x; b.cy = y
    bfPreview()
}

private fun GameView.bfAim(): Triple<Double, Double, Boolean> {
    val b = bf
    val dx = b.sx - b.cx
    val dy = b.cy - b.sy
    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
    val pw = (len / (150f * u)).coerceIn(0f, 1f)
    val ang = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).coerceIn(20.0, 80.0)
    return Triple(pw.toDouble(), ang, len >= 22f * u)
}

/** Dotted path from Rust; only asked when the rules allow it (practice or Focus armed). */
private fun GameView.bfPreview() {
    val b = bf
    val v = b.v ?: return
    if (b.drag == 0 || v.optBoolean("ranked")) return
    val allowed = v.optString("mode") == "practice" || (v.optJSONObject("armed")?.optBoolean("focus") ?: false)
    if (!allowed) { b.pts = emptyList(); return }
    val (p, a, ok) = bfAim()
    if (!ok) { b.pts = emptyList(); return }
    if (t - b.pvAt < 60L) return
    val key = "%.2f|%.1f|%.2f".format(p, a, b.spin)
    if (key == b.pvKey) return
    b.pvAt = t; b.pvKey = key
    val o = xcmd("bf_preview", args("power" to p, "angle" to a, "spin" to b.spin.toDouble()))
    val arr = o.optJSONObject("bf")?.optJSONArray("pts")
    val list = ArrayList<FloatArray>()
    if (arr != null) for (i in 0 until min(arr.length(), 130)) {
        val q = arr.optJSONArray(i) ?: continue
        list.add(floatArrayOf(q.optDouble(0).toFloat(), q.optDouble(1).toFloat()))
    }
    b.pts = list
}

fun GameView.bottleUp(x: Float, y: Float) {
    val b = bf
    val d = b.drag
    b.drag = 0
    if (d == 2) { b.pts = emptyList(); return }
    if (d != 1) return
    b.cx = x; b.cy = y
    val v = b.v
    b.pts = emptyList(); b.pvKey = ""
    if (v == null || v.optString("state") != "aim" || b.done || bfOverlay()) return
    val (p, a, ok) = bfAim()
    if (!ok) return
    val o = xcmd("bf_act", args("a" to JSONObject().put("t", "launch").put("power", p).put("angle", a).put("spin", b.spin.toDouble())))
    val bo = o.optJSONObject("bf")
    if (bo != null && bo.optBoolean("ok")) {
        bo.optJSONObject("view")?.let { b.v = it }
        b.trail.clear()
        sfx.play("bf_flip")
    }
}

private fun GameView.bfUse(id: String) {
    val o = xcmd("bf_act", args("a" to JSONObject().put("t", "use").put("id", id)))
    o.optJSONObject("bf")?.optJSONObject("view")?.let { bf.v = it }
}

// ============================================================================ drawing

fun GameView.drawBottle(c: Canvas) {
    if (bf.screen == "play") bottlePlay(c) else bottleMenu(c)
}

private fun GameView.bottleMenu(c: Canvas) {
    val th = theme
    val b = bf
    val top = drawHeader(c, "Bottle Flip")
    addHit(RectF(10f * u, 10f * u, 54f * u, 54f * u)) { bottleBack() }
    val pad = 14f * u
    val cw = w - pad * 2f
    val barH = 66f * u
    val vp = RectF(0f, top, w, h - barH)
    val bs = bsave()
    val cat = bcat()
    beginScroll(c, "bf_menu", vp, b.menuH)
    var y = top + 2f * u
    textL(c, "MODE", pad, y + 8f * u, 11f * u, th.muted, true)
    y += 20f * u
    val gap = 8f * u
    val chw = (cw - gap * 2f) / 3f
    for ((i, m) in BF_MODES.withIndex()) {
        val r = RectF(pad + (i % 3) * (chw + gap), y + (i / 3) * 46f * u, pad + (i % 3) * (chw + gap) + chw, y + (i / 3) * 46f * u + 40f * u)
        val on = b.mode == m
        button(c, r, BF_MODE_NAMES[m] ?: m, if (on) th.accent else th.surfaceBg, if (on) th.accentText else th.text, true, 13f * u) { b.mode = m }
        if (!on) strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
    }
    y += 2 * 46f * u + 2f * u
    val dl = bgWrap(BF_MODE_DESC[b.mode] ?: "", 12f * u, cw - 28f * u)
    val dr = RectF(pad, y, pad + cw, y + 22f * u + dl.size * 16f * u)
    bgCard(c, dr)
    for ((i, l) in dl.withIndex()) textL(c, l, pad + 14f * u, dr.top + 18f * u + i * 16f * u, 12f * u, th.text)
    y = dr.bottom + 10f * u

    // best + reward hint
    val sr = RectF(pad, y, pad + cw, y + 92f * u)
    bgCard(c, sr)
    val bw3 = cw / 3f
    val stats = listOf("Best score" to (bs?.optLong("best_score") ?: 0L), "Best streak" to (bs?.optLong("best_streak") ?: 0L), "Landings" to (bs?.optLong("best_landings") ?: 0L))
    for ((i, st) in stats.withIndex()) {
        textC(c, fmt(st.second), pad + bw3 * (i + 0.5f), sr.top + 22f * u, 20f * u, th.text, true)
        textC(c, st.first, pad + bw3 * (i + 0.5f), sr.top + 42f * u, 11f * u, th.muted)
    }
    val hint = if (b.mode == "practice") "Practice pays no coins." else tr("🍾 Coins you earn here are Bottle coins (up to 20 per run)", "🍾 અહીં કમાયેલા સિક્કા Bottle wallet માં જમા થાય છે (દરેક run માં 20 સુધી)")
    textC(c, hint, sr.centerX(), sr.bottom - 24f * u, fit(hint, 12f * u, cw - 20f * u), th.muted)
    textC(c, "Perfect = 2🍾 · stable = 1🍾", sr.centerX(), sr.bottom - 9f * u, 10.5f * u, th.muted)
    y = sr.bottom + 12f * u

    // picker
    textL(c, "CUSTOMISE", pad, y + 8f * u, 11f * u, th.muted, true)
    y += 20f * u
    val tabs = arrayOf("Bottles", "Trails")
    for (i in 0..1) {
        val r = RectF(pad + i * (cw / 2f + 4f * u - 4f * u) + (if (i == 1) 4f * u else 0f), y, pad + (i + 1) * cw / 2f - (if (i == 0) 4f * u else 0f), y + 38f * u)
        val on = b.tab == i
        button(c, r, tabs[i], if (on) th.accent else th.surfaceBg, if (on) th.accentText else th.text, true, 13f * u) { b.tab = i; b.sel = "" }
        if (!on) strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
    }
    y += 48f * u
    val kind = if (b.tab == 0) "bottle" else "trail"
    val items = (cat?.optJSONArray(if (b.tab == 0) "bottles" else "trails")).bgObjs()
    val owned = (bs?.optJSONArray(if (b.tab == 0) "bottles" else "trails")).bgStrs().toSet()
    val eq = bs?.optString(kind).orEmpty()
    val sel = if (b.sel.isEmpty()) eq else b.sel
    y += bgShop(
        c, pad, y, cw, items, owned, eq, sel,
        { if (b.tab == 0) it.optString("note") else "Trail effect: " + (BG_TRAIL_NAMES.getOrNull(it.optInt("style")) ?: "Special") + ". Cosmetic only." },
        { b.sel = it },
        { id -> xcmd("bf_buy", args("kind" to kind, "id" to id)); b.sel = id },
        { id -> xcmd("bf_equip", args("kind" to kind, "id" to id)); cmd("state"); b.sel = id },
        "bottle"
    )
    y += 14f * u

    // powers
    textL(c, "POWERS (free, off in ranked races)", pad, y + 8f * u, 11f * u, th.muted, true)
    y += 20f * u
    val powers = (cat?.optJSONArray("powers")).bgObjs()
    val pr0 = y
    var ph = 10f * u
    for (p in powers) ph += 18f * u + bgWrap(p.optString("desc"), 11.5f * u, cw - 28f * u).size * 15f * u + 6f * u
    val pr = RectF(pad, pr0, pad + cw, pr0 + ph)
    bgCard(c, pr)
    var py = pr0 + 14f * u
    for (p in powers) {
        textL(c, p.optString("name") + "  ×" + p.optInt("uses"), pad + 14f * u, py, 13f * u, th.text, true)
        py += 17f * u
        for (l in bgWrap(p.optString("desc"), 11.5f * u, cw - 28f * u)) { textL(c, l, pad + 14f * u, py, 11.5f * u, th.muted); py += 15f * u }
        py += 6f * u
    }
    y = pr.bottom + 16f * u
    b.menuH = y - top
    endScroll(c)

    // sticky start bar
    fillRR(c, RectF(0f, h - barH, w, h + 4f * u), 0f, th.surfaceBg)
    fillP.color = al(th.divider, 0.6f); c.drawRect(0f, h - barH, w, h - barH + 1.2f * u, fillP)
    button(c, RectF(pad, h - barH + 10f * u, w - pad, h - 10f * u), "Start · " + (BF_MODE_NAMES[b.mode] ?: ""), th.accent, th.accentText, true, 16f * u) {
        bottleRestart()
    }
}

private fun resultLabel(kind: String): String = when (kind) {
    "perfect" -> "PERFECT!"
    "stable" -> "Nice landing!"
    "edge" -> "On the edge…"
    "side" -> "Fell over"
    "bounce_out" -> "Bounced out"
    else -> "Missed"
}

private fun GameView.bottleStep() {
    val b = bf
    val dt = (t - b.lastT).coerceIn(0L, 50L)
    b.lastT = t
    if (b.paused || b.confirmLeave || b.done || overlayBlocking()) return
    val nv = game.sim("bottle", dt.toInt(), "")
    if (nv.optString("state").isNotEmpty()) b.v = nv
    val v = b.v ?: return
    val st = v.optString("state")
    if (st != b.prevState) {
        val prev = b.prevState
        if (st == "result" || (st == "over" && (prev == "fly" || prev == "settle"))) {
            val res = v.optJSONObject("result")
            if (res != null) {
                val ok = res.optBoolean("success")
                b.popGood = ok
                b.popText = resultLabel(res.optString("kind")) + (if (ok) "  +" + res.optInt("pts") else "") + (if (res.optBoolean("recovered")) "\nLucky Recovery!" else "")
                b.popAt = t
                sfx.play(if (ok) "bf_land" else "soft")
            }
        }
        b.prevState = st
    }
    if (st == "fly" || st == "settle" || st == "result") {
        val bo = v.optJSONObject("bottle")
        if (bo != null) {
            val x = bo.optDouble("cx").toFloat(); val y = bo.optDouble("cy").toFloat()
            val l = b.trail.lastOrNull()
            if (l == null || hypot(l[0] - x, l[1] - y) > 0.06f) b.trail.add(floatArrayOf(x, y, t.toFloat()))
        }
    }
    while (b.trail.isNotEmpty() && t - b.trail[0][2] > 900f) b.trail.removeAt(0)
    if (b.room && t - b.reportAt >= 500L) { b.reportAt = t; roomScoreReport(v.optLong("score"), false) }
    if (v.optBoolean("over") && !b.done) bottleFinish()
}

private fun GameView.bfX(x: Double): Float = (w / 2f + (x - bf.cam) * bf.s).toFloat()
private fun GameView.bfY(y: Double): Float = bf.gy - (y * bf.s).toFloat()

private fun GameView.bfPlat(c: Canvas, p: JSONObject?, target: Boolean) {
    if (p == null) return
    val x0 = bfX(p.optDouble("x0")); val x1 = bfX(p.optDouble("x1"))
    if (x1 < -10f || x0 > w + 10f) return
    val gy = bf.gy
    val depth = 1.5f * bf.s
    val body = if (target) 0xFF5E8F5A.toInt() else 0xFF8A6A4A.toInt()
    val topC = if (target) 0xFF86C27A.toInt() else 0xFFB48A5E.toInt()
    fillRR(c, RectF(x0, gy, x1, gy + depth), 7f * u, body)
    fillRR(c, RectF(x0, gy, x1, gy + 9f * u), 5f * u, topC)
    val tx = p.optDouble("tx", Double.NaN)
    if (target && !tx.isNaN()) {
        val px = bfX(tx)
        fillRR(c, RectF(px - 15f * u, gy - 2f * u, px + 15f * u, gy + 3f * u), 2.5f * u, 0xFFE5484D.toInt())
        val pa = bf.path
        pa.reset(); pa.moveTo(px, gy - 5f * u); pa.lineTo(px - 7f * u, gy - 18f * u); pa.lineTo(px + 7f * u, gy - 18f * u); pa.close()
        fillP.shader = null; fillP.color = 0xFFE5484D.toInt(); c.drawPath(pa, fillP)
    }
}

private fun GameView.bfBottle(c: Canvas, bo: JSONObject, fill: Float, c1: Int, c2: Int) {
    val s = bf.s
    val px = bfX(bo.optDouble("cx")); val py = bfY(bo.optDouble("cy"))
    val ang = bo.optDouble("angle")
    val bw = 0.5f * s; val bh = 1.4f * s
    c.save()
    c.translate(px, py)
    c.rotate(-Math.toDegrees(ang).toFloat())
    val body = RectF(-bw / 2f, -bh / 2f + bh * 0.28f, bw / 2f, bh / 2f)
    val neck = RectF(-bw * 0.22f, -bh / 2f + bh * 0.04f, bw * 0.22f, -bh / 2f + bh * 0.34f)
    val cap = RectF(-bw * 0.27f, -bh / 2f, bw * 0.27f, -bh / 2f + bh * 0.08f)
    fillRR(c, neck, 3f * u, al(Color.WHITE, 0.35f))
    fillRR(c, body, bw * 0.28f, al(Color.WHITE, 0.3f))
    val wt = max(bh / 2f - fill * bh, body.top + 2f)
    val water = RectF(body.left + 2f, wt, body.right - 2f, body.bottom - 2f)
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, water.top, 0f, water.bottom, c1, c2, Shader.TileMode.CLAMP)
    c.drawRoundRect(water, bw * 0.22f, bw * 0.22f, fillP)
    fillP.shader = null
    strokeRR(c, body, bw * 0.28f, al(Color.WHITE, 0.85f), 1.6f * u)
    strokeRR(c, neck, 3f * u, al(Color.WHITE, 0.85f), 1.4f * u)
    fillRR(c, cap, 2.5f * u, c2)
    c.restore()
}

private fun GameView.bottlePlay(c: Canvas) {
    val th = theme
    val b = bf
    bottleStep()
    drawBackdrop(c)
    val v = b.v
    if (v == null) {
        textC(c, "Loading…", w / 2f, h / 2f, 16f * u, th.muted)
        button(c, RectF(w / 2f - 80f * u, h / 2f + 30f * u, w / 2f + 80f * u, h / 2f + 74f * u), "Menu", th.accent, th.accentText) { b.screen = "menu" }
        return
    }
    val state = v.optString("state")
    val bs = bsave()
    val cat = bcat()
    val bo = v.optJSONObject("bottle")
    b.s = w / 9.5f
    val ctrlTop = h - 112f * u
    b.gy = 64f * u + (ctrlTop - 64f * u) * 0.66f
    b.cam = v.optDouble("cam_x")
    // platforms
    bfPlat(c, v.optJSONObject("start_platform"), false)
    bfPlat(c, v.optJSONObject("platform"), true)
    bfPlat(c, v.optJSONObject("next_platform"), true)
    // colours of the equipped bottle / trail
    val eqB = bs?.optString("bottle").orEmpty()
    val eqT = bs?.optString("trail").orEmpty()
    val bItem = (cat?.optJSONArray("bottles")).bgObjs().firstOrNull { it.optString("id") == eqB }
    val tItem = (cat?.optJSONArray("trails")).bgObjs().firstOrNull { it.optString("id") == eqT }
    val c1 = parseColor(bItem?.optString("c1"), 0xFF9FD8FF.toInt())
    val c2 = parseColor(bItem?.optString("c2"), 0xFF3D8BD9.toInt())
    // trail
    if (tItem != null && b.trail.size > 1) {
        val sp = ArrayList<FloatArray>(b.trail.size)
        for (i in b.trail.indices.reversed()) {
            val q = b.trail[i]
            sp.add(floatArrayOf(bfX(q[0].toDouble()), bfY(q[1].toDouble()), ((t - q[2]) / 900f).coerceIn(0f, 1f)))
        }
        bgTrail(c, sp, tItem.optInt("style"), parseColor(tItem.optString("c1"), Color.WHITE), parseColor(tItem.optString("c2"), Color.WHITE), 7f * u)
    }
    // preview dots
    if (b.drag != 0 && b.pts.isNotEmpty()) {
        var i = 0
        for (q in b.pts) { if (i % 2 == 0) circle(c, bfX(q[0].toDouble()), bfY(q[1].toDouble()), 2.4f * u, al(Color.WHITE, 0.85f)); i++ }
    }
    if (bo != null) bfBottle(c, bo, v.optDouble("fill", 0.35).toFloat(), c1, c2)

    // aim overlay
    val overlay = bfOverlay()
    if (b.drag == 1 && bo != null) {
        val (p, a, ok) = bfAim()
        val bx = bfX(bo.optDouble("cx")); val by = bfY(bo.optDouble("cy"))
        strokeP.color = al(Color.WHITE, 0.45f); strokeP.strokeWidth = 2f * u
        c.drawLine(b.sx, b.sy, b.cx, b.cy, strokeP)
        circle(c, b.sx, b.sy, 5f * u, al(Color.WHITE, 0.6f))
        if (ok) {
            val ar = Math.toRadians(a)
            val len = 40f * u + 80f * u * p.toFloat()
            for (k in 1..6) {
                val f = k / 6f
                circle(c, bx + cos(ar).toFloat() * len * f, by - sin(ar).toFloat() * len * f, (2f + 2.5f * f) * u, al(bgMix(0xFFFFFFFF.toInt(), 0xFFFF6A3D.toInt(), p.toFloat()), 0.95f))
            }
            textC(c, "Power ${(p * 100).toInt()}% · Angle ${a.toInt()}° · Spin ${"%.1f".format(b.spin)}", w / 2f, 84f * u, 13f * u, th.text, true)
        }
    } else if (state == "aim" && !overlay && v.optInt("score") == 0 && !b.done) {
        textC(c, "Drag down-left and release to throw", w / 2f, 84f * u, 13f * u, th.muted, true)
    }

    // HUD
    val mode = v.optString("mode")
    textC(c, v.optInt("score").toString(), w / 2f, 30f * u, 30f * u, th.text, true)
    textC(c, if (v.optBoolean("ranked")) "Ranked race" else (BF_MODE_NAMES[mode] ?: mode), w / 2f, 54f * u, 11f * u, th.muted, true)
    val streak = v.optInt("streak")
    if (streak > 0) textR(c, "🔥 x$streak", w - 12f * u, 26f * u, 15f * u, th.text, true)
    if (!v.isNull("time_left")) textR(c, "⏱ ${v.optDouble("time_left").toInt()}s", w - 12f * u, 48f * u, 14f * u, th.text, true)
    val lucky = v.optJSONObject("powers")?.optInt("lucky_recovery") ?: 0
    if (lucky > 0) textR(c, "🍀 ×$lucky", w - 12f * u, 68f * u, 12f * u, th.muted, true)

    // pop-up
    if (b.popAt > 0L && t - b.popAt < 1300L) {
        val f = (t - b.popAt) / 1300f
        val lines = b.popText.split("\n")
        for ((i, l) in lines.withIndex())
            textC(c, l, w / 2f, 120f * u - f * 18f * u + i * 26f * u, (if (i == 0) 26f else 16f) * u, al(if (b.popGood) 0xFFFFD34D.toInt() else 0xFFFF7A7A.toInt(), 1f - f * f), true)
    }

    // controls
    val sr = b.sliderR
    sr.set(w * 0.2f, h - 38f * u, w * 0.84f, h - 18f * u)
    fillRR(c, RectF(0f, ctrlTop - 4f * u, w, h), 0f, al(th.surfaceBg, 0.92f))
    fillP.color = al(th.divider, 0.6f); c.drawRect(0f, ctrlTop - 4f * u, w, ctrlTop - 4f * u + 1.2f * u, fillP)
    if (!overlay) {
        // pause / leave button
        val pb = RectF(10f * u, 10f * u, 54f * u, 54f * u)
        button(c, pb, if (b.room) "✕" else "II", th.surfaceBg, th.text, true, 18f * u) { bottleBack() }
        strokeRR(c, pb, pb.height() / 2.6f, th.surfaceBorder, 1.2f * u)
        if (!v.optBoolean("ranked")) {
            val pw = v.optJSONObject("powers")
            val ar = v.optJSONObject("armed")
            val ids = arrayOf("stable_base", "soft_bounce", "focus", "air_brake")
            val names = arrayOf("Stable", "Soft", "Focus", "Brake")
            val gp = 8f * u
            val bw = (w - 28f * u - gp * 3f) / 4f
            for (i in 0..3) {
                val id = ids[i]
                val left = pw?.optInt(id) ?: 0
                val armed = ar?.optBoolean(id) ?: false
                val en = if (id == "air_brake") state == "fly" && left > 0 else state == "aim" && left > 0 && !armed
                val r = RectF(14f * u + i * (bw + gp), ctrlTop + 4f * u, 14f * u + i * (bw + gp) + bw, ctrlTop + 48f * u)
                val lab = names[i] + (if (armed) " ON" else " ×$left")
                button(c, r, lab, if (armed) th.accent else th.surfaceBg, if (armed) th.accentText else th.text, en || armed, 12f * u) { bfUse(id) }
                strokeRR(c, r, r.height() / 2.6f, th.surfaceBorder, 1.2f * u)
            }
        }
    }
    // spin slider
    textL(c, "Spin", 14f * u, sr.centerY(), 12f * u, th.muted, true)
    fillRR(c, RectF(sr.left, sr.centerY() - 3f * u, sr.right, sr.centerY() + 3f * u), 3f * u, al(th.divider, 0.6f))
    c.drawRect(sr.centerX() - 1f * u, sr.centerY() - 8f * u, sr.centerX() + 1f * u, sr.centerY() + 8f * u, fillP)
    val tx = sr.left + (b.spin + 1f) / 2f * sr.width()
    circle(c, tx, sr.centerY(), 11f * u, th.accent)
    textR(c, if (b.spin == 0f) "none" else (if (b.spin > 0f) "↻ " else "↺ ") + "%.1f".format(abs(b.spin)), w - 10f * u, sr.centerY(), 12f * u, th.text, true)

    // overlays
    if (b.confirmLeave) {
        bgDialog(c, "Leave the race?", "Your current score stays on the board, but you can't rejoin this run.", "Leave", "Stay", { roomLeaveFromGame() }, { b.confirmLeave = false })
    } else if (b.paused) {
        bgDim(c)
        addHit(RectF(0f, 0f, w, h)) {}
        val r = RectF(28f * u, h / 2f - 110f * u, w - 28f * u, h / 2f + 110f * u)
        bgCard(c, r)
        textC(c, "Paused", w / 2f, r.top + 32f * u, 22f * u, th.text, true)
        button(c, RectF(r.left + 20f * u, r.top + 62f * u, r.right - 20f * u, r.top + 108f * u), "Resume", th.accent, th.accentText, true, 16f * u) { b.paused = false }
        button(c, RectF(r.left + 20f * u, r.top + 120f * u, r.right - 20f * u, r.top + 166f * u), "End run", th.surfaceBg, th.text, true, 15f * u) {
            b.paused = false
            if (!v.optBoolean("over")) { val o = xcmd("bf_act", args("a" to JSONObject().put("t", "finish"))); o.optJSONObject("bf")?.optJSONObject("view")?.let { b.v = it } }
            bottleFinish()
        }
    } else if (b.done && t - b.doneAt > 800L) {
        bottleResultCard(c, v)
    }
}

private fun GameView.bottleResultCard(c: Canvas, v: JSONObject) {
    val th = theme
    val b = bf
    bgDim(c)
    addHit(RectF(0f, 0f, w, h)) {}
    val r = RectF(24f * u, h / 2f - 150f * u, w - 24f * u, h / 2f + 150f * u)
    bgCard(c, r)
    val mode = v.optString("mode")
    textC(c, if (mode == "time") "Time's up!" else "Run over", w / 2f, r.top + 30f * u, 22f * u, th.text, true)
    val score = v.optLong("score")
    textC(c, fmt(score), w / 2f, r.top + 70f * u, 38f * u, th.accent, true)
    val bs = bsave()
    val best = bs?.optLong("best_score") ?: 0L
    val casual = !b.room && mode != "practice" && !v.optBoolean("ranked")
    if (casual && score > 0 && score >= best) textC(c, "★ New best!", w / 2f, r.top + 98f * u, 14f * u, 0xFFFFC94D.toInt(), true)
    else if (casual) textC(c, "Best: " + fmt(best), w / 2f, r.top + 98f * u, 13f * u, th.muted)
    textC(c, "Streak ${v.optInt("best_streak")} · Landings ${v.optInt("landings")} · Perfects ${v.optInt("perfects")}", w / 2f, r.top + 128f * u, fit("Streak ${v.optInt("best_streak")} · Landings ${v.optInt("landings")} · Perfects ${v.optInt("perfects")}", 13f * u, r.width() - 24f * u), th.text)
    val paid = b.last?.optLong("coins") ?: 0L
    val coinTxt = when {
        b.room || v.optBoolean("ranked") -> "Ranked race: no coins"
        mode == "practice" -> "Practice pays no coins"
        paid > 0 -> "🍾 +$paid"
        else -> "No coins this time (cap reached or no landings)"
    }
    textC(c, coinTxt, w / 2f, r.top + 156f * u, fit(coinTxt, 15f * u, r.width() - 24f * u, true), th.text, true)
    if (b.room) {
        button(c, RectF(r.left + 20f * u, r.bottom - 64f * u, r.right - 20f * u, r.bottom - 18f * u), "Back to room", th.accent, th.accentText, true, 16f * u) { roomLeaveFromGame() }
    } else {
        val bw = (r.width() - 52f * u) / 2f
        button(c, RectF(r.left + 20f * u, r.bottom - 64f * u, r.left + 20f * u + bw, r.bottom - 18f * u), "Menu", th.surfaceBg, th.text, true, 15f * u) { b.screen = "menu" }
        button(c, RectF(r.right - 20f * u - bw, r.bottom - 64f * u, r.right - 20f * u, r.bottom - 18f * u), "Retry", th.accent, th.accentText, true, 15f * u) { bottleRestart() }
    }
}
