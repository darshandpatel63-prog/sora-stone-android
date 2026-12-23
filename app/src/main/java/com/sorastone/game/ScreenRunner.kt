package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Sora Runner 3D screens. Rules run in Rust (`core/.../games/runner`), the world is drawn by
 * OpenGL ES underneath (R3Gl/R3Scene); this Canvas layer is the menu, HUD and touch input.
 */
class RunnerUi {
    var screen = "menu" // menu | play
    var tab = 0 // 0 play, 1 heroes, 2 skills, 3 settings
    var mode = "endless"
    var room = false
    var v: JSONObject? = null
    var last: JSONObject? = null
    var done = false
    var doneAt = 0L
    var offer = false
    var overAt = 0L
    var paused = false
    var confirmLeave = false
    var hold = true
    var lastT = 0L
    val acts = ArrayList<String>()
    var downX = 0f
    var downY = 0f
    var swiped = false
    var reportAt = 0L
    var apAt = 0L
    var sndAt = 0L
    var coinAt = 0L
    var biomeShown = -1
    var biomeAt = 0L
    var perfectAt = 0L
    var seeded = 0
    val ghosts = HashMap<Int, DoubleArray>() // id -> distance, x, speed, updated at
}

private val RN_MODES = listOf("endless", "daily", "time", "lab")
private val RN_MODE_NAMES = mapOf("endless" to "Endless Chase", "daily" to "Daily Route", "time" to "Time Trial", "lab" to "Move Lab")
private val RN_MODE_DESC = mapOf(
    "endless" to "Run as far as you can. The world keeps changing.",
    "daily" to "Everyone gets the same course today.",
    "time" to "90 seconds. Chain moves for a high score.",
    "lab" to "Practise safely: nothing ends the run, no coins."
)
private val RN_GOLD = 0xFFFFD166.toInt()
private val RN_CYAN = 0xFF63E6FF.toInt()
private val RN_GLASS = 0xC80C1226.toInt()

private fun GameView.rsave(): JSONObject? = game.state.optJSONObject("x")?.optJSONObject("rsave")
private fun GameView.rcat(): JSONObject? = game.xcat.optJSONObject("runner")
private fun JSONArray?.objs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
private fun GameView.biomeName(i: Int): String = rcat()?.optJSONArray("biomes")?.optJSONObject(i)?.optString("name").orEmpty()

private fun GameView.look(): R3Look {
    val s = rsave()
    val vanara = if (rn.screen == "play") rn.v?.optBoolean("vanara") == true else s?.optString("hero") == "vanara"
    val id = s?.optString(if (vanara) "vanara_skin" else "human_skin").orEmpty()
    val c = R3_SKINS[id] ?: R3_SKINS[if (vanara) "v_forest" else "h_explorer"]!!
    return R3Look(vanara, c[0], c[1], c[2], c[3], s?.optString("pursuer") == "chudel")
}

// ============================================================================ entry points

fun GameView.runnerOpen() {
    ui = "runner"
    rn.screen = "menu"
    rn.room = false
    rn.tab = 0
    rn.paused = false
    rn.confirmLeave = false
}

/** Friends room race: same seed for everyone, equal stats, no revive, no coins. */
fun GameView.runnerRoomStart(seed: Long) {
    ui = "runner"
    rn.room = true
    rn.seeded = seed.toInt()
    runnerStart("endless", true)
}

private fun GameView.runnerStart(mode: String, ranked: Boolean) {
    val g = rn
    val a = JSONObject().put("mode", mode).put("ranked", ranked)
    if (ranked) a.put("seed", g.seeded)
    val out = xcmd("rn_new", a)
    val view = out.optJSONObject("rn")?.optJSONObject("view")
    if (view == null) {
        notice = "Could not start"; noticeAt = t
        if (g.room) roomLeaveFromGame()
        return
    }
    if (!ranked) g.mode = mode
    g.v = view
    g.last = null
    g.done = false; g.doneAt = 0L; g.offer = false; g.overAt = 0L
    g.paused = false; g.confirmLeave = false
    g.hold = !ranked
    g.acts.clear(); g.ghosts.clear()
    g.reportAt = 0L; g.apAt = 0L; g.biomeShown = -1; g.perfectAt = 0L
    g.lastT = t
    g.screen = "play"
}

private fun GameView.runnerFinish() {
    val g = rn
    if (g.done) return
    g.done = true
    g.doneAt = t
    g.offer = false
    val out = xcmd("rn_finish")
    g.last = out.optJSONObject("rn")?.optJSONObject("last")
    if (g.room) roomScoreReport(g.v?.optLong("score") ?: 0L, true)
}

private fun GameView.runnerToMenu() {
    xcmd("rn_break")
    rn.screen = "menu"
}

fun GameView.runnerBack(): Boolean {
    val g = rn
    if (g.screen == "play") {
        if (g.room) {
            if (g.done) roomLeaveFromGame() else g.confirmLeave = !g.confirmLeave
            return true
        }
        if (g.done) { runnerToMenu(); return true }
        if (g.offer) { runnerFinish(); return true }
        g.paused = !g.paused
        return true
    }
    ui = "title"
    return true
}

fun GameView.runnerPause() {
    val g = rn
    if (ui == "runner" && g.screen == "play" && !g.room && !g.done && !g.offer && !g.hold) g.paused = true
}

/** Positions of the other room players (sent by the host a few times per second). */
fun GameView.runnerGhosts(m: JSONObject) {
    val arr = m.optJSONArray("p") ?: return
    for (i in 0 until arr.length()) {
        val e = arr.getJSONArray(i)
        val id = e.getInt(0)
        if (id == room.myId) continue
        if (e.getDouble(3) > 0.5) { rn.ghosts.remove(id); continue }
        val d = e.getDouble(1)
        val old = rn.ghosts[id]
        val dt = if (old == null) 0.0 else (t - old[3]) / 1000.0
        val speed = if (old != null && dt > 0.05) ((d - old[0]) / dt).coerceIn(0.0, 30.0) else old?.get(2) ?: 11.0
        rn.ghosts[id] = doubleArrayOf(d, e.getDouble(2), speed, t.toDouble())
    }
}

// ============================================================================ input

private fun GameView.runnerOverlay(): Boolean {
    val g = rn
    return g.paused || g.confirmLeave || g.offer || (g.done && t - g.doneAt > 500L)
}

private fun GameView.padRects(): List<Pair<String, RectF>> {
    val s = 62f * u
    val y = h - s - 12f * u
    return listOf(
        "left" to RectF(10f * u, y, 10f * u + s, y + s),
        "right" to RectF(18f * u + s, y, 18f * u + 2 * s, y + s),
        "down" to RectF(w - 18f * u - 2 * s, y, w - 18f * u - s, y + s),
        "up" to RectF(w - 10f * u - s, y, w - 10f * u, y + s),
    )
}

fun GameView.runnerDown(x: Float, y: Float): Boolean {
    val g = rn
    if (g.screen != "play" || g.done || runnerOverlay() || hits.any { it.r.contains(x, y) }) return false
    if (g.hold) { g.hold = false; g.lastT = t; g.swiped = true; return true }
    g.downX = x; g.downY = y
    g.swiped = false
    if (rsave()?.optBoolean("buttons") == true) {
        padRects().firstOrNull { it.second.contains(x, y) }?.let { g.acts.add(it.first); g.swiped = true }
    }
    return true
}

fun GameView.runnerMove(x: Float, y: Float) {
    val g = rn
    if (g.swiped) return
    val need = floatArrayOf(40f, 26f, 17f)[(rsave()?.optInt("sensitivity", 1) ?: 1).coerceIn(0, 2)] * u
    val dx = x - g.downX
    val dy = y - g.downY
    if (abs(dx) < need && abs(dy) < need) return
    g.swiped = true
    g.acts.add(if (abs(dx) > abs(dy)) (if (dx > 0) "right" else "left") else (if (dy > 0) "down" else "up"))
}

fun GameView.runnerUp() {
    val g = rn
    if (!g.swiped && g.screen == "play") g.acts.add("tap")
    g.swiped = true
}

// ============================================================================ simulation step

private fun GameView.runnerStep() {
    val g = rn
    val dt = (t - g.lastT).coerceIn(0L, 60L)
    g.lastT = t
    if (g.done) return
    val frozen = g.paused || g.confirmLeave || g.hold || overlayBlocking()
    if (frozen && !g.offer) { g.acts.clear(); return }
    val arg = JSONObject().put("a", JSONArray(if (frozen) emptyList<String>() else g.acts)).toString()
    g.acts.clear()
    val nv = game.sim("runner", if (frozen) 0 else dt.toInt(), arg)
    if (!nv.has("d")) return
    g.v = nv
    if (!frozen) runnerEvents(nv.optJSONArray("ev"))
    if (g.room) {
        if (t - g.reportAt >= 500L) { g.reportAt = t; roomScoreReport(nv.optLong("score"), false) }
        if (t - g.apAt >= 200L && !nv.optBoolean("over")) {
            g.apAt = t
            val m = JSONObject().put("t", "ap").put("d", nv.optDouble("d")).put("y", nv.optDouble("x")).put("o", false)
            room.hub?.handle(0, m) ?: room.client?.send(m)
        }
    }
    if (nv.optBoolean("over")) {
        if (g.overAt == 0L) {
            g.overAt = t
            g.offer = !g.room && !nv.optBoolean("ranked") && !nv.optBoolean("revived") &&
                nv.optString("cause") != "time" && nv.optString("mode") != "lab"
        }
        if (!g.offer && t - g.overAt > 900L) runnerFinish()
    } else if (g.overAt != 0L) {
        // revived by the rewarded ad: wait for a tap before running again
        g.overAt = 0L; g.offer = false; g.hold = true
    }
}

private fun GameView.runnerEvents(ev: JSONArray?) {
    if (ev == null) return
    val g = rn
    var snd: String? = null
    for (i in 0 until ev.length()) when (ev.optString(i)) {
        "jump" -> snd = "rn_jump"
        "slide" -> snd = "rn_slide"
        "lane", "pick" -> if (snd == null) snd = "rn_lane"
        "grab" -> snd = "rn_grab"
        "swing" -> snd = "rn_jump"
        "perfect" -> g.perfectAt = t
        "turn" -> snd = "rn_turn"
        "power" -> snd = "rn_power"
        "save", "shield_break", "board_break" -> snd = "rn_power"
        "hit", "die" -> { snd = "gf_hit"; if (haptics) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        "coin" -> if (t - g.coinAt > 110L) { g.coinAt = t; sfx.play("coins") }
    }
    if (snd != null && t - g.sndAt > 60L) { g.sndAt = t; sfx.play(snd) }
}

// ============================================================================ drawing

fun GameView.drawRunner(c: Canvas) {
    val s = rsave()
    val quality = s?.optInt("quality", 1) ?: 1
    r3?.show(bannerH.toInt(), quality)
    if (rn.screen == "play") runnerPlay(c, quality) else runnerMenu(c, quality)
}

private fun GameView.submitScene(view: JSONObject, quality: Int, showcase: Boolean) {
    val host = r3 ?: return
    val ghosts = if (rn.room && !showcase) rn.ghosts.values.map { floatArrayOf((it[0] + it[2] * min(1.0, (t - it[3]) / 1000.0)).toFloat(), it[1].toFloat()) } else emptyList()
    val aspect = w / max(1f, h + topInset)
    host.submit(R3Scene.build(view, look(), (t % 600_000L) / 1000f, aspect, quality, !reduced && rsave()?.optBoolean("shake", true) != false, ghosts, showcase))
}

private fun GameView.panel(c: Canvas, r: RectF, rad: Float = 18f * u, edge: Int = RN_CYAN) {
    fillRR(c, r, rad, RN_GLASS)
    strokeRR(c, r, rad, al(edge, 0.45f), 1.4f * u)
}

private fun GameView.glow(c: Canvas, text: String, cx: Float, cy: Float, size: Float, color: Int) {
    textC(c, text, cx + 2f * u, cy + 2.5f * u, size, al(Color.BLACK, 0.55f), true)
    textC(c, text, cx, cy, size, color, true)
}

private fun GameView.chip(c: Canvas, r: RectF, label: String, on: Boolean, size: Float = 13f * u, tap: () -> Unit) {
    fillRR(c, r, r.height() / 2.4f, if (on) RN_CYAN else 0x40FFFFFF)
    textC(c, label, r.centerX(), r.centerY(), fit(label, size, r.width() - 8f * u, true), if (on) 0xFF06101F.toInt() else Color.WHITE, true)
    addHit(r, tap)
}

private fun GameView.runnerMenu(c: Canvas, quality: Int) {
    val g = rn
    // live 3D showcase behind the menu
    val tm = (t % 600_000L) / 1000.0
    val biome = 0
    val demo = JSONObject().put("d", tm * 7.0).put("x", 0).put("y", 0).put("biome", biome).put("pose", "run").put("t", 99.0)
        .put("segs", JSONArray().put(JSONArray().put(0).put(1.0e7).put(biome).put(0).put(false).put(0).put(0)))
    submitScene(demo, quality, true)

    val back = RectF(10f * u, 10f * u, 54f * u, 54f * u)
    panel(c, back, 14f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, Color.WHITE, true)
    addHit(back) { ui = "title" }
    drawWalletAt(c, w - 12f * u, 32f * u)
    glow(c, "SORA RUNNER", w / 2f, 80f * u, fit("SORA RUNNER", 36f * u, w - 40f * u, true), Color.WHITE)
    glow(c, "3 D   C H A S E", w / 2f, 108f * u, 13f * u, RN_GOLD)

    val top = max(h * 0.46f, 250f * u)
    val tabs = listOf("▶ Play", "Heroes", "Skills", "Settings")
    val gap = 6f * u
    val tw = (w - 24f * u - gap * 3) / 4f
    for ((i, name) in tabs.withIndex()) chip(c, RectF(12f * u + i * (tw + gap), top, 12f * u + i * (tw + gap) + tw, top + 36f * u), name, g.tab == i) { g.tab = i }
    val box = RectF(12f * u, top + 44f * u, w - 12f * u, h - 10f * u)
    panel(c, box)
    val vp = RectF(box.left, box.top + 6f * u, box.right, box.bottom - 6f * u)
    val s = rsave() ?: return
    val heights = floatArrayOf(330f, 660f, 320f, 330f)
    beginScroll(c, "runner${g.tab}", vp, heights[g.tab] * u)
    var y = vp.top + 6f * u
    val l = box.left + 12f * u
    val r = box.right - 12f * u
    when (g.tab) {
        0 -> {
            val half = (r - l - gap) / 2f
            for ((i, m) in RN_MODES.withIndex()) {
                val cx = l + (i % 2) * (half + gap)
                val cy = y + (i / 2) * 44f * u
                chip(c, RectF(cx, cy, cx + half, cy + 38f * u), RN_MODE_NAMES[m]!!, g.mode == m) { g.mode = m }
            }
            y += 94f * u
            textC(c, RN_MODE_DESC[g.mode]!!, w / 2f, y + 6f * u, fit(RN_MODE_DESC[g.mode]!!, 12.5f * u, r - l), al(Color.WHITE, 0.8f))
            y += 24f * u
            val go = RectF(l, y, r, y + 54f * u)
            button(c, go, "▶  START RUN", RN_GOLD, 0xFF1A1206.toInt(), true, 20f * u) { runnerStart(g.mode, false) }
            y += 70f * u
            textC(c, "BEST  ${fmt(s.optLong("best_score"))}   ·   ${fmt(s.optLong("best_dist"))} m   ·   RUNS ${s.optInt("runs")}", w / 2f, y, fit("BEST 000,000 · 000,000 m · RUNS 0000", 12.5f * u, r - l, true), RN_CYAN, true)
            y += 24f * u
            val seen = Integer.bitCount(s.optInt("biomes"))
            textC(c, "Worlds discovered $seen/6  ·  Branch transfers ${s.optLong("transfers")}", w / 2f, y, 11.5f * u, al(Color.WHITE, 0.65f))
            y += 24f * u
            textC(c, "Swipe ← → move / choose route · ↑ jump · ↓ slide", w / 2f, y, fit("Swipe ← → move / choose route · ↑ jump · ↓ slide", 11.5f * u, r - l), al(Color.WHITE, 0.65f))
            y += 18f * u
            textC(c, "Tap = grab the next branch · Friends → Create room to race", w / 2f, y, fit("Tap = grab the next branch · Friends → Create room to race", 11.5f * u, r - l), al(Color.WHITE, 0.65f))
        }
        1 -> {
            val half = (r - l - gap) / 2f
            val hero = s.optString("hero")
            chip(c, RectF(l, y, l + half, y + 40f * u), "🧍 Human", hero == "human") { xcmd("rn_equip", args("kind" to "hero", "id" to "human")) }
            chip(c, RectF(l + half + gap, y, r, y + 40f * u), "🐒 Vanara", hero == "vanara") { xcmd("rn_equip", args("kind" to "hero", "id" to "vanara")) }
            y += 46f * u
            val tip = if (hero == "vanara") "Vanara: holds a branch 1 s longer" else "Human: the balanced adventurer"
            textC(c, tip, w / 2f, y + 4f * u, 11.5f * u, al(Color.WHITE, 0.7f))
            y += 20f * u
            val owned = s.optJSONArray("owned")
            val ownedIds = if (owned == null) emptySet() else (0 until owned.length()).map { owned.getString(it) }.toSet()
            val using = s.optString(if (hero == "vanara") "vanara_skin" else "human_skin")
            for (k in rcat()?.optJSONArray("skins").objs().filter { it.optString("hero") == hero }) {
                val id = k.optString("id")
                val coins = k.optInt("coins")
                val dia = k.optInt("dia")
                val has = id in ownedIds || (coins == 0 && dia == 0)
                val row = RectF(l, y, r, y + 44f * u)
                fillRR(c, row, 12f * u, if (using == id) 0x4463E6FF else 0x22FFFFFF)
                val col = R3_SKINS[id]
                if (col != null) { circle(c, row.left + 22f * u, row.centerY(), 12f * u, col[0] or 0xFF000000.toInt()); circle(c, row.left + 30f * u, row.centerY() + 6f * u, 6f * u, col[1] or 0xFF000000.toInt()) }
                textL(c, k.optString("name"), row.left + 46f * u, row.centerY(), 13.5f * u, Color.WHITE, true)
                val label = if (using == id) "✔ Using" else if (has) "Use" else if (dia > 0) "💎 $dia" else "🪙 $coins"
                val b = RectF(row.right - 92f * u, row.top + 6f * u, row.right - 8f * u, row.bottom - 6f * u)
                button(c, b, label, if (has) 0xFF2B3A5E.toInt() else RN_GOLD, if (has) Color.WHITE else 0xFF1A1206.toInt(), using != id, 12.5f * u) {
                    if (has) xcmd("rn_equip", args("kind" to "skin", "id" to id))
                    else { xcmd("rn_buy", args("kind" to "skin", "id" to id)); xcmd("rn_equip", args("kind" to "skin", "id" to id)) }
                }
                y += 50f * u
            }
            textC(c, "Pursuer", w / 2f, y + 8f * u, 12.5f * u, RN_GOLD, true)
            y += 22f * u
            chip(c, RectF(l, y, l + half, y + 38f * u), "🏹 Hunter", s.optString("pursuer") == "hunter") { xcmd("rn_equip", args("kind" to "pursuer", "id" to "hunter")) }
            chip(c, RectF(l + half + gap, y, r, y + 38f * u), "👻 Chudel", s.optString("pursuer") == "chudel") { xcmd("rn_equip", args("kind" to "pursuer", "id" to "chudel")) }
        }
        2 -> {
            val levels = s.optJSONObject("skills")
            for (k in rcat()?.optJSONArray("skills").objs()) {
                val id = k.optString("id")
                val lv = levels?.optInt(id) ?: 0
                val row = RectF(l, y, r, y + 74f * u)
                fillRR(c, row, 14f * u, 0x22FFFFFF)
                textL(c, k.optString("name"), row.left + 12f * u, row.top + 20f * u, 15f * u, Color.WHITE, true)
                textL(c, ellipsize(k.optString("desc"), 11.5f * u, row.width() - 120f * u), row.left + 12f * u, row.top + 40f * u, 11.5f * u, al(Color.WHITE, 0.7f))
                for (i in 0 until 3) circle(c, row.left + 18f * u + i * 18f * u, row.top + 60f * u, 6f * u, if (i < lv) RN_GOLD else 0x44FFFFFF)
                val price = k.optJSONArray("prices")?.optInt(lv) ?: 0
                val b = RectF(row.right - 96f * u, row.centerY() - 18f * u, row.right - 10f * u, row.centerY() + 18f * u)
                button(c, b, if (lv >= 3) "MAX" else "🪙 $price", RN_GOLD, 0xFF1A1206.toInt(), lv < 3, 13f * u) { xcmd("rn_buy", args("kind" to "skill", "id" to id)) }
                y += 82f * u
            }
            textC(c, "Skills are not used in room races (everyone equal).", w / 2f, y + 6f * u, 11f * u, al(Color.WHITE, 0.6f))
        }
        else -> {
            textC(c, "Graphics quality", w / 2f, y + 6f * u, 12.5f * u, RN_GOLD, true)
            y += 20f * u
            val third = (r - l - gap * 2) / 3f
            for ((i, n) in listOf("Low", "Balanced", "High").withIndex()) chip(c, RectF(l + i * (third + gap), y, l + i * (third + gap) + third, y + 38f * u), n, s.optInt("quality", 1) == i) { xcmd("rn_settings", args("quality" to i)) }
            y += 48f * u
            textC(c, "Swipe sensitivity", w / 2f, y + 6f * u, 12.5f * u, RN_GOLD, true)
            y += 20f * u
            for ((i, n) in listOf("Low", "Normal", "High").withIndex()) chip(c, RectF(l + i * (third + gap), y, l + i * (third + gap) + third, y + 38f * u), n, s.optInt("sensitivity", 1) == i) { xcmd("rn_settings", args("sensitivity" to i)) }
            y += 50f * u
            val btn = s.optBoolean("buttons")
            chip(c, RectF(l, y, r, y + 40f * u), "On-screen buttons: " + if (btn) "ON" else "OFF", btn) { xcmd("rn_settings", args("buttons" to !btn)) }
            y += 48f * u
            val sh = s.optBoolean("shake", true)
            chip(c, RectF(l, y, r, y + 40f * u), "Camera shake: " + if (sh) "ON" else "OFF", sh) { xcmd("rn_settings", args("shake" to !sh)) }
        }
    }
    endScroll(c)
}

private fun GameView.runnerPlay(c: Canvas, quality: Int) {
    val g = rn
    runnerStep()
    val v = g.v ?: return
    submitScene(v, quality, false)

    // red edges when the pursuer is close
    val chase = v.optDouble("chase").toFloat()
    if (chase > 0.02f && !v.optBoolean("over")) {
        val a = (chase * 0.75f).coerceIn(0f, 0.75f)
        val red = al(0xFFFF2040.toInt(), a)
        for (side in 0..1) {
            val x0 = if (side == 0) 0f else w
            val x1 = if (side == 0) 60f * u else w - 60f * u
            fillP.shader = LinearGradient(x0, 0f, x1, 0f, red, 0, Shader.TileMode.CLAMP)
            fillP.color = Color.BLACK
            c.drawRect(min(x0, x1), 0f, max(x0, x1), h, fillP)
            fillP.shader = null
        }
    }

    // HUD
    glow(c, fmt(v.optLong("score")), w / 2f, 30f * u, 30f * u, Color.WHITE)
    glow(c, "${v.optInt("d")} m   ·   🪙 ${v.optInt("coins_got")}", w / 2f, 56f * u, 12.5f * u, RN_GOLD)
    if (!g.done) {
        val pb = RectF(10f * u, 12f * u, 52f * u, 54f * u)
        panel(c, pb, 14f * u)
        textC(c, if (g.room) "✕" else "II", pb.centerX(), pb.centerY(), 18f * u, Color.WHITE, true)
        addHit(pb) { runnerBack() }
    }
    var py = 14f * u
    for ((key, icon) in listOf("magnet" to "🧲", "shield" to "🛡", "board" to "🛹", "double" to "✖2")) {
        val left = v.optDouble(key)
        if (left <= 0.0) continue
        val chipR = RectF(w - 70f * u, py, w - 10f * u, py + 28f * u)
        panel(c, chipR, 14f * u, RN_GOLD)
        textC(c, "$icon ${left.toInt() + 1}s", chipR.centerX(), chipR.centerY(), 12.5f * u, Color.WHITE, true)
        py += 34f * u
    }
    if (v.optString("mode") == "time") glow(c, "⏱ ${max(0, 90 - v.optInt("t"))}s", 34f * u, 74f * u, 14f * u, Color.WHITE)
    val combo = v.optInt("combo")
    if (combo >= 2) glow(c, "COMBO ×$combo", w / 2f, 80f * u, (14f + min(combo, 10)) * u, RN_CYAN)
    if (t - g.perfectAt < 700L) glow(c, "PERFECT!", w / 2f, h * 0.36f, 24f * u, RN_GOLD)

    // new world banner
    val biome = v.optInt("biome")
    if (biome != g.biomeShown) { g.biomeShown = biome; g.biomeAt = t }
    if (t - g.biomeAt < 1800L && !g.hold) {
        val a = (1f - (t - g.biomeAt) / 1800f).coerceIn(0f, 1f)
        glow(c, biomeName(biome).uppercase(), w / 2f, h * 0.2f, 26f * u, al(Color.WHITE, min(1f, a * 2f)))
    }

    val junction = v.optJSONObject("junction")
    if (junction != null && junction.optBoolean("open") && !g.done) {
        val pick = junction.optInt("pick")
        val exits = junction.optJSONArray("exits")
        val gap = 6f * u
        val cw = (w - 24f * u - gap * 2) / 3f
        glow(c, "CHOOSE ROUTE  ·  swipe ← →", w / 2f, h * 0.245f, 12.5f * u, Color.WHITE)
        if (exits != null) for (i in 0 until exits.length()) {
            val e = exits.getJSONArray(i)
            val dir = e.getInt(0)
            val box = RectF(12f * u + i * (cw + gap), h * 0.265f, 12f * u + i * (cw + gap) + cw, h * 0.265f + 52f * u)
            panel(c, box, 14f * u, if (dir == pick) RN_GOLD else RN_CYAN)
            if (dir == pick) strokeRR(c, box, 14f * u, RN_GOLD, 3f * u)
            val arrow = arrayOf("↰", "↑", "↱")[dir + 1]
            textC(c, arrow + if (e.getBoolean(2)) " 🔥" else "", box.centerX(), box.top + 17f * u, 17f * u, Color.WHITE, true)
            textC(c, biomeName(e.getInt(1)), box.centerX(), box.bottom - 14f * u, fit(biomeName(e.getInt(1)), 11.5f * u, cw - 8f * u, true), al(Color.WHITE, 0.85f), true)
        }
    }

    val pose = v.optString("pose")
    if ((pose == "hang" || pose == "swing") && !g.done) {
        val grip = v.optDouble("grip", 1.0).toFloat()
        val bar = RectF(w * 0.25f, h * 0.2f + 22f * u, w * 0.75f, h * 0.2f + 34f * u)
        fillRR(c, bar, 6f * u, 0x66000000)
        val col = if (grip < 0.3f) 0xFFFF4D5E.toInt() else if (v.optBoolean("weak")) 0xFFFF9F40.toInt() else 0xFF5CF08A.toInt()
        fillRR(c, RectF(bar.left, bar.top, bar.left + bar.width() * grip, bar.bottom), 6f * u, col)
        val msg = if (v.isNull("target")) "TAP — jump down!" else if (v.optBoolean("weak")) "WEAK BRANCH — TAP NOW!" else "TAP — next branch!"
        glow(c, msg, w / 2f, h * 0.2f + 54f * u + sin(t / 90.0).toFloat() * 2f * u, 17f * u, Color.WHITE)
    }

    // coaching: Move Lab always, first runs otherwise
    if (!g.hold && !g.done && (v.optString("mode") == "lab" || (rsave()?.optInt("runs") ?: 0) < 2)) {
        val d = v.optDouble("d")
        var tip: String? = null
        val rav = v.optJSONArray("ravines")
        if (rav != null) for (i in 0 until rav.length()) {
            val gapTo = rav.getJSONObject(i).optDouble("from") - d
            if (gapTo > 0 && gapTo < 14) tip = "Swipe ↑ now to catch the branch!"
        }
        val obs = v.optJSONArray("obs")
        if (tip == null && obs != null) for (i in 0 until obs.length()) {
            val o = obs.getJSONArray(i)
            val dist = o.getDouble(0) - d
            if (dist > 1.5 && dist < 14 && abs(o.getDouble(1) - v.optDouble("x")) < 0.9) {
                tip = when (o.getInt(2)) { 0, 3 -> "Swipe ↑  jump"; 1 -> "Swipe ↓  slide"; else -> "Swipe ← →  change lane" }
                break
            }
        }
        if (tip != null) glow(c, tip, w / 2f, h * 0.9f - 70f * u, 17f * u, RN_GOLD)
    }

    if (rsave()?.optBoolean("buttons") == true && !g.done) {
        val glyph = mapOf("left" to "◀", "right" to "▶", "down" to "▼", "up" to "▲")
        for ((id, box) in padRects()) { panel(c, box, 18f * u); textC(c, glyph[id]!!, box.centerX(), box.centerY(), 22f * u, Color.WHITE, true) }
    }

    if (g.hold && !g.done && !g.offer) glow(c, if (v.optDouble("d") > 1.0) "TAP TO CONTINUE" else "TAP TO RUN", w / 2f, h * 0.34f, (26f + sin(t / 220.0).toFloat() * 1.5f) * u, Color.WHITE)

    if (g.paused) runnerDialog(c, "Paused", listOf(
        "▶  Resume" to { g.paused = false; g.lastT = t },
        "↻  Restart" to { runnerStart(g.mode, false) },
        "Finish run" to { g.paused = false; runnerFinish() },
    ))
    else if (g.confirmLeave) runnerDialog(c, "Leave the race?", listOf(
        "Keep running" to { g.confirmLeave = false; g.lastT = t },
        "Leave room" to { roomLeaveFromGame() },
    ))
    else if (g.offer && t - g.overAt > 600L) runnerDialog(c, "Second Chance?", listOf(
        "▶ Watch ad · continue" to { xcmd("rn_revive") },
        "No thanks" to { runnerFinish() },
    ))
    else if (g.done && t - g.doneAt > 500L) runnerResult(c, v)
}

private fun GameView.runnerDialog(c: Canvas, title: String, items: List<Pair<String, () -> Unit>>) {
    fillP.color = 0x88000000.toInt()
    c.drawRect(0f, 0f, w, h, fillP)
    val cw = min(w - 48f * u, 300f * u)
    val hh = 70f * u + items.size * 56f * u
    val card = RectF(w / 2f - cw / 2f, h / 2f - hh / 2f, w / 2f + cw / 2f, h / 2f + hh / 2f)
    panel(c, card, 22f * u)
    textC(c, title, w / 2f, card.top + 34f * u, 21f * u, Color.WHITE, true)
    var y = card.top + 62f * u
    for ((i, it) in items.withIndex()) {
        button(c, RectF(card.left + 16f * u, y, card.right - 16f * u, y + 46f * u), it.first, if (i == 0) RN_GOLD else 0xFF2B3A5E.toInt(), if (i == 0) 0xFF1A1206.toInt() else Color.WHITE, true, 15f * u, it.second)
        y += 56f * u
    }
}

private fun GameView.runnerResult(c: Canvas, v: JSONObject) {
    val g = rn
    val last = g.last
    fillP.color = 0x99000000.toInt()
    c.drawRect(0f, 0f, w, h, fillP)
    val cw = min(w - 36f * u, 320f * u)
    val card = RectF(w / 2f - cw / 2f, h / 2f - 200f * u, w / 2f + cw / 2f, h / 2f + 200f * u)
    panel(c, card, 24f * u, RN_GOLD)
    var y = card.top + 34f * u
    val title = when (v.optString("cause")) { "caught" -> "Caught!"; "fall" -> "You fell!"; "grip" -> "Grip slipped!"; "time" -> "Time's up!"; else -> "Run over" }
    textC(c, title, w / 2f, y, 24f * u, Color.WHITE, true)
    y += 46f * u
    glow(c, fmt(last?.optLong("score") ?: v.optLong("score")), w / 2f, y, 44f * u, RN_GOLD)
    y += 34f * u
    if (last?.optBoolean("newBest") == true) textC(c, "★ NEW BEST ★", w / 2f, y, 14f * u, RN_CYAN, true)
    y += 24f * u
    val rows = listOf(
        "Distance" to "${last?.optInt("dist") ?: v.optInt("d")} m",
        "Coins collected" to "${last?.optInt("got") ?: v.optInt("coins_got")}",
        "Branch transfers" to "${last?.optInt("transfers") ?: 0}",
        "Best combo" to "×${last?.optInt("combo") ?: 0}",
        "Wallet" to "+${last?.optInt("coins") ?: 0} 🪙",
    )
    for ((k, value) in rows) {
        textL(c, k, card.left + 24f * u, y, 13f * u, al(Color.WHITE, 0.7f))
        textR(c, value, card.right - 24f * u, y, 13.5f * u, Color.WHITE, true)
        y += 24f * u
    }
    y += 10f * u
    if (g.room) {
        textC(c, "Waiting for the room results…", w / 2f, y + 16f * u, 13f * u, al(Color.WHITE, 0.8f))
        return
    }
    button(c, RectF(card.left + 18f * u, y, card.right - 18f * u, y + 48f * u), "↻  RUN AGAIN", RN_GOLD, 0xFF1A1206.toInt(), true, 17f * u) { runnerStart(g.mode, false) }
    y += 56f * u
    button(c, RectF(card.left + 18f * u, y, card.right - 18f * u, y + 42f * u), "Menu", 0xFF2B3A5E.toInt(), Color.WHITE, true, 14f * u) { runnerToMenu() }
}
